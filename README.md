# TouchBoundary (Native Android — 100% Offline)

This is the standalone native **Kotlin Android app** for **TouchBoundary**.
It requires **no internet connection, no server, and no browser link**. Once installed, it uses Android's `SYSTEM_ALERT_WINDOW` overlay permission to block touches outside your chosen safe zone **on top of BGMI, YouTube, or any other app**.

## How it works
- **4 independent blocker strips** (`TOP`, `BOTTOM`, `LEFT`, `RIGHT`) sit around your playable safe zone so touches inside the center hole pass straight through to the game or video underneath.
- **Safety unlock controls:** Hold the floating orange **Hold to Unlock** button for 1.2 seconds, or pull down your notification shade and tap **Stop Lock** anytime.
- **Local profiles:** Profiles save offline using Android `SharedPreferences`.

## Option 1: Build the `.apk` online with GitHub (no Android Studio needed)
1. Create a new empty repository on [GitHub](https://github.com/new).
2. Upload **all files and folders** from this zip (including the hidden `.github/workflows/build-apk.yml` file).
3. Open the **Actions** tab in your repository and wait ~2 minutes for **Build Android APK** to finish.
4. Click the completed run, scroll to **Artifacts**, and download **`TouchBoundary-APK`**.
5. Unzip it on your phone, tap **`app-debug.apk`**, allow *Install unknown apps* if prompted, and open **TouchBoundary**.

## Option 2: Build locally with Android Studio
1. Open this folder in **Android Studio** (Giraffe / Jellyfish / Ladybug or newer).
2. Wait for Gradle sync to finish.
3. Click **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
4. Copy `app/build/outputs/apk/debug/app-debug.apk` to your Android phone and install it.

## First-time setup on your Android phone
1. Open **TouchBoundary**.
2. Tap **Grant Overlay Permission** and enable **Allow display over other apps**.
3. Drag the orange edges, corners, or center handle to fit your game or video controls.
4. Tap **Activate Touch Lock** and switch straight to BGMI, YouTube, or any app.
