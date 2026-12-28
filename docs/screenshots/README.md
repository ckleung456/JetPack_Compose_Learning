# Screenshots

[← Back to README](../../README.md)

The images in this folder are shown in the [screenshots gallery](../screenshots.md), and some also in the feature docs. The clips in [`docs/clips`](../clips) are shown in the [README](../../README.md) and the gallery. Every image and clip should be referenced from the gallery; delete any that no longer are.

## Refreshing them

1. **Install and set up the emulator.**
   - Install the debug build: `./gradlew :app:installDebug`.
   - Lock the emulator to portrait: `adb shell wm user-rotation lock 0`. Use `lock 1` for the fullscreen shot, and `adb shell wm user-rotation free` to undo.
   - Switch to dark theme so the images match: `adb shell cmd uimode night yes`.
2. **Capture each page** with `adb exec-out screencap -p > docs/screenshots/<name>.png`.
3. **Keyboard.** Close the on-screen keyboard with its own collapse button, not Back: Back also navigates the app. Check its suggestion strip doesn't show clipboard contents.
4. **Video feed.** Drive it with normal-speed swipes (`adb shell input swipe 640 2000 640 600 200`). Very short swipes can register as taps and pause the video.

**Chat (`chat-*.png`).**
- These need the local relay server running (`cd server/chat-relay && npm run dev`).
- For the other people in the rooms, use `npm run peer -- --room "Hiking Club" --name Alex` and type lines in its terminal.
- For the **Not sent** shot, stop the server, then send a message from the app.
- Don't use key combinations such as `adb shell input keycombination` to select text. Gboard then switches to hardware-keyboard mode, and a floating toolbar button appears over the app. If that happens, tap the button and choose **Show on-screen keyboard**.

**Server question, sign in and settings (`server-*.png`, `auth-*.png`, `settings-*.png`, `chat-name-required.png`, `chat-menu-local.png`).**
- Start from a fresh first launch: `adb shell pm clear com.example.myapplication`.
- For the no-server shots and `server-unreachable.png`, keep the relay server stopped. For the sign-in shots, start it.
- Run it with `DB_PATH` pointing at a throwaway file, so demo accounts don't land in `server/chat-relay/data`.
- Use made-up accounts on `example.test`.
- For `settings-delete-account.png` and `chat-deleted-user.png`, register a second account, create a room and post in it, then delete that account from Settings, capturing the dialog first. Sign in as another account, search for the room and join it: the deleted account's messages show **Deleted user**.
- Password dialogs: close the keyboard with its collapse button before capturing, so the whole dialog shows.

**Connection banner (`auth-connection-banner.png`).** A staging build (`./gradlew :app:installStaging` with the
staging pins and `STAGING_CA_CERT` set) on a fresh install, with the TLS server (`npm run tls:dev`) stopped: Sign in
opens with the banner.

**Fingerprint (`auth-biometric-*.png`, `auth-login-fingerprint.png`).**
1. Fingerprint sign-in needs a screen lock and an enrolled fingerprint. Set a PIN with `adb shell locksettings set-pin 1111`.
2. Open enrollment with `adb shell am start -a android.settings.FINGERPRINT_ENROLL`.
3. Touch the emulator's sensor until enrollment finishes: `adb emu finger touch 1`, then `adb emu finger remove 1`.

Enrollment and the system fingerprint prompt are secure windows, which Android captures as black. Use `adb shell uiautomator dump` to find their buttons, and don't add shots of them.

**Clips (`docs/clips/*.gif`).**
- **Record.** Use `adb shell screenrecord --size 576x1280 --bit-rate 4000000 /sdcard/clip.mp4`. The emulator's encoder can't record at the full 1280×2856, and 576×1280 keeps the aspect ratio. Wait for `screenrecord` to exit before `adb pull`, or the file is incomplete.
- **Convert.** GitHub doesn't play relative mp4 files inline, so convert to GIF with ffmpeg:

  ```
  ffmpeg -ss 1.2 -t 42 -i clip.mp4 -vf "fps=12,scale=360:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=128:stats_mode=diff[p];[b][p]paletteuse=dither=bayer:bayer_scale=4:diff_mode=rectangle" docs/clips/<name>.gif
  ```

  Keep each clip under about 2 MB.
