# Lumen Studio multitrack audio engine

## Implemented
- Independent Voice, Music, SFX, Ambient and Original clip lanes, persisted separately from visual scenes.
- Import and microphone-recorded voiceovers; recording is inserted at the current playhead.
- Non-destructive split (two source-range references), trim, delete, move-by-start-time, gain, mute and playback speed.
- Per-clip fade-in/fade-out, high-pass, low-pass, compressor, echo, reverb and offline noise-reduction processing.
- Horizontal multitrack lane overview with clip positions and blank spaces.
- Preview mixdown uses the same multitrack renderer as MP4 export; original narration remains separate for transcript alignment and sync tools.
- MP4 export encodes the mixed result as AAC. Audio edits do not mutate visual scene timing.
- Deleting one split segment does not delete source media while another segment still references it.
- Scene duration edits now preserve absolute start positions of following scenes, leaving deliberate gaps rather than ripple-closing them.

## Audio processing
The offline reducer in this build is an adaptive noise gate / downward expander on decoded PCM, not a pretrained neural RNNoise or DeepFilterNet model. The uploaded Motive reference contains a WebAudio worker for stereo mixing, fades, reverb tails and waveform peaks, but does not include a denoising model. No pretrained denoiser weights were supplied, so this build does not claim neural denoising. The processing runs locally/offline.

## Build
The project now resolves sherpa-onnx from JitPack rather than expecting a missing local `app/libs/sherpa-onnx.aar`. A GitHub Actions workflow builds `assembleDebug` and uploads the APK artifact.

## Verification limitation
The current environment has no Android SDK or Gradle installation, so a device build and runtime test could not be executed here. Run the included GitHub Actions workflow to verify the Android build in CI.
