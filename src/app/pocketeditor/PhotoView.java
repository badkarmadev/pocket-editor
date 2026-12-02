package app.pocketeditor;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;

/**
 * The photo. With Looks or Light open it shows the cropped result, as large as fits:
 * swipe it and the next look sweeps across it from the side you swipe towards; hold
 * it to see the original. With Crop open it shows the whole turned photo with the
 * frame: drag a corner, a side (Free only) or the frame itself.
 */
final class PhotoView extends View {
    interface Listener {
        /** A swipe towards a neighbouring look began (dir +1 = next, -1 = previous); false if there is none. */
        boolean onSwipeStart(int dir);

        /** The swipe went through: the look in direction dir is now the edit. */
        void onSwipeCommit(int dir);

        void onCropChanged(boolean done);

        void onOpenRequest();

        void onHoldOriginal(boolean held);
    }

    static final int TOOL_LOOKS = 1, TOOL_LIGHT = 2, TOOL_CROP = 3;

    private static final int H_NONE = 0, H_MOVE = 1, H_NW = 2, H_NE = 3, H_SE = 4, H_SW = 5,
            H_N = 6, H_E = 7, H_S = 8, H_W = 9;
    private static final float MIN = 0.12f;

    private Bitmap source, shown, side;
    private float sideVignette;
    private int sideDir, sideLook;
    private EditState st;
    private Listener listener;
    private int tool = TOOL_LOOKS;
    private boolean original, leveling;
    private String[] lookNames = {""};
    private String openTitle = "", openHint = "";

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix tmp = new Matrix();
    private final RectF out = new RectF(), stage = new RectF(), frame = new RectF(), r = new RectF();
    private final Path clip = new Path();
    private final Drawable openIcon;

    // Swiping: the next look sweeps in from the side; holding shows the original.
    private final int slop, minFling;
    private float downX, downY;
    private boolean swiping, holding;
    private int wipeDir;          // +1: the next look, entering from the right; -1: the previous, from the left
    private boolean wipeAllowed;
    private float wipe;           // how much of the photo the incoming look covers, 0..1
    private ValueAnimator wipeAnim;
    private VelocityTracker velocity;
    private final Runnable holdStart = () -> {
        holding = true;
        if (listener != null) listener.onHoldOriginal(true);
    };

    // The look's name, fading in when it changes.
    private int lookShown = 0;
    private float nameIn = 1;
    private ValueAnimator nameAnim;

    // Cropping.
    private int handle = H_NONE;
    private float x0, y0, w0, h0;
    private final float[] shownCrop = {0, 0, 1, 1};
    private ValueAnimator cropAnim;
    private float dragGlow;

    // Turning and flipping, eased: t runs from 1 (as it was) to 0 (as it is).
    private float turnT, turnScale0 = 1, flipT;
    private final RectF oldStage = new RectF();
    private ValueAnimator turnAnim, flipAnim;
    private final Camera camera = new Camera();
    private final Matrix cam = new Matrix();

