# JP Subs

Free, open-source Android app that shows **live English subtitles for Japanese audio** playing in any app (Chrome, YouTube, other browsers, video apps). Everything runs on the phone – no account, no server, works offline after a one-time model download.

## How it works

1. Captures the sound other apps are playing (Android 10+ playback capture), or the microphone. No screen image is ever taken.
2. A Silero voice detector finds where each spoken line starts and ends (ignores music, sound effects, breathing).
3. OpenAI's open **Whisper** model (small) runs on the phone via [whisper.cpp](https://github.com/ggml-org/whisper.cpp) and turns Japanese speech directly into English. A live preview appears while the line is still being spoken; the final line lands ~0.3 s after the speaker stops plus processing time.
4. Subtitles float in a frosted-glass card over any app.

The models are bundled in the APK and the app has **no internet permission**.

## Get the app (no computer setup needed)

1. Create a free GitHub account, make a new repository, and upload all these files (keep the folder structure, including `.github/workflows`).
2. Open the **Actions** tab. The "Build APK" job runs automatically (about 5–10 min).
3. When it shows a green tick, open **Releases → latest** and download **JpSubs.apk** on your phone.
4. On the phone, open the `.apk` and allow "Install unknown apps" for your browser/files app when asked.

## First run

1. Open the app and wait a few seconds while the speech model unpacks (first launch only).
2. Choose **Phone audio** (best, works with earphones) or **Microphone** (no sharing prompt, play out loud).
3. Tap the big button and allow "Display over other apps", audio and notifications.
4. For Phone audio, Android shows a sharing prompt: choose **Entire screen** (only the sound is used).
5. Open your video. Drag the subtitle card to move it. Stop from the notification or the app.

## Tuning

- **Accuracy boost** – beam search on final lines; slightly better wording, a bit more battery.
- **Show Japanese text** – transcript instead of translation (handy for learning).
- **Show delay** – shows how long after speech each line appeared.

## Limits

- Apps with copy protection (e.g. Netflix) block audio capture.
- Loud background music, songs and overlapping voices reduce accuracy.
- Samsung: if subtitles stop after a while, set JP Subs battery usage to *Unrestricted*.

## Licences

App code: MIT. whisper.cpp: MIT. Whisper models: MIT (OpenAI).
