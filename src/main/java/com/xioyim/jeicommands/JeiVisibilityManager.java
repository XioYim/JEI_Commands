package com.xioyim.jeicommands;

import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.core.registries.BuiltInRegistries;

import java.util.*;

public class JeiVisibilityManager {

    // ------------------------------------------------------------------ state

    /** Per-rule last evaluated condition result. null = not yet evaluated. */
    private static final Map<Integer, Boolean> lastState = new HashMap<>();

    /**
     * Server-pushed entity tags for the local player.
     * Null until the first PacketTagSync arrives (first second after world load).
     * Used as the authoritative source for 'tag' conditions in multiplayer.
     */
    private static volatile Set<String> cachedServerTags = null;

    /** Called by PacketTagSync handler on the client thread. */
    public static void receiveTagSync(Set<String> tags) {
        cachedServerTags = new HashSet<>(tags);
    }

    /**
     * Server-pushed scoreboard scores for this player, keyed by objective name.
     * Covers exactly the objectives referenced by loaded rules. Null until the first
     * PacketTagSync arrives. Missing entry = objective doesn't exist server-side = score 0.
     */
    private static volatile Map<String, Integer> cachedServerScores = null;

    /** Called by PacketTagSync handler on the client thread. */
    public static void receiveScoreSync(Map<String, Integer> scores) {
        cachedServerScores = new HashMap<>(scores);
    }

    /** Item IDs currently hidden (for clean restore on reload). */
    private static final Set<String> hiddenItemIds = new LinkedHashSet<>();

    /**
     * Resolved recipe info cached on first hide. Keyed by recipe ResourceLocation string.
     * Needed because unhideRecipes() requires the same recipe object + JEI type used to hide.
     */
    private static final Map<String, ResolvedRecipe> hiddenRecipeCache = new LinkedHashMap<>();

    /** Holds a JEI RecipeType (erased) and the recipe object to pass to hide/unhide. */
    private record ResolvedRecipe(RecipeType<?> jeiType, Object recipeObj) {}

    /**
     * Currently-hidden recipe objects per special category ID (see hide_categories), keyed
     * by category ID (e.g. "minecraft:anvil"). Recomputed from scratch on every sync so
     * overlapping rules and config reloads/removals are handled correctly.
     */
    private static final Map<String, List<?>> hiddenSpecialCache = new HashMap<>();

    // ------------------------------------------------------------------ lifecycle

    /**
     * Runtime waiting for its deferred initial hide, or null. See {@link #tickPendingInitialHide()}.
     */
    private static IJeiRuntime pendingInitialHide = null;
    private static int pendingInitialHideDelay = 0;

    /**
     * Ticks to wait after {@code onRuntimeAvailable} before hiding. Two is enough: JEI finishes
     * the whole plugin callback loop synchronously, so the next tick is already past every
     * other plugin.
     */
    private static final int INITIAL_HIDE_DELAY = 2;

    /**
     * Must NOT hide right here.
     *
     * <p>JEI calls every {@code IModPlugin#onRuntimeAvailable} in plugin-uid order, and
     * {@code jei_commands} sorts before {@code kubejs}. Hiding inside this callback makes
     * {@link #claimableIds} see items KubeJS has not removed yet: they get claimed as ours,
     * then every {@code /jeireload} re-adds them via the {@code restore-items} path, and the
     * next rule activation calls {@code addIngredientsAtRuntime} on them — which silently
     * undoes KubeJS's removal for the rest of the session. Deferring to the first client tick
     * puts the claim decision strictly after every other plugin's callback.</p>
     */
    public static void onRuntimeAvailable(IJeiRuntime rt) {
        lastState.clear();
        hiddenItemIds.clear();
        hiddenRecipeCache.clear();
        hiddenSpecialCache.clear();
        pendingInitialHide = rt;
        pendingInitialHideDelay = INITIAL_HIDE_DELAY;
        JeiCommandsMod.LOGGER.info("[JeiVisibility] onRuntimeAvailable — initial hide deferred {} tick(s), "
                + "waiting for other plugins' onRuntimeAvailable to finish", INITIAL_HIDE_DELAY);
    }

    /** True while the deferred initial hide has not run yet; condition polling must stay out. */
    public static boolean isInitialHidePending() {
        return pendingInitialHide != null;
    }

