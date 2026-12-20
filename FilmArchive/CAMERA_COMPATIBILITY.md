# Camera compatibility
Minimum Android 10 (API 29). Per device the app queries: back-facing lenses, stream sizes, min frame duration, AE FPS ranges, MANUAL_SENSOR, ISO/exposure ranges, min focus distance, AWB modes, OIS, RAW capability, timestamp source, and encoder size/rate support.
- 4K/1080p appear only if the camera stream AND a hardware encoder support them at >=24 fps.
- Frame rates appear only if a plan exists: native fixed AE range, or timestamp resampling from a faster fixed range. Resampled modes (e.g. 24 from 30) can judder; the FPS menu labels them. Devices without a fixed 24 fps range use resampling.
- Manual shutter/ISO need MANUAL_SENSOR; otherwise AE stays on. Exposure is capped at the source frame duration, so true 180 degrees at 24 fps needs a 24 fps source.
- Only logical camera IDs from `getCameraIdList()` are listed; physical sub-cameras hidden behind a logical camera are not yet selectable.
- Only landscape sensor/display relationships of 0 or 180 degrees are handled.
- Not implemented: RAW capture, motion-blur synthesis, oval bokeh, lens breathing, depth-based effects.
