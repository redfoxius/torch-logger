# Torch Logger

A small Android app for diagnosing a flaky flashlight. It records what the system reports about the torch and the cameras, and you mark the moments when there is actually no light. Comparing the two tells a software cause from a hardware one.

The app is in English and Ukrainian. It follows the phone's language, and on Android 13+ its Language button opens the system's "App languages" screen, where you can pick another.

## What goes into the log

- **Torch on / off:** what the system reports (`CameraManager.TorchCallback`). An "off" entry shows how many seconds the torch was on; under 3 seconds is flagged as SHORT.
- **Torch unavailable:** an app opened the camera, or the system blocked the torch.
- **Camera opened / released:** something is using a camera (`CameraManager.AvailabilityCallback`). Android doesn't tell other apps which one. With usage access granted, the entry names the app that was on screen.
- **Marks "no light" and "light is on":** your buttons in the app and in the notification. A mark records what the system says at that moment, and for how long it has said so.
- **App commands:** the app's own "Turn torch on" / "Turn off" buttons and the system's answer, including a refusal and its reason.
- **Heat and battery saver:** changes of the thermal status and of battery saver.
- Every entry also carries battery level, temperature and voltage, thermal status and headroom, battery saver, and whether the screen is on.

Monitoring runs as a foreground service with a permanent notification, and starts again after a reboot or an app update.

## Reading the log

- **A "no light" mark, and the last torch entry before it is "on" with no "off":** the system thinks the torch is lit, but the LED isn't. Nothing in software turned it off, so the cause is most likely hardware (the LED, its driver or a connector).
- **"off … SHORT" that you didn't cause:** the system turned the torch off. Look at the entries around it: "Camera opened" or "Torch unavailable" points to another app; high heat or a low battery points to a protection limit.
- **"Command failed":** the system refused to turn the torch on, and the entry gives the reason.

The light sensor can't help here: it is on the front of the phone and the flash is on the back, so it never sees the torch.

## Permissions

- **Notifications:** for the permanent notification with the mark buttons.
- **Unrestricted battery use:** so the system doesn't stop monitoring in the background.
- **Usage access (optional):** to name the app on screen when a camera is opened.

The app has no internet permission. The log stays on the phone until you share it.

## Builds

GitHub Actions builds a test APK for every pull request (pre-release `pr-N` on the Releases page, deleted when the pull request closes) and for every push to `main` (pre-release `latest`). Workflow artifacts aren't used, because they count toward the account's storage quota.

Test builds are signed with `signing/test.keystore` (password `android`). The key is in the repository on purpose, so every new build installs over the previous one without losing the log. Because the key is public, anyone can sign an APK with it: install builds only from this repository's Releases page, and never use this key for a store release.

## License

MIT, see [LICENSE](LICENSE).