    PhotoView(Context c) {
        super(c);
        ViewConfiguration vc = ViewConfiguration.get(c);
        slop = vc.getScaledTouchSlop();
        minFling = vc.getScaledMinimumFlingVelocity() * 4;
        openIcon = c.getDrawable(R.drawable.ic_open).mutate();
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    void setListener(Listener l) {
        listener = l;
    }

    void setState(EditState s) {
        st = s;
    }

    void setTexts(String[] looks, String title, String hint) {
        lookNames = looks;
        openTitle = title;
        openHint = hint;
        invalidate();
    }

    /** A new photo: its original, as it came. */
    void setSource(Bitmap b) {
        source = b;
        shown = null;
        side = null;
        cancelWipe();
        invalidate();
    }

    /** The edit, rendered. */
    void setShown(Bitmap b) {
        shown = b;
        invalidate();
    }

    /** The look being moved to (look), rendered, arriving from direction dir. */
    void setSide(Bitmap b, float vignette, int dir, int look) {
        side = b;
        sideVignette = vignette;
        sideDir = dir;
        sideLook = look;
        invalidate();
    }

    boolean hasSide(int dir) {
        return side != null && sideDir == dir;
    }

    void setTool(int t) {
        tool = t;
        cancelWipe();
        invalidate();
    }

    void setOriginal(boolean o) {
        if (original != o) {
            original = o;
            invalidate();
        }
    }

    void setLeveling(boolean l) {
        leveling = l;
        invalidate();
    }

    void showLookName(int look, boolean animate) {
        lookShown = look;
        if (nameAnim != null) nameAnim.cancel();
        if (!animate) {
            nameIn = 1;
            invalidate();
            return;
        }
        nameAnim = ValueAnimator.ofFloat(0, 1);
        nameAnim.setDuration(250);
        nameAnim.addUpdateListener(a -> {
            nameIn = (float) a.getAnimatedValue();
            invalidate();
        });
        nameAnim.start();
    }

    // ---- the sweep from one look to the next

    private void cancelWipe() {
        if (wipeAnim != null) wipeAnim.cancel();
        wipe = 0;
        swiping = false;
    }

    /** Sweeps the side look across the photo, then calls the listener's commit. */
    void playWipe(int dir) {
        if (wipeAnim != null) wipeAnim.cancel();
        wipeDir = dir;
        wipeAllowed = true;
        animateWipe(1, 420);
    }

    private void animateWipe(final float to, long ms) {
        if (wipeAnim != null) wipeAnim.cancel();
        final int dir = wipeDir;
        wipeAnim = ValueAnimator.ofFloat(wipe, to);
        wipeAnim.setDuration(ms);
        wipeAnim.setInterpolator(new DecelerateInterpolator(1.6f));
        wipeAnim.addUpdateListener(a -> {
            wipe = (float) a.getAnimatedValue();
            invalidate();
        });
        wipeAnim.addListener(new AnimatorListenerAdapter() {
            boolean cancelled;

            @Override
            public void onAnimationCancel(Animator a) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator a) {
                if (cancelled) return;
                if (to >= 1) {
                    // The incoming look becomes the photo; its render stands in until the main one lands.
                    if (hasSide(dir)) shown = side;
                    wipe = 0;
                    if (listener != null) listener.onSwipeCommit(dir);
                }
                invalidate();
            }
        });
        wipeAnim.start();
    }

    // ---- crop animations

    float[] currentCrop() {
        if (cropAnim == null || !cropAnim.isRunning()) copyCrop();
        return shownCrop.clone();
    }

