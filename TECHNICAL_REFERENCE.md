# Wardio — Guide Reference

**Current version:** 3.3.59 (`versionCode` 103), defined in `app/build.gradle.kts`.

In the latest versions of Wardio, the code of the main class, WardioMainActivity.kt, was split to reduce the amount of code within that class. Several functions were extracted and placed in new classes, creating a better code structure. Below, you can see how the code looks after splitting:

---

## Package Structure

```bash

com.mwmods.wardio/
├── audio/       → WardioAudioEngine + AudioProcessor chain (reverb — algorithmic + real-IR in one engine, dynamics, balance, mono, loudness, FFT)
├── data/        → MusicDatabase (Room)
├── tools/       → MusicService, PlaybackManager, MusicProvider, SettingsManager, and other managers
└── ui/
    ├── activities/ → WardioMainActivity.kt (Activity + MainScreen + UnifiedHeaderPill) + standalone activities (Settings, Equalizer, Lyrics, etc.)
    ├── components/ → SharedComponents.kt, FastScrollbar.kt
    ├── data/       → Album.kt
    ├── player/     → PlayerComponents.kt
    ├── playlist/   → PlaylistViews.kt
    ├── queue/      → QueueBubble.kt (floating play-next queue bubble + queue sheet)
    ├── screens/    → DetailViews.kt, OnboardingScreen.kt, ResumeScreen.kt + screens/resume/*
    ├── search/     → SearchScreen.kt
    ├── sheets/     → BottomSheets.kt + PlaylistDialogs.kt
    ├── theme/      → WardioTheme
    ├── utils/      → Extensions.kt
    └── viewmodels/ → MusicViewModel

```

The blocks below cover `ui/` (the original refactor of `WardioMainActivity.kt`); the non-UI packages (`audio/`, `tools/`, `data/`) are documented afterward under **Non-UI Packages**.

---

## Block 1 — Utilities

**File:** `ui/utils/Extensions.kt`
**Package:** `com.mwmods.wardio.ui.utils`

| Function                                                  | Type      | Description               |
| --------------------------------------------------------- | --------- | ------------------------- |
| `Vibrator.triggerLightVibration()`                        | Extension | Light haptic vibration    |
| `formatDuration(duration: Long): String`                  | Top-level | `mm:ss` format            |
| `formatDurationCompact(durationInMillis: Long): String`   | Top-level | Compact duration          |
| `formatLongDuration(durationInMillis: Long): String`      | Top-level | `h m s` format            |
| `Modifier.bounceClick(scaleDown: Float)`                  | Modifier  | Bounce animation on click |
| `Modifier.songSwipeGestures(enabled, onNext, onPrevious)` | Modifier  | Horizontal swipe on songs |

---

## Block 2 — Shared Components

**File:** `ui/components/SharedComponents.kt`
**Package:** `com.mwmods.wardio.ui.components`

| Composable              | Description                                    |
| ----------------------- | ---------------------------------------------- |
| `ResponsiveText`        | Text that adapts to available width            |
| `SongItem`              | Song row (cover, title, artist, duration, fav) |
| `AlbumsListHeader`      | Album section header                           |
| `SongsListHeader`       | Song section header                            |
| `FolderFilterContent`   | Folder filter by tab                           |
| `WaveformVisualizer`    | Waveform visualizer                            |
| `OptionButton`          | Round options button                           |
| `ScrollToCurrentButton` | Floating "jump to playing song" button (BoxScope; fades when idle, shown only when that song is off-screen; used by the main list + playlist/album/folder details) |
| `VinylRecordAsyncCover` | Animated vinyl record cover                    |
| `BouncySwitch`          | Custom animated switch control                 |
| `SongCoverImage`        | Async-loaded song cover image                  |

---

## Block 3 — Player

**File:** `ui/player/PlayerComponents.kt`
**Package:** `com.mwmods.wardio.ui.player`

| Composable             | Description                                          |
| ---------------------- | ---------------------------------------------------- |
| `AlbumStackedCarousel` | Stacked album carousel                               |
| `FullPlayer`           | Full-screen player                                   |
| `PlayerActionButton`   | Player action button                                 |
| `MiniPlayer`           | Mini bottom player bar                               |
| `MiniPlayerBackdrop`   | Shared blurred-cover backdrop of the mini players    |
| `MiniPlayerMinimized`  | Collapsed/minimized mini player bar                  |
| `SoftBlurredCover`     | Unified blurred cover image (see **Unified blur**)   |
| `ReusableSkipIcon`     | Skip next/previous icon                              |

---

## Block 4 — Detail Views

**File:** `ui/screens/DetailViews.kt`
**Package:** `com.mwmods.wardio.ui.screens`

| Composable           | Description                                       |
| -------------------- | ------------------------------------------------- |
| `PlaylistDetailView` | Playlist detail view (collapsible header + songs) |
| `AlbumDetailView`    | Album detail view (collapsible header + songs)    |
| `FolderDetailView`   | Folder detail view (collapsible header + songs)   |

---

## Block 4b — Resume / Home Screen

**Files:** `ui/screens/ResumeScreen.kt` + `ui/screens/resume/*`
**Package:** `com.mwmods.wardio.ui.screens` / `com.mwmods.wardio.ui.screens.resume`

| Composable               | File                        | Description                              |
| ------------------------- | --------------------------- | ----------------------------------------- |
| `ResumeScreen`            | ResumeScreen.kt             | Top-level home/resume screen orchestrator |
| `HeroSection`             | resume/HeroSection.kt       | Hero banner (e.g. resume-playback card)   |
| `PlaylistGridSection`     | resume/PlaylistGridSection.kt | Grid of playlists on the home screen    |
| `RecentlyAddedSection`    | resume/RecentlyAddedSection.kt | Recently added songs section           |
| `RecommendationSection`   | resume/RecommendationSection.kt | Recommended tracks section (also has `SectionHeader`) |
| `TopArtistsSection`       | resume/TopArtistsSection.kt | Top artists section                       |
| `TopGenresSection`        | resume/TopGenresSection.kt  | Top genres section                        |

