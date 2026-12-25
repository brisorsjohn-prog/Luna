# Lumen Studio 2.2.0

## FrameStudio review and selective native port

- Reviewed the uploaded FrameStudio source and identified its scene time-remapping implementation as the most useful capability not already represented in Lumen.
- Added native scene-level remapping with Linear, Ease In, Ease Out, Ease In/Out, Punch Finish and Slow Build curves.
- Added 0.25x–4.0x internal animation speed and opening/ending frame holds (0–45% each).
- Added a scene Time Remap editor with Apply and Reset controls.
- Added remap metadata to scene timeline labels.
- Added JSON import/export persistence for `timeRemap`.
- Added tests for curve endpoints, speed behaviour, holds and clamping.

## Timing guarantees

- Scene timeline start/end and duration are unchanged by Time Remap.
- Adjacent scenes and intentional blank gaps are unchanged.
- Audio clips and the master narration clock are unchanged.
- Narration-anchored layer timings, effects and camera tracks remain locked to the audio clock.
- Progress-based visual keyframes, morphs, template progress, and animation-time camera tracks follow the remapped clock.
- Projects without `timeRemap` retain their previous rendering clock.

## Architecture decision

FrameStudio's React/Vite UI and browser rendering/audio code were not copied. Lumen is a native Android application and already has corresponding native scene, drawing, keyframe, camera, effect, audio and export systems. Duplicating the web runtime would add unnecessary dependencies and competing project models.

## Verification

Source-level structural checks and archive integrity checks were performed. An Android Gradle build was not run in this environment because the Android SDK/Gradle toolchain is not installed here. The included GitHub Actions workflow can build the debug APK in GitHub.
