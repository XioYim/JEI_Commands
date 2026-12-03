package com.xioyim.jeicommands;

/**
 * The four states the per-recipe removal button can be in.
 *
 * <p>Derived, not stored: every state is a function of two facts the client already has — whether
 * the server snapshot still lists the recipe, and whether the recipe is still in the client's
 * datapack. That is why a reload settles the colour without any extra bookkeeping. The single
 * exception is {@link #PENDING_RESTORE}, because "I asked for it back" and "it was never removed"
 * look identical from the server side once the snapshot entry is gone.
 *
 * <p>Colour semantics (user-specified): green = normal, orange = pending removal, red = removed,
 * blue = pending restore.
 */
public enum GhostButtonState {

    /** In the datapack, not in the snapshot. Craftable. */
    NORMAL(0xFF3FB950),
    /** Snapshot has it, datapack still has it: the removal script has not been reloaded yet. */
    PENDING_REMOVE(0xFFE3802A),
    /** Snapshot has it, datapack no longer does: the ghost recipe, browse-only. */
    REMOVED(0xFFD24B3E),
    /** Snapshot no longer has it, but the datapack has not caught up with the restore yet. */
    PENDING_RESTORE(0xFF3B82F6);

    public final int color;

    GhostButtonState(int color) {
        this.color = color;
    }

    /** What a click on this state asks the server to do. */
    public boolean clickRemoves() {
        return this == NORMAL || this == PENDING_RESTORE;
    }
}
