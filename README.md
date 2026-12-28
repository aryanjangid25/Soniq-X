# ACOUSTIX
Offline Android app: phones pair and chat over sound, and send files over Wi-Fi Direct.

## Install
Android Studio with NDK and CMake 3.22.1, Gradle 8.9, JDK 21 (the setup used here). Open the folder, Sync, Run on two phones (Android 10+). ggwave is included.

## Use
1. Both: media volume about 30%, Connect > Listen. One: Discover.
2. Compare the codes. Only if equal, tap Code matches on both.
3. Chat: up to 98 bytes per message.
4. Files: Wi-Fi on both. One taps Receive file, then the other Send file. Then Export received.
5. Test: enter distance and room, run Range test, open Report.

## Limitations
- Two phones only. Stop or leaving the app ends the acoustic session.
- Files travel over Wi-Fi Direct, never over sound.
- Near-ultrasonic (15 kHz+) may be heard by people and pets. Hardware support varies.
- No signal-to-noise reading. The mic bar is only a level meter.
- One received file is kept (the next overwrites it). Partial files stay in app storage.
- History and reports are unencrypted files in app-private storage. No database.
- Unit test in the project covers the packet codec only. No integration tests.
- No security audit.

## Credits
- [ggwave](https://github.com/ggerganov/ggwave) by Georgi Gerganov (MIT License), used for data-over-sound.
  License: app/src/main/cpp/ggwave/LICENSE
- Built with AI assistance (Claude) for code and documentation.
- Reed-Solomon error correction by Mike Lubinets (MIT License), bundled with ggwave.
