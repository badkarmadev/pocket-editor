package app.pocketeditor;

import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The light adjustments, pixel by pixel, on all cores.
 *
 * Per pixel: noise reduction and sharpening against a small blur, clarity against a
 * large blur of the luminance, then one tone curve (exposure, brightness, contrast,
 * highlights, darks, shadows, black point, posterize) as a 256-entry table, then
 * colour (saturation, vibrance, warmth, tint) and grain. The blurs are made once per
 * photo, so moving a slider costs one pass over the pixels.
 */
final class Processor {
    private static final int THREADS = Math.max(2, Runtime.getRuntime().availableProcessors());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(THREADS, r -> {
        Thread t = new Thread(r, "processor");
        t.setDaemon(true);
        return t;
    });

    final int w, h;
    final int[] src;          // the photo
    private final int[] blurS; // a small blur of it, RGB
    private final int[] blurL; // a large blur of its luminance, 0..255

    Processor(Bitmap b) {
        w = b.getWidth();
        h = b.getHeight();
        int n = w * h;
        src = new int[n];
        b.getPixels(src, 0, w, 0, 0, w, h);
        int side = Math.max(w, h);
        int[] tmp = new int[n];
        blurS = new int[n];
        blurRGB(src, blurS, tmp, w, h, Math.max(1, Math.round(side / 1400f)));
        blurL = new int[n];
        for (int i = 0; i < n; i++) blurL[i] = luma(src[i]);
        int rl = Math.max(2, Math.round(side / 70f));
        blurGray(blurL, tmp, w, h, rl);
        blurGray(blurL, tmp, w, h, rl);
    }

    private static int luma(int p) {
        return (((p >> 16) & 255) * 77 + ((p >> 8) & 255) * 150 + (p & 255) * 29) >> 8;
    }

    // ---- the settings, folded into a table and a few numbers

    static final class Params {
        final int[] lut = new int[256];
        float nr, sharp, clar, sat, vib, gr, gg, gb, grain;
        boolean colour;
    }

    private static float smooth(float a, float b, float x) {
        float t = Renderer.clamp((x - a) / (b - a), 0, 1);
        return t * t * (3 - 2 * t);
    }

    static Params params(EditState s) {
        Params p = new Params();
        float punch = -s.py;
        float ev = s.eff(EditState.EXPOSURE);
        float bri = s.eff(EditState.BRIGHTNESS);
        float con = s.eff(EditState.CONTRAST) * 0.7f + punch * 0.22f;
        float hl = s.eff(EditState.HIGHLIGHTS);
        float dk = s.eff(EditState.DARKS);
        float sh = s.eff(EditState.SHADOWS);
        float bp = s.eff(EditState.BLACKPOINT) - Math.max(0, -punch) * 0.3f;
        float po = s.eff(EditState.POSTERIZE);
        float gain = (float) Math.pow(2, ev);
        float gamma = (float) Math.pow(2, -bri * 0.8f);
        int levels = Math.round(24 - po * 21);
        for (int i = 0; i < 256; i++) {
            float x = i / 255f * gain;
            x = Renderer.clamp(x, 0, 1);
            if (bri != 0) x = (float) Math.pow(x, gamma);
            x = (x - 0.5f) * (1 + con) + 0.5f;
            if (hl != 0) x += hl * 0.25f * smooth(0.45f, 1f, x);
            if (dk != 0) {
                float d = (x - 0.28f) / 0.16f;
                x += dk * 0.18f * (float) Math.exp(-d * d);
            }
            if (sh != 0) x += sh * 0.28f * (1 - smooth(0f, 0.55f, x));
            if (bp > 0) {
                float k = bp * 0.18f;
                x = (x - k) / (1 - k);
            } else if (bp < 0) {
                float k = -bp * 0.25f;
                x = k + x * (1 - k);
            }
            x = Renderer.clamp(x, 0, 1);
            if (po > 0) x = Math.round(x * (levels - 1)) / (float) (levels - 1);
            p.lut[i] = Math.round(x * 255);
        }
        p.nr = s.eff(EditState.NOISE) * 0.85f;
        p.sharp = s.eff(EditState.SHARPNESS) * 2f;
        p.clar = s.eff(EditState.CLARITY);
        p.sat = Math.max(0, 1 + s.eff(EditState.SATURATION) + punch * 0.18f);
        p.vib = s.eff(EditState.VIBRANCE);
        float tw = Renderer.clamp(s.eff(EditState.WARMTH) + s.px * 0.6f, -1.6f, 1.6f);
        float tn = s.eff(EditState.TINT);
        p.gr = (1 + 0.14f * tw) * (1 + 0.04f * tn);
        p.gg = (1 + 0.02f * tw) * (1 - 0.12f * tn);
        p.gb = (1 - 0.14f * tw) * (1 + 0.04f * tn);
        p.colour = p.sat != 1 || p.vib != 0 || tw != 0 || tn != 0;
        p.grain = s.eff(EditState.GRAIN) * 0.3f;
        return p;
    }

