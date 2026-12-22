# PXLauncher Tweak

[中文](README.zh-CN.md)

An LSPosed module for Pixel Launcher and compatible Android 17 Launcher3 builds. It makes app and folder animations interruptible and improves themed icon masks.

## Features

- **Interruptible animations**: Swipe up while an app is opening to return it to its icon or widget. Tap again during the return animation to reopen it from the current position. The same interruption works for folders.
- **Themed icon masks**: Generates monochrome masks for selected user apps that do not provide a system monochrome layer, and fixes reversed light and dark areas.
- **Per-app invert mask**: In **Apps**, each enabled app can be marked with **Invert**. The inverted mask is used only in dark mode; light mode keeps the standard mask.
- **Preview and diagnostics**: Check themed icons in light and dark palettes, inspect which apps use a system layer, and view Hook status and recent animation logs.

## Installation and use

1. Install the APK and enable `dev.alt0191.pxlaunchertweak` in LSPosed.
2. Select your default launcher in the module scope and restart it. Pixel Launcher and AOSP Launcher3 are listed by default; add other Launcher3 forks manually.
3. Open PXLauncher Tweak and choose the features you want.
4. For themed icons, enable themed icons in launcher settings and **Themed icon fixes** in the module. Choose an icon style, enable apps under **Apps**, and use **Preview** to check the result.
5. Tap **Apply and restart launcher**.

## Download

Download the latest APK from [GitHub Releases](https://github.com/alt-0191/pxlauncher-tweak/releases/latest).

## Compatibility

- Android 17 only, with LSPosed and modern Xposed API 101 or later.
- Tested on Pixel 7 Pro with Pixel Launcher 907.
- AOSP Launcher3QuickStep on Android 17 is expected to support animations, themed icons and folders, but has not been run on a device.
- AOSP Launcher3 without Quickstep can support folders and themed icons; app-window animations require `com.android.quickstep`.
- Third-party Launcher3 forks require matching Android 17 internals. Select them manually and check **Hook diagnostics**.
- Android 16 and earlier are not supported. Android 18 and Canary builds are untested.

## Build

```bash
./gradlew :app:lintDebug :app:assembleDebug :app:assembleRelease
```

Use JDK 21, Android SDK Platform 37 and Build Tools 37.0.0. Set `releaseStoreFile`, `releaseStorePassword`, `releaseKeyAlias` and `releaseKeyPassword` Gradle properties to sign release builds. The GitHub Actions workflow runs on pushes and pull requests and publishes signed APKs for tags when the repository secrets are configured.

## License

The project is licensed under [MIT](LICENSE). The bundled libxposed service is licensed under Apache 2.0; its license text is included in the APK at `assets/licenses/libxposed-service-APACHE-2.0.txt`.
