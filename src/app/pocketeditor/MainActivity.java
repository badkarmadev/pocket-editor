package app.pocketeditor;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Pocket Editor: swipe the photo for a look, set its strength and the light,
 * then crop, straighten, turn and flip. All of the UI is built here in code; the
 * texts come from res/values (English) and res/values-ru (Russian).
 */
public final class MainActivity extends Activity {
    private static final int REQ_OPEN = 1, REQ_WRITE = 2;
    private static final int PREVIEW_MAX = 1440;
    private static final int[] EXPORT_MAX = {4096, 3072, 2048};
    private static final int TRANSITION = 1 << 20;
    private static final String[] RATIO_LABELS = {"", "1:1", "4:5", "3:2", "16:9"};
    private static final String[] RATIO_LABELS_TALL = {"", "1:1", "4:5", "2:3", "9:16"};

    private final EditState st = new EditState();
    private final History history = new History();
    private Engine engine;
    private EditState lastRendered;
    private int renderSeq;
    private boolean engineReady;
    private int pendingLook = -1, pendingDir;  // the look a swipe or tap is moving to

    private Uri source;
    private Bitmap preview;
    private int origW, origH; // the original's size, upright
    private int tool = PhotoView.TOOL_LOOKS;
    private int adjSel = EditState.EXPOSURE;
    private boolean saving;
    private boolean aiSource; // the photo says it was made by an AI model: save it without metadata
    private int scrolledTo;
    private String[] lookNames, adjNames;

    // Views
    private PhotoView photo;
    private ImageView undoBtn, redoBtn;
    private TextView resetBtn, saveBtn;
    private View readout, r1, r2, r3;
    private TextView strengthV, adjName, adjV, sizeV;
    private View panels, p1, p2, p3, toolbar;
    private HorizontalScrollView thumbScroll, chipScroll;
    private ThumbView[] thumbs;
    private RulerView strength, adjRuler, dial;
    private final ChipView[] chips = new ChipView[EditState.N_ADJ + 1];
    private TextView degBtn;
    private final TextView[] ratioBtns = new TextView[5];
    private ImageView flipBtn;
    private final TabView[] tabs = new TabView[4];

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Ui.init(this);
        lookNames = getResources().getStringArray(R.array.looks);
        adjNames = getResources().getStringArray(R.array.adjustments);
        engine = new Engine(this::onRendered);
        setupWindow();
        setContentView(buildUi());
        setTool(PhotoView.TOOL_LOOKS);
        refresh();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    @SuppressWarnings("deprecation")
    private void handleIntent(Intent i) {
        if (i == null) return;
        Uri u = null;
        if (Intent.ACTION_SEND.equals(i.getAction())) u = i.getParcelableExtra(Intent.EXTRA_STREAM);
        else if (Intent.ACTION_VIEW.equals(i.getAction()) || Intent.ACTION_EDIT.equals(i.getAction()))
            u = i.getData();
        if (u != null) load(u);
    }