Also in `ui/screens/`: `OnboardingScreen.kt` (first-run onboarding flow).

---

## Block 5 — Search

**File:** `ui/search/SearchScreen.kt`
**Package:** `com.mwmods.wardio.ui.search`

| Name            | Type       | Description                                                               |
| --------------- | ---------- | ------------------------------------------------------------------------- |
| `SearchResults` | Data class | `songs`, `favoriteSongs`, `albumResults`, `playlistResults`, `tagResults` |
| `SearchScreen`  | Composable | Search screen with topbar + sectioned results                             |

---

## Block 6 — Playlists

**File:** `ui/playlist/PlaylistViews.kt`
**Package:** `com.mwmods.wardio.ui.playlist`

| Composable                 | Description                            |
| -------------------------- | -------------------------------------- |
| `PlaylistPreviewCovers`    | Mini cover collage (1 or 4 images)     |
| `PlaylistListScreen`       | Full playlist list with create/options |
| `DeletePlaylistDialog`     | Delete confirmation dialog             |
| `PlaylistOptionsAndRename` | Options sheet + rename + delete        |
| `PlaylistOptionsSheet`     | Playlist options bottom sheet          |

---

## Block 7 — Bottom Sheets

**Files:** `ui/sheets/BottomSheets.kt`, `ui/sheets/PlaylistDialogs.kt`
**Package:** `com.mwmods.wardio.ui.sheets`

| Composable                      | File               | Description                                |
| ------------------------------- | ------------------ | ------------------------------------------ |
| `SongOptionsBottomSheet`        | BottomSheets.kt    | Song options (add to playlist, edit, etc.) |
| `SortBottomSheet`               | BottomSheets.kt    | Sort songs                                 |
| `EqBottomSheet`                 | BottomSheets.kt    | Equalizer                                  |
| `QueueBottomSheet`              | BottomSheets.kt    | Play queue                                 |
| `PlayerOptionsBottomSheet`      | BottomSheets.kt    | Player options                             |
| `VisualizerSettingsBottomSheet` | BottomSheets.kt    | Visualizer settings                        |
| `EditSongBottomSheet`           | BottomSheets.kt    | Edit song metadata                         |
| `SleepTimerDialog`              | BottomSheets.kt    | Sleep timer: by time or songs, status, cancel |
| `AddSongsToPlaylistDialog`      | PlaylistDialogs.kt | Add songs to playlist                      |
| `AddToPlaylistDialog`           | PlaylistDialogs.kt | Add song to playlist                       |
| `CreatePlaylistDialog`          | PlaylistDialogs.kt | Create new playlist                        |

---

## Block 8 — Album Data Class

**File:** `ui/data/Album.kt`
**Package:** `com.mwmods.wardio.ui.data`

| Name        | Type       | Description                                                |
| ----------- | ---------- | ---------------------------------------------------------- |
| `Album`     | Data class | `id`, `name`, `artist`, `albumArtUri`, `coverUrl`, `songs` |
| `AlbumGrid` | Composable | Album grid                                                 |
| `AlbumCard` | Composable | Individual album card                                      |

---

## What remains in WardioMainActivity.kt

**File:** `ui/activities/WardioMainActivity.kt`
**Package:** `com.mwmods.wardio.ui.activities`

| Name                    | Type                          | Description                                                                                                             |
| ----------------------- | ----------------------------- | ----------------------------------------------------------------------------------------------------------------------- |
| `WardioMainActivity`     | `class` (`AppCompatActivity`) | Main Activity                                                                                                           |
| `ACTION_VIEW_PLAYLISTS` | `const val` (companion object) | Intent action for shortcut                                                                                              |
| `MainScreen`            | Composable                    | Main orchestrator: tabs, topbar, pager, search overlay, detail overlays, mini/full player, sheets, dialogs              |
| `UnifiedHeaderPill`     | Composable                    | Shared pill-shaped header control used across the main screen                                                          |

---

## Block 9 — ViewModel

**File:** `ui/viewmodels/MusicViewModel.kt`
**Package:** `com.mwmods.wardio.ui.viewmodels`

| Name             | Type                              | Description                                    |
| ---------------- | ---------------------------------- | ----------------------------------------------- |
| `MusicViewModel` | `class` (`AndroidViewModel`)       | Central app state/business logic (585 lines)    |

---

## Block 10 — Theme

**File:** `ui/theme/Theme.kt` (+ `Color.kt`, `Type.kt`)
**Package:** `com.mwmods.wardio.ui.theme`

| Name                       | Type       | Description                                   |
| -------------------------- | ---------- | ---------------------------------------------- |
| `WardioTheme`               | Composable | App-wide Material theme wrapper                |
| `getControlsPrimaryColor`  | Top-level  | Resolves the primary color for player controls |

---

**Seed-based palettes:** `customColorPalette` 6 (`ThemeColorState.PALETTE_COVER`) and 7 (`PALETTE_MANUAL`) build the scheme from one seed color via `schemeFromSeed()` (`SeedColorScheme.kt`). The cover seed comes from `CoverColorExtractor` (hue-bucket histogram on a 64px cover, no extra dependency) and is null for songs without a cover, in which case the normal theme (Material You / default purple) is used. The manual seed is stored in `SettingsManager.manualColorArgb`.

## Non-UI Packages

The `ui/` package holds Compose screens and view logic. Playback, audio processing, and persistence live outside `ui/`:

### `audio/` — `com.mwmods.wardio.audio`

