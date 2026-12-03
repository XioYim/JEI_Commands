package com.xioyim.jeicommands;

import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.recipe.category.IRecipeCategory;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.ModList;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The per-recipe removal button, drawn directly above JEI's bookmark button.
 *
 * <p>Geometry: JEI exposes {@code getRecipeBookmarkButtonArea()} in layout-relative coordinates
 * (its own {@code RecipeBookmarkButton.create} adds {@code getRect()} on top). The button here is
 * the same 13×13 box moved up by one button height plus JEI's own 2px spacing, so it stacks on top
 * of the bookmark button without touching any layout maths.
 *
 * <p>Look: 1px black frame, 1px transparent gap, 9×9 colour block, 1px transparent gap, 1px black
 * frame. The gap is left unpainted so it shows the JEI background through — filling it reads as a
 * second border. The frame is pure black regardless of state (white while hovered): it is the
 * button's chrome, and the state is already on the block. An earlier version painted the frame in
 * the state colour, which produced no visible frame at all — same colour as the block, separated by
 * a 1px gap that the eye reads as antialiasing. Recipe-level state (the wash) lives in
 * {@code RecipeGuiLayoutsGhostMixin}, not here.
 *
 * <p>Two actions, two separate cooldowns:
 * <ul>
 *   <li>left click — write the server snapshot (queue this recipe for removal, or cancel it).
 *       250 ms debounce, only against an accidental double click.</li>
 *   <li>right click — apply the queue by reloading. 3 s cooldown, because a reload rebuilds the
 *       whole recipe table.</li>
 * </ul>
 * They were one shared 3 s timer for a while, and that was a mistake: clicking to queue a change
 * immediately locked out the reload that makes it real, and locked out flipping the state back for
 * three seconds. The timer was blocking the very switching it existed to protect.
 */
public final class RecipeGhostButton {

    public static final int SIZE = 13;
    public static final int SPACING = 2;

    private static final int FRAME_NORMAL = 0xFF000000;
    private static final int FRAME_HOVER = 0xFFFFFFFF;

    // Tooltip palette. Each line gets its own colour so the five lines stay separable at a glance:
    // clickable headline yellow, label grey, state in its own colour, "after reload" gold (a
    // consequence, not a fact yet), the action line muted so it does not read as another state,
    // cooling red so it is not missed.
    private static final int C_LABEL = 0xFF9AA0A6;
    private static final int C_EFFECT = 0xFFD7A93A;
    private static final int C_HINT = 0xFF8A8F98;
    private static final int C_COOLING = 0xFFE05252;
    /** Headline line: yellow, because it is the only line that says "this thing is clickable". */
    private static final int C_CLICK = 0xFFFFD34D;

    /**
     * Right-click cooldown. Three seconds covers the reload plus the 40-tick re-inject delay.
     * The left click has <b>no</b> cooldown at all: it is a snapshot write, and every attempt to
     * debounce it (2 s in 2.9.203, 3 s shared in 2.9.204, 250 ms in 2.9.206) ended up swallowing
     * real clicks. Duplicate sends are harmless instead — the action is anchored to the press and
     * the server treats a repeated "remove" as ALREADY_REMOVED, so nothing needs throttling.
     */
    private static final long RELOAD_COOLDOWN_MS = 3000L;

    private static final Map<String, Long> reloadUntil = new HashMap<>();

    /**
     * The action decided at mouse-down, reused when the mouse comes back up.
     *
     * <p>Without this the release re-derives the state — and by then the server's answer to the
     * press may already have arrived, so the release computes the <em>opposite</em> action and
     * undoes the click the player just made. That is the "click gets reverted" effect. JEI's
     * router keeps the handler that claimed the press and calls it directly on release, so the
     * press is the only reliable moment to decide.
     */
    private static PendingPress pendingPress;
    private static final long PRESS_TTL_MS = 2000L;

    private record PendingPress(String recipeId, boolean remove, long at) {}

    private RecipeGhostButton() {}

    /** True when this client should draw the button at all. */
    public static boolean available() {
        if (!ClientGhostRecipes.canManage()) return false;
        if (!ModList.get().isLoaded("kubejs")) return false;
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.isCreative();
    }