    /** Writes the adjusted photo into out (which may be src itself). */
    void process(EditState s, final int[] out) {
        final Params p = params(s);
        int bands = THREADS * 2;
        List<Callable<Void>> tasks = new ArrayList<>(bands);
        for (int i = 0; i < bands; i++) {
            final int y0 = h * i / bands, y1 = h * (i + 1) / bands;
            tasks.add(() -> {
                rows(p, out, y0, y1);
                return null;
            });
        }
        try {
            POOL.invokeAll(tasks);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static int c255(float v) {
        return v <= 0 ? 0 : (v >= 255 ? 255 : (int) (v + 0.5f));
    }

    private void rows(Params p, int[] out, int y0, int y1) {
        final int[] lut = p.lut;
        final boolean small = p.nr > 0 || p.sharp > 0;
        for (int y = y0; y < y1; y++) {
            int i = y * w;
            for (int x = 0; x < w; x++, i++) {
                int px = src[i];
                int or = (px >> 16) & 255, og = (px >> 8) & 255, ob = px & 255;
                float r = or, g = og, b = ob;
                if (small) {
                    int q = blurS[i];
                    int qr = (q >> 16) & 255, qg = (q >> 8) & 255, qb = q & 255;
                    if (p.nr > 0) {
                        r += (qr - r) * p.nr;
                        g += (qg - g) * p.nr;
                        b += (qb - b) * p.nr;
                    }
                    if (p.sharp > 0) {
                        r += p.sharp * (or - qr);
                        g += p.sharp * (og - qg);
                        b += p.sharp * (ob - qb);
                    }
                }
                if (p.clar != 0) {
                    float d = (0.299f * or + 0.587f * og + 0.114f * ob - blurL[i]) * p.clar;
                    r += d;
                    g += d;
                    b += d;
                }
                float fr = lut[c255(r)], fg = lut[c255(g)], fb = lut[c255(b)];
                if (p.colour) {
                    float l = 0.2126f * fr + 0.7152f * fg + 0.0722f * fb;
                    float sat = p.sat;
                    if (p.vib != 0) {
                        float mx = Math.max(fr, Math.max(fg, fb)), mn = Math.min(fr, Math.min(fg, fb));
                        sat *= 1 + p.vib * (1 - (mx - mn) / 255f);
                    }
                    fr = (l + (fr - l) * sat) * p.gr;
                    fg = (l + (fg - l) * sat) * p.gg;
                    fb = (l + (fb - l) * sat) * p.gb;
                }
                if (p.grain > 0) {
                    int hs = x * 374761393 + y * 668265263;
                    hs = (hs ^ (hs >>> 13)) * 1274126177;
                    hs ^= hs >>> 16;
                    float nz = ((hs & 255) - 127.5f) * p.grain;
                    fr += nz;
                    fg += nz;
                    fb += nz;
                }
                out[i] = 0xFF000000 | (c255(fr) << 16) | (c255(fg) << 8) | c255(fb);
            }
        }
    }

    // ---- box blurs: a sliding window across, then down

    private static int clampI(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    static void blurRGB(int[] in, int[] out, int[] tmp, int w, int h, int r) {
        int d = 2 * r + 1;
        for (int y = 0; y < h; y++) {
            int base = y * w, sr = 0, sg = 0, sb = 0;
            for (int k = -r; k <= r; k++) {
                int p = in[base + clampI(k, 0, w - 1)];
                sr += (p >> 16) & 255;
                sg += (p >> 8) & 255;
                sb += p & 255;
            }
            for (int x = 0; x < w; x++) {
                tmp[base + x] = ((sr / d) << 16) | ((sg / d) << 8) | (sb / d);
                int a = in[base + clampI(x - r, 0, w - 1)], b = in[base + clampI(x + r + 1, 0, w - 1)];
                sr += ((b >> 16) & 255) - ((a >> 16) & 255);
                sg += ((b >> 8) & 255) - ((a >> 8) & 255);
                sb += (b & 255) - (a & 255);
            }
        }
        for (int x = 0; x < w; x++) {
            int sr = 0, sg = 0, sb = 0;
            for (int k = -r; k <= r; k++) {
                int p = tmp[clampI(k, 0, h - 1) * w + x];
                sr += (p >> 16) & 255;
                sg += (p >> 8) & 255;
                sb += p & 255;
            }
            for (int y = 0; y < h; y++) {
                out[y * w + x] = 0xFF000000 | ((sr / d) << 16) | ((sg / d) << 8) | (sb / d);
                int a = tmp[clampI(y - r, 0, h - 1) * w + x], b = tmp[clampI(y + r + 1, 0, h - 1) * w + x];
                sr += ((b >> 16) & 255) - ((a >> 16) & 255);
                sg += ((b >> 8) & 255) - ((a >> 8) & 255);
                sb += (b & 255) - (a & 255);
            }
        }
    }

    static void blurGray(int[] v, int[] tmp, int w, int h, int r) {
        int d = 2 * r + 1;
        for (int y = 0; y < h; y++) {
            int base = y * w, s = 0;
            for (int k = -r; k <= r; k++) s += v[base + clampI(k, 0, w - 1)];
            for (int x = 0; x < w; x++) {
                tmp[base + x] = s / d;
                s += v[base + clampI(x + r + 1, 0, w - 1)] - v[base + clampI(x - r, 0, w - 1)];
            }
        }
        for (int x = 0; x < w; x++) {
            int s = 0;
            for (int k = -r; k <= r; k++) s += tmp[clampI(k, 0, h - 1) * w + x];
            for (int y = 0; y < h; y++) {
                v[y * w + x] = s / d;
                s += tmp[clampI(y + r + 1, 0, h - 1) * w + x] - tmp[clampI(y - r, 0, h - 1) * w + x];
            }
        }
    }

    /** A copy of the bitmap with the light adjustments applied. */
    static Bitmap apply(Bitmap b, EditState s) {
        Processor p = new Processor(b);
        p.process(s, p.src);
        Bitmap out = Bitmap.createBitmap(p.w, p.h, Bitmap.Config.ARGB_8888);
        out.setPixels(p.src, 0, p.w, 0, 0, p.w, p.h);
        return out;
    }
}