Custom `AudioProcessor` chain feeding Media3's audio pipeline.

| File                                  | Description                                                                                   |
| -------------------------------------- | ----------------------------------------------------------------------------------------------- |
| `WardioAudioEngine.kt`                | Assembles and manages the processor chain                                                       |
| `ReverbAudioProcessor.kt`             | Single reverb engine, two interchangeable sound sources: algorithmic (custom comb/all-pass, 8 combs + 4 all-pass filters per channel — Small Room … Plate, Cathedral, Electronic Echo) or real-IR (recorded halls played back via `PartitionedConvolution` against a bundled WAV impulse response — Drum Room, Five Columns, Musikvereinsaal, Going Home, Derlon Sanctuary, Large Echo Hall). Each real-IR space carries a fixed `levelGain` (applied to the kernel when it is built, scaled by source rate / session rate) that calibrates the raw recording to the same loudness as the dry signal, so the wet level behaves as a true dry/wet balance. Exactly one is wet at a time. Setters only write `@Volatile` parameters; all DSP state is created and mutated on the playback thread only. The IR kernel (WAV decode + FFT) is built on a background thread and cached (last 2), then swapped in silently, so a track change never stalls and never falls back to dry. Wet level / on-off / damping / width / pre-delay are slewed on the audio thread, the dry signal is never delayed (frames in = frames out in both modes), the output goes through a continuous soft limiter, and an exception inside the effect falls back to dry instead of failing playback. `setFadeScale` is the crossfade's reverb envelope (separate from the user's wet-level settings) |
| `PartitionedConvolution.kt`           | Partitioned FFT convolution engine (immutable `Kernel` + live per-stream state) used by the real-IR reverb mode above. Left and right are packed into one complex signal (the IR is real and shared), so one FFT pass serves both channels |
| `ImpulseResponseLoader.kt`            | Loads/decodes impulse response WAV assets, with a fixed-length-cap helper for the Low quality setting |
| `DynamicsAudioProcessor.kt`           | Custom feedforward compressor + limiter on raw PCM, replacing the old reflection-based `DynamicsProcessing` effect (Light 1.5:1/Medium 2:1/Strong 3:1/Night 4:1 presets) |
| `BalanceAudioProcessor.kt`            | Left/right balance on a dB taper with exact mute at the slider ends, click-free gain ramps, and mono-source upmix so mono files can be panned. Runs after `MonoAudioProcessor` so balance still works in mono mode |
| `MonoAudioProcessor.kt`               | Mono downmix                                                                                     |
| `BassBoostAudioProcessor.kt` / `BassBoostEngine.kt` | Software bass boost (replaces the platform `BassBoost` effect): RBJ low shelf + MaxxBass-style harmonic generator + bass-only limiter, mono/stereo 16-bit PCM. The processor is a thin Media3 wrapper; the engine is plain Kotlin (no Android classes) |
| `SpatialAudioProcessor.kt` / `SpatialEngine.kt` | Software spatial audio (replaces the platform `Virtualizer` effect): HF mid/side widening + bs2b-style head-model crossfeed with ITD + early reflections, stereo 16-bit PCM. Same wrapper/engine split |
| `Biquad.kt`                           | Double-precision biquad (RBJ shelf/low-pass/high-pass), `softLimit`, `toPcm16` shared by the two engines |
| `LoudnessEffect.kt`                   | Loudness enhancement wrapper                                                                     |
| `FastFourierTransform.kt`             | FFT implementation shared by the audio processors                                                |

### `tools/` — `com.mwmods.wardio.tools`

Playback service, data providers, and app-wide managers.

| File                          | Description                                                                 |
| ------------------------------ | ----------------------------------------------------------------------------- |
| `MusicService.kt`             | Foreground playback service; MediaSession, notifications (platform effects left here: Equalizer and LoudnessEnhancer only) |
| `AppExit.kt`                  | Closes the whole app (screens, notification, process) from the X button, a swipe from Recents while nothing plays, or 3 idle minutes; installed from `WardioApplication` |
| `PlaybackManager.kt`          | Core playback orchestration (1939 lines)                                    |
| `MusicProvider.kt`            | Scans/provides device music library (595 lines)                             |
| `SettingsManager.kt`          | App settings persistence (558 lines)                                        |
| `AudioThumbnailFetcher.kt`    | Fetches/generates album art thumbnails. The fallback decoders (embedded picture, `Song.jpg`, `cover.jpg`) sample large art down to the requested size (capped at 1536 px) instead of decoding it at full resolution                          |
| `BuiltInEqPresets.kt`         | Built-in equalizer preset definitions                                       |
| `MetadataManager.kt`          | Reads/writes song metadata                                                  |
| `PlaylistBackupManager.kt`    | Export/import playlist backups                                              |
| `PlaybackStateSaver.kt`       | Persists last playback position/state                                       |
| `WardioWidgetProvider.kt`     | Home screen widget ("dark defocus" effect via bitmap downscale/redraw, no RenderScript) |
| `CrashHandler.kt`             | Uncaught exception handler → `CrashReportActivity`                          |
| `ImageAnalyzer.kt`            | Extracts dominant/accent color from album art                               |
| `SoftBlur.kt`                 | The single cover-blur implementation for the whole app (tiny-bitmap box blur, identical on every Android version) + Coil `SoftBlurTransformation` |
| `Song.kt`                     | Core `Song` data class |
| `ExternalAudio.kt`            | Builds a one-off `Song` from the URI of an "Open with" intent (tags, embedded cover, best-effort file path) |
| `playlist/QueueManager.kt`    | Play-queue state and persistence                                            |

### `data/` — `com.mwmods.wardio.data`

