package com.xioyim.jeicommands;

import io.netty.buffer.Unpooled;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Client half: rebuilds removed recipes from the server snapshot and puts them back into JEI.
 *
 * <p>This is the only way a removed recipe can still be browsed. KubeJS deletes the datapack
 * entry, so the client's {@code RecipeManager} no longer knows the recipe and JEI never sees it —
 * nothing can be resolved from the id alone. The server keeps the serialised body and sends it
 * here; we deserialise with the same {@code RecipeSerializer} the recipe came from and hand the
 * object to {@code IRecipeManager#addRecipes}, which is a runtime API that accepts recipes after
 * the initial registration pass.
 *
 * <p>Tab visibility: JEI only lists a category while it has at least one recipe, so when KubeJS
 * removes every recipe of a type the whole tab disappears. Adding a ghost recipe back makes the
 * category non-empty again, and {@code unhideRecipeCategory} covers the case where something (this
 * mod's own proxy switches, or a previous state) hid the tab explicitly.
 */
public final class ClientGhostRecipes {

    /** Latest snapshot from the server; replaced wholesale, never merged. */
    private static volatile List<RecipeGhostStore.Ghost> pending = List.of();

    /**
     * Id index over {@link #pending}. The button asks "is this id removed?" once per recipe per
     * frame; walking a 4096-entry list there would be wasteful.
     */
    private static volatile Set<String> snapshotIds = Set.of();

    /**
     * Ids already injected in this JEI runtime. Guards against double injection when both the sync
     * packet and {@code onRuntimeAvailable} fire for the same set — JEI has no "remove recipe", so
     * a duplicate would show up as a literal duplicate entry.
     */
    private static final Set<String> appliedIds = new LinkedHashSet<>();

    /** Server-granted: this player may remove/restore recipes (OP 2 + KubeJS). Gates the button. */
    private static volatile boolean canManage = false;

    /**
     * Client-side "I asked for this one back" marks. Needed because once the snapshot entry is gone,
     * nothing on the server can distinguish "pending restore" from "was never removed"; the mark is
     * dropped as soon as the datapack shows the recipe again.
     */
    private static final Set<String> restorePending = new LinkedHashSet<>();

    /**
     * Recipe objects we injected, keyed by id. Kept so the injection can be undone: JEI has no
     * "remove recipe" call, so hiding is the only way back, and hiding needs the object.
     */
    private static final Map<String, Injected> injected = new LinkedHashMap<>();

    /**
     * One injected entry: the category it was added to and the exact object that was added.
     *
     * <p>JEI 19 types created with {@code createFromVanilla} carry {@code RecipeHolder} as their
     * recipe class. The object handed to {@code addRecipes} must therefore be the holder, not the
     * bare {@code Recipe} — JEI validates the class and throws otherwise. Custom types may still
     * expect the bare recipe, so the object is kept as-is and re-used verbatim for hide/unhide.
     */
    private record Injected(RecipeType<?> type, Object recipe) {}

    /**
     * Ids we hid ourselves because the viewer lost the gate (left creative). They must not be
     * re-adopted as "our own ghost" while hidden, and they must be unhidden when the gate returns.
     */
    private static final Set<String> suppressedIds = new LinkedHashSet<>();

    /** Last observed gate: -1 unknown, 0 closed, 1 open. Drives hide/unhide on mode switches. */
    private static int gateState = -1;

    /**
     * Ticks to wait after the client recipe table changes before re-injecting. JEI rebuilds its
     * recipe library asynchronously from that event, so injecting immediately would land in the
     * old library and be thrown away. -1 = nothing pending.
     */
    private static int staleDelay = -1;

    private ClientGhostRecipes() {}

    /**
     * Called when the client received a new recipe table (KubeJS reload, datapack change).
     * The old injections are gone with the rebuilt library, so they have to be redone.
     */
    public static void markStale() {
        staleDelay = 40;
    }

    /**
     * The viewer gate for ghost recipes themselves (not just the button): the recipe body came from
     * a privileged snapshot, and showing it to survival players means showing a recipe they cannot
     * craft — they would lay out the ingredients and watch the craft fail.
     */
    public static boolean gateOpen() {
        if (!canManage) return false;
        if (FMLEnvironment.dist != Dist.CLIENT) return false;
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.isCreative();
    }

    /** Called every client tick; cheap while idle. */
    public static void tick(IJeiRuntime runtime) {
        int gate = gateOpen() ? 1 : 0;
        if (gate != gateState) {
            int previous = gateState;
            gateState = gate;
            if (previous == 1 && gate == 0) {
                revoke(runtime);
            } else if (gate == 1 && previous == 0) {
                apply(runtime);
            }
        }

        if (staleDelay < 0) return;
        if (--staleDelay > 0) return;
        staleDelay = -1;
        appliedIds.clear();
        apply(runtime);
    }

    /** Called from the sync packet, possibly before the JEI runtime exists. */
    public static void accept(List<RecipeGhostStore.Ghost> ghosts, boolean manageAllowed) {
        pending = List.copyOf(ghosts);
        Set<String> ids = new LinkedHashSet<>(Math.max(4, ghosts.size() * 2));
        for (RecipeGhostStore.Ghost ghost : ghosts) ids.add(ghost.recipeId());
        snapshotIds = ids;
        canManage = manageAllowed;
        // Unconditional: whether the snapshot came back at all is the first question when a click
        // "does nothing", and the test log switch is off by default.
        JeiCommandsMod.LOGGER.info("[GhostRecipe] sync received — {} entry(ies), canManage={}",
                ghosts.size(), manageAllowed);
        IJeiRuntime runtime = JeiCommandsPlugin.runtime;
        if (runtime != null) {
            apply(runtime);
        } else {
            TestLogConfig.log("[GhostRecipe] snapshot stored ({} entries), waiting for JEI runtime", ghosts.size());
        }
    }

    /** Called from {@code onRuntimeAvailable} once JEI has rebuilt its recipe library. */
    public static void apply(IJeiRuntime runtime) {
        List<RecipeGhostStore.Ghost> ghosts = pending;
        if (ghosts.isEmpty()) {
            if (!appliedIds.isEmpty()) appliedIds.clear();
            TestLogConfig.log("[GhostRecipe] nothing to inject");
            return;
        }

        if (!gateOpen()) {
            // Snapshot stays in memory — the player may switch back to creative and the server
            // will not resend. Only the JEI side is withheld.
            if (!appliedIds.isEmpty()) revoke(runtime);
            TestLogConfig.log("[GhostRecipe] gated — {} removed recipe(s) withheld (needs creative + OP 2 + KubeJS)",
                    ghosts.size());
            return;
        }

        int ok = 0;
        int badBody = 0;
        int noType = 0;
        int skipped = 0;
        int adopted = 0;
        int ruleHidden = 0;
        int revived = 0;
        List<String> unresolved = new ArrayList<>();

        for (RecipeGhostStore.Ghost ghost : ghosts) {
            if (appliedIds.contains(ghost.recipeId())) continue;

            if (suppressedIds.contains(ghost.recipeId())) {
                Injected previous = injected.get(ghost.recipeId());
                // A visibility rule outranks us here too: do not resurrect something it hides.
                if (previous == null || JeiVisibilityManager.isRuleHidingRecipe(ghost.recipeId())) continue;
                try {
                    //noinspection unchecked,rawtypes
                    runtime.getRecipeManager().unhideRecipes((RecipeType) previous.type(),
                            (java.util.Collection) List.of(previous.recipe()));
                    suppressedIds.remove(ghost.recipeId());
                    appliedIds.add(ghost.recipeId());
                    revived++;
                } catch (Exception e) {
                    JeiCommandsMod.LOGGER.debug("[GhostRecipe] unhide failed for {}: {}",
                            ghost.recipeId(), e.toString());
                }
                continue;
            }

            ResourceLocation typeId = ResourceLocation.tryParse(ghost.typeId());
            if (typeId == null) {
                noType++;
                unresolved.add(ghost.typeId() + " (unparsable)");
                continue;
            }
            RecipeType<?> jeiType = resolveJeiType(runtime, typeId);
            if (jeiType == null) {
                noType++;
                unresolved.add(typeId + " (no JEI category)");
                continue;
            }

            Object recipe = deserialize(jeiType, ghost);
            if (recipe == null) {
                badBody++;
                continue;
            }

            // The script is written immediately but KubeJS only applies it on the next reload, so
            // for that window the recipe is still in JEI. Injecting now would show a duplicate.
            // Skipping also gives the logs a clean signal: a non-zero "injected" count means JEI
            // really did not have the recipe, i.e. the removal actually took effect.
            if (stillResident(runtime, jeiType, ghost.recipeId())) {
                // Two very different situations look identical from JEI's side: KubeJS has not
                // applied its script yet, or we injected this recipe ourselves in an earlier pass
                // and a later clear() (JEI library rebuild) dropped the bookkeeping. Only the
                // datapack can tell them apart — JEI's collection also holds our own copies.
                if (packStillHas(ghost.recipeId())) {
                    skipped++;
                } else {
                    // Our own ghost, found again. Re-adopt it instead of injecting a duplicate;
                    // this is what keeps the red "removed" mark alive across JEI library rebuilds.
                    appliedIds.add(ghost.recipeId());
                    adopted++;
                }
                continue;
            }

            // Gone from JEI *and* some active visibility rule wants it hidden: the rule wins. The
            // ghost would otherwise reappear on screen and look like the rule silently failed.
            if (JeiVisibilityManager.isRuleHidingRecipe(ghost.recipeId())) {
                ruleHidden++;
                continue;
            }

            try {
                //noinspection unchecked,rawtypes
                runtime.getRecipeManager().addRecipes((RecipeType) jeiType, (List) List.of(recipe));
                // A type whose every recipe was removed loses its tab; adding one back restores the
                // tab, but an explicitly hidden tab stays hidden until unhidden.
                runtime.getRecipeManager().unhideRecipeCategory(jeiType);
                appliedIds.add(ghost.recipeId());
                injected.put(ghost.recipeId(), new Injected(jeiType, recipe));
                ok++;
            } catch (Exception e) {
                badBody++;
                JeiCommandsMod.LOGGER.warn("[GhostRecipe] addRecipes failed for {}: {}",
                        ghost.recipeId(), e.toString());
            }
        }

        TestLogConfig.log("[GhostRecipe] injected {} ghost recipe(s), adopted={}, revived={}, still-present={}, rule-hidden={}, body-failed={}, no-category={}, total={}",
                ok, adopted, revived, skipped, ruleHidden, badBody, noType, ghosts.size());
        if (!unresolved.isEmpty()) {
            JeiCommandsMod.LOGGER.warn("[GhostRecipe] {} recipe(s) could not be attached to a JEI category: {}",
                    unresolved.size(), String.join(", ", unresolved));
        }
    }

    /**
     * JEI runtime is gone (resource reload, world unload). The injection record is meaningless now
     * because the recipe library was thrown away — but the snapshot itself is not: it came from the
     * server and stays valid. Keeping it is what lets {@code /reload} work, since that reload tears
     * down the runtime first and rebuilds it after, and the server does not resend on a reload.
     */
    public static void clear() {
        appliedIds.clear();
        // JEI threw its library away: our cached objects belong to the dead library, and the
        // hidden flags went with it.
        injected.clear();
        suppressedIds.clear();
    }

    /**
     * Stops showing ghost recipes without forgetting the snapshot. JEI cannot remove a recipe, so
     * the only way to take one back off the screen is to hide it — and to remember that the hiding
     * was ours, otherwise the next {@code apply} would adopt it as "a ghost we already injected".
     */
    private static void revoke(IJeiRuntime runtime) {
        int hidden = 0;
        for (Map.Entry<String, Injected> entry : injected.entrySet()) {
            Injected value = entry.getValue();
            try {
                //noinspection unchecked,rawtypes
                runtime.getRecipeManager().hideRecipes((RecipeType) value.type(),
                        (java.util.Collection) List.of(value.recipe()));
                suppressedIds.add(entry.getKey());
                hidden++;
            } catch (Exception e) {
                JeiCommandsMod.LOGGER.debug("[GhostRecipe] hide failed for {}: {}", entry.getKey(), e.toString());
            }
        }
        appliedIds.clear();
        if (hidden > 0) {
            TestLogConfig.log("[GhostRecipe] gate closed — hid {} ghost recipe(s) from view", hidden);
        }
    }

    /** Full reset, for disconnect / leaving the world: the snapshot belonged to that server. */
    public static void reset() {
        pending = List.of();
        snapshotIds = Set.of();
        appliedIds.clear();
        injected.clear();
        suppressedIds.clear();
        restorePending.clear();
        canManage = false;
        gateState = -1;
        RecipeGhostButton.clearCooldowns();
    }

    /** True when the server said this player may remove/restore recipes (OP 2 + KubeJS present). */
    public static boolean canManage() {
        return canManage;
    }

    /** True when the server snapshot currently lists this recipe as removed (or pending removal). */
    public static boolean hasSnapshot(String recipeId) {
        return recipeId != null && snapshotIds.contains(recipeId);
    }

    /** True while the client's datapack still holds the recipe (KubeJS has not reloaded yet). */
    public static boolean packHasRecipe(String recipeId) {
        return packStillHas(recipeId);
    }

    public static void markRestorePending(String recipeId) {
        if (recipeId != null) restorePending.add(recipeId);
    }

    public static boolean isRestorePending(String recipeId) {
        return recipeId != null && restorePending.contains(recipeId);
    }

    public static void clearRestorePending(String recipeId) {
        if (recipeId != null) restorePending.remove(recipeId);
    }

    /**
     * True when JEI still holds this recipe, hidden or not, compared by id (our rebuilt object is a
     * new instance so identity would never match).
     *
     * <p>{@code includeHidden()} is the important part. A plain lookup only reports the visible set,
     * so a recipe hidden by a visibility rule would look identical to a recipe KubeJS deleted — and
     * the ghost would then re-show something the rule deliberately hid. Asking the hidden set too
     * separates "rule hid it" from "it no longer exists".
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean stillResident(IJeiRuntime runtime, RecipeType<?> type, String recipeId) {
        ResourceLocation id = ResourceLocation.tryParse(recipeId);
        if (id == null) return false;
        try {
            // 1.21.1: recipes travel in RecipeHolder and Recipe itself no longer carries an id
            // (Forge used to patch getId() in; NeoForge does not). Ask the client's own recipe
            // table instead — the question is literally "does the datapack still have this id".
            var level = Minecraft.getInstance().level;
            if (level == null) return false;
            return level.getRecipeManager().byKey(id).isPresent();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.debug("[GhostRecipe] resident lookup failed for {}: {}", id, e.toString());
            return false;
        }
    }

    /**
     * True when the recipe still exists in the client's datapack ({@code RecipeManager}).
     *
     * <p>This is the only honest answer to "did KubeJS really delete it". JEI's own collection also
     * contains the copies this class injected, so asking JEI cannot separate "script not applied
     * yet" from "we already put it back". The datapack is unaffected by our injection.
     *
     * <p>Defaults to {@code true} whenever the question cannot be answered (no level, class absent
     * on a dedicated server, manager mid-reload): treating it as present only costs a retry, while
     * treating it as absent would inject a duplicate.
     */
    public static boolean packStillHas(String recipeId) {
        if (FMLEnvironment.dist != Dist.CLIENT) return true;
        try {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc.level == null) return true;
            ResourceLocation id = ResourceLocation.tryParse(recipeId);
            return id != null && mc.level.getRecipeManager().byKey(id).isPresent();
        } catch (Throwable t) {
            JeiCommandsMod.LOGGER.debug("[GhostRecipe] datapack lookup failed for {}: {}", recipeId, t.toString());
            return true;
        }
    }

    /** True for recipes this mod put back from a snapshot — the ones that need the "removed" mark. */
    public static boolean isGhost(ResourceLocation recipeId) {
        return recipeId != null && appliedIds.contains(recipeId.toString());
    }

    /**
     * JEI's category uid normally equals the vanilla recipe type id, but not always (a mod may
     * register several categories for one type, or rename the uid). The category scan is the
     * fallback that keeps those from silently losing their ghost recipes.
     */
    private static RecipeType<?> resolveJeiType(IJeiRuntime runtime, ResourceLocation typeId) {
        Optional<RecipeType<?>> direct = runtime.getRecipeManager().getRecipeType(typeId);
        if (direct.isPresent()) return direct.get();

        return runtime.getRecipeManager().createRecipeCategoryLookup().get()
                .map(category -> category.getRecipeType())
                .filter(type -> type.getUid().equals(typeId))
                .findFirst()
                .orElse(null);
    }

    /**
     * Rebuild the recipe body and shape it the way this JEI type expects it.
     *
     * <p>JEI 19's vanilla categories are {@code RecipeType<RecipeHolder<R>>}: both
     * {@code addRecipes} and {@code hideRecipes} validate against {@code getRecipeClass()} and throw
     * {@code IllegalArgumentException} if handed a bare {@code ShapedRecipe} (3.0.33实机:
     * "recipes must be an instance of class RecipeHolder. Instead got: ShapedRecipe"). Wrapping
     * with the snapshot id also restores the id lookup used by the red/green state button —
     * {@code IRecipeCategory#getRegistryName} on a vanilla category reads {@code RecipeHolder#id()}.
     * Non-holder types are left untouched.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object deserialize(RecipeType<?> type, RecipeGhostStore.Ghost ghost) {
        ResourceLocation serializerId = ResourceLocation.tryParse(ghost.serializerIdOrType());
        ResourceLocation recipeId = ResourceLocation.tryParse(ghost.recipeId());
        if (serializerId == null || recipeId == null) return null;

        RecipeSerializer<?> serializer = BuiltInRegistries.RECIPE_SERIALIZER.get(serializerId);
        if (serializer == null) {
            JeiCommandsMod.LOGGER.warn("[GhostRecipe] no serializer registered as {}", serializerId);
            return null;
        }
        // 1.21.1 moved recipe (de)serialisation onto StreamCodec, and the buffer must carry the
        // connection's registry access — the serializer resolves items/enchantments through it.
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection == null) {
            JeiCommandsMod.LOGGER.warn("[GhostRecipe] no connection yet, cannot rebuild {}", recipeId);
            return null;
        }
        try {
            RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(
                    Unpooled.wrappedBuffer(ghost.body()), connection.registryAccess());
            StreamCodec<RegistryFriendlyByteBuf, Recipe<?>> codec =
                    (StreamCodec<RegistryFriendlyByteBuf, Recipe<?>>) (StreamCodec<?, ?>)
                            ((RecipeSerializer) serializer).streamCodec();
            Recipe<?> decoded = codec.decode(buf);
            if (decoded == null) return null;
            if (RecipeHolder.class.isAssignableFrom(type.getRecipeClass())) {
                return new RecipeHolder<>(recipeId, decoded);
            }
            return decoded;
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.warn("[GhostRecipe] failed to rebuild {}: {}", recipeId, e.toString());
            return null;
        }
    }
}
