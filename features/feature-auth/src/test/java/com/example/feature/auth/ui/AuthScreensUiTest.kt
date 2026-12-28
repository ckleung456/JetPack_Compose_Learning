package com.example.feature.auth.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import com.example.auth.mode.AppMode
import com.example.feature.auth.model.domain.BiometricSetting
import com.example.feature.auth.model.domain.ServerSettings
import com.example.feature.auth.model.domain.ServerSettingsAction
import com.example.feature.auth.model.domain.ServerSettingsDialog
import com.example.feature.auth.model.domain.ServerSettingsState
import com.example.feature.auth.ui.gate.ServerModeDialog
import com.example.feature.auth.model.domain.tests.ServerModeTestTags
import com.example.feature.auth.ui.settings.ServerSettingsContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.feature.auth.R
import com.example.feature.auth.model.domain.tests.AuthTestTags
import com.example.feature.auth.model.domain.FormErrors
import com.example.feature.auth.model.domain.LoginAction
import com.example.feature.auth.model.domain.LoginState
import com.example.feature.auth.model.domain.ConnectionBanner
import com.example.feature.auth.model.domain.RegisterAction
import com.example.feature.auth.model.domain.RegisterState
import com.example.feature.auth.model.domain.tests.ServerSettingsTestTags
import com.example.feature.auth.ui.login.LoginScreen
import com.example.feature.auth.ui.register.RegisterScreen
import com.example.presentation.model.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthScreensUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `sign in is disabled until both fields are filled`() {
        compose.setContent {
            MaterialTheme {
                LoginScreen(
                    state = LoginState(email = "sam@example.test"),
                    onAction = {})
            }
        }
        compose.onNodeWithTag(AuthTestTags.SUBMIT).assertIsNotEnabled()
    }

    @Test
    fun `typing and submitting send actions`() {
        val actions = mutableListOf<LoginAction>()
        compose.setContent {
            MaterialTheme {
                LoginScreen(
                    state = LoginState(
                        email = "sam@example.test",
                        password = "secret",
                        canSubmit = true
                    ), onAction = { actions += it })
            }
        }
        compose.onNodeWithTag(AuthTestTags.PASSWORD).performTextInput("!")
        compose.onNodeWithTag(AuthTestTags.SUBMIT).assertIsEnabled().performClick()
        compose.onNodeWithTag(AuthTestTags.PASSWORD_TOGGLE).performClick()

        assertTrue(actions.any { it is LoginAction.OnPasswordChange })
        assertTrue(LoginAction.OnSubmit in actions)
        assertEquals(LoginAction.OnTogglePasswordVisibility, actions.last())
    }

    @Test
    fun `a form error is shown above the button`() {
        compose.setContent {
            MaterialTheme {
                LoginScreen(
                    state = LoginState(errors = FormErrors(form = UiText.StringResource(R.string.auth_error_invalid_credentials))),
                    onAction = {},
                )
            }
        }
        compose.onNodeWithTag(AuthTestTags.FORM_ERROR).assertIsDisplayed()
        compose.onNodeWithText("Wrong email or password").assertIsDisplayed()
    }

    @Test
    fun `registration shows field errors under their fields`() {
        compose.setContent {
            MaterialTheme {
                RegisterScreen(
                    state = RegisterState(errors = FormErrors(email = UiText.StringResource(R.string.auth_error_email_taken))),
                    onAction = {},
                )
            }
        }
        compose.onNodeWithText("An account with this email already exists").assertIsDisplayed()
        compose.onNodeWithTag(AuthTestTags.FORM_ERROR).assertDoesNotExist()
    }

    @Test
    fun `the visibility toggle says what it will do`() {
        compose.setContent {
            MaterialTheme {
                LoginScreen(
                    state = LoginState(isPasswordVisible = false),
                    onAction = {})
            }
        }
        compose.onNodeWithContentDescription("Show password").assertIsDisplayed()
    }

    @Test
    fun `once shown, the toggle offers to hide it`() {
        compose.setContent {
            MaterialTheme {
                LoginScreen(
                    state = LoginState(isPasswordVisible = true),
                    onAction = {})
            }
        }
        compose.onNodeWithContentDescription("Hide password").assertIsDisplayed()
    }

    @Test
    fun `fingerprint sign-in is shown only when set up, and sends its action`() {
        val actions = mutableListOf<LoginAction>()
        var state by mutableStateOf(LoginState())
        compose.setContent {
            MaterialTheme {
                LoginScreen(
                    state = state,
                    onAction = { actions += it })
            }
        }
        compose.onNodeWithTag(AuthTestTags.BIOMETRIC_SIGN_IN).assertDoesNotExist()

        state = LoginState(biometricEmail = "sam@example.test")
        compose.onNodeWithTag(AuthTestTags.BIOMETRIC_SIGN_IN).performClick()
        compose.onNodeWithText("Signs in as sam@example.test").assertIsDisplayed()
        assertEquals(LoginAction.OnBiometricSignInClick, actions.single())
    }

    @Test
    fun `the fingerprint offer sends enable or decline`() {
        val actions = mutableListOf<LoginAction>()
        compose.setContent {
            MaterialTheme {
                LoginScreen(
                    state = LoginState(isBiometricOfferShown = true),
                    onAction = { actions += it })
            }
        }
        compose.onNodeWithTag(AuthTestTags.BIOMETRIC_ENABLE).performClick()
        compose.onNodeWithTag(AuthTestTags.BIOMETRIC_DECLINE).performClick()
        assertEquals(
            listOf(
                LoginAction.OnEnableBiometricClick,
                LoginAction.OnDeclineBiometricClick
            ), actions
        )
    }

    @Test
    fun `the server question shows the address, then retry and continue without when unreachable`() {
        val clicks = mutableListOf<String>()
        var unreachable by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                ServerModeDialog(
                    serverUrl = "http://10.0.2.2:8080/",
                    isChecking = false,
                    isUnreachable = unreachable,
                    onYes = { clicks += "yes" },
                    onNo = { clicks += "no" },
                )
            }
        }
        compose.onNodeWithText("http://10.0.2.2:8080/", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(ServerModeTestTags.YES).performClick()

        unreachable = true
        compose.onNodeWithTag(ServerModeTestTags.RETRY).performClick()
        compose.onNodeWithTag(ServerModeTestTags.CONTINUE_WITHOUT).performClick()
        assertEquals(listOf("yes", "yes", "no"), clicks)
    }

    @Test
    fun `a server that can't be verified gets its own title, with retry`() {
        compose.setContent {
            MaterialTheme {
                ServerModeDialog(
                    "https://chat.example.com/",
                    isChecking = false,
                    isUnreachable = true,
                    onYes = {},
                    onNo = {},
                    isInsecure = true
                )
            }
        }
        compose.onNodeWithText("Can't verify the server").assertIsDisplayed()
        compose.onNodeWithText("certificate isn't the one this app trusts", substring = true)
            .assertIsDisplayed()
        compose.onNodeWithTag(ServerModeTestTags.RETRY).assertIsDisplayed()
    }

    @Test
    fun `while checking the server, its buttons are disabled`() {
        compose.setContent {
            MaterialTheme {
                ServerModeDialog(
                    "http://x/",
                    isChecking = true,
                    isUnreachable = false,
                    onYes = {},
                    onNo = {})
            }
        }
        compose.onNodeWithTag(ServerModeTestTags.YES).assertIsNotEnabled()
        compose.onNodeWithTag(ServerModeTestTags.NO).assertIsNotEnabled()
    }

    @Test
    fun `server settings show sign out only when signed in, and fingerprint only when available`() {
        val actions = mutableListOf<ServerSettingsAction>()
        var settings by mutableStateOf(
            ServerSettings(
                AppMode.LOCAL,
                "http://x/",
                email = null,
                biometric = BiometricSetting.UNAVAILABLE
            )
        )
        compose.setContent {
            MaterialTheme {
                ServerSettingsContent(
                    ServerSettingsState(settings = settings),
                    onAction = { actions += it })
            }
        }
        compose.onNodeWithTag(ServerSettingsTestTags.SIGN_OUT).assertDoesNotExist()
        compose.onNodeWithTag(ServerSettingsTestTags.BIOMETRIC).assertDoesNotExist()
        compose.onNodeWithTag(ServerSettingsTestTags.USE_SERVER).assertIsOff().performClick()

        settings =
            ServerSettings(AppMode.SERVER, "http://x/", "sam@example.test", BiometricSetting.ON)
        compose.onNodeWithTag(ServerSettingsTestTags.BIOMETRIC).assertIsOn().performClick()
        compose.onNodeWithTag(ServerSettingsTestTags.SIGN_OUT_EVERYWHERE).performClick()

        assertEquals(
            listOf(
                ServerSettingsAction.OnUseServerChange(true),
                ServerSettingsAction.OnBiometricChange(false),
                ServerSettingsAction.OnSignOutClick(everywhere = true),
            ),
            actions,
        )
    }

    private fun showServerSettings(
        state: ServerSettingsState,
        actions: MutableList<ServerSettingsAction> = mutableListOf(),
    ) =
        compose.setContent {
            MaterialTheme { ServerSettingsContent(state, onAction = { actions += it }) }
        }

    private val signedIn = ServerSettings(AppMode.SERVER, "https://chat.example.test/", "sam@example.test", BiometricSetting.OFF)

    /** The banner's Retry: a text link, exposed as a clickable node inside the banner's text. */
    private fun clickRetryLink() {
        compose.onNode(
            hasClickAction() and hasAnyAncestor(hasTestTag(AuthTestTags.CONNECTION_BANNER)),
            useUnmergedTree = true,
        ).performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test
    fun `the connection banner says to check the connection, and its retry link retries`() {
        val actions = mutableListOf<LoginAction>()
        var state by mutableStateOf(LoginState(connectionBanner = ConnectionBanner.SHOWN))
        compose.setContent {
            MaterialTheme { LoginScreen(state = state, onAction = { actions += it }) }
        }
        compose.onNodeWithTag(AuthTestTags.CONNECTION_BANNER).assertIsDisplayed()
        compose.onNodeWithText("Can't connect. Check your internet connection.", substring = true).assertIsDisplayed()
        clickRetryLink()
        assertEquals(listOf<LoginAction>(LoginAction.OnRetryConnection), actions)

        state = state.copy(connectionBanner = ConnectionBanner.RETRYING)
        compose.onNodeWithText("Connecting…", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Retry", substring = true).assertDoesNotExist()

        state = state.copy(connectionBanner = null)
        compose.onNodeWithTag(AuthTestTags.CONNECTION_BANNER).assertDoesNotExist()
    }

    @Test
    fun `the register screen shows the same banner`() {
        val actions = mutableListOf<RegisterAction>()
        compose.setContent {
            MaterialTheme {
                RegisterScreen(state = RegisterState(connectionBanner = ConnectionBanner.SHOWN), onAction = { actions += it })
            }
        }
        clickRetryLink()
        assertEquals(listOf<RegisterAction>(RegisterAction.OnRetryConnection), actions)
    }

    @Test
    fun `outside debug, settings has no server option`() {
        showServerSettings(ServerSettingsState(settings = signedIn.copy(showServerOption = false)))

        compose.onNodeWithTag(ServerSettingsTestTags.USE_SERVER).assertDoesNotExist()
        compose.onNodeWithText("Use the local server").assertDoesNotExist()
        compose.onNodeWithTag(ServerSettingsTestTags.SIGN_OUT).assertIsDisplayed()
        compose.onNodeWithTag(ServerSettingsTestTags.CHANGE_PASSWORD).assertIsDisplayed()
    }

    @Test
    fun `server settings show why the server can't be used`() {
        showServerSettings(
            ServerSettingsState(
                settings = signedIn.copy(mode = AppMode.LOCAL, email = null),
                message = UiText.StringResource(R.string.settings_server_insecure, "https://chat.example.test/"),
            ),
            mutableListOf(),
        )
        compose.onNodeWithText("Can't verify the server at https://chat.example.test/", substring = true).assertIsDisplayed()
    }

    @Test
    fun `stopping the server asks first, and continue confirms`() {
        val actions = mutableListOf<ServerSettingsAction>()
        showServerSettings(ServerSettingsState(settings = signedIn, dialog = ServerSettingsDialog.ConfirmUseLocal), actions)

        compose.onNodeWithText("Stop using the server?").assertIsDisplayed()
        compose.onNodeWithText("This signs you out on this device", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(ServerSettingsTestTags.CONFIRM).performClick()
        assertEquals(listOf(ServerSettingsAction.OnDialogConfirm), actions)
    }

    @Test
    fun `signing out everywhere asks first, and cancel dismisses`() {
        val actions = mutableListOf<ServerSettingsAction>()
        showServerSettings(
            ServerSettingsState(settings = signedIn, dialog = ServerSettingsDialog.ConfirmSignOut(everywhere = true)),
            actions,
        )

        compose.onNodeWithText("Every device signed in to this account is signed out", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf(ServerSettingsAction.OnDialogDismiss), actions)
    }

    // Change password and delete account

    @Test
    fun `signed in, the account section offers change password and delete account`() {
        val actions = mutableListOf<ServerSettingsAction>()
        showServerSettings(ServerSettingsState(settings = signedIn), actions)

        compose.onNodeWithTag(ServerSettingsTestTags.CHANGE_PASSWORD).performClick()
        compose.onNodeWithTag(ServerSettingsTestTags.DELETE_ACCOUNT).performClick()

        assertEquals(listOf(ServerSettingsAction.OnChangePasswordClick, ServerSettingsAction.OnDeleteAccountClick), actions)
    }

    @Test
    fun `the change password dialog sends what is typed, and can be sent once both are filled`() {
        val actions = mutableListOf<ServerSettingsAction>()
        var state by mutableStateOf(ServerSettingsState(settings = signedIn, dialog = ServerSettingsDialog.ChangePassword()))
        compose.setContent { MaterialTheme { ServerSettingsContent(state, onAction = { actions += it }) } }

        compose.onNodeWithTag(ServerSettingsTestTags.CONFIRM).assertIsNotEnabled()
        compose.onNodeWithTag(ServerSettingsTestTags.CURRENT_PASSWORD).performTextInput("old")
        compose.onNodeWithTag(ServerSettingsTestTags.NEW_PASSWORD).performTextInput("new password 1")
        // The fields show the state, which this test doesn't feed back: moving focus can report the empty value too.
        assertTrue(ServerSettingsAction.OnCurrentPasswordChange("old") in actions)
        assertTrue(ServerSettingsAction.OnNewPasswordChange("new password 1") in actions)

        state = state.copy(dialog = ServerSettingsDialog.ChangePassword(currentPassword = "old", newPassword = "new password 1"))
        compose.onNodeWithTag(ServerSettingsTestTags.CONFIRM).assertIsEnabled().performClick()
        assertEquals(ServerSettingsAction.OnDialogConfirm, actions.last())
    }

    @Test
    fun `the change password dialog shows a wrong current password on its field`() {
        showServerSettings(
            ServerSettingsState(
                settings = signedIn,
                dialog = ServerSettingsDialog.ChangePassword(
                    currentPassword = "x",
                    newPassword = "new password 1",
                    currentError = UiText.StringResource(R.string.auth_error_wrong_password),
                ),
            )
        )
        compose.onNodeWithText("That isn't your current password").assertIsDisplayed()
    }

    @Test
    fun `the delete dialog warns that it can't be undone and needs the password`() {
        val actions = mutableListOf<ServerSettingsAction>()
        showServerSettings(ServerSettingsState(settings = signedIn, dialog = ServerSettingsDialog.DeleteAccount()), actions)

        compose.onNodeWithText("Delete your account?").assertIsDisplayed()
        compose.onNodeWithTag(ServerSettingsTestTags.CONFIRM).assertIsNotEnabled()
        compose.onNodeWithTag(ServerSettingsTestTags.DELETE_PASSWORD).performTextInput("secret")
        assertEquals(ServerSettingsAction.OnDeletePasswordChange("secret"), actions.single())
    }

    @Test
    fun `a password change notice is shown`() {
        showServerSettings(
            ServerSettingsState(settings = signedIn, notice = UiText.StringResource(R.string.settings_password_changed))
        )
        compose.onNodeWithTag(ServerSettingsTestTags.NOTICE).assertIsDisplayed()
    }
}