| File                  | Description                                              |
| ---------------------- | ---------------------------------------------------------- |
| `MusicDatabase.kt`    | Room database (schemas tracked under `app/schemas/`)     |

### Activities not covered above

`ui/activities/` also contains standalone activities not part of the `WardioMainActivity` split: `AboutActivity`, `AudioSettingsActivity`, `BlurCustomizationActivity`, `ControlsCustomizationActivity`, `CoverCustomizationActivity`, `CrashReportActivity`, `CustomizationActivity`, `EqualizerActivity`, `FolderBrowserActivity`, `ExternalPlayerActivity`, `GestureCustomizationActivity`, `LyricsActivity`, `OnboardingScreen`, `PermissionsActivity`, `SettingsActivity`.

`ui/components/FastScrollbar.kt` provides the fast-scroll UI used in song/album lists.

---

## Notes

- **ReusableSkipIcon consolidated:** Centralized in `PlayerComponents.kt`.
- **Bass boost / spatial audio** are `AudioProcessor`s in each player slot's chain (order: tail-silence → bass boost → dynamics → reverb → spatial → mono → balance). `MusicService.applyBassBoost()` / `applySpatialAudio()` push the saved on/off + strength to both slots, so both players of a crossfade sound identical. Settings: `bass_boost_strength` / `spatial_audio_strength` (0–100, default 80).
- **All extracted functions** retain the same parameters and original behavior. No logic changes were made during refactoring.

## Android backup is off

**File:** `AndroidManifest.xml` (`android:allowBackup="false"`)

The privacy policy on the website promises that nothing is backed up to Google Drive or any cloud. `allowBackup` must therefore stay `false`: with `true` and the empty template rules in `res/xml/backup_rules.xml` / `data_extraction_rules.xml`, Android backs up the whole app data (Room database, settings, statistics, `songs_cache.json`, the optional playback log and crash report). Playlists move between phones through `PlaylistBackupManager` (Settings -> Export / Import Playlists). If this is ever changed, the policy (`privacy.html`, both languages) must be changed with it.

## Widget buttons with the app closed

**Files:** `tools/WardioWidgetProvider.kt`, `tools/MusicService.kt` (`handleColdStart`), `tools/PlaybackManager.kt` (`restoreSessionForService`)

The widget buttons are `PendingIntent.getService` intents for `MusicService`. When the app was closed and its process killed, the service is created fresh: no player (`primarySlot == null`) and an empty `PlaybackManager` (the saved session is normally restored by `WardioMainActivity` once the library is loaded, and that never runs here). `onStartCommand` therefore routes `ACTION_PLAY / PAUSE / NEXT / PREVIOUS` through `handleColdStart` whenever `primarySlot == null`:

1. reads the library from its on-disk cache (`MusicProvider.getCachedSongs()`, on `Dispatchers.IO`);
2. `PlaybackManager.restoreSessionForService(...)` restores queue, song and position (`restorePlaybackState(songs, andPlay, loadPlayer)`); play loads the player and starts it, pause loads it paused, next / previous only need the queue and then call `playNextFromService` / `playPreviousFromService`;
3. starts the widget timer and crossfade monitor for play and redraws the widget (a widget drawn before the process died still shows its old play / pause icon).

When the system restarts the service after killing the process, `START_STICKY` delivers a null intent; with no player, `onStartCommand` redraws the widget as "no song playing" and stops (a process death has no callback, so this restart is the first chance to fix the stale widget). A force-stop (swipe-clear on some OEM skins) runs no code at all and cancels the widget's PendingIntents until the app is opened again; that cannot be fixed from inside the app.

A second tap while this runs is ignored (`coldStartJob`). With nothing saved to play, the service stops itself. `showNotification` catches `IllegalStateException` from `startForeground` (Android 12+ background-start refusal) and posts the notification normally instead of crashing.

## Background playback and closing the app

**Files:** `tools/MusicService.kt` (`onTaskRemoved`, `quitApp`, `showNotification`, `updatePlaybackState`), `tools/AppExit.kt`, `tools/PlaybackManager.kt` (`peekInstance`, `quitService`), `WardioApplication.kt`

- **Playing keeps playing.** `MusicService` is a started + bound foreground service (`foregroundServiceType="mediaPlayback"`, `stopWithTask="false"`, `START_STICKY`). Swiping the app from Recents while a song plays only rebuilds the notification (`onTaskRemoved`); the music, notification and media controls stay. ExoPlayer holds a partial wake lock while playing (`setWakeMode(WAKE_MODE_LOCAL)`), which needs the `WAKE_LOCK` permission declared in the manifest.
- **Nothing playing + swiped away = closed for good.** `onTaskRemoved` with `pm.isPlaying == false` calls `MusicService.quitApp()`. The task of the "Open with" popup (`ExternalPlayerActivity`, own task) is ignored there.
- **`quitApp()`** pauses both slots, saves the session (`savePlaybackState(false)`), redraws the widget, abandons audio focus, removes the foreground notification, releases the MediaSession, `stopSelf()`s and calls `AppExit.exitNow()`, which finishes every live activity with `finishAndRemoveTask()` (so nothing is left in Recents), cancels the app's notifications and kills the process after 700 ms (time for the widget redraw). `stopSelf()` is a synchronous binder call, so a `START_STICKY` restart is not scheduled for the dying process. The widget's play button still brings the saved session back (`handleColdStart`).
- **The X button.** It replaces the old heart in the player notification: `ACTION_QUIT` on the notification (Android 12 and older) and the session custom action `"close"` in `updatePlaybackState()` (Android 13+ draws the media notification from the session's custom actions, not from the notification's own buttons). Both end in `quitApp()`. The favorite toggle is still in the app's player; `ACTION_FAVORITE` / the `"favorite"` custom action handlers are kept but no longer advertised. `ACTION_CLOSE` (also the notification's delete intent) still only pauses and stops the service.
- **Idle timeout (`AppExit`).** `AppExit.install()` runs in `Application.onCreate`, so it also covers a process started only for a widget tap. Every 5 s it checks: if `PlaybackManager.peekInstance()?.isPlaying` is true, or an `ExternalPlayerActivity` is alive, the app is busy; otherwise, after `IDLE_TIMEOUT_MS` (3 min) without a touch or key press on any of its screens, it calls `quit()`. Touches are seen by wrapping each activity's `Window.Callback` (`ActivityWatcher`, `Window.Callback by base`) from `ActivityLifecycleCallbacks.onActivityCreated`; a screen coming back to the foreground also counts. `peekInstance()` never creates `PlaybackManager` (that would start and bind `MusicService`, which the popup player must never do). This replaces the old 5-minute `pauseTimeoutJob` in `MusicService.pause()`, which only stopped the service and left the app open.
- **OEM limits.** A force-stop on swipe (some skins, e.g. MIUI / HyperOS without "No restrictions" battery mode and autostart) runs no code at all, so it cannot be fixed from inside the app.

