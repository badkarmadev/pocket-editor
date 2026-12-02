package app.pocketeditor;

import java.util.Arrays;

/**
 * Everything the user has set: the look (preset, strength, pad), seventeen light
 * adjustments, and the crop (straighten, quarter turns, flip, aspect and the frame).
 *
 * A look is a set of light adjustment values: choosing one writes them, scaled by the
 * strength, into the Light sliders; the sliders it doesn't use are left as they are.
 */
final class EditState {
    // Light adjustments, 1..N (index 0 unused).
    static final int EXPOSURE = 1, BRIGHTNESS = 2, CONTRAST = 3, HIGHLIGHTS = 4, DARKS = 5,
            SHADOWS = 6, SATURATION = 7, VIBRANCE = 8, WARMTH = 9, TINT = 10, BLACKPOINT = 11,
            POSTERIZE = 12, SHARPNESS = 13, CLARITY = 14, GRAIN = 15, NOISE = 16, VIGNETTE = 17,
            CARVE = 18; // seam carving: > 0 narrower, < 0 lower (never part of a look)
    static final int N_ADJ = 18;

    /** Adjustments that only go up from zero. */
    static boolean oneSided(int k) {
        return k == POSTERIZE || k == SHARPNESS || k == GRAIN || k == NOISE || k == VIGNETTE;
    }

    static final int[] ADJ_ICONS = {0, R.drawable.ic_exposure, R.drawable.ic_brightness,
            R.drawable.ic_contrast, R.drawable.ic_highlights, R.drawable.ic_darks, R.drawable.ic_shadows,
            R.drawable.ic_saturation, R.drawable.ic_vibrance, R.drawable.ic_warmth, R.drawable.ic_tint,
            R.drawable.ic_blackpoint, R.drawable.ic_posterize, R.drawable.ic_sharpness,
            R.drawable.ic_clarity, R.drawable.ic_grain, R.drawable.ic_noise, R.drawable.ic_vignette,
            R.drawable.ic_carve};

    /** The looks, as {adjustment, value at full strength} pairs. Names are in strings.xml. */
    static final int[][] LOOKS = {
            {},                                                                   // Natural
            {BRIGHTNESS, 10, CONTRAST, 12, HIGHLIGHTS, -10, SATURATION, 15, VIBRANCE, 10, WARMTH, 55}, // Golden
            {CONTRAST, 18, SHADOWS, 10, SATURATION, 5, WARMTH, -50, TINT, -8},     // Lakeside
            {BRIGHTNESS, 8, CONTRAST, -25, SATURATION, -30, WARMTH, 12, BLACKPOINT, -45}, // Faded
            {CONTRAST, 25, SATURATION, 35, VIBRANCE, 30, CLARITY, 15},             // Vivid
            {CONTRAST, 45, SATURATION, -100, BLACKPOINT, 20, CLARITY, 20, VIGNETTE, 35}, // Noir
            {EXPOSURE, 5, HIGHLIGHTS, -20, SATURATION, 15, WARMTH, 70, TINT, 15, VIGNETTE, 20}, // Sunset
            {EXPOSURE, 8, HIGHLIGHTS, 15, SATURATION, -15, WARMTH, -65, TINT, 5, BLACKPOINT, -15}, // Frost
            {CONTRAST, -10, SHADOWS, 15, SATURATION, -10, WARMTH, 15, BLACKPOINT, -30, GRAIN, 35}, // Film
            {CONTRAST, -20, HIGHLIGHTS, -15, SHADOWS, 20, SATURATION, -15, BLACKPOINT, -55}, // Matte
            {CONTRAST, 40, HIGHLIGHTS, -40, SHADOWS, 30, SATURATION, -15, CLARITY, 45, VIGNETTE, 30}, // Drama
            {CONTRAST, 10, HIGHLIGHTS, -10, SHADOWS, 15, SATURATION, -100},        // Mono
            {CONTRAST, -10, SATURATION, -20, WARMTH, 40, TINT, 20, BLACKPOINT, -35, GRAIN, 25, VIGNETTE, 25}, // Retro
            {BRIGHTNESS, 20, CONTRAST, -30, SHADOWS, 30, SATURATION, -20, VIBRANCE, 20, TINT, 8, BLACKPOINT, -25}, // Pastel
    };

    /** Aspect presets as width / height of a landscape frame (0 = free). */
    static final float[] RATIOS = {0f, 1f, 0.8f, 1.5f, 16f / 9f};

    // Looks
    int look = 0;
    float amt = 100;      // strength 0..100
    float px = 0, py = 0; // pad: warmth across, punch up (negative y) and down, -1..1