    /** Recipe id via JEI's own path — the same one its "copy recipe id" hotkey uses. */
    public static String recipeIdOf(IRecipeLayoutDrawable<?> layout) {
        ResourceLocation id = registryNameOf(layout);
        return id == null ? null : id.toString();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ResourceLocation registryNameOf(IRecipeLayoutDrawable<?> layout) {
        try {
            IRecipeCategory category = layout.getRecipeCategory();
            Object recipe = layout.getRecipe();
            //noinspection unchecked
            return category.getRegistryName(recipe);
        } catch (Exception e) {
            return null;
        }
    }

    /** Absolute screen rectangle, one button above JEI's bookmark button. */
    public static Rect2i rectOf(IRecipeLayoutDrawable<?> layout) {
        Rect2i bookmark = layout.getRecipeBookmarkButtonArea();
        Rect2i base = layout.getRect();
        int x = base.getX() + bookmark.getX();
        int y = base.getY() + bookmark.getY() - SIZE - SPACING;
        return new Rect2i(x, y, SIZE, SIZE);
    }

    public static GhostButtonState stateOf(IRecipeLayoutDrawable<?> layout) {
        String id = recipeIdOf(layout);
        return id == null ? null : stateOf(id);
    }

    /** Same derivation, keyed by id so callers that already resolved it do not resolve it twice. */
    public static GhostButtonState stateOf(String id) {
        if (id == null) return null;

        boolean inStore = ClientGhostRecipes.hasSnapshot(id);
        boolean inPack = ClientGhostRecipes.packHasRecipe(id);

        if (inStore) {
            return inPack ? GhostButtonState.PENDING_REMOVE : GhostButtonState.REMOVED;
        }
        if (ClientGhostRecipes.isRestorePending(id)) {
            // The datapack caught up: the recipe is back, the pending mark has done its job.
            if (inPack) {
                ClientGhostRecipes.clearRestorePending(id);
                return GhostButtonState.NORMAL;
            }
            return GhostButtonState.PENDING_RESTORE;
        }
        return GhostButtonState.NORMAL;
    }

    public static void draw(GuiGraphics g, IRecipeLayoutDrawable<?> layout, int mouseX, int mouseY) {
        String id = recipeIdOf(layout);
        if (id == null) return;
        GhostButtonState state = stateOf(id);
        if (state == null) return;

        Rect2i r = rectOf(layout);
        int x = r.getX();
        int y = r.getY();
        boolean hovered = mouseX >= x && mouseX < x + SIZE && mouseY >= y && mouseY < y + SIZE;

        // The frame is always black, white while hovered. It is the button's chrome, not a state
        // readout: the 9×9 block already carries the state, and painting the frame with the same
        // colour just made a slightly bigger block with no visible frame at all. The state belongs
        // on the recipe itself (see RecipeGuiLayoutsGhostMixin), not on this box.
        int frame = hovered ? FRAME_HOVER : FRAME_NORMAL;
        g.fill(x, y, x + SIZE, y + 1, frame);                          // top
        g.fill(x, y + SIZE - 1, x + SIZE, y + SIZE, frame);             // bottom
        g.fill(x, y + 1, x + 1, y + SIZE - 1, frame);                   // left
        g.fill(x + SIZE - 1, y + 1, x + SIZE, y + SIZE - 1, frame);     // right
        g.fill(x + 2, y + 2, x + SIZE - 2, y + SIZE - 2, state.color);  // inner block

        // Cooldown is reported in the tooltip only, and only the reload one is worth reporting:
        // the toggle debounce is shorter than the time it takes to read a line.
        long reloadMs = millisLeft(reloadUntil, id);
        if (hovered) {
            g.renderComponentTooltip(Minecraft.getInstance().font, tooltip(state, reloadMs), x + SIZE + 4, y);
        }
    }

    /**
     * Five lines plus a blank: a yellow headline that says the button is clickable, what it is now,
     * what a reload would make of it, what a left click turns it into, then — after a blank line so
     * the action does not read as another state line — how to apply it.
     */
    private static List<Component> tooltip(GhostButtonState state, long reloadMs) {
        List<Component> lines = new ArrayList<>(6);
        lines.add(colored(tr("jei_commands.ghost_button.click_hint"), C_CLICK));

        lines.add(label("status_prefix").append(colored(stateName(state), state.color)));

        lines.add(label("effect_prefix").append(colored(tr(effectKey(state)), C_EFFECT)));

        GhostButtonState after = next(state);
        lines.add(label("next_prefix").append(colored(stateName(after), after.color)));

        lines.add(Component.empty());

        if (reloadMs > 0) {
            long seconds = (reloadMs + 999L) / 1000L;
            lines.add(colored(tr("jei_commands.ghost_button.cooling_line", Long.toString(seconds)), C_COOLING));
        } else {
            lines.add(colored(tr("jei_commands.ghost_button.reload_line"), C_HINT));
        }
        return lines;
    }

    /** A grey "label：" prefix; the caller appends a coloured value. */
    private static MutableComponent label(String name) {
        return tr("jei_commands.ghost_button." + name).copy()
                .withStyle(style -> style.withColor(C_LABEL));
    }

    private static MutableComponent colored(Component component, int argb) {
        return component.copy().withStyle(style -> style.withColor(argb & 0xFFFFFF));
    }

    private static Component stateName(GhostButtonState state) {
        return tr("jei_commands.ghost_button.state." + state.name().toLowerCase(Locale.ROOT));
    }

    private static String effectKey(GhostButtonState state) {
        return "jei_commands.ghost_button.effect." + state.name().toLowerCase(Locale.ROOT);
    }

    /** What a left click turns this state into. */
    public static GhostButtonState next(GhostButtonState state) {
        return switch (state) {
            case NORMAL -> GhostButtonState.PENDING_REMOVE;
            case PENDING_REMOVE -> GhostButtonState.NORMAL;
            case REMOVED -> GhostButtonState.PENDING_RESTORE;
            case PENDING_RESTORE -> GhostButtonState.REMOVED;
        };
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable(key, args);
    }

    // ---------------------------------------------------------------- clicks

    private static long millisLeft(Map<String, Long> map, String recipeId) {
        Long until = map.get(recipeId);
        if (until == null) return 0L;
        return Math.max(0L, until - Util.getMillis());
    }

    /** Drops all cooldowns — they belong to a session, same as the snapshot does. */
    public static void clearCooldowns() {
        reloadUntil.clear();
        pendingPress = null;
    }

    /**
     * Left click: queue the snapshot change. {@code simulate} is the mouse-down pass — the only
     * pass that may decide <em>what</em> the click means. The mouse-up pass replays that decision.
     */
    public static boolean toggle(IRecipeLayoutDrawable<?> layout, boolean simulate) {
        String id = recipeIdOf(layout);
        if (id == null) {
            log("toggle skipped: no recipe id on this layout");
            return false;
        }
        GhostButtonState state = stateOf(id);
        if (state == null) {
            log("toggle skipped for {}: state unresolved", id);
            return false;
        }
        long now = Util.getMillis();

        boolean remove;
        String source;
        if (simulate) {
            remove = state.clickRemoves();
            source = "decided at press";
            pendingPress = new PendingPress(id, remove, now);
        } else {
            PendingPress anchored = pendingPress;
            if (anchored != null && anchored.recipeId().equals(id) && now - anchored.at() <= PRESS_TTL_MS) {
                remove = anchored.remove();
                source = "replayed from press";
            } else {
                // No press anchor: the input did not come through the two-phase mouse path
                // (keyboard, a re-dispatch after a page rebuild). The state is all we have.
                remove = state.clickRemoves();
                source = "no press anchor, derived from state";
            }
        }

        ResourceLocation rid = ResourceLocation.tryParse(id);
        if (rid == null) {
            log("toggle aborted for {}: unparsable id", id);
            return false;
        }

        if (remove) {
            // Blue -> red: the player changed their mind before the reload. The mark has to go,
            // otherwise the state would read as "waiting for a restore" the moment the snapshot
            // entry comes back.
            ClientGhostRecipes.clearRestorePending(id);
        } else {
            // Covers both orange (cancel a pending removal) and red (restore a removed recipe):
            // the server drops the snapshot entry either way, which is exactly "undo".
            ClientGhostRecipes.markRestorePending(id);
        }

        Network.sendGhostActionToServer(new PacketGhostAction(rid, remove));
        if (simulate) {
            log("PRESS  {} state={} -> {} ({})", id, state, remove ? "remove" : "restore", source);
        } else {
            log("RELEASE {} state={} -> {} sent ({})", id, state, remove ? "remove" : "restore", source);
        }
        return true;
    }

    /** Right click: ask the server to reload, which is what makes any queued change real. */
    public static boolean requestReload(IRecipeLayoutDrawable<?> layout, boolean simulate) {
        String id = recipeIdOf(layout);
        if (id == null) return false;
        long left = millisLeft(reloadUntil, id);
        if (simulate) {
            return true;
        }
        if (left > 0) {
            log("RELEASE reload ignored for {} — {}ms cooling left", id, left);
            return true;
        }
        reloadUntil.put(id, Util.getMillis() + RELOAD_COOLDOWN_MS);
        Network.sendGhostReloadToServer();
        log("RELEASE reload {} sent (cooldown {}ms)", id, RELOAD_COOLDOWN_MS);
        return true;
    }

    /** Unconditional click log: a swallowed click with no trace was the whole problem. */
    private static void log(String format, Object... args) {
        JeiCommandsMod.LOGGER.info("[GhostButton] " + format, args);
    }
}
