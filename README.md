# Owlex ApkInstall

Android app that installs APK files on the device it runs on, using a local wireless-debugging (ADB) connection.

- Supports `.apk`, `.apks`, `.apkm`, `.xapk` and `.obb`
- Minimum Android version: 11 (API 30)
- Language: Kotlin
- Package: `com.owlex.apkinstall`
- Design system: same as Owlex Manager (flat colors, Comic Neue, capsule controls; Sky palette in light mode, Dark palette in night mode)

## Build

```bash
./gradlew assembleDebug
```

The APKs are written to `app/build/outputs/apk/debug/`.
Every push to `main` builds and publishes a signed GitHub release (`v1.0.<run number>`); pull requests build debug APKs.

## Release

The release workflow needs these repository secrets:
`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.

## License

Apache License 2.0. See `NOTICE` for third-party attributions.
