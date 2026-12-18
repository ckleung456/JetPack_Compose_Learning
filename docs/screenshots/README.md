# Screenshots

[← Back to README](../../README.md)

The images in this folder are shown in the [README](../../README.md#screenshots). Every image here should be referenced there; delete any that no longer are.

## Refreshing them

To refresh these, install the debug build (`./gradlew :app:installDebug`), open each page, and capture it with `adb exec-out screencap -p > docs/screenshots/<name>.png`. Lock the emulator to portrait first (`adb shell wm user-rotation lock 0`; use `lock 1` for the fullscreen shot and `adb shell wm user-rotation free` to undo) and switch to dark theme (`adb shell cmd uimode night yes`) so the images match. Close the on-screen keyboard with its own collapse button rather than Back, since Back also navigates the app, and check its suggestion strip doesn't show clipboard contents. Drive the video feed with normal-speed swipes (`adb shell input swipe 640 2000 640 600 200`): very short swipes can register as taps and pause the video.

**Chat (`chat-*.png`).** These need the local relay server running (`cd server/chat-relay && npm run dev`). For the other people in the rooms, use `npm run peer -- --room "Hiking Club" --name Alex` and type lines in its terminal. For the **Not sent** shot, stop the server and then send a message from the app. Don't use key combinations such as `adb shell input keycombination` to select text: Gboard then switches to hardware-keyboard mode, and a floating toolbar button appears over the app. If that happens, tap the button and choose **Show on-screen keyboard**.
