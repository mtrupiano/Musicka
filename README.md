# Musicka

An Android music player and library manager built for lossless, high-resolution audio. It plays music stored on the device, on USB drives and SD cards, and on SMB network shares (a NAS, or a Windows/macOS/Linux computer). Audio keeps its full bit depth and native sample rate from the decoder all the way to the output.

## Features

### Playback quality
- **Full bit depth.** 24-bit and 32-bit sources go to the audio system as 32-bit float instead of being reduced to 16-bit. Float holds 24-bit samples exactly.
- **Native sample rate.** 44.1, 88.2, 96, 176.4 and 192 kHz material plays at its own rate. Musicka never resamples.
- **FFmpeg decoding.** FLAC, ALAC, MP3, AAC and others are decoded by a bundled FFmpeg, so output is the same on every device. You can switch back to the phone's own decoders in Settings.
- **Bit-perfect USB output (Android 14+).** When a USB DAC is connected, Musicka asks Android to bypass its mixer, so the DAC gets the file's original samples at the source rate. The mixer format is chosen per track, based on what the DAC supports.
- **Signal-path panel.** Tap the format chip on the Now Playing screen to see the decoder, the AudioTrack format, the output device and the bit-perfect status.
- Gapless playback and a large network buffer (up to 4 minutes / 128 MB) to ride out Wi-Fi dropouts.

### Supported formats

| Plays | Not yet supported (skipped when scanning) |
|---|---|
| FLAC, ALAC, WAV (PCM/float up to 32-bit), AIFF / AIFF-C, MP3, AAC / M4A, Ogg Vorbis, Opus, Matroska audio, AC-3 / E-AC-3, AMR | APE, WavPack, DSD (DSF/DFF), WMA, Musepack, TTA |

Media3 can't read AIFF files, so Musicka includes its own AIFF/AIFF-C reader (`playback/aiff/AiffExtractor.kt`).

### Library
- **Sources:** the device's music library (MediaStore), any folder picked with the system file picker (covers USB drives and SD cards), and SMB2/3 shares with user/password or guest login.
- **Fast rescans.** A rescan only re-reads tags for files whose size or modification time changed, and removes tracks whose files are gone.
- **Tags** are read straight from each file, over the network for SMB. Cover art comes from the file's embedded picture or from `cover.jpg` / `folder.jpg` in its folder.
- **Browsing** by songs (with several sort orders), albums, artists and folders, plus search.
- **Playlists:** create, rename, reorder and delete them, or add tracks from any list.
- **Play queue:** play next, add to queue, reorder and remove. The queue and playback position survive app restarts.
- A media notification, lock-screen controls and Bluetooth/headset buttons, through a Media3 `MediaSessionService`.

## Architecture

Single-module app, Kotlin + Jetpack Compose (Material 3), manual dependency injection (`AppContainer`).

```
com.mtrupiano.musicka
├── data
│   ├── db/            Room: sources, tracks, playlists (+ album/artist/folder projections)
│   ├── scan/          LibraryScanner, per-source scanners (MediaStore, folder picker, SMB),
│   │                  TagReader, ArtworkStore
│   ├── smb/           smbj connection pool, Media3 SmbDataSource, MediaDataSource adapter
│   ├── security/      Android Keystore AES-GCM encryption for share passwords
│   └── *Repository    Library, playlists, sources, settings
├── playback
│   ├── PlayerFactory          ExoPlayer setup: FFmpeg renderer, float output, buffering
│   ├── PlaybackService        MediaSessionService, queue persistence/resume
│   ├── BitPerfectController   USB DAC mixer selection (AudioMixerAttributes)
│   ├── PlaybackConnection     UI-side MediaController exposed as StateFlows
│   └── aiff/                  AIFF / AIFF-C extractor
└── ui                 Compose screens: library, album/artist/folder, playlists,
                       search, sources, settings, now playing + queue
```

### Key dependencies
- [AndroidX Media3](https://developer.android.com/media/media3) (ExoPlayer + session)
- [Jellyfin's Media3 FFmpeg decoder](https://github.com/jellyfin/jellyfin-androidx-media), a prebuilt build of Media3's FFmpeg extension
- [smbj](https://github.com/hierynomus/smbj) for SMB2/3
- Room, Navigation Compose, Coil 3, Kotlin coroutines

## Building

Requirements: Android Studio with Android SDK 37 installed, JDK 17+ (Gradle uses the toolchain set in `gradle/gradle-daemon-jvm.properties`).

```sh
./gradlew :app:assembleDebug        # debug APK
./gradlew :app:installDebug         # install on a connected device/emulator
./gradlew :app:assembleRelease      # minified release APK (unsigned)
```

- `minSdk` is 36 (Android 16). Only `arm64-v8a` and `x86_64` native libraries are packaged.
- The Compose BOM is pinned to `2026.09.00`, because newer BOMs need compile SDK 37.1.

## Usage

1. On first launch, grant the music and notification permissions. Your device library is added and scanned automatically.
2. Open **Sources** → **Add source** to add a folder or a **Network share (SMB)**. For a share, enter the server, the share name, an optional folder inside it, and credentials (leave the username blank for guest). **Test connection** checks it before you save.
3. Change audio options in **Settings**: bit-perfect USB, high-resolution float output, and FFmpeg-first decoding.

## Status / known limitations
- Bit-perfect USB output hasn't been tested with a real DAC yet.
- SMB has been tested against a Python (impacket) SMB server, not yet against real NAS or Samba setups. Shares can't be discovered automatically; you enter the server and share name by hand.
- APE, WavPack, DSD and WMA need extra container support. They're planned.
- The bundled FFmpeg build has no Opus or Vorbis decoders, so those formats use the phone's own decoders.
