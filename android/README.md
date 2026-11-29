# Android app

Jetpack Compose app (`:android:app`, package `com.qualityspend.app`) built on the Kotlin
Multiplatform core in `../shared`. How it's put together, and how to add a screen or a snapshot:
[`ARCHITECTURE.md`](ARCHITECTURE.md).

```bash
gradle :android:app:assembleDebug            # needs an Android SDK (local.properties or ANDROID_HOME)
gradle :android:app:recordPaparazziDebug     # screenshots → app/src/test/snapshots/images/
```

Signing in: add `app/google-services.json` from your Firebase project for Google / Apple / email.
Debug builds also offer **Continue as dev user** against a local backend
(`APP_ENV=local`, `DEV_AUTH_ENABLED=true`; the emulator reaches it at `http://10.0.2.2:8080`).
