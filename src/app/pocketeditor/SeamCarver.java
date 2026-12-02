package app.pocketeditor;

import android.graphics.Bitmap;

import java.util.Arrays;

/**
 * Seam carving (Avidan &amp; Shamir): content-aware resizing. The picture gets narrower (or lower)
 * by taking out, one after another, the connected lines of pixels that carry the least detail,
 * so that people, buildings and horizons keep their shape while sky, water and walls give way.
 *
 * The seams are found once, on a small copy of the photo (about 320 px across): each small pixel
 * learns the number of the seam that takes it away. Carving by any amount, at any size, is then a
 * single pass: in every row (or column) the pixels whose seams come first are dropped, exactly
 * as many in each, so the edges stay straight.
 *
 * The amount runs from -1 to 1: above zero the width shrinks, below zero the height, by up to half.
 */
final class SeamCarver {
    static final float MAX_CUT = 0.5f;
    private static final int SMALL = 320;

    private final int w, h;     // the size this carver was made for
    private final int ws, hs;   // the small copy
    private final float[] lum;  // its luminance
    private int[] orderW, orderH; // per small pixel: the vertical / horizontal seam that removes it

    SeamCarver(int[] px, int w, int h) {
        this.w = w;
        this.h = h;
        int f = Math.max(1, (int) Math.ceil(Math.max(w, h) / (float) SMALL));
        ws = Math.max(2, (w + f - 1) / f);
        hs = Math.max(2, (h + f - 1) / f);
        lum = new float[ws * hs];
        // Box-average luminance into the small copy.
        float[] sum = new float[ws * hs];
        int[] cnt = new int[ws * hs];
        for (int y = 0; y < h; y++) {
            int sy = Math.min(hs - 1, y * hs / h);
            for (int x = 0; x < w; x++) {
                int p = px[y * w + x];
                int i = sy * ws + Math.min(ws - 1, x * ws / w);
                sum[i] += ((p >> 16) & 255) * 0.299f + ((p >> 8) & 255) * 0.587f + (p & 255) * 0.114f;
                cnt[i]++;
            }
        }
        for (int i = 0; i < lum.length; i++) lum[i] = cnt[i] > 0 ? sum[i] / cnt[i] : 0;
    }

    /** How many pixels a side of the given size loses. */
    static int cut(int size, float a) {
        return Math.min(size - 1, Math.round(Math.abs(a) * MAX_CUT * size));
    }

    static int outW(int w, float a) {
        return a > 0 ? w - cut(w, a) : w;
    }

    static int outH(int h, float a) {
        return a < 0 ? h - cut(h, a) : h;
    }

    /**
     * Seam order for vertical seams across a W x H luminance map: removes the cheapest seam
     * (least total gradient) again and again, up to MAX_CUT of the width.
     */
    private static int[] order(float[] src, int W, int H) {
        int n = W * H;
        int seams = (int) Math.ceil(W * MAX_CUT) + 1;
        int[] order = new int[n];
        Arrays.fill(order, seams);
        float[] l = src.clone();
        int[] pos = new int[n];
        for (int y = 0; y < H; y++) for (int i = 0; i < W; i++) pos[y * W + i] = i;
        float[] e = new float[n], m = new float[n];
        int[] seam = new int[H];
        int cw = W;
        for (int k = 0; k < seams && cw > 2; k++) {
            // Energy: the gradient of the (shrinking) map.
            for (int y = 0; y < H; y++) {
                int r = y * W, up = Math.max(0, y - 1) * W, dn = Math.min(H - 1, y + 1) * W;
                for (int i = 0; i < cw; i++) {
                    float dx = l[r + Math.min(cw - 1, i + 1)] - l[r + Math.max(0, i - 1)];
                    float dy = l[dn + i] - l[up + i];
                    e[r + i] = Math.abs(dx) + Math.abs(dy);
                }
            }
            // The cheapest way down, row by row.
            System.arraycopy(e, 0, m, 0, cw);
            for (int y = 1; y < H; y++) {
                int r = y * W, p = r - W;
                for (int i = 0; i < cw; i++) {
                    float best = m[p + i];
                    if (i > 0 && m[p + i - 1] < best) best = m[p + i - 1];
                    if (i < cw - 1 && m[p + i + 1] < best) best = m[p + i + 1];
                    m[r + i] = e[r + i] + best;
                }
            }
            // Back up from the cheapest end.
            int last = (H - 1) * W, j = 0;
            for (int i = 1; i < cw; i++) if (m[last + i] < m[last + j]) j = i;
            seam[H - 1] = j;
            for (int y = H - 2; y >= 0; y--) {
                int r = y * W, b = j;
                if (j > 0 && m[r + j - 1] < m[r + b]) b = j - 1;
                if (j < cw - 1 && m[r + j + 1] < m[r + b]) b = j + 1;
                j = b;
                seam[y] = j;
            }
            // Note which original pixels go with this seam, and close the gap.
            for (int y = 0; y < H; y++) {
                int r = y * W, i = seam[y];
                order[r + pos[r + i]] = k;
                System.arraycopy(l, r + i + 1, l, r + i, cw - i - 1);
                System.arraycopy(pos, r + i + 1, pos, r + i, cw - i - 1);
            }
            cw--;
        }
        return order;
    }

