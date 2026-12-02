package app.pocketeditor;

import android.content.Context;
import android.graphics.Typeface;

/** The palette of the mock-up (oklch converted to sRGB) and a dp helper. */
final class Ui {
    private Ui() {
    }

    static final int BLACK = 0xFF000000;
    static final int INK = 0xFFF2F2F2;      // oklch(96% 0 0)
    static final int MUTED = 0xFF939393;    // oklch(66% 0 0)
    static final int PANEL = 0xFF1C1C1C;    // oklch(22% 0 0)
    static final int LINE = 0xFF2E2E2E;     // oklch(30% 0 0)
    static final int ACCENT = 0xFFF0C04A;   // oklch(84% 0.13 85)
    static final int PILL = 0x12FFFFFF;     // white at 7%

    static final Typeface MONO = Typeface.create("monospace", Typeface.NORMAL);
    static final Typeface BOLD = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    static float density = 1;

    static void init(Context c) {
        density = c.getResources().getDisplayMetrics().density;
    }

    static float dp(float v) {
        return v * density;
    }

    static int px(float v) {
        return Math.round(v * density);
    }

    /** White with the given opacity, 0..1. */
    static int white(float a) {
        return (Math.round(Renderer.clamp(a, 0, 1) * 255) << 24) | 0xFFFFFF;
    }
}
