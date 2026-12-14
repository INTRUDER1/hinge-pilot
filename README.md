# Hinge Pilot

An opener and reply assistant for Hinge on Android. It reads the profile or chat
on your screen, suggests a few lines, and types the one you pick. **You always
tap Send yourself**: the app refuses to press Send, Rose or Priority like.

## Screenshots

| Openers | Replies | Settings |
|---|---|---|
| <img src="docs/screenshots/openers.png" width="200" alt="Suggested openers for a profile"> | <img src="docs/screenshots/replies.png" width="200" alt="Suggested replies in a chat"> | <img src="docs/screenshots/settings.png" width="200" alt="API keys and models"> |

All data shown is made up.

## What's inside

| Folder | What it is |
|---|---|
| `android/` | The phone app: an accessibility service that shows a ✨ bubble over Hinge |
| `desktop/` | A Python script that does the same for Discover profiles over adb |

## Android app

1. Put your Android SDK path in `android/local.properties` (`sdk.dir=...`).
2. Optional: describe yourself in `ABOUT_ME` in `Prompts.java`, so the AI has true facts to use.
3. Build with JDK 21: `cd android && ./gradlew assembleDebug`
4. Install the APK, open the app, and add at least one API key (Groq, Gemini, Claude or OpenAI).
5. Turn on Hinge Pilot in Accessibility settings, then open Hinge and tap the bubble.

## Desktop script

Needs Python 3, `adb` with USB debugging on, and the Claude Code CLI logged in.
Run `python desktop/pilot.py`. The tap coordinates (`NAV_Y`, `DISCOVER_TAB`, the
swipes) are for one phone's screen, so adjust them for yours.

## Privacy

- No keys are in this repo. The app stores yours on the phone only.
- Profile and chat text is sent to whichever AI provider you choose.
- Suggestions and the prompts behind them are logged to `history.jsonl` on the
  phone. It contains other people's profiles and messages: never share or commit it.

Not affiliated with Hinge. Automation may be against its terms; use at your own risk.
