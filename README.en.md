# AudioMass for Android

[Download the 1.7.0 APK](https://github.com/Enoogo/Audiomass-android/releases/download/v1.7.0/AudioMass-Android-1.7.0.apk) · [Release notes](https://github.com/Enoogo/Audiomass-android/releases/tag/v1.7.0) · [简体中文](README.md)

Record, edit, and mix audio on Android 8.0 or later. AudioMass runs locally on your phone. You can import a file from the web by pasting a direct HTTPS link.

**Choose your language** from the menu in the upper-right corner. System default uses Simplified Chinese on devices set to Chinese and English elsewhere. Switching languages preserves your project, selection, and playhead position.

## New in 1.7.0

- Save named drafts as an entire project, current track, selection mix, or clipboard copy.
- Inspect source clips or the audible mix with peak frame, RMS, DC offset, clipping count and channel correlation.
- Choose clock, seconds, frames or bars for the timeline ruler. Exact range entry accepts clock time and a frame suffix such as `96000f`.
- Record a new track while hearing other audible tracks, with backing gain and latency compensation. The armed track is excluded from the backing mix.
- Compare an effect preview with the original selection. Parameter changes restart the short preview and temporary renders are cleaned up on exit.
- Check unreferenced application working files. Cleanup protects the current project, undo history, drafts, clipboard and take.

- Tap **AudioMass** at the top left for the version, MIT license, contributor notices and repository links. The settings button switches languages and optionally uses dynamic colors on Android 12+.
- **Tools → Customize tools** lets you assign a command or individual effect to the toolbar, Tools, or More tools. Move it with the arrows. Changes survive restarts and language switches. Search across all three levels in Tools.
- **Tools → Clip properties** sets timeline position, source in/out, fades and clip gain without rewriting the source. Snap the selection edges to nearby zero crossings under Display settings.
- Open **Effects** to try multiband compression, a phaser, a bitcrusher, spectral time stretching, independent pitch shifting and single-voice pitch correction. There are 42 effects in all. The pitch detector works best on a single steady voice or instrument. Formant preservation and scale settings are available.
- Add **Quick recording** from your launcher’s widget picker. Tapping it opens the app, requests microphone permission as needed and starts a separate recording. Stop to save a draft. Keep the app in the foreground.
- For Sound Designer II, open **Import raw PCM**, load the matching resource fork, then select the data file. Other raw formats require explicit parameters.
- **Tools → More tools → Performance** shows recent read and mix times, underruns and task results locally. The [technical manual](docs/technical.md) explains the tests and limitations.

**Export stems.** Open Tools → More tools → Export stems to render each track as a time-aligned WAV or FLAC file. Muted tracks still produce silent files and duplicate names receive a numeric suffix.

**Effect chain.** Open Tools → Effect chain to sequence gain, EQ, compression, delay, reverb, channel and direction processing. The chain renders to temporary sources and commits once, so cancelling leaves the original clip unchanged.

## Working with files

- Browse and preview a folder, convert one file without changing your project, or import raw PCM with explicit sample format and byte order.
- Record independently from Projects. Stopping saves a separate draft and opens Export. In the editor you can record to a track, pause capture, adjust input gain and select a microphone exposed by Android, including compatible USB devices.
- Open **Edit → Sample editor** to change a single stereo frame by index. The timeline uses 48,000 frames per second. Editing one frame creates a copy of the clip.
- Under **Tools → Live spectrum**, freeze the display, isolate a channel, or switch to the oscilloscope or vectorscope. Under **Tools → Display settings**, enable compact mode or show left and right peaks in separate colors.
- Try chorus, ping-pong delay, DC blocking, the stereo matrix, band-pass and notch filters, and adjustable grain length.

## Make your first edit

1. In **Projects**, tap **Open audio** or **Try demo**. You can also share audio from your file manager. To build a mix, select several files and choose **Add audio**. To join them end to end, use **Append to track**.
2. Tap the waveform to move the playhead. Drag to select a range, then drag either handle to adjust it. Double-tap a clip to select the whole clip. In **Pan** mode, pinch to zoom. In **Move** mode, drag a clip along the timeline or onto a different track.
3. Long-press a clip to open **Edit**. Use **Split at playhead** to divide it, or **Trim to selection** to keep just the selected portion. To blend two clips, overlap them on the same track and tap **Crossfade**.
4. Tap **Effects** to preview up to eight seconds of the selection. Choose **Apply** when you like the result. You can undo an edit with the curved arrow at the top of the screen.

## Record and mix

Tap **Arm** on the track you want to record to, position the playhead, and tap the microphone button. If no track is armed, AudioMass creates a new one. Keep the app in the foreground while recording.

Open **Mix** to adjust track levels and stereo pan during playback. Use **Solo** to hear a track in isolation or **Mute** to leave it out of the mix. Muting takes priority over soloing.

Under **Tools**, choose **Analyze** for loudness, peaks, and an estimated tempo. Choose **Live spectrum** to see the frequency content change during playback. Use **Tempo** to tap out a beat or turn on the metronome.

## Save your work

AudioMass checkpoints the latest workspace on the device after edits and before opening the export picker. Reopen the editor to resume the last saved state. Undo history, clipboard contents and unfinished microphone takes are excluded. Save named drafts to retain earlier versions, and export AMSS before uninstalling or clearing app data.

- **Save draft** keeps an editable copy on this device. Save before leaving the app. Uninstalling the app or clearing its data removes local drafts.
- **Export → AMSS** saves the multitrack project and its source audio. Keep your original files, especially if you also use the web editor. Some project settings and audio formats can change during conversion.
- **Export → WAV or MP3** renders a mix for listening or sharing. FLAC, AIFF, Ogg Vorbis, Opus, raw PCM, AU, CAF and W64 are built in. M4A requires a device encoder. Sample rate choices depend on the format. Enable **Export selection only** to render just the selected range.
- **ID3 tags** lets you edit MP3 metadata and cover art, then save a separate copy.

Working copies use 48 kHz stereo floating-point audio. Allow about 1.29 GiB per hour of source material, plus room for edits and exports. Deleting a draft may leave shared audio files on the device.

## Build and licensing

Use JDK 17, Gradle 8.13, Android SDK 35, Build Tools 35.0.0, NDK 28.2.13676358, and CMake 3.22.1. Set JAVA_HOME and ANDROID_HOME, then run these commands in PowerShell.

```powershell
./tools/prepare-native.ps1
gradle :audio-core:test assembleDebug
```

To use a custom native source directory, pass it to the script with `-native` and to Gradle with `-PaudioDeps=`. See the [native build notes](docs/native.md).

Based on [AudioMass](https://github.com/pkalogiros/audiomass) by Pantelis Kalogiros. See the [MIT license](LICENSE), [upstream notices](THIRD_PARTY_NOTICES.md), and [Android notices](NOTICE.md). The release includes source archives for LAME, RNNoise, libsndfile, libogg, Vorbis, Opus, FLAC, Signalsmith Stretch and Linear.
