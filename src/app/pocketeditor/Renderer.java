package app.pocketeditor;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * The geometry and the vignette, shared by the preview and the export. The colours
 * come already adjusted (see Processor); this places the photo in its frame.
 */
final class Renderer {
    private Renderer() {
    }

    /** A vignette over r: an ellipse, clear to 32% of its reach, black at the far corners and past them. */
    static void drawVignette(Canvas c, RectF r, float amount, Paint paint) {
        if (amount <= 0) return;
        float reach = 1.41421f * 1.25f;
        RadialGradient g = new RadialGradient(0, 0, 1,
                new int[]{0x00000000, 0x00000000, 0xFF000000},
                new float[]{0, 0.32f, 1}, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        m.setScale(r.width() / 2 * reach, r.height() / 2 * reach);
        m.postTranslate(r.centerX(), r.centerY());
        g.setLocalMatrix(m);
        paint.reset();
        paint.setShader(g);
        paint.setAlpha(Math.round(255 * Math.min(1, amount)));
        c.drawRect(r, paint);
        paint.setShader(null);
    }

    /** The stage: the photo after its quarter turns, in the bitmap's own pixels. */
    static float stageW(Bitmap b, EditState s) {
        return s.quarterOdd() ? b.getHeight() : b.getWidth();
    }

    static float stageH(Bitmap b, EditState s) {
        return s.quarterOdd() ? b.getWidth() : b.getHeight();
    }

    /** The scale that keeps the straightened photo covering its stage (aspect r = w / h). */
    static float coverScale(float angDeg, float r) {
        double t = Math.toRadians(angDeg);
        float c = (float) Math.abs(Math.cos(t)), sn = (float) Math.abs(Math.sin(t));
        return Math.max(c + sn / r, sn * r + c);
    }

    /** Bitmap pixels to stage pixels: turned, mirrored as seen, straightened, scaled to cover. */
    static Matrix imageMatrix(Bitmap b, EditState s, Matrix m) {
        float sw = stageW(b, s), sh = stageH(b, s);
        float k = coverScale(s.ang, sw / sh);
        m.setTranslate(-b.getWidth() / 2f, -b.getHeight() / 2f);
        m.postScale(k, k);
        m.postRotate(s.q * 90f);
        if (s.flip) m.postScale(-1, 1);
        m.postRotate(s.ang);
        m.postTranslate(sw / 2f, sh / 2f);
        return m;
    }

    static float cropAspect(Bitmap b, EditState s) {
        return (s.cw * stageW(b, s)) / (s.ch * stageH(b, s));
    }

    /** Draws the cropped photo so that the frame fills dst, with the vignette over it. */
    static void drawResult(Canvas c, Bitmap b, EditState s, RectF dst, float vignette, Paint paint, Matrix tmp) {
        float sw = stageW(b, s), sh = stageH(b, s);
        float scale = dst.width() / (s.cw * sw);
        c.save();
        c.clipRect(dst);
        c.drawColor(0xFF000000);
        c.translate(dst.left, dst.top);
        c.scale(scale, scale);
        c.translate(-s.cx * sw, -s.cy * sh);
        paint.reset();
        paint.setFilterBitmap(true);
        c.drawBitmap(b, imageMatrix(b, s, tmp), paint);
        c.restore();
        drawVignette(c, dst, vignette, paint);
    }

    /** Draws the whole stage (the turned, straightened photo) into dst, for cropping. */
    static void drawStage(Canvas c, Bitmap b, EditState s, RectF dst, Paint paint, Matrix tmp) {
        float scale = dst.width() / stageW(b, s);
        c.save();
        c.clipRect(dst);
        c.translate(dst.left, dst.top);
        c.scale(scale, scale);
        paint.reset();
        paint.setFilterBitmap(true);
        c.drawBitmap(b, imageMatrix(b, s, tmp), paint);
        c.restore();
    }

    /** The final image from an adjusted bitmap, at the frame's own resolution. */
    static Bitmap export(Bitmap adjusted, EditState s) {
        float sw = stageW(adjusted, s), sh = stageH(adjusted, s);
        float k = coverScale(s.ang, sw / sh);
        int ow = Math.max(1, Math.round(s.cw * sw / k));
        int oh = Math.max(1, Math.round(s.ch * sh / k));
        Bitmap out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
        drawResult(new Canvas(out), adjusted, s, new RectF(0, 0, ow, oh),
                s.eff(EditState.VIGNETTE), new Paint(), new Matrix());
        return out;
    }

    static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
