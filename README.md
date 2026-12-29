<p align="center">
  <img src=".github-assets/logo.png" width="20%" />
  <br><br>
    <p align="center">
      <img src="https://img.shields.io/badge/Android-API%2024%2B-green?style=for-the-badge&logo=android&logoColor=white" />
      <img src="https://img.shields.io/badge/Kotlin-100%25-orange?style=for-the-badge&logo=kotlin&logoColor=white" />
    </p>
    <p align="center">
      Wardio is a minimalist and elegant music player for Android, designed with a focus on aesthetics and a premium user experience. 
      It features a modern Jetpack Compose UI, dynamic color support, and a unique high-quality dark defocus widget system.
    </p>
</p>

## 🔒 Privacy & Security

Wardio is built with privacy as a core principle:

- **Zero Internet Access**: The app does not hold the `INTERNET` permission. It never connects to any network, server, or service.
- **No Trackers**: Zero analytics SDKs, no telemetry, no crash reporters, no ads — nothing phones home.
- **100% Offline**: All audio is played from your device's local storage. No streaming, no account required, no cloud dependency.
- **No Data Collection**: Wardio does not collect, store, or transmit any personal data. Everything stays on your device.
- **No Cloud Backup**: Android's automatic backup (Google Drive) is turned off (`allowBackup="false"`). Use *Export Playlists* / *Import Playlists* in Settings to move your playlists to another phone.
- **Open Source (GPL-3.0)**: The complete source code of every release is published as a ZIP right next to its APK, so you can audit exactly what you install.
- **Minimal Permissions**: Only the permissions strictly necessary for local music playback and audio visualization are requested.

## 📥 Download & Source Code