## Widget styling

**Files:** `tools/WidgetStyle.kt`, `ui/activities/WidgetCustomizationActivity.kt`, `res/layout/wardio_widget_layout.xml`

`WidgetStyle.apply()` is called by both widget update paths (`WardioWidgetProvider.updateAppWidget` and `MusicService.updateWidget`) right before `updateAppWidget`. Settings: `widgetBackgroundStyle` (0 default, 1 app color, 2 song cover color, 3 custom, 4 blurred cover image), `widgetCoverBlur` (0–100), `widgetCoverDim` (0–80), `widgetCustomColor`, `widgetOpacity` (30–100), `widgetShowCover`, `widgetShowOutputBadge`, `widgetCoverShape` (0 default rounded rectangle, 1 square, 2 circular; same values as the main player's `coverShape`). With defaults nothing is touched. Any other style or an opacity below 100 removes the root background and draws it through the `widget_bg_tint` ImageView (tinted with `setColorFilter`, made translucent with `setImageAlpha`). MusicService publishes the rounded cover and its dominant color to `WidgetStyle` so the provider path (resize, settings change, paused) renders the same cover and colors. A song without a cover falls back to the default look.

Widget sizes: the widget resizes down to 2 columns x 1 row (`wardio_widget_info.xml`: `minResizeWidth` 110dp, `minResizeHeight` 40dp; the default stays 4x2). `WidgetStyle.sizeOf(options)` turns the launcher's `OPTION_APPWIDGET_MIN_WIDTH / MIN_HEIGHT` into a `WidgetSize`, whose `mode` picks one of three layouts that share every view id the update code sets: `FULL` (`wardio_widget_layout`, height > 125dp and width >= 250dp, the original layout), `TALL` (`wardio_widget_layout_tall`, narrower than 250dp but taller than 125dp: cover on top, text and buttons below) and `ROW` (`wardio_widget_layout_row`, height <= 125dp: cover, title / artist and buttons in one row). Both update paths build `RemoteViews(packageName, size.mode.layoutRes)` and pass `size` to `WidgetStyle.apply`, which also sets what fits at that size (`WidgetSize.showCover / showTitle / showArtist / showPrev`: in the row the text goes below 265dp wide, the cover below 205dp, the previous button below 150dp). The visibilities are written on every update both ways because the launcher re-applies the RemoteViews onto the hierarchy it has when the layout id did not change. The output badge is in all three layouts: top corner with the device name in `FULL`; above the buttons in `ROW` (hidden when `OPTION_APPWIDGET_MAX_HEIGHT` is under 62dp, icon only under 140dp wide); icon only in the top corner in `TALL`. Both update paths set its icon and text whether or not a song is loaded. In `ROW` / `TALL` the default-shape cover is a rounded square bitmap (256px, corners 22%) that the layout shows undistorted (`adjustViewBounds` in the row, `fitCenter` in the tall layout) instead of the 136dp-wide cover of `FULL`. The cover-image background is drawn at each widget's own aspect ratio (`blurredBackground(source, blur, size)`); there is no global widget size any more.

Cover shape: the default shape keeps the layout's own `cover_container` (136dp wide, rounded 20dp). Square and circular use a separate `widget_cover_shaped` ImageView (`wrap_content` width + `adjustViewBounds`, so it is exactly as wide as it is tall at any widget height). `WidgetStyle.makeSquareCover` publishes a centered square copy of the cover (max 320px), `WidgetStyle.applyCover` feeds it as is (square) or masked into a circle with a `BitmapShader` (cached per song + shape), and a song without a cover gets the placeholder drawn and masked the same way. The masking is done on the bitmap, not with `clipToOutline`, because several launchers ignore the outline clip. In shaped mode the provider and the service skip setting the default `widget_cover` bitmap, so only one cover bitmap is sent per update.

Style 4 (`BG_COVER_IMAGE`) fills the whole widget with the current cover: `MusicService` publishes a small square copy of the raw cover (`WidgetStyle.makeBackgroundSource`), `WidgetStyle.blurredBackground` box-blurs it through `SoftBlur` on a 48px bitmap (cached per song + blur level, no RenderScript / RenderEffect because RemoteViews can't use them) and draws it through `widget_bg_cover`, with a black `widget_bg_scrim` layer for readability. Opacity applies to both layers. The root background switches to the invisible `widget_bg_clip` shape so `clipToOutline` still rounds the corners. A song without a cover falls back to the default look.

## Playback scheduling

`WardioPlayerSlot` disables Media3's dynamic scheduling (`experimentalSetDynamicSchedulingEnabled(false)`, on by default since 1.11) so the playback thread refills the `AudioTrack` at a fixed short interval. Re-check the method name when upgrading Media3 (it is experimental).

## Cover glow and visualizer data

`PlaybackManager.isCoverGlowEnabled` (persisted in `SettingsManager.isCoverGlowEnabled`, changed through `setCoverGlowEnabled()`) is an independent consumer of the `Visualizer` capture next to the full/mini player visualizer switches. `startVisualizer()` attaches the effect to the current audio session whenever any of the three switches is on, also while the UI is hidden, and leaves an already attached effect untouched. `visualizerWanted()` (UI visible, and either the mini-player strip is on, or the full player is open with the full-player strip or the glow on) only decides whether the captured data is used. `stopVisualizer()` (pause, UI hidden, full player closed) just stops using the data; `releaseVisualizer()` removes the effect (all switches off, session change, service destroyed). Creating or releasing the effect mid-song rebuilds the track's effect chain and is heard as a stutter, so never tie it to the activity lifecycle.

**Glow energy.** The glow does not use the 48 display bars. `PlaybackManager.updateCoverGlowEnergy()` runs in the same FFT callback and publishes `coverGlowEnergy` (`StateFlow<Float>`, 0..1). From the raw FFT it takes the mean magnitude of the bass bins (1–7, ~40–300 Hz, weight 0.75) and low-mid bins (8–40, weight 0.25), then mixes two parts: a **level** (raw ÷ a decaying-peak loudness reference, floored at `GLOW_MIN_REFERENCE`, ^1.5; weight 0.35) and an **onset** (how far the frame is above a ~0.45 s running average, ÷ a decaying-peak reference floored at `GLOW_MIN_LIFT`; weight 0.65). The onset part is what makes the glow pulse on each kick/snare — a pure level follower just hovers high on loud tracks. The result is smoothed with time-based attack/release constants (`GLOW_ATTACK_TAU` 35 ms, `GLOW_RELEASE_TAU` 160 ms), so it behaves the same at any capture rate. `stopVisualizer()` resets everything (`resetCoverGlowState()`). Averaging the bars (the old approach) hid the beat: they are dominated by quiet mid/high bins and clipped at 1.2.

**Capture rate.** The Visualizer is now requested at `Visualizer.getMaxCaptureRate()` (typically 20 Hz) instead of half of it, because at 10 Hz a kick is sampled at most once per 100 ms. The bars (`_visualizerData`) are republished at most every `BARS_PUBLISH_INTERVAL_NS` (90 ms), so the player's recomposition rate stays the same as before. With the playback log switched on (About screen) the glow logs the frame rate, raw level, references and energy range every 2 s (`glow: ...`), and `startVisualizer()` logs `visualizer started: ...` or `visualizer start FAILED: ...`.

**Drawing.** `FullPlayer` holds only the `State<Float>` from `coverGlowEnergy.collectAsState()` and draws the glow whenever the switch is on, through the private `CoverGlow` composable (`player/PlayerComponents.kt`). `CoverGlow` interpolates between captures with an `Animatable` (60 ms linear, `collectLatest` on a `snapshotFlow`) and reads the value only inside `drawBehind`, so no recomposition happens per frame. It follows the real cover shape — a radial gradient starting at the circle's edge for circular/vinyl covers, 24 stacked growing rounded rectangles for square/rounded covers — and is drawn without `graphicsLayer.alpha`, because an alpha < 1 layer is rendered off-screen and clips the halo to the cover's square bounds. The halo's reach is capped by `maxSpread` (22 dp, below the player's 24 dp side margin) and grows from 50% to 100% of it with the energy; alpha goes from 0.20 (rest) to 0.70 (peak). Without the cap the halo was cut by the screen edge with a hard line at high energy.

**Visualizer style state.** The style, auto-cycle, random-order and mirror options live in `PlaybackManager` as Compose state (`visualizerStyle`, `isVisualizerAutoCycle`, `isVisualizerRandomCycle`, `isVisualizerMirror`, `isVisualizerReflection`; changed through `updateVisualizer*()` / `advanceVisualizerStyle()`, persisted in `SettingsManager`). `FullPlayer`, `MiniPlayer` and `VisualizerSettingsBottomSheet` all read/write that single state, and both players run `VisualizerAutoCycleEffect` (PlayerComponents.kt) while their strip is visible — only one player is composed at a time. `WaveformVisualizer(mirror = true)` draws the style twice (left half with the spectrum reversed, right half normal) so the effect is symmetric around the centre. `WaveformVisualizer(reflection = true)` (full player only; the strip grows from 80dp to 120dp) draws the effect in the top `REFLECTION_EFFECT_SHARE` (70%) of the strip, then draws the same content again flipped around its baseline and squashed vertically (`scaleY = -reflectH/effectH`) so the whole effect — however high it rises — fits in the remaining area, faded 60%→25% with a `DstIn` gradient (offscreen layer) — one composition, so random-position styles match their reflection.

**Full-width styles (ids 20–29).** `PlaybackManager.VISUALIZER_STYLE_COUNT` is 30. Styles 20–29 (Rainbow, LED Meter, Aurora, Heartbeat, Skyline, Rain, Waterfall, Piano, Flow, Spotlights) are drawn edge to edge across the whole strip: the 48-band spectrum is stretched over the full width with `levelAt()` (linear interpolation) or `bandAverage()` and nothing is drawn outside the canvas. Styles that need memory keep it in small `remember`ed holders updated once per spectrum frame (`FrameMarker` detects a new frame by array identity): LED Meter peak caps, `SpectrogramHistory` (Waterfall) and `FlowState` (Flow phase). Add a new style by adding a `when` branch in `WaveformStyleContent`, a `Triple` in `VisualizerSettingsBottomSheet` and a `visualizer_style_*` string in every `values*/strings.xml`.

## Unified blur

Every blurred cover in the app (mini players, full player, lyrics screen, detail-view headers, minimized circle, home-screen widget and the widget-customization preview) goes through one implementation: `SoftBlur` (`tools/SoftBlur.kt`). `Modifier.blur` / `RenderEffect` are **not** used for covers any more: they only work on Android 12+ (older versions show the cover sharp) and `RemoteViews` cannot use them at all, so the same screen used to look different from one device to another. With `SoftBlur` the result is identical on every Android version the app supports (API 24+).

**How it works.** The cover is cropped to its centered square, shrunk to a `WORK_SIZE` (48px) bitmap, blurred with four running-average box-blur passes (horizontal, vertical, horizontal, vertical) and scaled back up smoothly to `OUTPUT_SIZE`. Only a few thousand pixels are ever processed, and the source bitmap is never modified or recycled, so it is safe to use on bitmaps owned by Coil. Hardware bitmaps are copied to `ARGB_8888` first.

| Constant                  | Value | Used for                                                                 |
| ------------------------- | ----- | ------------------------------------------------------------------------ |
| `WORK_SIZE`               | 48    | Size of the bitmap the box blur runs on                                  |
| `OUTPUT_SIZE`             | 96    | Output size for small surfaces (mini players, minimized circle, widget)  |
| `FULLSCREEN_OUTPUT_SIZE`  | 128   | Output size for large backgrounds, so the upscale stays smooth           |
| `DEFAULT_LEVEL`           | 60    | Default blur strength = the mini player's look, used everywhere          |
| `BACKGROUND_LEVEL`        | 80    | Stronger level for the full player background (was `Modifier.blur(80.dp)`) |

`SoftBlur.radiusForLevel(level)` maps a 0–100 level to the box radius (1–10) on the 48px bitmap.

**Compose entry point.** `SoftBlurredCover(model, modifier, level, outputSize, fallbackRes)` (`ui/player/PlayerComponents.kt`) loads the image through Coil with `SoftBlurTransformation` (request size = `outputSize`, `allowHardware(false)`, crossfade), so the blur happens once at load time and the small blurred bitmap is what gets cached. Callers place it under an `alpha` and/or a dark gradient as needed.

| Surface                                               | File                            | Level / output size                    |
| ----------------------------------------------------- | ------------------------------- | -------------------------------------- |
| Mini player (song list + lyrics screen) — `MiniPlayerBackdrop` | `player/PlayerComponents.kt` | `DEFAULT_LEVEL` / `OUTPUT_SIZE`, 55–65% opacity + dark gradient |
| Minimized mini player circle — `MiniPlayerMinimized`  | `player/PlayerComponents.kt`    | `DEFAULT_LEVEL` / `OUTPUT_SIZE`        |
| Full player background (normal and cinematic)         | `player/PlayerComponents.kt`    | `BACKGROUND_LEVEL` / `FULLSCREEN_OUTPUT_SIZE` |
| Lyrics screen background and its minimized circle     | `activities/LyricsActivity.kt`  | `DEFAULT_LEVEL` / `FULLSCREEN_OUTPUT_SIZE` (background) |
| Playlist / album / folder detail headers              | `screens/DetailViews.kt`        | `DEFAULT_LEVEL` / `FULLSCREEN_OUTPUT_SIZE` |
| Home-screen widget (style 4) + customization preview  | `tools/WidgetStyle.kt`, `activities/WidgetCustomizationActivity.kt` | user level (0–100) via `SoftBlur.blur` / `SoftBlurTransformation` |

**Rule for new code.** Any new blurred cover must use `SoftBlurredCover` (or `SoftBlur` / `SoftBlurTransformation` directly outside Compose). Do not add `Modifier.blur` for covers.

**No `Modifier.blur` left.** The mini player's `WaveformVisualizer` used to be blurred (`.blur(16.dp)` at 20–30% opacity), which made it almost invisible; it is now drawn sharp at 40% opacity (white over the cover backdrop). The full player's cover glow (`CoverGlow`) is drawn directly on the canvas (radial gradient / stacked rounded rectangles) and does not use `Modifier.blur` either.

`MiniPlayer` also takes an optional `progress` (thin line along the bottom edge), and both mini players use `miniPlayerBorder()`.

The blur customization screen (`BlurCustomizationActivity`) only decides *where* the blurred background is shown (enable, dark mode, light mode, cinematic mode, controls color adaptation); it does not change how the blur is rendered.

## Sleep timer

The timer lives in `PlaybackManager` (state + logic), `MusicService` (volume fade-out) and `SleepTimerDialog` in `ui/sheets/BottomSheets.kt` (UI, opened from the *Timer* button in the player options sheet; the button label shows the time left, the songs left, or a "waiting" badge).

**States (`SleepState`).**

| State                    | Meaning                                                                 |
| ------------------------ | ----------------------------------------------------------------------- |
| `OFF`                    | No timer                                                                |
| `COUNTDOWN`              | Stops after a set time (5–180 min). Ticks from `SystemClock.elapsedRealtime()`, so it stays correct after the device sleeps |
| `TRACKS`                 | Stops after N songs have finished (1–`MAX_SLEEP_TRACKS` = 20; 1 = end of the current song). Skipping a song does not count |
| `WAITING_FOR_TRACK_END`  | The countdown ran out with *Let the song finish* on: playback continues and stops when the current song ends |

**Options** (saved in `SettingsManager`): `sleepWaitForTrackEnd` (default off) and `sleepFadeOut` (default on). Both only apply to the time-based timer, since a song-count timer always stops at the end of a song.

**How it stops.**
- Natural end of a song: `MusicService` → `playNextFromService(isNaturalEnd = true)` → `onSleepTrackFinished()`. If it returns `true`, the next song is not started. A song skipped because it failed to load or play is passed with `songFailed = true`: it does not use up one of the songs of a song-count timer.
- Crossfade: `sleepBlocksCrossfade()` keeps the crossfade from starting while the timer needs the song to reach its real end. If a crossfade has already started, `MusicService` calls `onSleepTrackFinished(fromCrossfade = true)` once it hands over.
- Stopping mid-song: with *Fade out* on, `MusicService.fadeOutAndPause()` lowers the volume over `SLEEP_FADE_OUT_MS` (3 s) and then pauses through `PlaybackManager.pause()`. The volume is restored the next time playback resumes (`sleepVolumeNeedsRestore`).
- Stopping at the end of a song: the song is rewound to the start and paused, so Play starts it again.
- Starting another song by hand (`play()`) cancels `WAITING_FOR_TRACK_END`, because the wait was tied to the song that was playing. `stop()` clears any timer.

**Strings.** All `sleep_*` / `cd_sleep_*` strings exist in every language folder.

## Floating queue bubble (Play next)

`ui/queue/QueueBubble.kt` holds `QueueBubbleHost`, drawn once at the end of `MainScreen` (above every screen of the main activity). It is a port of the web version's queue bubble.

- **Bubble.** A 56 dp circle (50 dp on very narrow screens) with a progress ring (follows the playing song), the italic "MW" monogram and a count badge. It appears when a song is queued with *Play next* and disappears when the queue is empty. It can be dragged anywhere (clamped to the screen and the system bars); the position is stored in the `wardio_queue_bubble` SharedPreferences file and the bubble glides back inside the screen after a rotation. A tap (no drag) opens the sheet.
- **Sheet.** Bottom sheet (centered compact window in short landscape): title + count, *Clear all* (asks first), close, and one row per waiting song. Tap a title = play it now (the others stay queued behind it), drag the six-dot handle = reorder (drop line shows where it lands, the list auto-scrolls near its edges), ✕ = remove. The back button closes the sheet first. The sheet closes by itself when the queue empties.
- **Data (`PlaybackManager`).** The real play order is still `activePlaylist` / `shuffledIndices`; `queuedAheadIds` only remembers *which* songs were queued with *Play next*. `getQueuedAhead()` returns those songs in the order they will really play (shuffle included), `queuePositionOf()`, `moveQueuedSong()`, `clearQueuedAhead()` and `playQueuedSong()` are the operations the bubble uses. A song that starts playing leaves the set; entries the playlist moved past are dropped. After a restore the set is rebuilt from the block of `frontQueueInsertCount` songs behind the current one.
- **Order.** Songs are queued first-come-first-served, also in shuffle mode.
- **Block counter.** `frontQueueInsertCount` (where the next "Play next" is inserted) is recounted from `queuedAheadIds` after every song change (`recomputeFrontQueueBlock()`), so jumping around the list or crossfade transitions can no longer make it drift. Turning shuffle on/off clears the queue (`toggleShuffle()` calls `resetQueueCounts()`).
- **Removing.** Taking a song out of the queue removes it from the upcoming play order (same as the swipe in `QueueBottomSheet`).
- **Strings.** All `queue_*` strings added for the bubble exist in every language folder.

## Popup player for "Open with" (external audio files)

Wardio is listed in a file manager's *Open with* menu for audio files. Opening a file shows a small popup player over the app that opened it (like YouTube Music's).

