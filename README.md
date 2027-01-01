# WA Dialer

An Android dialer that shows which contacts are on WhatsApp and starts WhatsApp voice calls or ordinary phone calls, from the phone or from Android Auto.

- **Finding WhatsApp numbers:** WhatsApp adds a "voice call" entry to every saved contact that uses it. WA Dialer reads those entries. Numbers that aren't saved can't be checked.
- **Android Auto:** appears as a media-style app, because Android Auto only shows apps from outside the Play Store in that form. Tapping a name places the call. Turn on *Unknown sources* in Android Auto's developer settings. The Setup tab lists the steps.
- **WhatsApp calls from the car** open WhatsApp on the phone. That needs *Appear on top* and an unlocked phone.
- **Phone app:** can be set as the default phone app. It then rings, answers, mutes, holds, switches audio, handles call waiting and keeps the call history. WhatsApp still shows its own incoming calls.
- **Messages:** the message button opens WhatsApp or the SMS app with the text filled in; Send is tapped there. For unsaved numbers the green keypad button opens the WhatsApp chat.
- **Call helper (separate APK):** an optional accessibility service, limited to WhatsApp, that presses *Voice call* on WhatsApp's "Start voice call?" question for a few seconds after a call is asked for in WA Dialer.
- **Privacy:** no internet permission; contacts stay on the phone.

Every push to `main` is tested on an emulator and published under Releases.