    /** Runs the deferred initial hide. Called every client tick from {@code ClientTickHandler}. */
    public static void tickPendingInitialHide() {
        if (pendingInitialHide == null) return;
        if (pendingInitialHide != JeiCommandsPlugin.runtime) {
            // Runtime replaced or torn down before we got here — drop it, the new one re-arms.
            pendingInitialHide = null;
            return;
        }
        if (--pendingInitialHideDelay > 0) return;

        IJeiRuntime rt = pendingInitialHide;
        pendingInitialHide = null;
        hideAllRules(rt);
        JeiCommandsMod.LOGGER.info("[JeiVisibility] deferred initial hide done — {} items, {} recipes hidden",
                hiddenItemIds.size(), hiddenRecipeCache.size());
    }

    public static void onRuntimeUnavailable() {
        JeiCommandsMod.LOGGER.info("[JeiVisibility] onRuntimeUnavailable — clearing state");
        pendingInitialHide = null;
        lastState.clear();
        hiddenItemIds.clear();
        hiddenRecipeCache.clear();
        hiddenSpecialCache.clear();
        cachedServerTags = null;
        cachedServerScores = null;
    }

    // ------------------------------------------------------------------ hot reload

    public static Component reload() {
        IJeiRuntime rt = JeiCommandsPlugin.runtime;
        if (rt == null) return Component.translatable("jei_commands.common.jei_not_loaded").withStyle(ChatFormatting.RED);

        // A manual /jeireload always arrives long after the plugin callback loop finished, so the
        // pending initial hide would only duplicate the work below — drop it.
        pendingInitialHide = null;

        // 1. Restore all currently hidden items and recipes.
        if (!hiddenItemIds.isEmpty()) {
            List<ItemStack> stacks = resolveItemIds(new ArrayList<>(hiddenItemIds));
            addItemsSafe(rt.getIngredientManager(), stacks, "restore-items");
        }
        hiddenRecipeCache.forEach((id, r) ->
                unhideRecipeSafe(rt.getRecipeManager(), r, "restore-recipe:" + id));
        hiddenSpecialCache.forEach((id, recipes) -> {
            JeiSpecialCategoryRegistry.Entry<?> entry = JeiSpecialCategoryRegistry.get(id);
            if (entry != null) unhideSpecialRecipes(rt.getRecipeManager(), entry, recipes);
        });

        // 2. Reset state.
        lastState.clear();
        hiddenItemIds.clear();
        hiddenRecipeCache.clear();
        hiddenSpecialCache.clear();

        // 3. Reload config and re-hide.
        JeiVisibilityConfig.load();
        hideAllRules(rt);

        Component msg = Component.translatable("jei_commands.vis.reload_done",
                JeiVisibilityConfig.getRules().size(), hiddenItemIds.size(), hiddenRecipeCache.size())
                .withStyle(ChatFormatting.GREEN);
        JeiCommandsMod.LOGGER.info("[JeiVisibility] {}", msg.getString());
        return msg;
    }

    public static int getRuleCount() {
        return JeiVisibilityConfig.getRules().size();
    }

    public static int getHiddenItemCount() {
        return hiddenItemIds.size();
    }

    public static int getHiddenRecipeCount() {
        return hiddenRecipeCache.size();
    }

