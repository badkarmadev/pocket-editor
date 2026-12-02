package app.pocketeditor;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;

/**
 * A ruler of ticks sliding under a fixed mark: drag it sideways to change the value.
 * Used for Strength (0..100), the light adjustments (-100..100) and Straighten (-45..45°).
 */
final class RulerView extends View {
    interface Listener {
        void onValue(RulerView r, float value);

        void onDrag(RulerView r, boolean dragging);
    }

    private float min, max, value, shown;
    private final float stepPx;     // pixels per unit
    private final float minorEvery; // units between ticks
    private final float majorEvery; // units between long ticks
    private final float resolution; // values snap to this
    private final int markColor;
    private boolean zeroDot;
    private Listener listener;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mask = new Paint();
    private float fadeFrom = 0.25f;
    private float downX, v0;
    private boolean dragging, moved;
    private final int slop;
    private long lastTap;
    private float defaultValue = 0;
    private ValueAnimator anim;
    private VelocityTracker tracker;
    private final int minFling;
    private boolean flinging;
    private float flingV, flingPos;
    private long flingLast;
    private static final float FRICTION = 5.5f; // per second: the speed falls to 1/e in ~0.18 s

    RulerView(Context c, float min, float max, float stepDp, float minorEvery, float majorEvery,
              float resolution, int markColor, boolean zeroDot) {
        super(c);
        this.min = min;
        this.max = max;
        this.stepPx = Ui.dp(stepDp);
        this.minorEvery = minorEvery;
        this.majorEvery = majorEvery;
        this.resolution = resolution;
        this.markColor = markColor;
        this.zeroDot = zeroDot;
        minFling = ViewConfiguration.get(c).getScaledMinimumFlingVelocity() * 3;
        slop = ViewConfiguration.get(c).getScaledTouchSlop() / 2;
        mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    void setListener(Listener l) {
        listener = l;
    }

    void setFade(float from) {
        fadeFrom = from;
        requestLayout();
    }

    void setRange(float min, float max, boolean zeroDot) {
        this.min = min;
        this.max = max;
        this.zeroDot = zeroDot;
        invalidate();
    }

    float getValue() {
        return value;
    }

    /** Sets the value from outside, sliding the ruler there. */
    void setValue(float v, boolean animate) {
        value = v;
        if (anim != null) anim.cancel();
        stopFling();
        if (!animate || dragging) {
            shown = v;
            invalidate();
            return;
        }
        anim = ValueAnimator.ofFloat(shown, v);
        anim.setDuration(220);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            shown = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        setMeasuredDimension(MeasureSpec.getSize(wSpec), Ui.px(40));
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        mask.setShader(new LinearGradient(0, 0, w, 0,
                new int[]{0, 0xFF000000, 0xFF000000, 0},
                new float[]{0, fadeFrom, 1 - fadeFrom, 1}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;
        c.saveLayer(0, 0, w, h, null);
        paint.setStrokeWidth(Math.max(1, Ui.dp(1)));
        long first = (long) Math.ceil(min / minorEvery);
        long last = (long) Math.floor(max / minorEvery);
        for (long i = first; i <= last; i++) {
            float u = i * minorEvery;
            float x = cx + (u - shown) * stepPx;
            if (x < -2 || x > w + 2) continue;
            boolean major = Math.abs(u / majorEvery - Math.round(u / majorEvery)) < 1e-3;
            float th = Ui.dp(major ? 18 : 10);
            paint.setColor(Ui.white(major ? 0.75f : 0.32f));
            c.drawLine(x, cy - th / 2, x, cy + th / 2, paint);
        }
        if (zeroDot && min < 0) {
            float x = cx - shown * stepPx;
            paint.setColor(Ui.white(0.8f));
            c.drawCircle(x, Ui.dp(6.5f), Ui.dp(2.5f), paint);
        }
        c.drawRect(0, 0, w, h, mask);
        c.restore();
        // The fixed mark.
        paint.setColor(markColor);
        float mw = Ui.dp(2), mt = Ui.dp(6), mh = Ui.dp(28);
        c.drawRoundRect(cx - mw / 2, mt, cx + mw / 2, mt + mh, mw / 2, mw / 2, paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        if (tracker == null) tracker = VelocityTracker.obtain();
        tracker.addMovement(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (anim != null) anim.cancel();
                boolean wasFlinging = flinging;
                stopFling();
                shown = value;
                downX = e.getX();
                v0 = value;
                dragging = true;
                moved = false;
                getParent().requestDisallowInterceptTouchEvent(true);
                if (listener != null && !wasFlinging) listener.onDrag(this, true);
                return true;
            case MotionEvent.ACTION_MOVE:
                // A tap's small wobble doesn't move the ruler; past the slop it follows the finger.
                if (!moved && Math.abs(e.getX() - downX) > slop) {
                    moved = true;
                    downX = e.getX();
                }
                if (moved) moveTo(v0 - (e.getX() - downX) / stepPx);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                dragging = false;
                tracker.computeCurrentVelocity(1000);
                float vx = tracker.getXVelocity();
                tracker.recycle();
                tracker = null;
                boolean up = e.getActionMasked() == MotionEvent.ACTION_UP;
                if (up && moved && Math.abs(vx) > minFling) {
                    startFling(-vx / stepPx);
                    return true;
                }
                if (up && !moved) {
                    // Two taps in quick succession: back to the default value.
                    long now = e.getEventTime();
                    if (now - lastTap < ViewConfiguration.getDoubleTapTimeout()) {
                        lastTap = 0;
                        resetToDefault();
                    } else {
                        lastTap = now;
                    }
                } else {
                    lastTap = 0;
                }
                if (listener != null) listener.onDrag(this, false);
                return true;
            }
        }
        return super.onTouchEvent(e);
    }

    /** The value a double tap goes back to. */
    void setDefault(float v) {
        defaultValue = v;
    }

    private void resetToDefault() {
        float d = Renderer.clamp(defaultValue, min, max);
        if (d == value) return;
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        setValue(d, true);
        if (listener != null) listener.onValue(this, d);
    }

    /** Sets the value from a gesture: snapped, clamped, with a tick at the long ticks. */
    private boolean moveTo(float raw) {
        float v = Math.round(raw / resolution) * resolution;
        v = Renderer.clamp(v, min, max);
        if (v != value) {
            float old = value;
            value = v;
            shown = v;
            if (crossed(old, v)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            invalidate();
            if (listener != null) listener.onValue(this, v);
        }
        return raw > min && raw < max;
    }

    // ---- inertia: after a quick swipe the ruler keeps sliding and slows to a stop

    private void startFling(float unitsPerSec) {
        flingV = unitsPerSec;
        flingPos = value;
        flingLast = System.nanoTime();
        flinging = true;
        postOnAnimation(flingStep);
    }

    private void stopFling() {
        if (!flinging) return;
        flinging = false;
        removeCallbacks(flingStep);
    }

    private final Runnable flingStep = new Runnable() {
        @Override
        public void run() {
            if (!flinging) return;
            long now = System.nanoTime();
            float dt = Math.min(0.05f, (now - flingLast) / 1e9f);
            flingLast = now;
            flingPos += flingV * dt;
            flingV *= (float) Math.exp(-FRICTION * dt);
            boolean inside = moveTo(flingPos);
            if (!inside || Math.abs(flingV) * stepPx < Ui.dp(12)) {
                flinging = false;
                if (listener != null) listener.onDrag(RulerView.this, false);
                return;
            }
            postOnAnimation(this);
        }
    };

    /** A tick under the finger at each long tick, and at the ends. */
    private boolean crossed(float a, float b) {
        if (b == min || b == max) return a != b;
        return Math.floor(a / majorEvery) != Math.floor(b / majorEvery)
                || Math.ceil(a / majorEvery) != Math.ceil(b / majorEvery);
    }
}
