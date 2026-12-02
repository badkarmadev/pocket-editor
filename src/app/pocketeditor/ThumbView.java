package app.pocketeditor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** A look's thumbnail: the photo, square, in that look, with its name under it. */
final class ThumbView extends View {
    private final String label;
    private Bitmap thumb;
    private boolean on;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path clip = new Path();
    private final RectF box = new RectF();

    ThumbView(Context c, String label) {
        super(c);
        this.label = label;
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(Ui.dp(10.5f));
        setContentDescription(label);
    }

    void setThumb(Bitmap b) {
        thumb = b;
        invalidate();
    }

    void setOn(boolean on) {
        if (this.on != on) {
            this.on = on;
            invalidate();
        }
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = Ui.px(70);
        setMeasuredDimension(w, w + Ui.px(5 + 16));
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float inset = Ui.dp(3);
        box.set(inset, inset, w - inset, w - inset);
        clip.reset();
        clip.addRoundRect(box, Ui.dp(10), Ui.dp(10), Path.Direction.CW);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (on) {
            paint.setColor(0xFFFFFFFF);
            float o = Ui.dp(2);
            c.drawRoundRect(box.left - o, box.top - o, box.right + o, box.bottom + o,
                    Ui.dp(12), Ui.dp(12), paint);
        }
        c.save();
        c.clipPath(clip);
        paint.setColor(Ui.PANEL);
        c.drawRect(box, paint);
        if (thumb != null) c.drawBitmap(thumb, null, box, paint);
        c.restore();
        paint.setColor(Ui.white(on ? 1f : 0.55f));
        String t = label;
        float max = getWidth() - Ui.dp(2);
        if (paint.measureText(t) > max) {
            while (t.length() > 1 && paint.measureText(t + "…") > max) t = t.substring(0, t.length() - 1);
            t += "…";
        }
        c.drawText(t, getWidth() / 2f, box.bottom + Ui.dp(5 + 12), paint);
    }
}
