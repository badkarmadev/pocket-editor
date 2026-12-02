package app.pocketeditor;

import java.util.ArrayList;

/** Undo and redo: snapshots of the edit, the last 50 steps. */
final class History {
    private static final int MAX_STEPS = 50;
    private final ArrayList<EditState> list = new ArrayList<>();
    private int at = -1;

    /** Starts over from this state (a new photo). */
    void reset(EditState s) {
        list.clear();
        list.add(s.copy());
        at = 0;
    }

    /** Records the state if it differs from the current step; drops anything that was undone. */
    boolean commit(EditState s) {
        if (at >= 0 && list.get(at).same(s)) return false;
        while (list.size() > at + 1) list.remove(list.size() - 1);
        list.add(s.copy());
        while (list.size() > MAX_STEPS + 1) list.remove(0);
        at = list.size() - 1;
        return true;
    }

    boolean canUndo() {
        return at > 0;
    }

    boolean canRedo() {
        return at >= 0 && at < list.size() - 1;
    }

    EditState undo() {
        return canUndo() ? list.get(--at) : null;
    }

    EditState redo() {
        return canRedo() ? list.get(++at) : null;
    }
}
