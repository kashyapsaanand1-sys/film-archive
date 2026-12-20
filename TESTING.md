# Testing
Done in this session:
- `FrameClock` logic simulated in Python: 120 s variable mode averaged 23.998 fps, instantaneous 23.0-25.0, fixed grid exactly 41.67 ms. Kotlin unit tests (`FrameClockTest`) mirror this but have NOT been run.

NOT done (no Android SDK or device available in this session): Gradle compilation, shader compilation on any GPU, camera open, recording at 1080p/4K, audio sync, memory/thermal behaviour, playback. The APK has not been built.
Planned on first device: record 60 s at 1080p24 and 4K24 on each format; check duration, A/V drift, ffprobe frame timestamps; 10-minute thermal run; 24 MECH timestamp histogram.