    /**
     * F14：该配方是否被某条**当前生效**的可见性规则显式隐藏。
     *
     * <p>幽灵配方（已从数据包移除、只为查阅塞回 JEI）不能盖过规则：用户明确用规则藏起来的
     * 东西，不该因为「它同时也是个已移除配方」而重新出现在页面上。</p>
     */
    public static boolean isRuleHidingRecipe(String recipeId) {
        List<JeiVisibilityConfig.Rule> rules = JeiVisibilityConfig.getRules();
        for (int i = 0; i < rules.size(); i++) {
            if (Boolean.TRUE.equals(lastState.get(i))) continue;
            if (rules.get(i).recipeIds().contains(recipeId)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ status

    public static List<Component> getStatusLines(LocalPlayer player) {
        List<Component> lines = new ArrayList<>();
        IJeiRuntime rt = JeiCommandsPlugin.runtime;

        lines.add(Component.translatable("jei_commands.vis.status.header").withStyle(ChatFormatting.YELLOW));
        lines.add(Component.translatable("jei_commands.vis.status.runtime",
                rt != null
                        ? Component.literal("OK").withStyle(ChatFormatting.GREEN)
                        : Component.literal("NULL").withStyle(ChatFormatting.RED))
                .withStyle(ChatFormatting.GRAY));

        int specialCount = hiddenSpecialCache.values().stream().mapToInt(List::size).sum();
        lines.add(Component.translatable("jei_commands.vis.status.hidden",
                hiddenItemIds.size(), hiddenRecipeCache.size(), specialCount).withStyle(ChatFormatting.GRAY));

        List<JeiVisibilityConfig.Rule> rules = JeiVisibilityConfig.getRules();
        lines.add(Component.translatable("jei_commands.vis.status.rules", rules.size()).withStyle(ChatFormatting.GRAY));

        for (int i = 0; i < rules.size(); i++) {
            var rule = rules.get(i);
            boolean active = player != null && evaluate(rule.condition(), player);

            MutableComponent line = Component.literal("  [").withStyle(ChatFormatting.GRAY)
                    .append(Component.literal(String.valueOf(i)).withStyle(ChatFormatting.WHITE))
                    .append(Component.literal("] ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(rule.condition().type() + ":" + rule.condition().value()));

            if (rule.condition().type().equals("scoreboard")) {
                line.append(Component.literal(" " + rule.condition().operator() + rule.condition().score()));
            }

            line.append(Component.literal(" active=").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(String.valueOf(active)).withStyle(active ? ChatFormatting.GREEN : ChatFormatting.RED))
                    .append(Component.literal(" prev=").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(String.valueOf(lastState.get(i))))
                    .append(Component.literal(" items=").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(String.valueOf(rule.items().size())))
                    .append(Component.literal(" recipes=").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(String.valueOf(rule.recipeIds().size())))
                    .append(Component.literal(" hide_categories=").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(rule.hideCategories().toString()));

            if (player != null && rule.condition().type().equals("scoreboard")) {
                int score = getScoreboardScore(player, rule.condition());
                line.append(Component.literal(" score=").withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(String.valueOf(score))));
            }

            lines.add(line);
        }

        if (player != null) {
            Map<String, Integer> scores = cachedServerScores;
            if (scores == null || scores.isEmpty()) {
                lines.add(Component.translatable("jei_commands.vis.status.scoreboard_none", "server").withStyle(ChatFormatting.GRAY));
            } else {
                List<String> scoreEntries = new ArrayList<>();
                scores.entrySet().stream().sorted(Map.Entry.comparingByKey())
                        .forEach(e -> scoreEntries.add(e.getKey() + "=" + e.getValue()));
                lines.add(Component.translatable("jei_commands.vis.status.scoreboard", "server",
                        String.join(", ", scoreEntries)).withStyle(ChatFormatting.GRAY));
            }
        }

        return lines;
    }

    // ------------------------------------------------------------------ tick

    public static void tick(LocalPlayer player, IJeiRuntime rt) {
        // The deferred initial hide has not run yet: evaluating conditions here would claim
        // items before KubeJS removed them, which is exactly what the deferral exists to avoid.
        if (pendingInitialHide != null) return;

        List<JeiVisibilityConfig.Rule> rules = JeiVisibilityConfig.getRules();
        boolean anyChanged = false;

        for (int i = 0; i < rules.size(); i++) {
            JeiVisibilityConfig.Rule rule  = rules.get(i);
            boolean                  active = evaluate(rule.condition(), player);
            Boolean                  prev   = lastState.get(i);

            if (prev != null && prev == active) continue;
            anyChanged = true;

            String scoreDbg = rule.condition().type().equals("scoreboard")
                    ? " score=" + getScoreboardScore(player, rule.condition())
                      + " " + rule.condition().operator() + rule.condition().score()
                    : "";
            JeiCommandsMod.LOGGER.info("[JeiVisibility] Rule {} state change: {} → {} (cond={}:{}{})",
                    i, prev, active, rule.condition().type(), rule.condition().value(), scoreDbg);
            lastState.put(i, active);

            // Items
            if (!rule.items().isEmpty()) {
                if (active) {
                    // 只把本模组藏过的物品加回来。JEI 的隐藏集合不记录来源，对没被我们藏过的
                    // 物品调 addIngredientsAtRuntime 会连带撤销 KubeJS 等外部组件的隐藏。
                    List<String> mine = rule.items().stream().filter(hiddenItemIds::contains).toList();
                    if (!mine.isEmpty()) {
                        addItemsSafe(rt.getIngredientManager(), resolveItemIds(mine), "rule-" + i + "-show-items");
                        hiddenItemIds.removeAll(mine);
                    }
                } else {
                    // 只认领「隐藏前还在 JEI 里」的物品：已被 KubeJS 等移除的不登记，
                    // 之后条件满足时也不会把对方那层隐藏撤销掉。
                    List<String> claimable = claimableIds(rt.getIngredientManager(), rule.items());
                    List<ItemStack> stacks = resolveItemIds(claimable);
                    if (!stacks.isEmpty()) {
                        removeItemsSafe(rt.getIngredientManager(), stacks, "rule-" + i + "-hide-items");
                    }
                    hiddenItemIds.addAll(claimable);
                }
            }

            // Recipes
            if (!rule.recipeIds().isEmpty()) {
                if (active) unhideRuleRecipes(rt.getRecipeManager(), rule.recipeIds(), i);
                else        hideRuleRecipes(rt.getRecipeManager(), rule.recipeIds(), i);
            }
        }

        if (anyChanged) syncSpecialCategories(rt.getRecipeManager());
    }

    // ------------------------------------------------------------------ initial hide

    private static void hideAllRules(IJeiRuntime rt) {
        List<JeiVisibilityConfig.Rule> rules = JeiVisibilityConfig.getRules();
        for (int i = 0; i < rules.size(); i++) {
            JeiVisibilityConfig.Rule rule = rules.get(i);

            // Items
            List<String>    ids      = claimableIds(rt.getIngredientManager(), rule.items());
            List<ItemStack> stacks   = resolveItemIds(ids);
            if (!stacks.isEmpty()) {
                JeiCommandsMod.LOGGER.info("[JeiVisibility] Rule {} — hiding {} items", i, stacks.size());
                removeItemsSafe(rt.getIngredientManager(), stacks, "initial-rule-" + i);
                hiddenItemIds.addAll(ids);
            }

            // Recipes
            if (!rule.recipeIds().isEmpty()) {
                JeiCommandsMod.LOGGER.info("[JeiVisibility] Rule {} — hiding {} recipes", i, rule.recipeIds().size());
                hideRuleRecipes(rt.getRecipeManager(), rule.recipeIds(), i);
            }

            // Pre-set state to false so the first tick only fires on real changes.
            lastState.put(i, false);
        }

        syncSpecialCategories(rt.getRecipeManager());
    }

    // ------------------------------------------------------------------ recipe hide / unhide

    private static void hideRuleRecipes(IRecipeManager jeiMgr, List<String> ids, int ruleIdx) {
        // 与物品侧 claimableIds 同一原则：只认领「隐藏前仍可见」的配方。KubeJS 的
        // removeRecipes 走的就是 IRecipeManager.hideRecipes，与 hideRecipeSafe 同一条通道；
        // 已被它藏掉的配方如果我们也登记，条件满足时 unhide 会把对方那层一起撤销
        // （JEI 隐藏集合是平面集合，藏两次恢复一次就全没了）。
        Map<RecipeType<?>, List<Object>> visibleByType = new HashMap<>();
        int skipped = 0;
        for (String id : ids) {
            ResolvedRecipe r = resolveOrCachedRecipe(id, jeiMgr);
            if (r == null) continue;
            if (!isRecipeVisible(jeiMgr, r, visibleByType)) {
                skipped++;
                continue;
            }
            hideRecipeSafe(jeiMgr, r, "rule-" + ruleIdx + "-hide-recipe:" + id);
            hiddenRecipeCache.put(id, r);
        }
        if (skipped > 0) {
            JeiCommandsMod.LOGGER.info(
                    "[JeiVisibility] Rule {} — {} recipe(s) already hidden by another mod, left unclaimed",
                    ruleIdx, skipped);
        }
    }

    /**
     * Whether this recipe is still in JEI's visible set right now. Per-type caching keeps this to
     * one lookup per recipe type instead of one per recipe. A failed or empty lookup falls back to
     * {@code true} so a broken JEI query never disables the whole rule.
     */
    private static boolean isRecipeVisible(IRecipeManager mgr, ResolvedRecipe r,
                                           Map<RecipeType<?>, List<Object>> cache) {
        List<Object> visible = cache.computeIfAbsent(r.jeiType(), type -> {
            List<Object> collected = new ArrayList<>();
            try {
                mgr.createRecipeLookup(type).get().forEach(collected::add);
            } catch (Exception e) {
                JeiCommandsMod.LOGGER.warn("[JeiVisibility] Recipe visibility lookup failed for {}: {}",
                        type, e.toString());
            }
            return collected;
        });
        if (visible.isEmpty()) return true;
        for (Object candidate : visible) {
            if (candidate == r.recipeObj()) return true;
        }
        return false;
    }

    private static void unhideRuleRecipes(IRecipeManager jeiMgr, List<String> ids, int ruleIdx) {
        for (String id : ids) {
            // 只恢复本模组藏过的配方。缓存里没有 = 不是我们藏的（可能是 KubeJS 等外部组件隐藏的），
            // 盲调 unhideRecipes 会撤销对方的隐藏，所以这里不再回退到 resolveOrCachedRecipe。
            ResolvedRecipe r = hiddenRecipeCache.get(id);
            if (r == null) continue;
            unhideRecipeSafe(jeiMgr, r, "rule-" + ruleIdx + "-show-recipe:" + id);
            hiddenRecipeCache.remove(id);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> void hideRecipeSafe(IRecipeManager mgr, ResolvedRecipe r, String ctx) {
        try {
            mgr.hideRecipes((RecipeType<T>) r.jeiType(), List.of((T) r.recipeObj()));
            JeiCommandsMod.LOGGER.info("[JeiVisibility][{}] hideRecipe OK", ctx);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiVisibility][{}] hideRecipe FAILED: {}", ctx, e.toString());
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> void unhideRecipeSafe(IRecipeManager mgr, ResolvedRecipe r, String ctx) {
        try {
            mgr.unhideRecipes((RecipeType<T>) r.jeiType(), List.of((T) r.recipeObj()));
            JeiCommandsMod.LOGGER.info("[JeiVisibility][{}] unhideRecipe OK", ctx);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiVisibility][{}] unhideRecipe FAILED: {}", ctx, e.toString());
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> void unhideSpecialRecipes(IRecipeManager manager,
            JeiSpecialCategoryRegistry.Entry<T> entry, List<?> recipes) {
        try {
            manager.unhideRecipes(entry.type(), (List<T>) recipes);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiVisibility] Failed to restore hide_categories entry {}: {}",
                    entry.type().getUid(), e.toString());
        }
    }

    // ------------------------------------------------------------------ special categories (hide_categories)

    /**
     * Recomputes, for every category referenced by any rule's hide_categories, which of that
     * category's JEI recipes should currently be hidden (union of items from all inactive rules
     * referencing that category), diffs against what's currently hidden, and applies the delta.
     * Recomputing from scratch each time — rather than incrementally patching per rule — keeps
     * overlapping rules, reloads, and item/config removals all correct without extra bookkeeping.
     */
    private static void syncSpecialCategories(IRecipeManager manager) {
        List<JeiVisibilityConfig.Rule> rules = JeiVisibilityConfig.getRules();

        Map<String, Set<String>> itemsToHideByCategory = new HashMap<>();
        for (int i = 0; i < rules.size(); i++) {
            JeiVisibilityConfig.Rule rule = rules.get(i);
            if (rule.hideCategories().isEmpty() || rule.items().isEmpty()) continue;
            Boolean active = lastState.get(i);
            if (active != null && active) continue; // visible -> nothing to hide for this rule
            for (String categoryId : rule.hideCategories()) {
                itemsToHideByCategory.computeIfAbsent(categoryId, k -> new HashSet<>()).addAll(rule.items());
            }
        }

        Set<String> allCategoryIds = new HashSet<>(itemsToHideByCategory.keySet());
        allCategoryIds.addAll(hiddenSpecialCache.keySet());

        for (String categoryId : allCategoryIds) {
            JeiSpecialCategoryRegistry.Entry<?> entry = JeiSpecialCategoryRegistry.get(categoryId);
            if (entry == null) {
                JeiCommandsMod.LOGGER.warn("[JeiVisibility] Unsupported hide_categories entry: {}", categoryId);
                continue;
            }
            syncCategory(manager, entry, categoryId, itemsToHideByCategory.getOrDefault(categoryId, Set.of()));
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> void syncCategory(IRecipeManager manager, JeiSpecialCategoryRegistry.Entry<T> entry,
                                          String categoryId, Set<String> itemIds) {
        RecipeType<T> type = entry.type();
        List<T> shouldHide = new ArrayList<>();
        if (!itemIds.isEmpty()) {
            manager.createRecipeLookup(type).includeHidden().get().forEach(recipe -> {
                boolean matches = entry.itemsOf().apply(recipe).stream()
                        .map(ItemStack::getItem)
                        .map(BuiltInRegistries.ITEM::getKey)
                        .filter(Objects::nonNull)
                        .map(ResourceLocation::toString)
                        .anyMatch(itemIds::contains);
                if (matches) shouldHide.add(recipe);
            });
        }

        List<T> previouslyHidden = (List<T>) hiddenSpecialCache.getOrDefault(categoryId, List.of());
        try {
            if (!previouslyHidden.isEmpty()) manager.unhideRecipes(type, previouslyHidden);
            if (!shouldHide.isEmpty()) manager.hideRecipes(type, shouldHide);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiVisibility] Failed to sync hide_categories entry {}: {}", categoryId, e.toString());
            return;
        }

        if (shouldHide.isEmpty()) hiddenSpecialCache.remove(categoryId);
        else hiddenSpecialCache.put(categoryId, shouldHide);
    }

    /** Look up a recipe by ResourceLocation and map it to a JEI RecipeType via IRecipeManager. */
    private static ResolvedRecipe resolveOrCachedRecipe(String id, IRecipeManager jeiMgr) {
        ResolvedRecipe cached = hiddenRecipeCache.get(id);
        if (cached != null) return cached;

        var mc = Minecraft.getInstance();
        if (mc.level == null) { JeiCommandsMod.LOGGER.warn("[JeiVisibility] level null, can't resolve recipe: {}", id); return null; }

        ResourceLocation recipeId = ResourceLocation.tryParse(id);
        RecipeHolder<?> holder = recipeId == null ? null : mc.level.getRecipeManager().byKey(recipeId).orElse(null);
        if (holder == null) { JeiCommandsMod.LOGGER.warn("[JeiVisibility] Recipe not found: {}", id); return null; }

        Recipe<?> recipe = holder.value();
        RecipeType<?> jeiType = mapToJeiType(recipe.getType(), jeiMgr);
        if (jeiType == null) {
            JeiCommandsMod.LOGGER.warn("[JeiVisibility] No JEI RecipeType found for '{}' (MC type: {})", id, recipe.getType());
            return null;
        }
        Object jeiRecipe = jeiType.getRecipeClass().isInstance(holder) ? holder
                : jeiType.getRecipeClass().isInstance(recipe) ? recipe : null;
        if (jeiRecipe == null) {
            JeiCommandsMod.LOGGER.warn("[JeiVisibility] Recipe '{}' is not a JEI {}", id, jeiType.getRecipeClass());
            return null;
        }
        return new ResolvedRecipe(jeiType, jeiRecipe);
    }

    /**
     * Maps a MC RecipeType to the corresponding JEI RecipeType via IRecipeManager.getRecipeType().
     * Works for vanilla and third-party mod recipe types.
     * RecipeType.toString() returns the bare name (e.g. "crafting") for vanilla types;
     * mod types typically return their full ResourceLocation string (e.g. "mymod:mytype").
     */
    private static RecipeType<?> mapToJeiType(net.minecraft.world.item.crafting.RecipeType<?> mcType, IRecipeManager jeiMgr) {
        String typeStr = mcType.toString();
        // Vanilla types return bare names like "crafting"; add "minecraft:" namespace.
        ResourceLocation id = typeStr.contains(":")
                ? ResourceLocation.tryParse(typeStr)
                : ResourceLocation.tryParse("minecraft:" + typeStr);
        if (id == null) return null;
        return jeiMgr.getRecipeType(id).orElse(null);
    }

    // ------------------------------------------------------------------ item helpers

    private static void addItemsSafe(IIngredientManager mgr, List<ItemStack> stacks, String ctx) {
        try {
            mgr.addIngredientsAtRuntime(VanillaTypes.ITEM_STACK, stacks);
            JeiCommandsMod.LOGGER.info("[JeiVisibility][{}] addIngredients OK — {}", ctx, stacks.size());
        } catch (Exception e) {
            // A single misbehaving item (e.g. one whose getName()/tooltip code NPEs on an
            // NBT-less ItemStack) can abort the whole batch call. Retry one-by-one so the
            // rest of the batch still succeeds, and log exactly which item(s) are the culprit.
            JeiCommandsMod.LOGGER.warn("[JeiVisibility][{}] batch addIngredients FAILED ({}), retrying one-by-one to isolate bad item(s)", ctx, e.toString());
            int ok = 0;
            for (ItemStack stack : stacks) {
                try {
                    mgr.addIngredientsAtRuntime(VanillaTypes.ITEM_STACK, List.of(stack));
                    ok++;
                } catch (Exception itemEx) {
                    JeiCommandsMod.LOGGER.error("[JeiVisibility][{}] addIngredient FAILED for {}: {}",
                            ctx, BuiltInRegistries.ITEM.getKey(stack.getItem()), itemEx.toString());
                    reportErrorToCreativePlayer(ctx, stack, itemEx);
                }
            }
            JeiCommandsMod.LOGGER.info("[JeiVisibility][{}] addIngredients recovered — {}/{} succeeded after isolating bad item(s)",
                    ctx, ok, stacks.size());
        }
    }

    private static void removeItemsSafe(IIngredientManager mgr, List<ItemStack> stacks, String ctx) {
        try {
            mgr.removeIngredientsAtRuntime(VanillaTypes.ITEM_STACK, stacks);
            JeiCommandsMod.LOGGER.info("[JeiVisibility][{}] removeIngredients OK — {}", ctx, stacks.size());
        } catch (Exception e) {
            // Same isolation strategy as addItemsSafe — see comment there.
            JeiCommandsMod.LOGGER.warn("[JeiVisibility][{}] batch removeIngredients FAILED ({}), retrying one-by-one to isolate bad item(s)", ctx, e.toString());
            int ok = 0;
            for (ItemStack stack : stacks) {
                try {
                    mgr.removeIngredientsAtRuntime(VanillaTypes.ITEM_STACK, List.of(stack));
                    ok++;
                } catch (Exception itemEx) {
                    JeiCommandsMod.LOGGER.error("[JeiVisibility][{}] removeIngredient FAILED for {}: {}",
                            ctx, BuiltInRegistries.ITEM.getKey(stack.getItem()), itemEx.toString());
                    reportErrorToCreativePlayer(ctx, stack, itemEx);
                }
            }
            JeiCommandsMod.LOGGER.info("[JeiVisibility][{}] removeIngredients recovered — {}/{} succeeded after isolating bad item(s)",
                    ctx, ok, stacks.size());
        }
    }

    /**
     * Reports a per-item hide/show failure to chat, but only if the local player is in
     * creative mode (matches the mod's existing "extra debug info only in creative" convention).
     * Each piece (item id, error message, throw-site class:line) is its own click-to-copy segment.
     */
    private static void reportErrorToCreativePlayer(String ctx, ItemStack stack, Exception itemEx) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || !player.isCreative()) return;

        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String itemIdStr = itemId != null ? itemId.toString() : "unknown";
        String errorMsg = itemEx.toString();
        StackTraceElement[] trace = itemEx.getStackTrace();
        String lineInfo = trace.length > 0
                ? trace[0].getClassName() + ":" + trace[0].getLineNumber()
                : "unknown";

        player.sendSystemMessage(Component.translatable("jei_commands.error_report.prefix").withStyle(ChatFormatting.RED)
                .append(Component.literal("(" + ctx + ")").withStyle(ChatFormatting.GRAY)));
        player.sendSystemMessage(Component.translatable("jei_commands.error_report.item_label").withStyle(ChatFormatting.GRAY)
                .append(copyable(itemIdStr, ChatFormatting.YELLOW)));
        player.sendSystemMessage(Component.translatable("jei_commands.error_report.error_label").withStyle(ChatFormatting.GRAY)
                .append(copyable(errorMsg, ChatFormatting.AQUA)));
        player.sendSystemMessage(Component.translatable("jei_commands.error_report.line_label").withStyle(ChatFormatting.GRAY)
                .append(copyable(lineInfo, ChatFormatting.LIGHT_PURPLE)));
    }

    /** A chat text segment that copies its own text to the clipboard when clicked. */
    private static MutableComponent copyable(String text, ChatFormatting color) {
        return Component.literal(text).withStyle(style -> style
                .withColor(color)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, text))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.translatable("jei_commands.common.click_to_copy").withStyle(ChatFormatting.YELLOW))));
    }

    // ------------------------------------------------------------------ condition evaluation

    /** Public accessor for tooltip display — evaluates whether a rule's condition currently holds for the player. */
    public static boolean isActive(JeiVisibilityConfig.Condition cond, LocalPlayer player) {
        return evaluate(cond, player);
    }

    private static boolean evaluate(JeiVisibilityConfig.Condition cond, LocalPlayer player) {
        return switch (cond.type()) {
            case "tag" -> {
                // Authoritative tags pushed by the (integrated or dedicated) server.
                // Null for the first second after connecting; treat as empty.
                Set<String> cached = cachedServerTags;
                yield cached != null && cached.contains(cond.value());
            }
            case "scoreboard" -> {
                // Authoritative scores pushed by the server. Missing entry = score 0.
                int score = getScoreboardScore(player, cond);
                yield switch (cond.operator()) {
                    case ">=" -> score >= cond.score();
                    case ">"  -> score >  cond.score();
                    case "==" -> score == cond.score();
                    case "<"  -> score <  cond.score();
                    case "<=" -> score <= cond.score();
                    default   -> false;
                };
            }
            default -> { JeiCommandsMod.LOGGER.warn("[JeiVisibility] Unknown condition type: {}", cond.type()); yield false; }
        };
    }

    /** Server-synced score for status display/tooltip (missing entry = 0). */
    static int getScoreboardScore(LocalPlayer player, JeiVisibilityConfig.Condition cond) {
        Map<String, Integer> scores = cachedServerScores;
        if (scores == null) return 0;
        return scores.getOrDefault(cond.value(), 0);
    }

    // ------------------------------------------------------------------ item resolution

    /**
     * Some modded items are unsafe to represent with a bare NBT-less {@code new ItemStack(item)} —
     * their JEI subtype interpreter (or getName/tooltip code) assumes NBT is always present and
     * NPEs on the "empty" instance JEI/we construct for hide/show calls. For those items we call a
     * known-safe static factory method via reflection instead. Falls back to a bare stack if the
     * class/method isn't found (e.g. the mod isn't installed) — never throws.
     *
     * item id -> { fully qualified class name, public static no-arg ItemStack-returning method name }
     */
    private static final Map<String, String[]> SAFE_STACK_FACTORY = Map.of(
            "kitchenkarrot:cocktail", new String[]{"io.github.tt432.kitchenkarrot.item.CocktailItem", "unknownCocktail"}
    );

    private static ItemStack safeStackFor(String id, net.minecraft.world.item.Item item) {
        String[] factory = SAFE_STACK_FACTORY.get(id);
        if (factory != null) {
            try {
                Class<?> clazz = Class.forName(factory[0]);
                Object result = clazz.getMethod(factory[1]).invoke(null);
                if (result instanceof ItemStack stack) return stack;
            } catch (Exception e) {
                JeiCommandsMod.LOGGER.warn("[JeiVisibility] safe-stack factory {}#{} failed for {}, falling back to bare stack: {}",
                        factory[0], factory[1], id, e.toString());
            }
        }
        return new ItemStack(item);
    }

    private static List<ItemStack> resolveItemIds(List<String> ids) {
        List<ItemStack> result = new ArrayList<>();
        for (String id : ids) {
            // 物品注册表带默认值：未注册的 id 拿到的是 air 而不是 null。air 交给 JEI 会刷
            // 「invalid Ingredient: air」错误栈（示例规则的 examplemod:example_item 就是这样），一律跳过。
            ResourceLocation rl = ResourceLocation.tryParse(id);
            var item = rl == null || !BuiltInRegistries.ITEM.containsKey(rl) ? null : BuiltInRegistries.ITEM.get(rl);
            if (item == null || item == Items.AIR) {
                JeiCommandsMod.LOGGER.warn("[JeiVisibility] Item not found: {}", id);
                continue;
            }
            ItemStack stack = safeStackFor(id, item);
            if (!stack.isEmpty()) result.add(stack);
        }
        return result;
    }

    /**
     * 只返回「隐藏前仍在 JEI 里」的 id。JEI 的隐藏集合不记录来源，「我们调过隐藏」不等于
     * 「我们藏的」：隐藏前就已经不在的物品是 KubeJS 等外部组件移除的，登记成本模组所有会导致
     * 条件转为满足时把对方那层隐藏一起撤销。这也是 KubeJS 共存契约第一条的实现落点。
     */
    private static List<String> claimableIds(IIngredientManager mgr, List<String> ids) {
        Set<net.minecraft.world.item.Item> visible = new HashSet<>();
        try {
            for (ItemStack stack : mgr.getAllItemStacks()) {
                if (!stack.isEmpty()) visible.add(stack.getItem());
            }
        } catch (Throwable t) {
            // 拿不到可见性时保持既有行为，不因查询失败就把整条规则作废。
            return ids;
        }
        if (visible.isEmpty()) return ids;

        List<String> claimable = new ArrayList<>();
        for (String id : ids) {
            List<ItemStack> one = resolveItemIds(List.of(id));
            if (!one.isEmpty() && visible.contains(one.get(0).getItem())) claimable.add(id);
        }
        return claimable;
    }
}
