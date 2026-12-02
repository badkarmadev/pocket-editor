package app.pocketeditor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.view.View;

/** A tool in the toolbar: icon and name; a white dot under the open one, an amber dot on an edited one. */
final class TabView extends View {
    private final Drawable icon;
    private final String label;
    private boolean on, edited;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    TabView(Context c, int iconRes, String label) {
        super(c);
        icon = c.getDrawable(iconRes).mutate();
        this.label = label;
        paint.setTextAlign(Paint.Align.CENTER);
    }

    void setState(boolean on, boolean edited) {
        if (this.on != on || this.edited != edited) {
            this.on = on;
            this.edited = edited;
            invalidate();
        }
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(wSpec) : Ui.px(72);
        setMeasuredDimension(w, Ui.px(4 + 20 + 3 + 14 + 3 + 4 + 4));
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f;
        int color = Ui.white(on ? 1f : 0.5f);
        int s = Ui.px(20), top = Ui.px(4);
        icon.setBounds(Math.round(cx - s / 2f), top, Math.round(cx + s / 2f), top + s);
        icon.setTint(color);
        icon.draw(c);
        if (edited) {
            float ex = cx + Ui.dp(10.5f), ey = Ui.dp(5.5f);
            paint.setColor(0xFF000000);
            c.drawCircle(ex, ey, Ui.dp(5.5f), paint);
            paint.setColor(Ui.ACCENT);
            c.drawCircle(ex, ey, Ui.dp(3.5f), paint);
        }
        paint.setColor(color);
        paint.setTextSize(Ui.dp(11));
        float base = top + s + Ui.dp(3 + 11);
        c.drawText(label, cx, base, paint);
        if (on) {
            paint.setColor(0xFFFFFFFF);
            c.drawCircle(cx, base + Ui.dp(3 + 2 + 2), Ui.dp(2), paint);
        }
    }
}
