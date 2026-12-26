package com.example.auth.biometric

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.biometric.BiometricManager
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.auth.di.AuthSessionStore
import com.example.domain.EmptyResult
import com.example.domain.Error
import com.example.domain.Result
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A cipher waiting for the user's fingerprint (or face): hand [cipher] to the system biometric prompt as its crypto
 * object; only after a successful prompt can it encrypt or decrypt. Made by a [BiometricCredentialStore] (public so
 * other implementations, e.g. test fakes, can make one).
 */
class BiometricChallenge(val cipher: Cipher, val forEncryption: Boolean)

data class BiometricCredentials(val email: String, val password: String)

sealed interface BiometricError : Error {
    data object Unavailable : BiometricError
    data object Invalidated : BiometricError
    data object NotEnrolled : BiometricError
    data object Failed : BiometricError
}

/**
 * The password for fingerprint sign-in, encrypted with an Android Keystore key that only works right after the user
 * authenticates with a strong biometric (so it can't be read by anything that merely gets hold of the app's files or
 * process). Used only to sign in again when the session has ended; normal use never needs it, tokens refresh silently.
 */
interface BiometricCredentialStore {
    /** The email that fingerprint sign-in is set up for, or null. */
    val enrolledEmail: Flow<String?>

    /** The user said no to the offer; it isn't asked again until fingerprint sign-in is turned on another way. */
    val declined: Flow<Boolean>

    fun isDeviceCapable(): Boolean

    fun prepareEncrypt(): Result<BiometricChallenge, BiometricError>

    suspend fun prepareDecrypt(): Result<BiometricChallenge, BiometricError>

    /** [challenge] must have passed the prompt. */
    suspend fun save(
        challenge: BiometricChallenge,
        email: String,
        password: String
    ): EmptyResult<BiometricError>

    suspend fun read(challenge: BiometricChallenge): Result<BiometricCredentials, BiometricError>

    suspend fun setDeclined(declined: Boolean)

    suspend fun clear()
}

@Singleton
class KeystoreBiometricCredentialStore @Inject constructor(
    @ApplicationContext private val context: Context,
    @AuthSessionStore private val dataStore: DataStore<Preferences>,
) : BiometricCredentialStore {
    companion object {
        private const val TAG = "BiometricCredentials"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "auth_biometric_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private val EMAIL = stringPreferencesKey("biometric.email")
        private val IV = stringPreferencesKey("biometric.iv")
        private val CIPHERTEXT = stringPreferencesKey("biometric.ciphertext")
        private val DECLINED = booleanPreferencesKey("biometric.declined")
    }

    private val prefs =
        dataStore.data.catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }

    override val enrolledEmail: Flow<String?> = prefs
        .map { p -> p[EMAIL]?.takeIf { p[CIPHERTEXT] != null } }
        .distinctUntilChanged()

    override val declined: Flow<Boolean> =
        prefs.map { it[DECLINED] ?: false }.distinctUntilChanged()

    override fun isDeviceCapable(): Boolean =
        BiometricManager.from(context)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
                BiometricManager.BIOMETRIC_SUCCESS

    override fun prepareEncrypt(): Result<BiometricChallenge, BiometricError> {
        if (!isDeviceCapable()) return Result.Error(BiometricError.Unavailable)
        return try {
            val cipher =
                Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
            Result.Success(BiometricChallenge(cipher, forEncryption = true))
        } catch (e: KeyPermanentlyInvalidatedException) {
            deleteKey()
            // A fresh key works: retry once.
            runCatching {
                Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
            }.fold(
                onSuccess = { Result.Success(BiometricChallenge(it, forEncryption = true)) },
                onFailure = { Result.Error(BiometricError.Failed) },
            )
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Can't prepare encryption", e)
            Result.Error(BiometricError.Failed)
        }
    }

    override suspend fun prepareDecrypt(): Result<BiometricChallenge, BiometricError> {
        if (!isDeviceCapable()) return Result.Error(BiometricError.Unavailable)
        val iv =
            prefs.first()[IV]?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return Result.Error(
                BiometricError.NotEnrolled
            )
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(
                    Cipher.DECRYPT_MODE,
                    existingKey() ?: throw KeyPermanentlyInvalidatedException(),
                    GCMParameterSpec(TAG_BITS, iv)
                )
            }
            Result.Success(BiometricChallenge(cipher, forEncryption = false))
        } catch (e: KeyPermanentlyInvalidatedException) {
            clear()
            Result.Error(BiometricError.Invalidated)
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Can't prepare decryption", e)
            Result.Error(BiometricError.Failed)
        }
    }

    override suspend fun save(
        challenge: BiometricChallenge,
        email: String,
        password: String
    ): EmptyResult<BiometricError> {
        if (!challenge.forEncryption) return Result.Error(BiometricError.Failed)
        return try {
            val ciphertext = challenge.cipher.doFinal(password.toByteArray(Charsets.UTF_8))
            dataStore.edit {
                it[EMAIL] = email
                it[IV] = Base64.encodeToString(challenge.cipher.iv, Base64.NO_WRAP)
                it[CIPHERTEXT] = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
                it[DECLINED] = false
            }
            Result.Success(Unit)
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Can't encrypt", e)
            Result.Error(BiometricError.Failed)
        }
    }

    override suspend fun read(challenge: BiometricChallenge): Result<BiometricCredentials, BiometricError> {
        if (challenge.forEncryption) return Result.Error(BiometricError.Failed)
        val p = prefs.first()
        val email = p[EMAIL] ?: return Result.Error(BiometricError.NotEnrolled)
        val ciphertext =
            p[CIPHERTEXT]?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return Result.Error(
                BiometricError.NotEnrolled
            )
        return try {
            Result.Success(
                BiometricCredentials(
                    email,
                    String(challenge.cipher.doFinal(ciphertext), Charsets.UTF_8)
                )
            )
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Can't decrypt", e)
            Result.Error(BiometricError.Failed)
        }
    }

    override suspend fun setDeclined(declined: Boolean) {
        dataStore.edit { it[DECLINED] = declined }
    }

    override suspend fun clear() {
        dataStore.edit {
            it.remove(EMAIL)
            it.remove(IV)
            it.remove(CIPHERTEXT)
        }
        deleteKey()
    }

    private fun keyStore() = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun existingKey(): SecretKey? = keyStore().getKey(KEY_ALIAS, null) as? SecretKey

    private fun key(): SecretKey =
        existingKey() ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            .apply {
                init(
                    KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        // Every use needs a fresh strong-biometric authentication, and enrolling a new fingerprint
                        // destroys the key (someone who adds their finger can't unlock the saved password).
                        .setUserAuthenticationRequired(true)
                        .setInvalidatedByBiometricEnrollment(true)
                        .build()
                )
            }
            .generateKey()

    private fun deleteKey() {
        runCatching { keyStore().deleteEntry(KEY_ALIAS) }
    }
}