    // Light: 1..N_ADJ, -100..100 (one-sided ones 0..100), and whether each is switched off.
    final float[] adj = new float[N_ADJ + 1];
    final boolean[] off = new boolean[N_ADJ + 1];

    // Crop
    float ang = 0;        // straighten, degrees -45..45
    int q = 0;            // quarter turns (negative = counter-clockwise)
    boolean flip = false; // mirrored left to right, as seen
    int arId = 0;         // index into RATIOS
    float ar = 0;         // the frame's width / height in stage pixels, 0 = free
    float cx = 0, cy = 0, cw = 1, ch = 1; // the frame, as fractions of the stage

    boolean quarterOdd() {
        return (q & 1) != 0;
    }

    /** The value an adjustment takes effect with, -1..1 (0 when switched off). */
    float eff(int k) {
        return off[k] ? 0 : adj[k] / 100f;
    }

    // ---- looks

    private static int lookValue(int look, int k) {
        int[] d = LOOKS[look];
        for (int i = 0; i < d.length; i += 2) if (d[i] == k) return d[i + 1];
        return 0;
    }

    private static boolean lookUses(int look, int k) {
        int[] d = LOOKS[look];
        for (int i = 0; i < d.length; i += 2) if (d[i] == k) return true;
        return false;
    }

    /** Switches look: the old look's sliders go back to zero, the new look's take its values. */
    void setLook(int n) {
        for (int k = 1; k <= N_ADJ; k++) {
            if (lookUses(n, k)) {
                adj[k] = Math.round(lookValue(n, k) * amt / 100f);
                off[k] = false;
            } else if (lookUses(look, k)) {
                adj[k] = 0;
                off[k] = false;
            }
        }
        look = n;
    }

    /** Sets the strength, rescaling the current look's sliders. */
    void setStrength(float a) {
        amt = a;
        int[] d = LOOKS[look];
        for (int i = 0; i < d.length; i += 2) adj[d[i]] = Math.round(d[i + 1] * a / 100f);
    }

    // ---- resets

    void resetCrop() {
        ang = 0;
        q = 0;
        flip = false;
        arId = 0;
        ar = 0;
        cx = 0;
        cy = 0;
        cw = 1;
        ch = 1;
    }

    void resetAll() {
        look = 0;
        amt = 100;
        px = 0;
        py = 0;
        Arrays.fill(adj, 0);
        Arrays.fill(off, false);
        resetCrop();
    }

    boolean editedLooks() {
        return look != 0 || px != 0 || py != 0 || amt != 100;
    }

    boolean editedLight() {
        for (float v : adj) if (v != 0) return true;
        return false;
    }

    boolean editedCrop() {
        return cx != 0 || cy != 0 || cw != 1 || ch != 1 || ang != 0 || flip || (q % 4) != 0;
    }

    /** The largest centred frame of the given aspect (stage pixels) on a stage of aspect r. */
    void fitRatio(float a, float r) {
        if (a <= 0) return;
        if (a > r) {
            cw = 1;
            ch = r / a;
        } else {
            ch = 1;
            cw = a / r;
        }
        cx = (1 - cw) / 2;
        cy = (1 - ch) / 2;
    }

    // ---- copies, for history and background rendering

    EditState copy() {
        EditState b = new EditState();
        b.set(this);
        return b;
    }

    void set(EditState a) {
        look = a.look;
        amt = a.amt;
        px = a.px;
        py = a.py;
        System.arraycopy(a.adj, 0, adj, 0, adj.length);
        System.arraycopy(a.off, 0, off, 0, off.length);
        ang = a.ang;
        q = a.q;
        flip = a.flip;
        arId = a.arId;
        ar = a.ar;
        cx = a.cx;
        cy = a.cy;
        cw = a.cw;
        ch = a.ch;
    }

    boolean same(EditState a) {
        return look == a.look && amt == a.amt && px == a.px && py == a.py
                && Arrays.equals(adj, a.adj) && Arrays.equals(off, a.off)
                && ang == a.ang && q == a.q && flip == a.flip && arId == a.arId && ar == a.ar
                && cx == a.cx && cy == a.cy && cw == a.cw && ch == a.ch;
    }

    /** True when the two render to the same colours (the crop may differ). */
    /** The seam carving amount, -1..1. */
    float carve() {
        return eff(CARVE);
    }

    boolean sameColour(EditState a) {
        return px == a.px && py == a.py && Arrays.equals(adj, a.adj) && Arrays.equals(off, a.off);
    }
}