    /** Eases the frame from where it was to where the state now has it. */
    void animateCropFrom(float[] from) {
        if (cropAnim != null) cropAnim.cancel();
        final float[] to = {st.cx, st.cy, st.cw, st.ch};
        cropAnim = ValueAnimator.ofFloat(0, 1);
        cropAnim.setDuration(300);
        cropAnim.setInterpolator(new DecelerateInterpolator());
        cropAnim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            for (int i = 0; i < 4; i++) shownCrop[i] = from[i] + (to[i] - from[i]) * t;
            invalidate();
        });
        cropAnim.start();
    }

    /** Call before a quarter turn changes the state, then animateTurn() after. */
    void prepareTurn() {
        if (source == null || st == null) return;
        layoutStage();
        oldStage.set(stage);
    }

    /** The photo and its frame turn a quarter, counter-clockwise, and settle into their new size. */
    void animateTurn() {
        if (source == null || st == null) return;
        layoutStage();
        // At the start the new stage is turned back a quarter, scaled to the old stage's size.
        turnScale0 = oldStage.width() / Math.max(1, stage.height());
        if (turnAnim != null) turnAnim.cancel();
        turnAnim = ValueAnimator.ofFloat(1, 0);
        turnAnim.setDuration(420);
        turnAnim.setInterpolator(new DecelerateInterpolator(1.4f));
        turnAnim.addUpdateListener(a -> {
            turnT = (float) a.getAnimatedValue();
            invalidate();
        });
        turnAnim.start();
    }

    /** The photo flips over, in depth, around its vertical axis. */
    void animateFlip() {
        if (flipAnim != null) flipAnim.cancel();
        flipAnim = ValueAnimator.ofFloat(1, 0);
        flipAnim.setDuration(480);
        flipAnim.setInterpolator(new DecelerateInterpolator(1.2f));
        flipAnim.addUpdateListener(a -> {
            flipT = (float) a.getAnimatedValue();
            invalidate();
        });
        flipAnim.start();
    }

    private void copyCrop() {
        shownCrop[0] = st.cx;
        shownCrop[1] = st.cy;
        shownCrop[2] = st.cw;
        shownCrop[3] = st.ch;
    }

    // ---- drawing

    private Bitmap current() {
        if (original || shown == null) return source;
        return shown;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (source == null || st == null) {
            drawEmpty(c);
            return;
        }
        if (tool == TOOL_CROP) drawCrop(c);
        else drawResult(c);
    }

    private void drawEmpty(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        int s = Ui.px(44);
        openIcon.setBounds(Math.round(cx - s / 2f), Math.round(cy - s), Math.round(cx + s / 2f), Math.round(cy));
        openIcon.setTint(Ui.MUTED);
        openIcon.draw(c);
        textPaint.setColor(Ui.INK);
        textPaint.setTextSize(Ui.dp(16));
        textPaint.setTypeface(Ui.BOLD);
        c.drawText(openTitle, cx, cy + Ui.dp(30), textPaint);
        textPaint.setTypeface(null);
        textPaint.setColor(Ui.MUTED);
        textPaint.setTextSize(Ui.dp(13));
        c.drawText(openHint, cx, cy + Ui.dp(52), textPaint);
    }

    private void drawResult(Canvas c) {
        int w = getWidth(), h = getHeight();
        Bitmap b = current();
        float a = Renderer.cropAspect(b, st);
        float ow, oh;
        if (w / (float) h > a) {
            oh = h;
            ow = h * a;
        } else {
            ow = w;
            oh = w / a;
        }
        out.set((w - ow) / 2, (h - oh) / 2, (w + ow) / 2, (h + oh) / 2);
        c.save();
        clip.reset();
        clip.addRoundRect(out, Ui.dp(6), Ui.dp(6), Path.Direction.CW);
        c.clipPath(clip);
        Renderer.drawResult(c, b, st, out, original ? 0 : st.eff(EditState.VIGNETTE), paint, tmp);
        // The incoming look, over the part of the photo it has swept across.
        if (!original && wipe > 0 && hasSide(wipeDir)) {
            float edge = wipeDir > 0 ? out.right - wipe * out.width() : out.left + wipe * out.width();
            c.save();
            if (wipeDir > 0) c.clipRect(edge, out.top, out.right, out.bottom);
            else c.clipRect(out.left, out.top, edge, out.bottom);
            Renderer.drawResult(c, side, st, out, sideVignette, paint, tmp);
            c.restore();
            paint.reset();
            paint.setColor(Ui.white(0.55f * (1 - wipe)));
            paint.setStrokeWidth(Math.max(1, Ui.dp(1)));
            c.drawLine(edge, out.top, edge, out.bottom, paint);
        }
        c.restore();

        // The look's name and a dot for each look.
        int target = lookShown;
        float t = nameIn;
        if (wipe > 0.5f && hasSide(wipeDir)) target = sideLook;
        target = Math.max(0, Math.min(lookNames.length - 1, target));
        textPaint.setTypeface(Ui.BOLD);
        textPaint.setTextSize(Ui.dp(15));
        textPaint.setColor(Ui.white(t));
        textPaint.setShadowLayer(Ui.dp(8), 0, Ui.dp(1), 0xB3000000);
        c.drawText(original ? getContext().getString(R.string.original) : lookNames[target],
                w / 2f, h - Ui.dp(34) + Ui.dp(6) * (1 - t), textPaint);
        textPaint.clearShadowLayer();
        textPaint.setTypeface(null);
        int n = lookNames.length;
        float d = Ui.dp(5), gap = Ui.dp(5), total = n * d + (n - 1) * gap;
        float x = (w - total) / 2 + d / 2, y = h - Ui.dp(12) - d / 2;
        paint.reset();
        paint.setAntiAlias(true);
        for (int i = 0; i < n; i++) {
            paint.setColor(i == target ? 0xFFFFFFFF : Ui.white(0.4f));
            c.drawCircle(x + i * (d + gap), y, d / 2, paint);
        }
    }

    private void layoutStage() {
        float pad = Ui.dp(22);
        float aw = getWidth() - 2 * pad, ah = getHeight() - 2 * pad;
        Bitmap cb = current();
        float sw = Renderer.stageW(cb, st), sh = Renderer.stageH(cb, st);
        float a = sw / sh, w, h;
        if (aw / ah > a) {
            h = ah;
            w = ah * a;
        } else {
            w = aw;
            h = aw / a;
        }
        float l = (getWidth() - w) / 2, t = (getHeight() - h) / 2;
        stage.set(l, t, l + w, t + h);
        if (cropAnim == null || !cropAnim.isRunning()) copyCrop();
        frame.set(l + shownCrop[0] * w, t + shownCrop[1] * h,
                l + (shownCrop[0] + shownCrop[2]) * w, t + (shownCrop[1] + shownCrop[3]) * h);
    }

    private void drawCrop(Canvas c) {
        layoutStage();
        c.save();
        float cx = stage.centerX(), cy = stage.centerY();
        if (turnT > 0) {
            float s = turnScale0 + (1 - turnScale0) * (1 - turnT);
            c.rotate(90 * turnT, cx, cy);
            c.scale(s, s, cx, cy);
        }
        if (flipT > 0) {
            camera.save();
            camera.setLocation(0, 0, -12 * Ui.density); // far enough for a gentle perspective
            camera.rotateY(180 * flipT);
            camera.getMatrix(cam);
            camera.restore();
            cam.preTranslate(-cx, -cy);
            cam.postTranslate(cx, cy);
            c.concat(cam);
        }

        c.save();
        clip.reset();
        clip.addRoundRect(stage, Ui.dp(4), Ui.dp(4), Path.Direction.CW);
        c.clipPath(clip);
        c.drawColor(0xFF141414);
        Renderer.drawStage(c, current(), st, stage, paint, tmp);
        // The shade outside the frame.
        paint.reset();
        paint.setColor(0x9E000000);
        c.drawRect(stage.left, stage.top, stage.right, frame.top, paint);
        c.drawRect(stage.left, frame.bottom, stage.right, stage.bottom, paint);
        c.drawRect(stage.left, frame.top, frame.left, frame.bottom, paint);
        c.drawRect(frame.right, frame.top, stage.right, frame.bottom, paint);
        c.restore();

        paint.reset();
        paint.setAntiAlias(true);
        paint.setStrokeWidth(Math.max(1, Ui.dp(1)));
        // The thirds; while straightening, a finer grid to line the horizon up with.
        paint.setColor(Ui.white(0.22f + 0.3f * dragGlow));
        for (int i = 1; i <= 2; i++) {
            float x = frame.left + frame.width() * i / 3f, y = frame.top + frame.height() * i / 3f;
            c.drawLine(x, frame.top, x, frame.bottom, paint);
            c.drawLine(frame.left, y, frame.right, y, paint);
        }
        if (leveling) {
            paint.setColor(Ui.white(0.18f));
            for (int i = 1; i < 9; i++) {
                float x = frame.left + frame.width() * i / 9f;
                c.drawLine(x, frame.top, x, frame.bottom, paint);
            }
            for (int i = 1; i < 6; i++) {
                float y = frame.top + frame.height() * i / 6f;
                c.drawLine(frame.left, y, frame.right, y, paint);
            }
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(0xD9FFFFFF);
        c.drawRect(frame, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFFFFF);
        corner(c, frame.left, frame.top, 1, 1);
        corner(c, frame.right, frame.top, -1, 1);
        corner(c, frame.right, frame.bottom, -1, -1);
        corner(c, frame.left, frame.bottom, 1, -1);
        if (st.ar == 0) {
            float l = Ui.dp(22) / 2, t = Ui.dp(3) / 2, rr = Ui.dp(1.5f);
            float mx = frame.centerX(), my = frame.centerY();
            c.drawRoundRect(mx - l, frame.top - t, mx + l, frame.top + t, rr, rr, paint);
            c.drawRoundRect(mx - l, frame.bottom - t, mx + l, frame.bottom + t, rr, rr, paint);
            c.drawRoundRect(frame.left - t, my - l, frame.left + t, my + l, rr, rr, paint);
            c.drawRoundRect(frame.right - t, my - l, frame.right + t, my + l, rr, rr, paint);
        }
        c.restore();
    }

    /** An L at a corner of the frame, 3dp thick, sitting just outside its line; (ix, iy) point inward. */
    private void corner(Canvas c, float x, float y, int ix, int iy) {
        float th = Ui.dp(3), len = Ui.dp(20);
        float ox = x - ix * th, oy = y - iy * th;
        r.set(Math.min(ox, ox + ix * len), Math.min(oy, oy + iy * th),
                Math.max(ox, ox + ix * len), Math.max(oy, oy + iy * th));
        c.drawRect(r, paint);
        r.set(Math.min(ox, ox + ix * th), Math.min(oy, oy + iy * len),
                Math.max(ox, ox + ix * th), Math.max(oy, oy + iy * len));
        c.drawRect(r, paint);
    }

    // ---- touch

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (source == null || st == null) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP && listener != null) listener.onOpenRequest();
            return true;
        }
        return tool == TOOL_CROP ? touchCrop(e) : touchResult(e);
    }

    private boolean touchResult(MotionEvent e) {
        if (velocity == null) velocity = VelocityTracker.obtain();
        velocity.addMovement(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (wipeAnim != null && wipeAnim.isRunning()) return false; // let a sweep finish
                downX = e.getX();
                downY = e.getY();
                swiping = false;
                holding = false;
                wipeDir = 0;
                wipe = 0;
                velocity.clear();
                velocity.addMovement(e);
                postDelayed(holdStart, 320);
                return true;
            case MotionEvent.ACTION_MOVE: {
                float mx = e.getX() - downX, my = e.getY() - downY;
                if (!swiping && !holding && Math.abs(mx) > slop && Math.abs(mx) > Math.abs(my)) {
                    swiping = true;
                    removeCallbacks(holdStart);
                    getParent().requestDisallowInterceptTouchEvent(true);
                } else if (!swiping && Math.hypot(mx, my) > slop) {
                    removeCallbacks(holdStart);
                }
                if (swiping) {
                    int dir = mx < 0 ? 1 : -1;
                    if (dir != wipeDir) {
                        wipeDir = dir;
                        wipeAllowed = listener != null && listener.onSwipeStart(dir);
                    }
                    // Past the last look the sweep only gives a little.
                    float f = Math.abs(mx) / Math.max(1, out.width());
                    wipe = wipeAllowed ? Math.min(1, f) : 0;
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(holdStart);
                if (holding) {
                    holding = false;
                    if (listener != null) listener.onHoldOriginal(false);
                }
                if (swiping) {
                    swiping = false;
                    velocity.computeCurrentVelocity(1000);
                    float vx = velocity.getXVelocity();
                    boolean flung = Math.abs(vx) > minFling && Math.signum(-vx) == wipeDir;
                    boolean go = wipeAllowed && e.getActionMasked() == MotionEvent.ACTION_UP
                            && (wipe > 0.35f || flung);
                    if (go) animateWipe(1, Math.round(320 * (1 - wipe)) + 120);
                    else animateWipe(0, 220);
                }
                velocity.recycle();
                velocity = null;
                return true;
        }
        return false;
    }

    private int hit(float x, float y) {
        float near = Ui.dp(26);
        float[][] corners = {{frame.left, frame.top}, {frame.right, frame.top},
                {frame.right, frame.bottom}, {frame.left, frame.bottom}};
        int best = H_NONE;
        double bestD = near;
        for (int i = 0; i < 4; i++) {
            double d = Math.hypot(x - corners[i][0], y - corners[i][1]);
            if (d < bestD) {
                bestD = d;
                best = H_NW + i;
            }
        }
        if (best != H_NONE) return best;
        if (st.ar == 0) {
            float edge = Ui.dp(18);
            float halfX = Math.min(frame.width() * 0.4f, Ui.dp(80)) / 2;
            float halfY = Math.min(frame.height() * 0.4f, Ui.dp(80)) / 2;
            boolean midX = Math.abs(x - frame.centerX()) < halfX, midY = Math.abs(y - frame.centerY()) < halfY;
            if (midX && Math.abs(y - frame.top) < edge) return H_N;
            if (midX && Math.abs(y - frame.bottom) < edge) return H_S;
            if (midY && Math.abs(x - frame.left) < edge) return H_W;
            if (midY && Math.abs(x - frame.right) < edge) return H_E;
        }
        if (frame.contains(x, y)) return H_MOVE;
        return H_NONE;
    }

    private boolean touchCrop(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (turnT > 0 || flipT > 0) return false;
                if (cropAnim != null) cropAnim.cancel();
                layoutStage();
                handle = hit(e.getX(), e.getY());
                if (handle == H_NONE) return false;
                downX = e.getX();
                downY = e.getY();
                x0 = st.cx;
                y0 = st.cy;
                w0 = st.cw;
                h0 = st.ch;
                dragGlow = 1;
                getParent().requestDisallowInterceptTouchEvent(true);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (handle == H_NONE) return false;
                drag((e.getX() - downX) / stage.width(), (e.getY() - downY) / stage.height());
                copyCrop();
                invalidate();
                if (listener != null) listener.onCropChanged(false);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (handle != H_NONE && listener != null) listener.onCropChanged(true);
                handle = H_NONE;
                dragGlow = 0;
                invalidate();
                return true;
        }
        return false;
    }

    /** Moves the frame's corner, side or the frame itself by (ddx, ddy), in fractions of the stage. */
    private void drag(float ddx, float ddy) {
        EditState s = st;
        if (handle == H_MOVE) {
            s.cx = Renderer.clamp(x0 + ddx, 0, 1 - w0);
            s.cy = Renderer.clamp(y0 + ddy, 0, 1 - h0);
            return;
        }
        boolean left = handle == H_NW || handle == H_SW || handle == H_W;
        boolean right = handle == H_NE || handle == H_SE || handle == H_E;
        boolean top = handle == H_NW || handle == H_NE || handle == H_N;
        boolean bottom = handle == H_SW || handle == H_SE || handle == H_S;
        boolean isCorner = handle >= H_NW && handle <= H_SW;

        if (isCorner && s.ar > 0) {
            // A shape keeps its proportions: the corner moves along it, the opposite corner stays.
            float r = Renderer.stageW(current(), s) / Renderer.stageH(current(), s);
            float kk = r / s.ar;
            int sx = right ? 1 : -1, sy = bottom ? 1 : -1;
            float w = w0 + (sx * ddx + sy * ddy / kk) / 2;
            float maxW = Math.min(right ? 1 - x0 : x0 + w0, (bottom ? 1 - y0 : y0 + h0) / kk);
            float minW = Math.min(maxW, Math.max(MIN, MIN / kk));
            w = Renderer.clamp(w, minW, maxW);
            float h = w * kk;
            s.cw = w;
            s.ch = h;
            s.cx = right ? x0 : x0 + w0 - w;
            s.cy = bottom ? y0 : y0 + h0 - h;
            return;
        }
        if (left) {
            float nx = Renderer.clamp(x0 + ddx, 0, x0 + w0 - MIN);
            s.cw = x0 + w0 - nx;
            s.cx = nx;
        } else if (right) {
            s.cw = Renderer.clamp(w0 + ddx, MIN, 1 - x0);
        }
        if (top) {
            float ny = Renderer.clamp(y0 + ddy, 0, y0 + h0 - MIN);
            s.ch = y0 + h0 - ny;
            s.cy = ny;
        } else if (bottom) {
            s.ch = Renderer.clamp(h0 + ddy, MIN, 1 - y0);
        }
    }
}
