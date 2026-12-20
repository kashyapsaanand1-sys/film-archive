package com.filmarchive

/** Film stock look. Values are artistic approximations inspired by published stock character, not measured emulsions. */
class FilmStock(
    val id: String, val name: String, val blurb: String,
    val lift: FloatArray, val gain: FloatArray, val gamma: Float,
    val sat: Float, val contrast: Float, val shoulder: Float,
    val grainMul: Float, val grainChroma: Float, val halTint: FloatArray
)

/** Camera/format profile: gate aspect + optical/mechanical character. historicalFps is informational only. */
class CameraFormat(
    val id: String, val name: String, val gauge: String, val aspect: Float, val blurb: String,
    val historicalFps: Float, val grain: Float, val grainSize: Float, val halation: Float,
    val vignette: Float, val weave: Float, val flicker: Float, val soft: Float, val chroma: Float,
    val flare: Float, val dust: Float, val leak: Float = 0f, val dist: Float = 0f
)

object Stocks {
    private fun s(id: String, n: String, b: String, lift: FloatArray, gain: FloatArray, gamma: Float, sat: Float,
                  con: Float, sh: Float, gm: Float, gc: Float, hal: FloatArray) =
        FilmStock(id, n, b, lift, gain, gamma, sat, con, sh, gm, gc, hal)
    private val z = floatArrayOf(0f, 0f, 0f)
    val all = listOf(
        s("neutral", "Neutral (no stock)", "Colour passes through unchanged apart from grain/optics.", z, floatArrayOf(1f, 1f, 1f), 1f, 1f, 1f, 0f, 0.6f, 0.3f, floatArrayOf(1f, .4f, .2f)),
        s("v50d", "Kodak Vision3 50D", "Fine-grain daylight negative: clean, neutral, wide highlight latitude.", floatArrayOf(.004f, .004f, .006f), floatArrayOf(1f, 1f, 1.02f), 1f, 1.0f, 1.04f, 1.1f, 0.55f, 0.3f, floatArrayOf(1f, .35f, .15f)),
        s("v250d", "Kodak Vision3 250D", "Daylight negative: natural skin, slightly warmer, moderate grain.", floatArrayOf(.005f, .004f, .004f), floatArrayOf(1.02f, 1f, .97f), 1f, 1.05f, 1.07f, 1.0f, 0.85f, 0.4f, floatArrayOf(1f, .35f, .15f)),
        s("v500t", "Kodak Vision3 500T", "Tungsten negative: visible grain, cool in daylight, strong red halation.", floatArrayOf(.008f, .008f, .012f), floatArrayOf(.97f, 1f, 1.06f), 1f, 1.05f, 1.08f, 1.0f, 1.2f, 0.5f, floatArrayOf(1f, .3f, .12f)),
        s("5219", "Kodak 5219 (500T, printed look)", "Same 500T family as above with a print-like, contrastier, warmer rendering.", floatArrayOf(.01f, .007f, .006f), floatArrayOf(1.03f, 1f, .95f), .97f, 1.12f, 1.18f, 1.3f, 1.25f, 0.5f, floatArrayOf(1f, .28f, .1f)),
        s("ektachrome", "Kodak Ektachrome", "Reversal stock: punchy, saturated, narrow latitude, hard highlight clip.", z, floatArrayOf(.99f, 1f, 1.03f), 1.03f, 1.28f, 1.22f, .45f, 0.8f, 0.35f, floatArrayOf(1f, .5f, .3f)),
        s("eterna", "Fujifilm Eterna", "Cool-green shadows, restrained saturation, soft contrast.", floatArrayOf(.008f, .014f, .014f), floatArrayOf(.98f, 1.01f, 1f), 1f, .88f, .95f, 1.0f, 0.75f, 0.35f, floatArrayOf(.9f, .35f, .2f)),
        s("fujichrome", "Fujichrome", "Reversal: very saturated greens/blues, high contrast.", floatArrayOf(.0f, .004f, .0f), floatArrayOf(.98f, 1.03f, 1.0f), 1.04f, 1.38f, 1.2f, .5f, 0.6f, 0.3f, floatArrayOf(.9f, .5f, .3f)),
        s("agfa", "Agfa colour", "Warm, muted greens, magenta-leaning shadows.", floatArrayOf(.02f, .0f, .015f), floatArrayOf(1.05f, .99f, .92f), 1f, .94f, 1.02f, .9f, 1.0f, 0.45f, floatArrayOf(1f, .3f, .2f)),
        s("eastman", "Eastmancolor", "1950s-60s colour negative/print: warm, softer contrast, dye-faded blues.", floatArrayOf(.015f, .012f, .01f), floatArrayOf(1.06f, 1f, .91f), 1f, 1.1f, .95f, .8f, 1.1f, 0.5f, floatArrayOf(1f, .35f, .15f)),
        s("tech3", "Technicolor three-strip", "Dye-transfer look: highly saturated primaries, rich contrast.", floatArrayOf(.0f, .0f, .004f), floatArrayOf(1.06f, 1f, .96f), 1.02f, 1.6f, 1.16f, .7f, 0.55f, 0.2f, floatArrayOf(1f, .4f, .2f))
    )
}