- **Separate from the app's player.** The popup owns a plain `ExoPlayer` created in `ExternalPlayerActivity`. It never touches `PlaybackManager` (whose `getInstance()` would bind `MusicService`), `MusicService`, the notification, the media session or the widget. So nothing of it is left behind or out of sync when the app is killed, and the app's notification / widget never show the file. Neither `PlaybackManager`, `MusicService` nor `Song` know about external files.
- **Entry.** `ExternalPlayerActivity` (`ui/activities/`) has an `ACTION_VIEW` filter for `audio/*` (plus `application/ogg` and `flac`; a filter with only a MIME type also matches `content:` and `file:`). In the manifest it uses `launchMode="singleTask"`, `taskAffinity=""` and `excludeFromRecents`, so it gets its own task: the file manager stays visible (dimmed) behind it and comes back when the popup closes. Theme: `Theme.Wardio.Popup` (translucent, 50 % dim).
- **Closing.** The back button (an `OnBackPressedCallback`) and the X button close it; a tap outside does nothing. `closePlayer()` releases the player and calls `finish()`. It also closes in `onStop()` when the user left it (Home, another app) with the screen on, so a song never plays with no controls on screen; turning the screen off or a configuration change does not close it. The player is also released in `onDestroy()`.
- **Starting.** `ExternalAudio.load()` reads the tags and embedded cover (the cover is saved as a file in `cacheDir/external_audio/`, only the latest is kept) and returns a one-off `Song` with a negative id; it is loaded into the player on launch and in `onNewIntent`. If the system recreates the screen, the position and play state are kept in `onSaveInstanceState` and the file continues where it was.
- **Audio focus.** The player handles audio focus itself (`setAudioAttributes(..., handleAudioFocus = true)`) and pauses when headphones are unplugged. Starting it pauses the app's own music (`MusicService` loses focus); starting the app's music again pauses the popup. The EQ, reverb, speed and the other audio effects of the app do not apply to it.
- **One-off by design.** Nothing is saved: not in the queue, the saved session, the statistics or the favorites. At its end the player stops on the file, back at the start (play replays it); Repeat One (the app's setting) replays it.
- **UI.** Cover, title, artist, play/pause, seek bar (always left-to-right) and X, all from `ExternalPlayerPopup`. If playback fails the artist line shows `external_play_failed` and play retries.
- **Strings.** `external_play_failed` exists in the default and Arabic files.
