package app.pocketeditor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * A light adjustment: a round chip with its icon, a ring filled as far as its value, and its
 * name. Switched off, the icon is struck through and the ring goes grey.
 */
final class ChipView extends View {
    private final Drawable icon;
    private final String label;
    private boolean on, disabled;
    private float value; // -100..100
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();

    ChipView(Context c, int iconRes, String label) {
        super(c);
        this.icon = c.getDrawable(iconRes).mutate();
        this.label = label;
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(Ui.dp(10.5f));
        setContentDescription(label);
    }

    void set(boolean on, float value, boolean disabled) {
        if (this.on != on || this.value != value || this.disabled != disabled) {
            this.on = on;
            this.value = value;
            this.disabled = disabled;
            invalidate();
        }
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = Math.max(Ui.px(62), Math.round(paint.measureText(label) + Ui.dp(10)));
        setMeasuredDimension(w, Ui.px(42 + 6 + 6 + 16));
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, r = Ui.dp(21), cy = Ui.dp(3) + r;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.white(on ? (disabled ? 0.35f : 0.92f) : 0.08f));
        c.drawCircle(cx, cy, r, paint);
        if (value != 0) {
            float ring = r + Ui.dp(2.25f);
            arc.set(cx - ring, cy - ring, cx + ring, cy + ring);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(1.6f));
            paint.setColor(disabled ? Ui.white(0.3f) : Ui.ACCENT);
            float sweep = Math.abs(value) * 3.6f;
            c.drawArc(arc, -90, value < 0 ? -sweep : sweep, false, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        int s = Ui.px(18);
        icon.setBounds(Math.round(cx - s / 2f), Math.round(cy - s / 2f),
                Math.round(cx + s / 2f), Math.round(cy + s / 2f));
        int ink = on && !disabled ? 0xFF292929 : (disabled ? Ui.white(0.45f) : Ui.INK);
        icon.setTint(ink);
        icon.draw(c);
        if (disabled) {
            // Struck through: switched off.
            float d = Ui.dp(11);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(Ui.dp(3.6f));
            paint.setColor(on ? 0xFF5A5A5A : 0xFF1C1C1C);
            c.drawLine(cx - d, cy - d, cx + d, cy + d, paint);
            paint.setStrokeWidth(Ui.dp(1.6f));
            paint.setColor(ink);
            c.drawLine(cx - d, cy - d, cx + d, cy + d, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        paint.setColor(Ui.white(on ? 1f : 0.55f));
        c.drawText(label, cx, cy + r + Ui.dp(6 + 11), paint);
    }
}
