# ALKALIFE PRO — Android app (APK)

This is a ready-to-build Android app of your ALKALIFE PRO customer ordering page.
GitHub builds the APK for you for free — you don't need Android Studio or any tools.

## How to get your APK (about 10 minutes, free)

1. Go to https://github.com and sign in (create a free account if you don't have one).
2. Click **+** (top right) → **New repository**. Name it `alkalife-pro-app`, keep it **Public**, click **Create repository**.
3. On the new repo page, click **uploading an existing file** (the link in the middle).
4. Drag in ALL the files and folders from this project (keep the folder structure). Click **Commit changes**.
5. Go to the **Actions** tab. A workflow called **Build APK** runs automatically (takes ~3–5 min). Wait for the green tick.
6. Click the finished run → scroll to **Artifacts** → download **ALKALIFE-PRO-apk**. Unzip it to get `app-debug.apk`.
7. Copy `app-debug.apk` to an Android phone and open it to install (you may need to allow "Install from unknown sources").

## Updating the app later
Edit `app/src/main/assets/index.html`, commit the change, and the Actions build makes a new APK.
(Tip: because it's a web page inside the app, you could instead host it online and have the app load the link — then updates need no reinstall. Ask Claude if you want that version.)

## What this app does
- Customer picks how many 200ml boxes (48 bottles) they want
- Enters company name + phone
- Taps "Place order on WhatsApp" → opens WhatsApp with the order ready to send to ALKALIFE PRO (73309 22689)

The login / invoice / "I've paid" features need the paid Glide backend — they're not in this free APK.
