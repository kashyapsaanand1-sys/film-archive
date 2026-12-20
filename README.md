# The Film Archive
![Android Build](../../actions/workflows/android.yml/badge.svg)

Native Android (Kotlin, Camera2, OpenGL ES 2, MediaCodec) camera app that records real 4K/1080p video from the phone camera through a GPU film-simulation shader. Output is saved to `Movies/FilmArchive`.

**Status: first milestone. Source is complete for the core pipeline but has NOT been compiled or run on a device by its author** (see TESTING.md). Expect to fix small compile/runtime issues on the first CI run.

## Get the APK (no Android Studio needed)
1. Create a GitHub repo and upload the **contents of this folder** (including `gradlew`, `gradle/`, `.github/`).
2. Open the **Actions** tab -> *Android Build* -> *Run workflow* (it also runs on every push).
3. When it finishes, open the run and download **FilmArchive-debug-apk** from *Artifacts*, unzip, install `app-debug.apk` (allow "install unknown apps").
4. If the build fails, open the failed step log and paste the error into a new session.

Local build: `./gradlew assembleDebug` -> `app/build/outputs/apk/debug/app-debug.apk`.

## Use
Pick CAMERA (format), FILM (stock), LENS (hardware camera), RES, FPS, then press the record button. `AUTO` resets exposure/WB/focus. `FX` adjusts grain, halation, flicker, weave, vignette, lens character, dust live. Frame rate `24 MECH` is the experimental cadence-variation mode (23-25 fps, seeded, mean 24).

See ARCHITECTURE.md, RESEARCH.md, CAMERA_COMPATIBILITY.md, TESTING.md, DEVELOPMENT_LOG.md.
