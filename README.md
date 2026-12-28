# WA Dialer

An Android dialer that shows which contacts are on WhatsApp and starts WhatsApp voice calls or ordinary phone calls, from the phone or from Android Auto.

- **Finding WhatsApp numbers:** WhatsApp adds a "voice call" entry to every saved contact that uses it. WA Dialer reads those entries. Numbers that aren't saved can't be checked.
- **Android Auto:** built with the Android for Cars App Library. Because the app isn't from the Play Store, turn on *Unknown sources* in Android Auto's developer settings. The Setup tab lists the steps.
- **WhatsApp calls from the car** open WhatsApp on the phone. That needs *Appear on top* and an unlocked phone.
- **Privacy:** no internet permission; contacts stay on the phone.

Every push to `main` is tested on an emulator and published under Releases.
