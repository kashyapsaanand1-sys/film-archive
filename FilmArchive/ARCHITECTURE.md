# Architecture
Sensor -> Camera2 (CameraController) -> SurfaceTexture (OES) -> GlRenderer (film shader) -> { preview SurfaceView, MediaCodec input Surface } -> MediaMuxer (+ AAC audio) -> MediaStore MP4.

| File | Role |
|---|---|
| CameraController.kt | Lens enumeration, capability detection (manual sensor, ISO/exposure ranges, FPS ranges, OIS, RAW flag, timestamp source), Plan selection per frame rate, repeating request, capture metadata (exposure, ISO, focus, frame duration, rolling-shutter skew) |
| FrameClock.kt | Timestamp-aware frame selection: PASSTHROUGH / FIXED grid / VARIABLE (seeded mean-reverting walk, 23-25 fps, mean 24). PTS taken from the grid, never duplicated frames |
| GlRenderer.kt, Shaders.kt | One EGL context, one shader, drawn twice per frame (preview + encoder). Gate mask, weave, flicker, grain, halation, bloom, flare, CA, distortion, softness, vignette, dust, scratches, light leak, stock tone/colour |
| Recorder.kt | HEVC/AVC surface encoder, AAC audio on its own thread, muxer with pending-sample queue, MediaStore output. Audio PTS from AudioRecord BOOTTIME clock, relative to first video frame sensor timestamp |
| Profiles.kt | 18 camera/format profiles, 11 stock profiles, Look (immutable per-frame snapshot) |
| Codecs.kt | Encoder capability checks (size+rate) |
| MainActivity.kt | Programmatic UI, HUD, storage and thermal monitoring |

Design decisions: formats are gate masks plus optical/mechanical parameters, not colour presets; the sensor image is shown 1:1 inside the gate (no upscaling); 4K/1080p are real camera streams validated against encoder support.
