# JP Subs

Free, open-source Android app that shows **live English subtitles for Japanese audio** playing in any app (Chrome, YouTube, other browsers, video apps). Everything runs on the phone – no account, no server, works offline after a one-time model download.

## How it works

1. Captures the sound other apps are playing (Android 10+ playback capture – the microphone is never used).
2. Splits it into spoken phrases using pauses in the audio.
3. Runs OpenAI's open **Whisper** model on the phone (via [whisper.cpp](https://github.com/ggml-org/whisper.cpp)), which turns Japanese speech directly into English text.
4. Shows the text in a floating, draggable subtitle box on top of whatever is playing.

Typical delay: about 1–3 seconds after a line is spoken.

## Get the app (no computer setup needed)

1. Create a free GitHub account, make a new repository, and upload all these files (keep the folder structure, including `.github/workflows`).
2. Open the **Actions** tab. The "Build APK" job runs automatically (about 10–15 min).
3. When it shows a green tick, open the run and download **JpSubs-apk** under *Artifacts* (a zip with the `.apk` inside).
4. On the phone, open the `.apk` and allow "Install unknown apps" for your browser/files app when asked.

## First run

1. Pick a model and tap **Download** (once). *Small* is fast; *Medium* is more accurate but slower.
2. Tap **Start subtitles**, allow "Display over other apps", audio and notifications.
3. When Android asks to share your screen, choose **Entire screen** (only the sound is used).
4. Open your video. Drag the subtitle box to move it. Stop from the notification.

## Tuning

- **Accuracy mode** – beam search; better wording, more battery and delay.
- **Faster processing** – shrinks Whisper's audio window; less delay, slightly lower accuracy. Useful with Medium.
- **Show Japanese text** – transcript instead of translation (handy for learning).

## Limits

- Apps with copy protection (e.g. Netflix) block audio capture.
- Loud background music, songs and overlapping voices reduce accuracy.
- Samsung: if subtitles stop after a while, set JP Subs battery usage to *Unrestricted*.

## Licences

App code: MIT. whisper.cpp: MIT. Whisper models: MIT (OpenAI).
