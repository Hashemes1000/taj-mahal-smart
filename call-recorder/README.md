# Taj Mahal Call Recorder

Standalone Android app for user-initiated call recording trials.

## Important Android limitation
This app records from the phone microphone (MediaRecorder.AudioSource.MIC) after the user explicitly enables the foreground service. It does not access the protected cellular call audio stream. Capturing the remote caller may require speakerphone and depends on the device, Android version, vendor audio routing, and local law. There is no guarantee that both sides, or the remote side, will be audible.

The app displays an ongoing foreground notification while armed and only starts a recording after the phone call state changes to OFFHOOK. Recordings are saved under the app-specific external files directory in TajMahalCalls. The user must enable the service again after a reboot or if Android stops it.

Use only with all required consent and in compliance with applicable recording laws. Do not use this app for covert recording.

## Build
Open this directory in Android Studio, or run gradle assembleDebug.
APK: app/build/outputs/apk/debug/app-debug.apk
