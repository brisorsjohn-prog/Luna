# FrameStudio review and Lumen Studio 2.2.0 port

## What was reviewed

The uploaded FrameStudio project is a TypeScript/React/Vite application with drawing and motion workspaces, story-scene tools, keyframe/effect editing, camera controls, audio synchronization and a motion renderer. Its scene time-remapping implementation is defined by `MotionSceneTimeRemap`, validated by the motion JSON schema, edited in the motion workspace, and applied by the motion renderer.

## What was retained

Lumen already has native Android equivalents for scene/layer editing, keyframes, camera tracks, visual cues, audio synchronization, multitrack audio and MP4 export. Porting FrameStudio's web components or its browser renderer would duplicate those systems and introduce a second, non-native runtime.

The high-value missing capability was its scene-level time-remapping model. Lumen 2.2.0 now supports:

- Curves: `linear`, `easeIn`, `easeOut`, `easeInOut`, `punchFinish`, `slowBuild`.
- Internal animation speed: `0.25x` to `4.0x`.
- Opening-frame hold: `0%` to `45%`.
- Ending-frame hold: `0%` to `45%`.
- A scene Time Remap editor with Apply and Reset.
- A timeline scene label showing the active remap settings.

The remap is non-destructive and affects the visual animation clock inside the scene. It does **not** change the clip's timeline start/end, shift neighbouring scenes, retime audio, or move word-anchored narration events. The existing `Speed` action remains the separate clip playback-speed/duration control.

## JSON format

A scene may contain:

```json
"timeRemap": {
  "curve": "easeInOut",
  "speed": 1.35,
  "holdStart": 0.05,
  "holdEnd": 0.12
}
```

`holdStart` and `holdEnd` are fractions from `0.0` to `0.45`. Values are clamped on import and edit. Projects without `timeRemap` retain their previous rendering behaviour.

## Deliberately not ported

- React/Vite UI components and browser-specific canvas/WebAudio code: incompatible with the native Android architecture.
- FrameStudio's story dashboard and script-to-scene workspaces: Lumen already has native project, script, scene and audio-sync workflows.
- Duplicate drawing, camera, effects and keyframe systems: Lumen already implements these natively; duplicating them would create competing data models.
- FrameStudio-specific project schemas and export muxing: they are not interchangeable with Lumen's project JSON and Android MediaCodec export pipeline.