- **APK**: every release is published at [koephh-commits/wardio-player](https://github.com/koephh-commits/wardio-player/releases) as `Wardio-v<version>.apk`.
- **Source code**: the same release page carries the complete corresponding source as `Wardio-v<version>-source.zip` (GPL-3.0). GitHub's automatic "Source code" archives on that page are not the app's source; use the `-source.zip` file.

## ✨ Features

- **Modern UI**: Built with Jetpack Compose for a fluid, responsive interface.
- **Premium Widget**: Home screen widget featuring a professional "dark defocus" effect, produced by downscaling the album art and redrawing it at target size (no `RenderScript` dependency, which is deprecated on modern Android).
- **Unified Blur**: Every blurred cover — mini players, full player, lyrics screen, playlist/album/folder headers and the widget — uses the same lightweight blur (a tiny-bitmap box blur, no `RenderEffect`). It looks identical on every Android version from 7.0 up, instead of only blurring on Android 12+.
- **Live Lyrics**: Integrated lyrics viewer with synchronized scrolling and smooth animations. Supports both LRC and SRT subtitle formats.
- **Dynamic Themes**: Responsive to system color schemes and dark mode.
  - Optional custom palettes, a theme that follows the current song's cover (songs without a cover use the default look), and a free color picker.
- **Widget customization**: Customization → Player widget lets you choose the widget background (default dark, app color, song cover or any custom color), its opacity, the cover shape (default, square or circular, like the main player) and whether the cover and the output badge are shown.
- **Queue Control**: Robust playback management with shuffle, repeat, and queue persistence.
- **Playlist**: The ability to create your own playlists with the music you like, separate from the rest.
- **Crossfade**: 12-second (adjustable) overlap between songs for a smooth transition.
- **Automix**: hands over to the next song as soon as the current one goes silent at its end (or with a short overlap if it never does). Crossfade and Automix are mutually exclusive: turning one on turns the other off.
- **Timer**: Set a timer to turn off playback; available times: off, 15m, 30m, 60m.
- **Equalize**: It includes a 10-band equalizer with several preset modes, plus advanced audio processing tools:
  - **Bass Boost**: Software low-end enhancement with its own strength slider — a low shelf plus psychoacoustic harmonics (so small speakers *sound* bassier too) and a bass-only limiter. Runs inside the app's audio pipeline, so it is identical on every device and independent of the equalizer.
  - **Spatial Audio**: Software virtual-speaker soundstage with its own strength slider — high-frequency mid/side widening, a head-model crossfeed with inter-aural delay, and faint early reflections for depth. Runs inside the app's audio pipeline (no device effect), with click-free ramps on toggle.
  - **Loudness Enhancer**: Boosts the perceived loudness of your audio without clipping. Uses Android's `LoudnessEnhancer` to make quiet passages more audible while preserving dynamic integrity. Adjustable gain from 0 to 30 dB.
  - **Balance**: Adjusts the stereo panorama between left and right channels. The on-screen indicator shows L (full left), C (center), or R (full right). The slider uses a dB taper (equal loudness change per step), fully mutes the opposite side at the ends, snaps to center near the middle, and also works on mono files and in mono mode. A reset button snaps back to center instantly. Applied in real time during playback and preserved across track transitions.
  - **Reverb**: Simulates different acoustic spaces around your audio, with two interchangeable sound sources sharing one engine — only one is active at a time:
    - _Algorithmic_: a custom comb/all-pass filter reverb. Presets: Small Room, Medium Room, Large Room, Medium Hall, Large Hall, and Plate.
    - _Real-IR_: real impulse-response recordings of physical spaces, convolved against the signal for a higher-fidelity, true-to-life tail. Spaces: Drum Room, Five Columns, Musikvereinsaal, Going Home, Derlon Sanctuary, and Large Echo Hall. Two fixed quality levels (High/Low) — no adaptive switching while playing.
    
    Works independently of the equalizer.
  - **Pitch**: Changes the playback speed and pitch from 0.5x (slow, deep) to 2.0x (fast, high). Speed and pitch move together via Android's `PlaybackParams`. Useful for voice study, instrumental practice, or just having fun with songs.
  - **Dynamics Processor**: Compresses the dynamic range — the gap between the quietest and loudest parts. Four presets:
    - _Light_ (1.5:1 ratio, gentle smoothing, no limiter)
    - _Medium_ (2:1 ratio, general purpose, with limiter)
    - _Strong_ (3:1 ratio, heavier compression with limiting)
    - _Night_ (4:1 ratio, aggressive compression + limiter — ideal for late-night listening without disturbing others)
      Implemented as a custom single-band feedforward compressor + brickwall limiter that processes PCM samples directly, so behavior is identical across devices (no dependency on the platform's `DynamicsProcessing` effect). Independent of the EQ.
- **Visualizer**: Bar display that moves to the rhythm of the music.
- **Sample button theme**: A simple button that allows you to change the application's light or dark mode (includes automatic mode, taking the system mode).
- **HI-FI audio**: The application supports audio in HI-FI formats.
- **Android Auto**: Exposes the library and playback controls through a `MediaBrowserService`, with an automotive app descriptor for in-car use.
- **Haptic Feedback**: Light vibration on key interactions (uses the `VIBRATE` permission).
- **Audio formats**: Built on Media3 `ExoPlayer` (two parallel player "slots" power gapless playback and crossfade), supporting MP3, AAC (`.aac`/`.m4a`), FLAC, Vorbis (`.ogg`), Opus, WAV, ALAC, AMR, MIDI, and MP2.
- **Language**: Available in English, Arabic, German, Spanish, Persian, French, Brazilian Portuguese, Russian, and Chinese.
- **Custom title**: Customize the application title from the settings.

## 📱 ScreenShot

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="140">
</p>

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/8.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/9.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/10.png" width="140">
</p>

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/11.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/12.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/13.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/14.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/15.png" width="140">
</p>

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/16.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/17.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/18.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/19.png" width="140">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/20.png" width="140">
</p>

## 🏷 Version

Current version: **3.3.62** (`versionCode` 106). See `fastlane/metadata/android/en-US/changelog/` for release notes and `TECHNICAL_REFERENCE.md` for the code structure.

## 🛠 Build Requirements

To build Wardio from source, ensure your environment meets the following requirements:

- **JDK 21+**: The project compiles with Java 21 (`app/build.gradle.kts`).
- **Android SDK 36**: The project targets and compiles with the latest Android 15 APIs (SDK 36).
- **Gradle**: Uses the provided Gradle wrapper (9.x).

Release signing is read from environment variables (see `app/build.gradle.kts`):

```bash
export KEYSTORE_PATH=/path/to/your.keystore   # default: ./my-upload-key.jks
export STORE_PASSWORD=your-store-password
export KEY_PASSWORD=your-key-password
export KEY_ALIAS=your-alias                   # default: upload
```

## 🚀 How to Build

1. **Get the source**: download `Wardio-v<version>-source.zip` from the [releases page](https://github.com/koephh-commits/wardio-player/releases) and unzip it:
   ```bash
   unzip Wardio-v<version>-source.zip
   cd Wardio-v<version>-source
   chmod +x gradlew
   ```
2. **Setup Environment**:
   Ensure `ANDROID_HOME` is set to your local Android SDK location.
3. **Build via Command Line**:
   Run the following command to generate the release APK:
   ```bash
   ./gradlew assembleRelease
   ```
   The output APK will be available at: `app/build/outputs/apk/release/app-release.apk`

## 🤝 Credits

- **MWMods**: Project Creator & Lead Developer.
- **[Lune](https://github.com/MrDemonc/Lune) by MrDemonc**: Wardio is based on Lune, licensed under GPL-3.0. Wardio is a modified version of it (changes by MWMods, 2026).

## 📜 License

Wardio is free software under the [GNU General Public License v3.0](LICENSE), the same license as Lune. You may download, study, modify and redistribute the code under the terms of that license.

---

<p align=center>
  <b><i></b>💫Wardio - Listen with style💫</i></b>
</p>

## 🤝 Contributors

- **Mohamed Ward (MWMods)**: developer and owner
- **Claude (Anthropic)**: AI assistant, helped with code
