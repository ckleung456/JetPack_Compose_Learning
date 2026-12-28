# Auth (server mode, accounts, sign in, tokens, fingerprint)

[← Back to README](../../README.md)

What happens on first launch depends on the build:

| | Debug | Staging and release |
|---|---|---|
| First launch | Asks **"Have you started the local server?"** | No question: server mode is saved at once and **Sign in** opens, also offline |
| No-server mode | **No** on the question, or later in Settings or through the assistant | Doesn't exist; a request for it is refused |
| Server option in **Settings › Server & account** | The **Use the local server** switch | Not shown |
| Assistant "switch to local mode" | Offered | Not registered |

In debug:

- **Yes.** The app checks that the relay server answers (`GET /healthz`, 4 s timeout). If it does, the app uses it.
  Sign in or create an account, then the usual tabs. If the server can't be reached, the dialog says so and offers
  **Retry** or **Continue without**.
- **No.** The app runs as it did before accounts existed. There is no sign in. Chat uses this install's own id and asks
  for a name the first time it opens (see [Chat](chat.md#without-the-server)).

The answer is remembered. Change it later in **Settings › Server & account** (the gear in every top bar, see
[Settings](settings.md)), or ask the assistant ("switch to local mode", "use server mode").

The build type sets `ServerConfig.serverOnly` (`SERVER_ONLY` in `app/build.gradle.kts`): false for debug, true for
staging and release. A no-server mode saved by an older install moves to server mode on launch, which runs the
mode-change hooks (local chat data is cleared).

### Connection banner

**Sign in** and **Create account** check the server when they open. If it can't be reached (no network, the server
down, or a certificate that doesn't match the pins), a sticky banner sits at the top: "Can't connect. Check your
internet connection. **Retry**". It stays while the form scrolls and is announced by TalkBack.

- **Retry** (a link after the sentence) checks again; it reads "Connecting…" meanwhile, and a second tap is ignored.
- When the network comes back (offline to online), it checks again by itself. No polling: with the network up and the
  server down, only **Retry** checks again.
- A connection that works hides the banner. While checking on open nothing is shown, so a working server never flashes it.
- A sign in or registration that fails for lack of a connection shows the banner instead of an error under the form,
  and clears the same way.
- The fingerprint prompt that opens by itself waits until the server can be reached: offline it could only fail.
- An unverified server shows the same message; the cause is logged (`ServerConnection`).

This works the same in every build, whenever the sign-in screens show.

<img src="../screenshots/auth-connection-banner.png" width="200" alt="Sign in with the banner: Can't connect. Check your internet connection. Retry">

In server mode, a new user taps **Create account** and enters a display name, an email and a password. The display
name is their name in chat, used across the app and on every device they sign in on. The app then stays signed in
across restarts and process death, refreshing tokens silently, until the user signs out or the session ends on the
server. When it does end, **fingerprint sign-in** gets the user back in without typing the password.

| Server question | Sign in | Create account | Enable fingerprint? | Sign in with fingerprint |
| :---: | :---: | :---: | :---: | :---: |
| <img src="../screenshots/server-mode-dialog.png" width="150" alt="Dialog: Have you started the local server?"> | <img src="../screenshots/auth-login.png" width="150" alt="Sign in screen with email and password"> | <img src="../screenshots/auth-register.png" width="150" alt="Create account form with display name, email and password"> | <img src="../screenshots/auth-biometric-offer.png" width="150" alt="Dialog: Enable fingerprint sign-in?"> | <img src="../screenshots/auth-login-fingerprint.png" width="150" alt="Sign in screen with a Sign in with fingerprint button"> |

The whole server-mode path is in [this clip](../clips/server-mode.gif). More in the [gallery](../screenshots.md#server-question-and-sign-in).

The server side is `server/chat-relay`. Its [README](../../server/chat-relay/README.md) covers the API, the token design
(Redis sets + Lua), the rate limits and the Postgres schema.

| What | How it behaves |
| --- | --- |
| Server question | Asked once, until answered. The app can't be dismissed past it. While the check runs, both buttons are disabled. |
| Sign in | Email + password. Wrong credentials, too many attempts ("try again in N seconds") and no connection each get their own message. The email field survives process death; the password is never saved. |
| Create account | Display name (1–24 characters), email, password (8–128 characters). Errors show under their field; "email already in use" under the email. |
| Fingerprint sign-in | After a password sign in, the app offers **Enable fingerprint sign-in?** (once; "Not now" is remembered). If enabled, the sign-in screen shows **Sign in with fingerprint** and opens the prompt by itself once. Cancelling it returns to the password form. |
| Staying signed in | The session is restored once when the process starts; a splash shows meanwhile. Requests refresh the access token on their own, shortly before it expires or after a 401. |
| Session ended | If a refresh is refused (signed out everywhere, refresh token reused or expired), the app signs out locally and shows Sign in, where fingerprint sign-in is offered if it was set up. The server stops pushing to a device as soon as its session ends this way, so a signed-out phone gets no more message text. |
| Sign out | Settings › Server & account, or chat's person menu. This device: the server ends the session and removes the device's push token. If the server can't be reached, the device signs out anyway. All devices: needs the server to confirm, and also turns fingerprint sign-in off. |
| Change password | Settings › Server & account. Asks for the current and the new password (8–128 characters). Every other device is signed out; this one stays signed in with new tokens. If fingerprint sign-in was on, the fingerprint prompt follows at once to save the new password; cancelling it leaves fingerprint sign-in off until the next password sign in. A wrong current password shows on its field. |
| Delete account | Settings › Server & account. Asks for the password and warns it can't be undone. Every device is signed out, fingerprint sign-in is deleted, chat is cleared here, and the app returns to Sign in. The email can be used for a new account. Messages already sent stay in their rooms under the name, shown with **Deleted user**. |
| Wrong passwords | Five wrong passwords for one account in 15 minutes, from any device, lock it for the rest of the window: sign in, change password and delete account then say "try again in N seconds". |
| Switching to no server | Asks first. It signs out on this device and clears chat, so no account token stays behind while serverless. Fingerprint sign-in is turned off too. |
| Business tab | Uses the Yelp key the server sends with the tokens. If the server has none, or there is no server, a debug build uses its own `YELP_API_TOKEN`; a release build has none and the tab shows its error. |

## Modules

```
app ──▶ AppRoot renders AppGateState from AuthGateViewModel
          Splash · AskServerMode (ServerModeDialog, debug only) · SignIn (auth NavDisplay) · App (AppFeatureNavigation)
          │      EnsureServerModeUseCase on launch: staging and release save server mode, no question
          │
feature-auth ──▶ ObserveAppGateUseCase: mode + session + server check ──▶ AppGate (every gate rule is here)
          │      SetServerModeUseCase: health check before SERVER, sign out before LOCAL
          │      LoginRoot / RegisterRoot (MVI) ──▶ Login/RegisterUseCase ──▶ StagedSignIn (not active yet)
          │                                     ├─▶ ServerConnectionWatcher ──▶ ObserveServerConnectionUseCase (banner)
          │                                     └─▶ BiometricEnrollmentFlow ──▶ CompleteSignInUseCase ──▶ SessionManager
          │      Settings › Server & account (ServerSettingsSection) · AuthAssistantSkill (debug only)
          └── DeviceRegistrar: server mode + signed in + push token ──▶ PUT /v1/devices/{deviceId}
core:auth ──▶ ServerModeRepository (AppMode) · SessionManager · AccountService · BiometricCredentialStore
              AuthHeaderInterceptor · TokenAuthenticator · encrypted session store
              @AuthenticatedClient OkHttpClient (used by feature-auth's AccountApi and by the chat socket)
```

- **`core:auth`** (core layer 2): what other features need from the mode and the session without depending on the auth
  feature.
  - `AppMode` (`UNSET`, `LOCAL`, `SERVER`), stored in the app DataStore under `app.serverMode`. Features read it
    through the read-only `AppModeProvider`.
  - `ModeChangeHook`, a Hilt set that runs on a switch between `LOCAL` and `SERVER`. Chat clears its tables, and the
    fingerprint credential is deleted.
  - `SessionManager` holds the session and is the only class that handles tokens.
  - `SessionStateProvider` / `AccountActions` are the read-only state and account actions (rename, sign out) that chat
    uses.
  - `BiometricCredentialStore` (see below).
  - The OkHttp pieces and the `@AuthenticatedClient` / `@PublicClient` clients.
  - `SignOutHook`, a Hilt set: each feature wipes its own data on sign out; chat clears its tables and closes the socket.
  - `DeviceIdRepository`, a random per-install id that the server keys sessions and push tokens by. It is kept in the
    `auth_session` DataStore, which backups and device transfers leave out (see [Backups](#backups)).
- **`feature-auth`**: the gate and its dialog, the screens, the Server & account settings section, the assistant skill,
  their use cases (`FlowUseCase`), the Retrofit APIs and DTOs, the repository implementations, the error mapping and
  the `DeviceRegistrar`.
- **`feature-auth-api`**: the `AuthRoute.Login` / `AuthRoute.Register` keys, and `AuthAssistantContract` /
  `AuthRequest.SetServerMode` for the assistant.

### Unidirectional flow

Composables only render state and send actions. ViewModels hold state and turn actions into use case calls. Use cases
make the decisions:

- `ObserveAppGateUseCase` decides what the app shows.
- `SetServerModeUseCase` decides whether a switch is allowed (never to no server in staging or release). It returns
  only the saved mode, not a screen.
- `EnsureServerModeUseCase` saves server mode on launch in staging and release.
- `ObserveServerConnectionUseCase` decides when to check the server again (on open, Retry, the network coming back).
  `ServerConnectionWatcher`, shared by the Login and Register ViewModels, turns that into the banner.
- `BiometricOfferRule` decides whether to offer fingerprint sign-in.
- `AuthValidation.canSubmitLogin` / `canSubmitRegister` decide whether a form can be sent (plain checks, not use cases).

Observe use cases and command use cases stay separate. A screen's state comes from the observe use case, which
follows changes from anywhere (another screen, the assistant, a session ending on the server). A command's output only
drives that action's busy flag and error message. Copying a command's result into the state would show a snapshot that
goes stale as soon as something else changes. `AuthGateViewModel` therefore takes its state from `ObserveAppGateUseCase`
alone and ignores a second tap while a mode change runs.

The fingerprint prompt is platform plumbing: the ViewModel sends `ShowBiometricPrompt(cipher)`, the Root shows the
system prompt (`rememberBiometricPrompt` in `core:presentation`), and the result comes back as `OnBiometricResult`.

## Tokens

| Token | Lifetime | In memory | On disk |
| --- | --- | --- | --- |
| Access token (JWT) | 15 min | Yes, read on every request | Encrypted, so a restored process can use it until it expires |
| Refresh token (opaque) | 30 days, rotated on every use | **No** | Encrypted. Read only inside a refresh, then replaced |
| Yelp key | Per sign-in | Yes | Encrypted |
| Password (fingerprint sign-in only) | Until turned off | Only in the sign-in ViewModel, until the sign in completes | Encrypted with a biometric-bound key |

- **At rest**: one serialized `StoredSession`, encrypted with AES-256-GCM. The key is a non-exportable Android
  Keystore key (`KeystoreSessionCipher`). The ciphertext lives in its own DataStore file (`auth_session`), apart from the
  app's preferences. If decrypting fails (for example, the key was invalidated), the stored session is deleted and the
  user signs in again. The AndroidX security-crypto library is deprecated, so it isn't used.
- **Process death**: memory is empty when the process starts again. `SessionManager` reads and decrypts the store once
  (`awaitRestored`) and publishes `SignedIn`, and every later read is served from memory.
- **Refresh, one at a time**: `AuthHeaderInterceptor` adds the bearer token, refreshing first when less than 60 s is
  left. On a 401, `TokenAuthenticator` refreshes once and retries. Refreshes are serialized by a `Mutex`. A caller passes
  the token that failed, and if another caller has already replaced it, it gets the new token without a second network
  call. Refreshing is done over the `@PublicClient`, which has no authenticator, so it can't recurse.
- **Offline**: a refresh that fails only for lack of a connection keeps the session. The old token is sent, and the
  server decides.
- **No server**: there is no session, so the interceptor adds no header and nothing refreshes.

### Retries (idempotency)

A request can succeed while its response is lost. The retry then has to be harmless:

- **Refresh**: if the rotated pair never arrived, the app sends the old refresh token again. The server accepts it
  once more within 60 s, as long as the new token was never used, instead of treating it as theft and ending the
  session. Reuse after that still signs the user out.
- **Register**: each submission of the form gets an `Idempotency-Key` (a UUID). `RegisterViewModel` keeps it in
  `SavedStateHandle`, so a retry after a timeout or process death sends the same key and gets the account the first
  attempt created, instead of "An account with this email already exists". Editing the name or email starts a new
  submission with a new key; changing only the password keeps it, and the server checks the password against that
  account. A retry while the first attempt still runs shows "Still working on your last attempt"
  (`AuthError.RequestInProgress`).
- **Sign in**: the server keeps one session per device and account, so a retried login replaces the earlier session
  instead of leaving it behind.

Server details are in the [server README](../../server/chat-relay/README.md#retries-and-idempotency).

## Change password and delete account

| Change password | Delete account |
| :---: | :---: |
| <img src="../screenshots/settings-change-password.png" width="200" alt="Dialog: Change password with the current and new password"> | <img src="../screenshots/settings-delete-account.png" width="200" alt="Dialog: Delete your account? with the current password"> |

- **Server**: `POST /v1/auth/password` and `DELETE /v1/me`, both asking for the password again. A wrong one is
  403 `wrong_password` (`AuthError.WrongPassword`), not 401, so the token authenticator doesn't take it for an
  expired session. See the [server README](../../server/chat-relay/README.md#api).
- **`core:auth`**: `AccountSecurity` (implemented by `AccountService`). `changePassword` saves the new tokens first (the
  old ones stopped working on the server), then deletes the saved fingerprint credential, which holds the old
  password. `deleteAccount` deletes fingerprint sign-in and signs out locally, which runs the sign-out hooks (chat
  clears its data).
- **`feature-auth`**: `ChangePasswordUseCase` (the new password follows the registration rule before anything is
  sent; it reports whether fingerprint sign-in should be set up again), `DeleteAccountUseCase`, and
  `SaveBiometricPasswordUseCase` for the re-enrollment. `ServerSettingsViewModel` holds the passwords in the dialog
  state and the pending re-enrollment in memory only, and asks the section to show the prompt with an event.
- **Not included**: "forgot password". It needs an email provider, which the server doesn't have.

## Fingerprint sign-in

- **Key**: a separate Keystore key, `auth_biometric_v1` (AES-256-GCM). It is created with
  `setUserAuthenticationRequired(true)` and `setInvalidatedByBiometricEnrollment(true)`, and the prompt asks for
  `BIOMETRIC_STRONG`. The cipher only works inside a successful prompt (`BiometricPrompt.CryptoObject`), so the password
  can't be read by anything that merely gets the app's files or process.
- **Stored**: the email, the IV and the ciphertext, in the `auth_session` DataStore under their own keys. A normal sign
  out keeps them: that is exactly when they are needed.
- **Staged sign in**: `LoginUseCase` / `RegisterUseCase` return a `StagedSignIn` and don't activate the session yet. If
  they did, the gate would swap to the app before the offer could be shown. `BiometricEnrollmentFlow` then runs offer →
  prompt → `CompleteSignInUseCase`, which saves the encrypted password (when enabled) and activates the session. A
  cancelled or failed prompt still signs in.
- **Deleted when**: the user turns it off in Settings, signs out of all devices, switches mode, changes the password
  (then saved again right away after a fingerprint prompt) or deletes the account. It is also deleted
  when fingerprints change (the key is invalidated; the user is told and signs in with the password once), and when the
  server rejects the saved password (changed elsewhere).
- `MainActivity` is a `FragmentActivity`, because `BiometricPrompt` needs one.

## Configuration

The server is set per build type in `app/build.gradle.kts` and reaches the features as `ServerConfig` (`core:auth`).
Each key is read from a Gradle property (`-PKEY=…`, or `ORG_GRADLE_PROJECT_KEY` in CI), then `local.properties`, then
the committed `local.defaults.properties`.

| Build type | Keys | Default | |
| --- | --- | --- | --- |
| `debug` | `AUTH_API_BASE_URL`, `CHAT_RELAY_WS_URL` | `http://10.0.2.2:8080/`, `ws://10.0.2.2:8080/ws` | The local server over plain HTTP, no pins |
| `staging` | `STAGING_API_BASE_URL`, `STAGING_CHAT_RELAY_WS_URL`, `STAGING_SERVER_PINS`, `STAGING_CA_CERT` | `https://10.0.2.2:8443/`, `wss://10.0.2.2:8443/ws`; no pins, no CA | Debuggable, but on the network like release |
| `release` | `RELEASE_API_BASE_URL`, `RELEASE_CHAT_RELAY_WS_URL`, `RELEASE_SERVER_PINS` | none | Production |

The API URL must end with `/`. Pins are comma-separated, the live key first.

## Backups

Auto Backup and device-to-device transfer (`app/src/main/res/xml/backup_rules.xml` before Android 12,
`data_extraction_rules.xml` from 12) leave out:

| Left out | Why |
| --- | --- |
| `datastore/auth_session.preferences_pb` | The session is encrypted with a Keystore key that never leaves the device, so a copy is useless. It also holds the fingerprint credential and the device id: two phones restored from one backup would share that id, and signing in on one would sign the other out and take over its notifications. |
| The app database (`MY_APP_DB`) | Chat messages stay on the phone; the rest is cache. |

Settings (server mode, video options, …) are backed up. A restored or transferred phone gets a new device id and signs
in again. Versions before this kept the id in the app's shared DataStore; it is moved to `auth_session` the first
time it is read, so an existing install keeps its id and its session. `BackupRulesTest` (app unit tests) checks both
files.

## TLS and certificate pinning

**What each build accepts**

| | Cleartext (`http://`, `ws://`) | Certificate must chain to | Key must be pinned |
| --- | --- | --- | --- |
| `debug` | Only to `10.0.2.2`, `localhost`, `127.0.0.1` and the debug URLs' host, which must be on the local network | The system CAs | No |
| `staging` | Never | The system CAs, plus `STAGING_CA_CERT` for the staging host | Yes |
| `release` | Never | The system CAs | Yes |

- **Cleartext** is refused by the network security config (`app/src/main/res/xml`; debug's and staging's are
  generated by `:app:generateDebugNetworkSecurityConfig` and `:app:generateStagingNetworkSecurityConfig`). A debug
  build fails if a plain-HTTP URL points at a host that may be on the internet (`cleartextHostProblems` in
  `build-logic`), so tokens never travel unencrypted beyond the local network. minSdk is 24, and
  Android allows cleartext by default below API 28, so this is what keeps release builds off plain HTTP there.
- **Pinning** is OkHttp's `CertificatePinner`, built from `ServerConfig.pins` for the server's hosts only, on the
  `@PublicClient` base client. Every client for the server is built from it, so all of them are pinned: sign in,
  refresh, account and device calls, the server check, the chat WebSocket and the background join/leave retries. Yelp,
  image hosts and push services have their own clients and normal certificate checks.
- **A pin is the SHA-256 of the server's public key** (`sha256/<base64>`), not of its certificate, so renewing the
  certificate with the same key changes nothing. Ship **two**: the live key and a **spare** key that is generated and
  kept offline, never served. A `staging` or `release` build won't package with fewer than two, with `http`/`ws` URLs,
  or with a malformed pin (`checkStagingServerEndpoints`, `checkReleaseServerEndpoints`; unit tests don't need them).

**When the check fails.** A failed pin, an untrusted or wrong-host certificate, or refused cleartext is its own error,
not "offline", and is never retried in a loop:

| Where | What happens |
| --- | --- |
| Sign in, register, account calls | `AuthError.InsecureConnection`: "Can't verify a secure connection to the server, so nothing was sent." Device registration doesn't retry it |
| Server question and Settings | "Can't verify the server" instead of "Can't reach the server", with Retry or Continue without |
| Chat | The socket reports `INSECURE`; the banner says the server's certificate can't be verified. It keeps reconnecting with the usual backoff, so it recovers once the server is fixed |
| Background join/leave retry | Stops at once (no more calls, no WorkManager retry); the rooms stay pending with Retry |

**Getting the pins.** From the server's certificate or key (in `server/chat-relay`):

```sh
npm run tls:pin -- /path/to/fullchain.pem      # the live key, from the certificate it serves
openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out spare.key   # once; store it offline
npm run tls:pin -- spare.key                   # the spare
```

Then build release with `RELEASE_SERVER_PINS=<live>,<spare>`. Without the script:
`openssl x509 -in cert.pem -pubkey -noout | openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | openssl base64`.

**Renewing the certificate.** Keep the key: with certbot, `--reuse-key`; with Caddy, its managed key persists between
renewals. The pins don't change, so nothing ships.

**Rotating the key** (it leaked, or on a schedule):

1. Serve a certificate for the **spare** key. Installed apps already pin it, so they keep working.
2. Generate a new spare, and release the app with `RELEASE_SERVER_PINS=<the key now live>,<the new spare>`.
3. Destroy the old key: it is no longer served, and new versions don't pin it. Never serve a key that isn't pinned in
   the versions people still run: those apps would refuse the server (and say why).

**Trying it locally (staging).** In `server/chat-relay`:

```sh
npm run tls:dev   # a test CA, a certificate for 10.0.2.2 / 127.0.0.1 / localhost, and a spare key, in certs/ (git-ignored)
TLS_CERT_PATH=certs/server.crt TLS_KEY_PATH=certs/server.key PORT=8443 npm run dev
```

Put the two lines it prints (`STAGING_SERVER_PINS=…`, `STAGING_CA_CERT=…`) in `local.properties`, then install with
`./gradlew :app:installStaging`. It has the same application id as debug, so it replaces a debug install. To see a
failed pin, build it with `STAGING_SERVER_PINS` set to the spare and any other valid pin, leaving out the live key:
signing in then shows the "can't verify" message and sends nothing. `npm run tls:dev -- --renew`
issues a new certificate for the same key, like a production renewal: the pins stay valid.

## Tests

- **`core:auth`**: `DeviceIdRepositoryTest`: one id per install, kept in the session store, moved from the old store,
  new after a restore without the session store. `ServerConfigTest` (MockWebServer over TLS with a test CA): a pinned key with its spare connects; an
  unpinned key with a trusted certificate is refused before anything is sent; a certificate from another CA is
  refused; no pinner without pins; only the server's hosts are pinned; failures are told from being offline.
  `SessionManagerTest`: restoring once per process, a dropped expired session, proactive refresh and
  saving the rotated pair, two concurrent refreshes making one call, sign out on a refused refresh (hooks run), keeping
  the session offline, the Yelp key in memory, rename. `TokenAuthenticatorTest` (MockWebServer): the header from memory,
  refresh-and-retry on 401, giving up and signing out when the refresh fails, at most one retry.
  `ServerModeRepositoryTest`: the choice is remembered, hooks run only between `LOCAL` and `SERVER`, and a failing hook
  doesn't block the switch.
- **`feature-auth`**:
  - `ServerModeUseCasesTest`: the gate from question to sign in to the app; an unreachable server leaves the mode
    unset; switching to no server signs out first, and waits for a session that is still loading; a check cut short
    by a closed screen resets "checking"; the assistant command: `Progress`, then the switch (or "already") worded
    as the answer, or `Failed` with its error (unreachable, unverified, not a server-mode command, unexpected), and
    the wording of each failure. Staging and release: server mode saved on launch with no check, also offline, then
    sign in; a saved no-server mode moved to the server; nothing saved when already in server mode or in debug;
    no-server mode refused with nobody signed out; the server-mode command registered in debug only.
  - `ObserveServerConnectionUseCaseTest`: a reachable server checked once; an unreachable one checked again when the
    network comes back and not before (no polling); offline from the start; starting unreachable after a failed
    request; an unverified server. `ServerConnectionWatcherTest`: nothing shown while checking on open; a check that
    throws still offers Retry; a failed request shows the banner with no check until the network is back; starting
    again replaces the running watch.
  - `AuthUseCasesTest`: staging before the session starts, validation before any network call, the device id, the
    offer rule, turning fingerprint sign-in off and on.
  - `LoginViewModelTest`: the offer before the session starts, enrollment saving the password, declining, a cancelled
    prompt, the automatic prompt once (also after process death), a cancelled sign-in prompt, changed fingerprints, a
    password changed elsewhere, and process death keeping everything but the password. The connection banner: none
    for a reachable server, not even while it's checked; shown when it can't be reached and gone when the network is
    back; Retry ("Connecting…", a second tap ignored, kept when the server is still down); a sign in that fails for
    lack of a connection; an unverified server; the automatic fingerprint prompt waiting for the server. `RegisterViewModelTest` covers
    the same flow for registration, plus the Idempotency-Key: the same key on a retry and after process death, a new
    key after editing the name or email, and the in-progress answer, and the banner (on open, Retry, and a failed
    registration showing it instead of a form error).
  - `AccountSecurityTest`: a password change keeps this device signed in with the new tokens, deletes the old saved
    password and asks for re-enrollment, changes nothing on a wrong current password, and checks the new one's length
    first; the re-enrollment saves the new password; deleting signs out and deletes fingerprint sign-in, and a wrong
    password or no connection changes nothing. The settings ViewModel: errors on the right field, the prompt after a
    change, a cancelled prompt, deletion ending the session, the server switch offered in debug only, and the assistant's mode switch (busy while it runs, its
    answer or failure reported).
  - `AuthRemoteRepositoryImplTest` (MockWebServer): the wire format, error codes, and the `Idempotency-Key` header.
  - Compose (Robolectric): the screens, the fingerprint button and offer, `ServerModeDialog`, the settings section
    (no server option outside debug), and the connection banner with its Retry link on both screens.
  - The biometric tests use a `FakeBiometricStore`. The Keystore and the system prompt need a device.
- **`app`** (JVM): `AuthGateViewModelTest`: a fresh install asks instead of staying on the splash; saved answers
  open straight through; checking, then sign in, then the app once signed in elsewhere; unreachable, retry and continue
  without; following Settings, the assistant and a session ending; a loading session; a second tap ignored. Staging
  and release: sign in with no question or check, also offline; the app when signed in, with no check; a request for
  no-server mode ignored.
- **`app`** (instrumented): `SignedInRule` chooses server mode and signs a test account in before the activity starts.
  `ServerModeGateTest` (with `ServerModeRule`) answers the first-launch question with No and opens Settings from the
  gear.
- **Server**: `npm test`, see the [server README](../../server/chat-relay/README.md).