    private synchronized int[] orderW() {
        if (orderW == null) orderW = order(lum, ws, hs);
        return orderW;
    }

    /** Horizontal seams: the same search on the transposed map. */
    private synchronized int[] orderH() {
        if (orderH == null) {
            float[] t = new float[ws * hs];
            for (int y = 0; y < hs; y++) for (int x = 0; x < ws; x++) t[x * hs + y] = lum[y * ws + x];
            int[] ot = order(t, hs, ws);
            orderH = new int[ws * hs];
            for (int y = 0; y < hs; y++) for (int x = 0; x < ws; x++) orderH[y * ws + x] = ot[x * hs + y];
        }
        return orderH;
    }

    /**
     * Carves px (this carver's w x h) by amount a into out, which must hold
     * outW(w, a) * outH(h, a) pixels, laid out at that width.
     */
    void carve(int[] px, float a, int[] out) {
        if (a == 0) {
            System.arraycopy(px, 0, out, 0, w * h);
            return;
        }
        boolean across = a > 0;           // narrower: drop pixels from each row
        int len = across ? w : h;         // pixels in a line
        int lines = across ? h : w;
        int k = cut(len, a);
        int keep = len - k;
        int[] ord = across ? orderW() : orderH();
        int maxKey = 0;
        for (int v : ord) if (v > maxKey) maxKey = v;
        int[] hist = new int[maxKey + 1];
        int[] keys = new int[len];
        int[] smallAlong = new int[len];
        for (int i = 0; i < len; i++)
            smallAlong[i] = Math.min((across ? ws : hs) - 1, i * (across ? ws : hs) / len);
        for (int line = 0; line < lines; line++) {
            int sLine = Math.min((across ? hs : ws) - 1, line * (across ? hs : ws) / lines);
            Arrays.fill(hist, 0);
            for (int i = 0; i < len; i++) {
                int key = across ? ord[sLine * ws + smallAlong[i]] : ord[smallAlong[i] * ws + sLine];
                keys[i] = key;
                hist[key]++;
            }
            // The seams to take: all those before t, and the first `need` pixels of seam t.
            int t = 0, cum = 0;
            while (t < maxKey && cum + hist[t] < k) cum += hist[t++];
            int need = k - cum;
            int o = 0;
            for (int i = 0; i < len; i++) {
                int key = keys[i];
                if (key < t) continue;
                if (key == t && need > 0) {
                    need--;
                    continue;
                }
                if (o >= keep) break;
                if (across) out[line * keep + o] = px[line * w + i];
                else out[o * w + line] = px[i * w + line];
                o++;
            }
        }
    }

    /** A carved copy of the bitmap (for saving). */
    static Bitmap apply(Bitmap b, float a) {
        if (a == 0) return b;
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        SeamCarver c = new SeamCarver(px, w, h);
        int ow = outW(w, a), oh = outH(h, a);
        int[] out = new int[ow * oh];
        c.carve(px, a, out);
        Bitmap r = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
        r.setPixels(out, 0, ow, 0, 0, ow, oh);
        return r;
    }
}