    @SuppressWarnings("deprecation")
    private void setupWindow() {
        Window w = getWindow();
        w.setStatusBarColor(Ui.BLACK);
        w.setNavigationBarColor(Ui.BLACK);
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    // ---------------------------------------------------------------- UI

    @SuppressWarnings("deprecation")
    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BLACK);
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            v.setPadding(ins.getSystemWindowInsetLeft() + Ui.px(14), ins.getSystemWindowInsetTop() + Ui.px(4),
                    ins.getSystemWindowInsetRight() + Ui.px(14), ins.getSystemWindowInsetBottom() + Ui.px(6));
            return ins;
        });

        root.addView(buildBar(), new LinearLayout.LayoutParams(-1, -2));
        root.addView(buildReadout(), lp(-1, Ui.px(30), 0, 6, 0, 8));

        photo = new PhotoView(this);
        photo.setState(st);
        photo.setTexts(lookNames, getString(R.string.open_title), getString(R.string.open_hint));
        photo.setListener(new PhotoView.Listener() {
            @Override
            public boolean onSwipeStart(int dir) {
                int n = st.look + dir;
                if (n < 0 || n >= EditState.LOOKS.length) return false;
                requestSide(n, dir, false);
                return true;
            }

            @Override
            public void onSwipeCommit(int dir) {
                commitLook();
            }

            @Override
            public void onCropChanged(boolean done) {
                if (done) commit();
                else refresh();
            }

            @Override
            public void onOpenRequest() {
                openPicker();
            }

            @Override
            public void onHoldOriginal(boolean held) {
                photo.setOriginal(held);
            }
        });
        root.addView(photo, new LinearLayout.LayoutParams(-1, 0, 1));

        FrameLayout pf = new FrameLayout(this);
        p1 = buildLooksPanel();
        p2 = buildLightPanel();
        p3 = buildCropPanel();
        pf.addView(p1, new FrameLayout.LayoutParams(-1, -2));
        pf.addView(p2, new FrameLayout.LayoutParams(-1, -2));
        pf.addView(p3, new FrameLayout.LayoutParams(-1, -2));
        panels = pf;
        root.addView(pf, new LinearLayout.LayoutParams(-1, -2));

        toolbar = buildToolbar();
        root.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));
        return root;
    }

    private View buildBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, Ui.px(6), Ui.px(4), Ui.px(4));

        ImageView open = barIcon(R.drawable.ic_open, getString(R.string.open));
        open.setOnClickListener(v -> openPicker());
        bar.addView(open, new LinearLayout.LayoutParams(Ui.px(38), Ui.px(38)));

        undoBtn = barIcon(R.drawable.ic_undo, getString(R.string.undo));
        undoBtn.setOnClickListener(v -> undo());
        bar.addView(undoBtn, lp(Ui.px(38), Ui.px(38), 10, 0, 0, 0));
        redoBtn = barIcon(R.drawable.ic_redo, getString(R.string.redo));
        redoBtn.setOnClickListener(v -> redo());
        bar.addView(redoBtn, lp(Ui.px(38), Ui.px(38), 2, 0, 0, 0));

        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));

        resetBtn = new TextView(this);
        resetBtn.setText(R.string.reset);
        resetBtn.setTextColor(Ui.INK);
        resetBtn.setTextSize(14);
        resetBtn.setPadding(Ui.px(12), Ui.px(5), Ui.px(12), Ui.px(5));
        resetBtn.setBackground(round(Ui.PANEL, 999));
        resetBtn.setOnClickListener(v -> resetAll());
        bar.addView(resetBtn);

        saveBtn = new TextView(this);
        saveBtn.setText(R.string.save);
        saveBtn.setTextSize(14);
        saveBtn.setTextColor(Ui.ACCENT);
        saveBtn.setTypeface(Ui.BOLD);
        saveBtn.setPadding(Ui.px(2), Ui.px(6), Ui.px(2), Ui.px(6));
        saveBtn.setOnClickListener(v -> save());
        bar.addView(saveBtn, lp(-2, -2, 14, 0, 0, 0));
        return bar;
    }

    private ImageView barIcon(int res, String desc) {
        ImageView b = new ImageView(this);
        b.setImageResource(res);
        b.setColorFilter(Ui.INK);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(Ui.px(8), Ui.px(8), Ui.px(8), Ui.px(8));
        b.setContentDescription(desc);
        return b;
    }

    private View buildReadout() {
        FrameLayout f = new FrameLayout(this);
        LinearLayout a = pill();
        strengthV = pillPair(a, getString(R.string.strength));
        r1 = a;

        LinearLayout b = pill();
        adjName = new TextView(this);
        adjName.setTextColor(Ui.INK);
        adjName.setTextSize(12);
        b.addView(adjName);
        adjV = monoText();
        b.addView(adjV, lp(-2, -2, 6, 0, 0, 0));
        r2 = b;

        LinearLayout c = pill();
        sizeV = monoText();
        c.addView(sizeV);
        r3 = c;

        for (View v : new View[]{r1, r2, r3})
            f.addView(v, new FrameLayout.LayoutParams(-2, -1, Gravity.CENTER));
        readout = f;
        return f;
    }

    private LinearLayout pill() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.HORIZONTAL);
        p.setGravity(Gravity.CENTER_VERTICAL);
        p.setPadding(Ui.px(12), 0, Ui.px(12), 0);
        p.setBackground(round(Ui.PILL, 999));
        return p;
    }

    private TextView pillPair(LinearLayout p, String name) {
        TextView n = new TextView(this);
        n.setText(name);
        n.setTextColor(Ui.MUTED);
        n.setTextSize(12);
        p.addView(n, lp(-2, -2, p.getChildCount() == 0 ? 0 : 12, 0, 0, 0));
        TextView v = monoText();
        p.addView(v, lp(-2, -2, 4, 0, 0, 0));
        return v;
    }

    private TextView monoText() {
        TextView v = new TextView(this);
        v.setTypeface(Ui.MONO);
        v.setTextSize(12);
        v.setTextColor(Ui.INK);
        return v;
    }

    private HorizontalScrollView hscroll(View content) {
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        h.setOverScrollMode(View.OVER_SCROLL_NEVER);
        h.setFadingEdgeLength(Ui.px(18));
        h.setHorizontalFadingEdgeEnabled(true);
        h.addView(content);
        return h;
    }

    private View buildLooksPanel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(0, Ui.px(12), 0, Ui.px(6));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        thumbs = new ThumbView[EditState.LOOKS.length];
        for (int i = 0; i < thumbs.length; i++) {
            final int look = i;
            thumbs[i] = new ThumbView(this, lookNames[i]);
            thumbs[i].setOnClickListener(v -> tapLook(look));
            row.addView(thumbs[i], lp(-2, -2, i == 0 ? 0 : 4, 0, 0, 0));
        }
        thumbScroll = hscroll(row);
        p.addView(thumbScroll, new LinearLayout.LayoutParams(-1, -2));

        strength = new RulerView(this, 0, 100, 3, 5, 25, 1, 0xFFFFFFFF, false);
        strength.setValue(100, false);
        strength.setDefault(100);
        strength.setListener(new RulerView.Listener() {
            @Override
            public void onValue(RulerView r, float v) {
                st.setStrength(v);
                refresh();
            }

            @Override
            public void onDrag(RulerView r, boolean d) {
                if (!d) commit();
            }
        });
        p.addView(strength, lp(-1, -2, 0, 14, 0, 0));
        return p;
    }

    private View buildLightPanel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(0, Ui.px(12), 0, Ui.px(6));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 1; i <= EditState.N_ADJ; i++) {
            final int k = i;
            chips[i] = new ChipView(this, EditState.ADJ_ICONS[i], adjNames[i]);
            chips[i].setOnClickListener(v -> tapChip(k));
            row.addView(chips[i]);
        }
        chipScroll = hscroll(row);
        p.addView(chipScroll, new LinearLayout.LayoutParams(-1, -2));
        adjRuler = new RulerView(this, -100, 100, 3, 5, 25, 1, 0xFFFFFFFF, true);
        adjRuler.setListener(new RulerView.Listener() {
            @Override
            public void onValue(RulerView r, float v) {
                st.adj[adjSel] = v;
                st.off[adjSel] = false;
                refresh();
            }

            @Override
            public void onDrag(RulerView r, boolean d) {
                if (!d) commit();
            }
        });
        p.addView(adjRuler, lp(-1, -2, 0, 14, 0, 0));
        return p;
    }

    private View buildCropPanel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setGravity(Gravity.CENTER_HORIZONTAL);
        p.setPadding(0, Ui.px(12), 0, Ui.px(6));

        degBtn = new TextView(this);
        degBtn.setTypeface(Ui.MONO);
        degBtn.setTextSize(12);
        degBtn.setPadding(Ui.px(8), Ui.px(2), Ui.px(8), Ui.px(2));
        degBtn.setOnClickListener(v -> {
            st.ang = 0;
            commit();
        });
        p.addView(degBtn, lp(-2, -2, 0, 0, 0, 0));

        dial = new RulerView(this, -45, 45, 8, 1, 5, 0.1f, Ui.ACCENT, true);
        dial.setFade(0.22f);
        dial.setListener(new RulerView.Listener() {
            @Override
            public void onValue(RulerView r, float v) {
                st.ang = Math.round(v * 10) / 10f;
                refresh();
            }

            @Override
            public void onDrag(RulerView r, boolean d) {
                photo.setLeveling(d);
                if (!d) commit();
            }
        });
        p.addView(dial, lp(-1, -2, 0, 4, 0, 0));

        LinearLayout ratios = new LinearLayout(this);
        ratios.setOrientation(LinearLayout.HORIZONTAL);
        ratios.setPadding(Ui.px(3), Ui.px(3), Ui.px(3), Ui.px(3));
        ratios.setBackground(round(Ui.PANEL, 10));
        for (int i = 0; i < ratioBtns.length; i++) {
            final int id = i;
            TextView t = new TextView(this);
            t.setTextSize(13);
            t.setPadding(Ui.px(10), Ui.px(6), Ui.px(10), Ui.px(6));
            t.setOnClickListener(v -> setRatio(id));
            ratioBtns[i] = t;
            ratios.addView(t, lp(-2, -2, i == 0 ? 0 : 2, 0, 0, 0));
        }
        p.addView(ratios, lp(-2, -2, 0, 10, 0, 0));

        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.HORIZONTAL);
        flipBtn = actIcon(R.drawable.ic_flip, getString(R.string.flip));
        flipBtn.setOnClickListener(v -> flip());
        acts.addView(flipBtn, lp(Ui.px(34), Ui.px(34), 0, 0, 0, 0));
        ImageView turn = actIcon(R.drawable.ic_turn, getString(R.string.turn));
        turn.setOnClickListener(v -> turn());
        acts.addView(turn, lp(Ui.px(34), Ui.px(34), 6, 0, 0, 0));
        TextView reset = new TextView(this);
        reset.setText(R.string.reset);
        reset.setTextSize(13);
        reset.setTextColor(Ui.MUTED);
        reset.setGravity(Gravity.CENTER);
        reset.setPadding(Ui.px(10), 0, Ui.px(10), 0);
        reset.setBackground(round(Ui.PANEL, 8));
        reset.setOnClickListener(v -> resetCrop());
        acts.addView(reset, lp(-2, Ui.px(34), 6, 0, 0, 0));
        p.addView(acts, lp(-2, -2, 0, 10, 0, 0));
        return p;
    }

    private ImageView actIcon(int res, String desc) {
        ImageView b = new ImageView(this);
        b.setImageResource(res);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(Ui.px(8), Ui.px(8), Ui.px(8), Ui.px(8));
        b.setBackground(round(Ui.PANEL, 8));
        b.setColorFilter(Ui.INK);
        b.setContentDescription(desc);
        return b;
    }

    private View buildToolbar() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        View line = new View(this);
        line.setBackgroundColor(Ui.white(0.1f));
        wrap.addView(line, new LinearLayout.LayoutParams(-1, Math.max(1, Ui.px(1))));
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, Ui.px(6), 0, Ui.px(4));
        int[] icons = {0, R.drawable.ic_looks, R.drawable.ic_light, R.drawable.ic_crop};
        String[] names = {"", getString(R.string.looks), getString(R.string.light), getString(R.string.crop)};
        for (int i = 1; i <= 3; i++) {
            final int t = i;
            tabs[i] = new TabView(this, icons[i], names[i]);
            tabs[i].setOnClickListener(v -> setTool(t));
            bar.addView(tabs[i], new LinearLayout.LayoutParams(0, -2, 1));
        }
        wrap.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        return wrap;
    }

    // ---------------------------------------------------------------- rendering

    /** Renders the edit again if its colours changed since the last render. */
    private void requestRender(boolean force) {
        if (preview == null || !engineReady) return;
        if (!force && lastRendered != null && lastRendered.sameColour(st)) return;
        lastRendered = st.copy();
        engine.render(Engine.MAIN, st, ++renderSeq);
    }

    /** Renders the look n (from direction dir) for a swipe or, with play, a tap that sweeps in once ready. */
    private void requestSide(int n, int dir, boolean play) {
        if (!engineReady) return;
        pendingLook = n;
        pendingDir = dir;
        EditState t = st.copy();
        t.setLook(n);
        engine.render(Engine.SIDE, t, (play ? TRANSITION : 0) | (n << 2) | (dir + 1));
    }

    private void onRendered(int slot, int token, Bitmap b) {
        if (slot == Engine.MAIN) {
            photo.setShown(b);
            return;
        }
        int n = (token & (TRANSITION - 1)) >> 2, dir = (token & 3) - 1;
        if (n != pendingLook || dir != pendingDir) return; // an older request
        EditState t = st.copy();
        t.setLook(n);
        photo.setSide(b, t.eff(EditState.VIGNETTE), dir, n);
        if ((token & TRANSITION) != 0) photo.playWipe(dir);
    }

    /** The swipe or tap went through: the pending look becomes the edit. */
    private void commitLook() {
        if (pendingLook < 0) return;
        st.setLook(pendingLook);
        pendingLook = -1;
        photo.showLookName(st.look, false);
        // The sweep's render stands in on screen until the main one replaces it.
        commit();
        requestRender(true);
    }

    // ---------------------------------------------------------------- actions

    private void setTool(int t) {
        tool = t;
        p1.setVisibility(t == 1 ? View.VISIBLE : View.GONE);
        p2.setVisibility(t == 2 ? View.VISIBLE : View.GONE);
        p3.setVisibility(t == 3 ? View.VISIBLE : View.GONE);
        r1.setVisibility(t == 1 ? View.VISIBLE : View.GONE);
        r2.setVisibility(t == 2 ? View.VISIBLE : View.GONE);
        r3.setVisibility(t == 3 ? View.VISIBLE : View.GONE);
        photo.setTool(t);
        refresh();
    }

    private void tapLook(int n) {
        if (n == st.look || preview == null) return;
        requestSide(n, n > st.look ? 1 : -1, true);
    }

    /** Tapping a chip picks it; tapping the picked one, once it has a value, switches it off and on. */
    private void tapChip(int k) {
        if (k == adjSel) {
            if (st.adj[k] != 0) {
                st.off[k] = !st.off[k];
                commit();
            }
            return;
        }
        adjSel = k;
        syncAdjRuler(true);
        refresh();
    }

    private void syncAdjRuler(boolean animate) {
        boolean one = EditState.oneSided(adjSel);
        adjRuler.setRange(one ? 0 : -100, 100, !one);
        adjRuler.setValue(st.adj[adjSel], animate);
    }

    /** The shape's aspect as width / height on this stage: 3:2 and 16:9 stand up on a tall photo. */
    private float ratioFor(int id) {
        float a = EditState.RATIOS[id];
        if (a > 1 && stageTall()) a = 1 / a;
        return a;
    }

    private boolean stageTall() {
        return preview != null && stageAspect() < 1;
    }

    /** The stage's aspect: the photo after seam carving and quarter turns. */
    private float stageAspect() {
        float a = st.carve();
        float w = SeamCarver.outW(preview.getWidth(), a), h = SeamCarver.outH(preview.getHeight(), a);
        return st.quarterOdd() ? h / w : w / h;
    }

    private void setRatio(int id) {
        if (preview == null) return;
        float[] old = photo.currentCrop();
        st.arId = id;
        st.ar = ratioFor(id);
        if (st.ar > 0) st.fitRatio(st.ar, stageAspect());
        photo.animateCropFrom(old);
        commit();
    }

    /** Mirrors the picture as seen, keeping the frame on the same part of it and the horizon level. */
    private void flip() {
        if (preview == null) return;
        st.flip = !st.flip;
        st.ang = -st.ang;
        st.cx = 1 - st.cx - st.cw;
        photo.animateFlip();
        commit();
    }

    /** Turns the picture a quarter counter-clockwise, as seen, with the frame. */
    private void turn() {
        if (preview == null) return;
        photo.prepareTurn();
        st.q += st.flip ? 1 : -1;
        if (st.ar > 0) {
            st.ar = ratioFor(st.arId);
            st.fitRatio(st.ar, stageAspect());
        } else {
            float ncx = st.cy, ncy = 1 - (st.cx + st.cw), ncw = st.ch, nch = st.cw;
            st.cx = ncx;
            st.cy = ncy;
            st.cw = ncw;
            st.ch = nch;
        }
        photo.animateTurn();
        commit();
    }

    private void resetCrop() {
        if (preview == null) return;
        float[] old = photo.currentCrop();
        boolean turned = st.q % 4 != 0;
        st.resetCrop();
        if (!turned) photo.animateCropFrom(old);
        commit();
    }

    /** Undoes every change at once (itself a step, so it can be undone). */
    private void resetAll() {
        if (preview == null) return;
        float[] old = photo.currentCrop();
        boolean turned = st.q % 4 != 0;
        st.resetAll();
        pendingLook = -1;
        if (!turned && tool == PhotoView.TOOL_CROP) photo.animateCropFrom(old);
        photo.showLookName(0, true);
        commit();
    }

    // ---------------------------------------------------------------- history

    /** Records a finished step and brings everything up to date. */
    private void commit() {
        history.commit(st);
        syncControls(true);
        refresh();
    }

    private void undo() {
        EditState s = history.undo();
        if (s != null) restore(s);
    }

    private void redo() {
        EditState s = history.redo();
        if (s != null) restore(s);
    }

    private void restore(EditState s) {
        float[] old = photo.currentCrop();
        boolean sameGeometry = s.q == st.q;
        st.set(s);
        pendingLook = -1;
        if (sameGeometry && tool == PhotoView.TOOL_CROP) photo.animateCropFrom(old);
        photo.showLookName(st.look, true);
        syncControls(true);
        refresh();
    }

    /** Moves the rulers to the state's values. */
    private void syncControls(boolean animate) {
        if (strength.getValue() != st.amt) strength.setValue(st.amt, animate);
        if (adjRuler.getValue() != st.adj[adjSel]) adjRuler.setValue(st.adj[adjSel], animate);
        if (dial.getValue() != st.ang) dial.setValue(st.ang, animate);
    }

    // ---------------------------------------------------------------- state to views

    private void refresh() {
        requestRender(false);
        boolean has = preview != null;
        readout.setVisibility(has ? View.VISIBLE : View.INVISIBLE);
        panels.setVisibility(has ? View.VISIBLE : View.GONE);
        toolbar.setVisibility(has ? View.VISIBLE : View.GONE);
        resetBtn.setVisibility(has ? View.VISIBLE : View.INVISIBLE);
        boolean edited = st.editedLooks() || st.editedLight() || st.editedCrop();
        resetBtn.setEnabled(edited);
        resetBtn.setAlpha(edited ? 1f : 0.35f);
        saveBtn.setVisibility(has ? View.VISIBLE : View.INVISIBLE);
        undoBtn.setVisibility(has ? View.VISIBLE : View.INVISIBLE);
        redoBtn.setVisibility(has ? View.VISIBLE : View.INVISIBLE);
        undoBtn.setAlpha(history.canUndo() ? 1f : 0.3f);
        undoBtn.setEnabled(history.canUndo());
        redoBtn.setAlpha(history.canRedo() ? 1f : 0.3f);
        redoBtn.setEnabled(history.canRedo());
        saveBtn.setAlpha(saving ? 0.4f : 1f);

        // Readouts
        strengthV.setText(String.valueOf(Math.round(st.amt)));
        adjName.setText(adjNames[adjSel]);
        adjV.setText(st.off[adjSel] ? getString(R.string.off) : String.valueOf(Math.round(st.adj[adjSel])));
        if (has) {
            float cvW = SeamCarver.outW(origW, st.carve()), cvH = SeamCarver.outH(origH, st.carve());
            float sw = st.quarterOdd() ? cvH : cvW, sh = st.quarterOdd() ? cvW : cvH;
            float k = Renderer.coverScale(st.ang, sw / sh);
            sizeV.setText(Math.round(st.cw * sw / k) + " × " + Math.round(st.ch * sh / k) + " px");
        }

        // Looks
        for (int i = 0; i < thumbs.length; i++) thumbs[i].setOn(st.look == i);
        if (scrolledTo != st.look) {
            scrolledTo = st.look;
            scrollIntoView(thumbScroll, thumbs[st.look]);
        }
        // Light
        for (int i = 1; i <= EditState.N_ADJ; i++) chips[i].set(adjSel == i, st.adj[i], st.off[i]);
        // Crop
        float a = Math.abs(st.ang);
        String deg = Math.abs(a - Math.round(a)) < 0.05f
                ? String.valueOf(Math.round(st.ang))
                : String.format(Locale.US, "%.1f", st.ang);
        degBtn.setText(deg + "°");
        degBtn.setTextColor(st.ang != 0 ? Ui.ACCENT : Ui.MUTED);
        String[] labels = stageTall() ? RATIO_LABELS_TALL : RATIO_LABELS;
        for (int i = 0; i < ratioBtns.length; i++) {
            boolean on = st.arId == i;
            ratioBtns[i].setText(i == 0 ? getString(R.string.free) : labels[i]);
            ratioBtns[i].setTextColor(on ? Ui.ACCENT : Ui.MUTED);
            ratioBtns[i].setBackground(on ? round(Ui.white(0.1f), 7) : null);
        }
        flipBtn.setColorFilter(st.flip ? Ui.ACCENT : Ui.INK);
        // Tools
        tabs[1].setState(tool == 1, st.editedLooks());
        tabs[2].setState(tool == 2, st.editedLight());
        tabs[3].setState(tool == 3, st.editedCrop());
        photo.invalidate();
    }

    /** Scrolls a row so that the child is in view, if it isn't. */
    private static void scrollIntoView(HorizontalScrollView h, View child) {
        if (h.getWidth() == 0) return;
        int x = h.getScrollX(), l = child.getLeft(), r = child.getRight();
        if (l < x || r > x + h.getWidth()) h.smoothScrollTo(l - (h.getWidth() - child.getWidth()) / 2, 0);
    }

    // ---------------------------------------------------------------- open & save

    @SuppressWarnings("deprecation")
    private void openPicker() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, getString(R.string.choose)), REQ_OPEN);
        } catch (Exception e) {
            toast(getString(R.string.no_picker));
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_OPEN && res == RESULT_OK && data != null && data.getData() != null) load(data.getData());
    }

    /** A decoded photo, upright, and the size of the original. */
    private static final class Decoded {
        Bitmap bitmap;
        int fullW, fullH;
    }

    private void load(final Uri uri) {
        final ContentResolver cr = getContentResolver();
        new Thread(() -> {
            try {
                final Decoded d = decode(cr, uri, PREVIEW_MAX);
                d.bitmap.setHasMipMap(true);
                final boolean ai = Metadata.looksAiGenerated(cr, uri);
                runOnUiThread(() -> {
                    opened(uri, d);
                    aiSource = ai;
                    if (ai) toast(getString(R.string.ai_found));
                });
                // The thumbnails: each look on a small square of the photo.
                Bitmap sq = squareThumb(d.bitmap, Ui.px(70));
                for (int i = 0; i < EditState.LOOKS.length; i++) {
                    EditState s = new EditState();
                    s.setLook(i);
                    final Bitmap t = Processor.apply(sq, s);
                    final int k = i;
                    runOnUiThread(() -> {
                        if (preview == d.bitmap) thumbs[k].setThumb(t);
                    });
                }
            } catch (Throwable e) {
                runOnUiThread(() -> toast(getString(R.string.cant_open)));
            }
        }).start();
    }

    private void opened(Uri uri, Decoded d) {
        source = uri;
        preview = d.bitmap;
        origW = d.fullW;
        origH = d.fullH;
        st.resetAll();
        history.reset(st);
        adjSel = EditState.EXPOSURE;
        pendingLook = -1;
        lastRendered = null;
        engineReady = false;
        for (ThumbView t : thumbs) t.setThumb(null);
        photo.setSource(preview);
        photo.showLookName(0, false);
        syncAdjRuler(false);
        syncControls(false);
        setTool(PhotoView.TOOL_LOOKS);
        engine.setSource(preview, () -> {
            engineReady = true;
            requestRender(true);
        });
    }

    private static Decoded decode(ContentResolver cr, Uri uri, int maxSide) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = cr.openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, o);
        }
        if (o.outWidth <= 0 || o.outHeight <= 0) throw new IOException("Not an image");
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream in = cr.openInputStream(uri)) {
            orientation = new ExifInterface(in).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (Exception ignored) {
        }
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / sample > maxSide * 2) sample *= 2;
        Bitmap b = null;
        while (b == null) {
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            d.inPreferredConfig = Bitmap.Config.ARGB_8888;
            try (InputStream in = cr.openInputStream(uri)) {
                b = BitmapFactory.decodeStream(in, null, d);
                if (b == null) throw new IOException("Undecodable");
            } catch (OutOfMemoryError oom) {
                if (sample >= 64) throw oom;
                sample *= 2; // try again, smaller
            }
        }
        float scale = Math.min(1f, maxSide / (float) Math.max(b.getWidth(), b.getHeight()));
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        boolean swap = false;
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_180: m.postRotate(180); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: m.postScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: m.postRotate(90); m.postScale(-1, 1); swap = true; break;
            case ExifInterface.ORIENTATION_ROTATE_90: m.postRotate(90); swap = true; break;
            case ExifInterface.ORIENTATION_TRANSVERSE: m.postRotate(-90); m.postScale(-1, 1); swap = true; break;
            case ExifInterface.ORIENTATION_ROTATE_270: m.postRotate(-90); swap = true; break;
            default: break;
        }
        if (!m.isIdentity()) {
            Bitmap t = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            if (t != b) b.recycle();
            b = t;
        }
        Decoded r = new Decoded();
        r.bitmap = b;
        r.fullW = swap ? o.outHeight : o.outWidth;
        r.fullH = swap ? o.outWidth : o.outHeight;
        return r;
    }

    private static Bitmap squareThumb(Bitmap b, int size) {
        int s = Math.min(b.getWidth(), b.getHeight());
        int x = (b.getWidth() - s) / 2, y = (b.getHeight() - s) / 2;
        Matrix m = new Matrix();
        m.setScale(size / (float) s, size / (float) s);
        return Bitmap.createBitmap(b, x, y, s, s, m, true);
    }

    private void save() {
        if (preview == null || saving) return;
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_WRITE);
            return;
        }
        saving = true;
        refresh();
        toast(getString(R.string.saving));
        final EditState s = st.copy(); // changes made while saving don't leak into this export
        final Uri src = source;
        final boolean clean = aiSource;
        final ContentResolver cr = getContentResolver();
        final File tmp = new File(getCacheDir(), "export.jpg");
        new Thread(() -> {
            boolean ok = false;
            for (int max : EXPORT_MAX) {
                try {
                    Bitmap full = decode(cr, src, max).bitmap;
                    Bitmap adjusted = Processor.apply(full, s);
                    full.recycle();
                    Bitmap carved = SeamCarver.apply(adjusted, s.carve());
                    if (carved != adjusted) {
                        adjusted.recycle();
                        adjusted = carved;
                    }
                    Bitmap out = Renderer.export(adjusted, s);
                    adjusted.recycle();
                    write(cr, out, src, clean, tmp);
                    out.recycle();
                    ok = true;
                    break;
                } catch (OutOfMemoryError oom) {
                    System.gc(); // try again, smaller
                } catch (Throwable e) {
                    break;
                }
            }
            final boolean done = ok;
            runOnUiThread(() -> {
                saving = false;
                refresh();
                toast(getString(!done ? R.string.cant_save : (clean ? R.string.saved_clean : R.string.saved)));
            });
        }).start();
    }

    /**
     * Encodes the picture, strips every metadata segment from it, and (for an ordinary photo)
     * puts back the original's capture details; then hands the file to the gallery.
     */
    private static void write(ContentResolver cr, Bitmap b, Uri original, boolean clean, File tmp)
            throws IOException {
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream(1 << 20);
        if (!b.compress(Bitmap.CompressFormat.JPEG, 95, jpeg)) throw new IOException("Encode failed");
        byte[] bytes = Metadata.stripJpeg(jpeg.toByteArray());
        try (FileOutputStream f = new FileOutputStream(tmp)) {
            f.write(bytes);
        }
        if (!clean) Metadata.copyCaptureDetails(cr, original, tmp);

        String name = "PocketEditor_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        if (Build.VERSION.SDK_INT >= 29) {
            v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Pocket Editor");
            v.put(MediaStore.Images.Media.IS_PENDING, 1);
        }
        Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IOException("No place to save");
        try (OutputStream os = cr.openOutputStream(uri); FileInputStream in = new FileInputStream(tmp)) {
            if (os == null) throw new IOException("Write failed");
            byte[] buf = new byte[64 << 10];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        } catch (IOException e) {
            cr.delete(uri, null, null);
            throw e;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
        if (Build.VERSION.SDK_INT >= 29) {
            v.clear();
            v.put(MediaStore.Images.Media.IS_PENDING, 0);
            cr.update(uri, v, null, null);
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (req == REQ_WRITE) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) save();
            else toast(getString(R.string.need_storage));
        }
    }

    // ---------------------------------------------------------------- helpers

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private static GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(Ui.dp(radiusDp));
        return g;
    }

    private static LinearLayout.LayoutParams lp(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(Ui.px(l), Ui.px(t), Ui.px(r), Ui.px(b));
        return p;
    }

    private static LinearLayout.LayoutParams lp(int w, int h, int l, int t, int r, int b, float weight) {
        LinearLayout.LayoutParams p = lp(w, h, l, t, r, b);
        p.weight = weight;
        return p;
    }
}
