# Unforgettable Experiences

Personal photo app: albums saved from Google Photos and the phone gallery to the cloud.

- `index.html` - the app screen. The Android app downloads it live, so changes here reach the phone in ~15 seconds.
- `auth.html` - Google sign-in / Google Photos connect page (GitHub Pages).
- `apk/UnforgettableExperiences.apk` - latest Android app. `apk/version.json` tells installed apps an update is ready.
- `android/` - Android source. Build with `UE_KS_PASS=... bash android/build.sh` (signing key is kept privately, not in this repo).
