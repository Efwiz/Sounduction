# Sounduction

A mobile-first audio editor for Android 14+ built with Kotlin and Jetpack Compose.

## Current features

- Import audio through Android's system picker (MP3, WAV, FLAC, M4A, OGG and other formats supported by the device decoder).
- Decode to an internal PCM WAV working copy and draw a waveform.
- Select a region, trim the project, add cut ranges, and place split markers.
- Preview the source audio.
- DSP render controls: speed, pitch shift, gain, volume, echo, room reverb, noise gate, high-pass filter and compressor.
- A 3D-style stereo room panel with source placement, room size, room fill and stereo width.
- Export a lossless WAV master or AAC-LC M4A with selectable bitrate.
- Prismal AGSL glass UI, Cupertino / Kyant Shapes / Backdrop dependencies and a floating glass tab bar.

## Build

Run: ./gradlew :app:assembleDebug

The GitHub Actions workflow builds and uploads the Sounduction-debug-apk artifact on every push to main.

## Notes

The current room renderer is a stereo reverb/pan model, not object-based Dolby Atmos or HRTF binaural rendering. Noise cleanup is a light noise gate and high-pass stage rather than a neural spectral denoiser. Pitch shift currently uses resampling, so it also changes duration. These foundations can be upgraded with dedicated DSP algorithms in later iterations.