object Formats {
    private fun f(id: String, n: String, g: String, a: Float, b: String, fps: Float, gr: Float, gs: Float, hal: Float,
                  vig: Float, wv: Float, fl: Float, so: Float, ch: Float, fla: Float, du: Float, leak: Float = 0f, dist: Float = 0f) =
        CameraFormat(id, n, g, a, b, fps, gr, gs, hal, vig, wv, fl, so, ch, fla, du, leak, dist)
    val all = listOf(
        f("imax1570", "IMAX 15/70", "65mm, 15-perf, horizontal transport (~70x52 mm)", 1.43f, "Largest frame in the collection: extremely fine grain, rock-steady registration, clean optics.", 24f, .12f, .8f, .12f, .10f, .03f, 0f, .04f, .08f, 0f, .08f),
        f("sp70_5", "65mm 5/70 (5-perf)", "65mm vertical 5-perf (~52x23 mm). Note: 5/70 is the non-IMAX 65mm format.", 2.20f, "Fine grain, wide frame, gentle edge fall-off.", 24f, .16f, .85f, .15f, .14f, .04f, .01f, .06f, .10f, 0f, .1f),
        f("todd_ao", "Todd-AO 65mm", "65mm 5-perf, originally 30 fps", 2.20f, "Deep-focus 1950s roadshow look, slight edge barrel distortion.", 30f, .2f, .9f, .18f, .2f, .05f, .01f, .1f, .14f, 0f, .15f, 0f, .03f),
        f("sp70", "Super Panavision 70", "65mm 5-perf, spherical", 2.20f, "Modern 65mm: smooth, detailed, neutral optical character.", 24f, .15f, .85f, .14f, .12f, .04f, 0f, .05f, .08f, 0f, .1f),
        f("up70", "Ultra Panavision 70", "65mm 5-perf with 1.25x anamorphic squeeze", 2.76f, "Ultra-wide, mild anamorphic flare and edge softness.", 24f, .17f, .9f, .16f, .2f, .05f, .01f, .14f, .16f, .3f, .12f, 0f, .04f),
        f("vista", "VistaVision (8-perf)", "35mm run horizontally, 8-perf (~37.7x24.9 mm)", 1.50f, "Twice the 35mm area per frame: fine grain with clean, plain optics.", 24f, .28f, .9f, .22f, .15f, .06f, .02f, .08f, .1f, 0f, .15f),
        f("techni", "Technirama", "35mm horizontal 8-perf with 1.5x anamorphic squeeze", 2.35f, "Large-negative anamorphic: smooth tones with soft horizontal flare.", 24f, .3f, .9f, .22f, .18f, .06f, .02f, .1f, .12f, .25f, .15f, 0f, .03f),
        f("scope", "CinemaScope 35mm", "35mm 4-perf, 2x anamorphic", 2.39f, "Classic anamorphic: horizontal flare, edge distortion, grainier.", 24f, .5f, 1.0f, .28f, .28f, .09f, .03f, .2f, .26f, .55f, .25f, 0f, .06f),
        f("cinerama", "Cinerama (3-strip)", "Three 35mm 6-perf strips, 26 fps", 2.59f, "Very wide curved-screen character, heavy vignette, deep-curve distortion.", 26f, .45f, 1.0f, .2f, .38f, .08f, .03f, .2f, .22f, 0f, .3f, 0f, .08f),
        f("tech3cam", "Technicolor 3-strip camera", "Beam-splitter camera, three B&W negatives", 1.37f, "Slow, fine-grain separations; pair with the Technicolor stock.", 24f, .35f, .9f, .1f, .22f, .07f, .02f, .12f, .12f, 0f, .3f),
        f("academy", "35mm Academy", "35mm 4-perf, ~21x16 mm", 1.375f, "Classic 1.37 gate: moderate grain, slight gate weave.", 24f, .5f, 1.0f, .25f, .22f, .1f, .03f, .15f, .14f, 0f, .3f),
        f("s35", "Super 35", "35mm 4-perf full aperture (~24.9x18.7 mm)", 2.39f, "Modern cine: fine-to-moderate grain, spherical optics.", 24f, .42f, 1.0f, .22f, .16f, .06f, .015f, .1f, .09f, 0f, .15f),
        f("anam35", "35mm anamorphic", "35mm 4-perf, 2x squeeze", 2.39f, "Oval flares and shaped falloff, anamorphic edge character.", 24f, .5f, 1.0f, .28f, .26f, .08f, .02f, .18f, .22f, .5f, .2f, 0f, .05f),
        f("s16", "Super 16", "16mm single-perf (~12.5x7.4 mm)", 1.66f, "Visible grain, lively weave, softer lenses.", 24f, .85f, 1.15f, .3f, .3f, .22f, .05f, .26f, .22f, 0f, .4f),
        f("m16", "16mm", "16mm double-perf (~10.3x7.5 mm)", 1.37f, "Documentary 16mm: coarse grain, shutter flicker, dust.", 24f, 1.0f, 1.2f, .32f, .34f, .28f, .06f, .3f, .26f, 0f, .5f),
        f("std8", "Standard 8", "8mm (~4.5x3.3 mm), 16 fps era", 1.36f, "Home-movie look: heavy grain, strong weave, flicker, leaks.", 18f, 1.4f, 1.6f, .35f, .42f, .6f, .14f, .5f, .35f, 0f, .7f, .15f),
        f("d8", "Double 8", "16mm stock exposed twice and slit to 8mm", 1.36f, "Standard 8 gate with slightly cleaner, more stable transport.", 18f, 1.25f, 1.5f, .32f, .38f, .45f, .1f, .44f, .3f, 0f, .6f, .1f),
        f("s8", "Super 8", "Super 8 cartridge (~5.7x4.2 mm), 18 fps typical", 1.35f, "Warm cartridge film: big grain, flicker, soft corners, light leaks.", 18f, 1.3f, 1.5f, .35f, .4f, .5f, .12f, .45f, .3f, 0f, .6f, .2f)
    )
}

class Overrides(var grain: Float = 1f, var halation: Float = 1f, var flicker: Float = 1f, var weave: Float = 1f,
                var vignette: Float = 1f, var lens: Float = 1f, var dust: Float = 1f)

/** Immutable snapshot consumed by the GL thread. */
class Look(
    val aspect: Float, val grain: Float, val grainSize: Float, val grainChroma: Float, val halation: Float,
    val vignette: Float, val weave: Float, val flicker: Float, val soft: Float, val chroma: Float, val flare: Float,
    val dust: Float, val scratch: Float, val leak: Float, val dist: Float, val stock: FilmStock
) {
    companion object {
        fun of(f: CameraFormat, s: FilmStock, o: Overrides) = Look(
            f.aspect, f.grain * s.grainMul * o.grain, f.grainSize, s.grainChroma, f.halation * o.halation,
            f.vignette * o.vignette, f.weave * o.weave, f.flicker * o.flicker, f.soft * o.lens, f.chroma * o.lens,
            f.flare * o.lens, f.dust * o.dust, f.dust * 0.6f * o.dust, f.leak, f.dist * o.lens, s
        )
    }
}
