# Settings

[← Back to README](../../README.md)

Every screen's top bar has a gear that opens **Settings** over the current tab. Back returns to where you were. The
assistant opens it too ("open settings").

| Section | What it holds |
| --- | --- |
| Server & account | **Use the local server**, debug builds only (on: sign in and chat through the server; off: no sign in, chat stays on the device). Turning it on checks the server first; turning it off asks, because it signs out on this device. Staging and release always use the server and don't show it. **Fingerprint sign-in** (server mode, signed in, and a device with a strong biometric only). **Signed in as …** with **Sign out**, **Sign out of all devices**, **Change password** and **Delete account**. See [Auth](auth.md#change-password-and-delete-account). |
| Videos | **Autoplay** and the **Playback engine**: the same saved settings as the feed's own settings sheet and the assistant. See [Videos](videos.md). |

| Without the server | Signed in | Turning the server off |
| :---: | :---: | :---: |
| <img src="../screenshots/settings-local.png" width="200" alt="Settings with Use the local server off and the video settings"> | <img src="../screenshots/settings-server.png" width="200" alt="Settings with the server on, fingerprint sign-in on, the signed-in email, the sign-out buttons, Change password and Delete account"> | <img src="../screenshots/settings-confirm-local.png" width="200" alt="Dialog: Stop using the server?"> |

| Change password | Delete account |
| :---: | :---: |
| <img src="../screenshots/settings-change-password.png" width="200" alt="Dialog: Change password with the current and new password"> | <img src="../screenshots/settings-delete-account.png" width="200" alt="Dialog: Delete your account? with the current password"> |

## How it fits together

```
core:presentation ── SettingsSection (key, order, title, @Composable Content) · LocalShellActions · AppTopBar gear
feature-settings  ── SettingsRoot / SettingsViewModel: the Hilt Set<SettingsSection>, sorted by order
feature-auth      ── @IntoSet ServerSettingsSection  → ServerSettingsViewModel → its use cases
feature-video     ── @IntoSet VideoSettingsSection   → VideoSettingsSectionViewModel → its use cases
app               ── provides LocalShellActions(openSettings) and registers SettingsNavEntries
```

- **Sections come from their features.** `feature-settings` depends on no feature: each feature contributes a
  `SettingsSection` to a Hilt set. Its `Content` gets its own ViewModel with `hiltViewModel()`, so the logic and the use
  cases stay in the feature that owns them. To add a section, implement `SettingsSection` and bind it `@IntoSet`; lower
  `order` comes first.
- **The gear.** `AppTopBar` shows it when the shell provides `LocalShellActions.openSettings`. Screens outside the
  shell (sign in) and the settings screen itself (`showSettings = false`) don't show it. No screen had to change.
- **Navigation.** `SettingsRoute.Settings` (in `feature-settings-api`) is pushed onto the current tab's back stack, like
  the chat screens. Opening it while it's already showing does nothing.
- **Assistant.** `AppDestination.SETTINGS` is an `open_feature` destination. Settings commands (`set_server_mode`, registered in debug builds only) wait
  in the bus's SETTINGS slot until the Server & account section's ViewModel takes them, then report their outcome.

## Tests

- `feature-settings`: sections are sorted by order, then key; each section shows under its heading, and the screen has
  no gear of its own.
- `feature-auth`: the Server & account section (sign out only when signed in, fingerprint only when available, the
  actions it sends, the change password and delete account dialogs) and its use cases. See [Auth](auth.md#tests).
- `app` (instrumented): `ServerModeGateTest` opens Settings from the gear and finds both sections.
