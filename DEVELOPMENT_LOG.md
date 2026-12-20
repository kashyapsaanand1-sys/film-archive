# Development log
## Session 1
Done: Gradle/CI skeleton (wrapper fetched, AGP 8.5.2, Kotlin 1.9.24, zero runtime dependencies), Camera2 controller, GL film shader, recorder (HEVC/AVC + AAC), FrameClock, profiles (18 formats, 11 stocks), UI, docs.
Unverified: everything that needs the Android toolchain or a device.
Known gaps: no RAW, no motion-blur synthesis, oval bokeh/breathing absent, physical-lens selection limited, no instrumented tests, no app icon, grain is blocky at large sizes.
Next task: push to GitHub, run the workflow, fix compile errors from the log, then test preview on a device and shader compile.
Files: all under app/src/main/java/com/filmarchive plus docs and .github/workflows/android.yml.
