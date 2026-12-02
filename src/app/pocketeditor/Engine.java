package app.pocketeditor;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

/**
 * Renders the preview off the main thread. Two slots: MAIN (the edit as it is) and
 * SIDE (the look a swipe or a tap is moving to). Each keeps only the latest request,
 * so a fast slider never queues up work. Results come back on the main thread.
 */
final class Engine {
    interface Callback {
        void onRendered(int slot, int token, Bitmap b);
    }

    static final int MAIN = 0, SIDE = 1;
    private static final int BUFFERS = 3;

    private final Handler worker, ui = new Handler(Looper.getMainLooper());
    private final Callback callback;
    private Processor proc;
    private int[] work, carved;
    private SeamCarver carver;
    private final Bitmap[][] buffers = new Bitmap[2][BUFFERS];
    private final int[] next = new int[2];
    private volatile int generation;

    private final EditState[] pending = new EditState[2];
    private final int[] pendingToken = new int[2];
    private final boolean[] scheduled = new boolean[2];

    Engine(Callback cb) {
        callback = cb;
        HandlerThread t = new HandlerThread("render");
        t.start();
        worker = new Handler(t.getLooper());
    }

    /** Prepares a new photo (its blurs, its buffers); calls ready on the main thread. */
    void setSource(final Bitmap b, final Runnable ready) {
        final int g = ++generation;
        worker.post(() -> {
            proc = new Processor(b);
            work = new int[proc.w * proc.h];
            carved = null;
            carver = null;
            for (int s = 0; s < 2; s++)
                for (int i = 0; i < BUFFERS; i++) buffers[s][i] = null;
            ui.post(() -> {
                if (g == generation) ready.run();
            });
        });
    }

    void render(int slot, EditState s, int token) {
        synchronized (this) {
            pending[slot] = s.copy();
            pendingToken[slot] = token;
            if (scheduled[slot]) return;
            scheduled[slot] = true;
        }
        worker.post(() -> run(slot));
    }

    private void run(int slot) {
        EditState s;
        int token;
        synchronized (this) {
            s = pending[slot];
            token = pendingToken[slot];
            pending[slot] = null;
            scheduled[slot] = false;
        }
        if (s == null || proc == null) return;
        proc.process(s, work);
        int[] px = work;
        int ow = proc.w, oh = proc.h;
        float a = s.carve();
        if (a != 0) {
            if (carver == null) carver = new SeamCarver(proc.src, proc.w, proc.h);
            if (carved == null) carved = new int[proc.w * proc.h];
            ow = SeamCarver.outW(proc.w, a);
            oh = SeamCarver.outH(proc.h, a);
            carver.carve(work, a, carved);
            px = carved;
        }
        Bitmap b = buffers[slot][next[slot]];
        if (b == null || b.getWidth() != ow || b.getHeight() != oh) {
            b = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
            b.setHasMipMap(true);
            buffers[slot][next[slot]] = b;
        }
        next[slot] = (next[slot] + 1) % BUFFERS;
        b.setPixels(px, 0, ow, 0, 0, ow, oh);
        final Bitmap done = b;
        final int g = generation;
        ui.post(() -> {
            if (g == generation) callback.onRendered(slot, token, done);
        });
    }
}
