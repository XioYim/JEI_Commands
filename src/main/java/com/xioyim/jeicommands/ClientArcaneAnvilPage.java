package com.xioyim.jeicommands;

import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.runtime.IJeiRuntime;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Applies {@link ArcaneAnvilPageConfig} to JEI: with the proxy switch on, hides every Iron's
 * {@code irons_spellbooks:arcane_anvil} recipe that the "奥术铁砧速查" tab already shows, so the
 * original page keeps only the recipes the quick reference cannot express. Client-only (JEI
 * imports) — never reference this from the common {@link Configs} table.
 *
 * <p>Hidden recipes are tracked and un-hidden again whenever the switch is turned off or the
 * runtime changes, so nothing leaks across sessions. Only recipes we hid ourselves are ever
 * un-hidden (other mods' hides are left alone).</p>
 */
public final class ClientArcaneAnvilPage {

    private static final String IRONS_NAMESPACE = "irons_spellbooks";
    private static final String ARCANE_ANVIL_PATH = "arcane_anvil";

    /** Recipes this class currently has hidden. Never contains another mod's entries. */
    private static final List<Object> hiddenRecipes = new ArrayList<>();
    @Nullable
    private static IJeiRuntime lastRuntime;

    private ClientArcaneAnvilPage() {}

    public static void apply() {
        apply(JeiCommandsPlugin.runtime);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void apply(@Nullable IJeiRuntime runtime) {
        if (runtime == null) return;
        if (!ModList.get().isLoaded(IRONS_NAMESPACE)) return;

        IRecipeManager recipeManager = runtime.getRecipeManager();
        Optional<RecipeType<?>> typeOpt = recipeManager.getRecipeType(
                JeiCommandsMod.rl(IRONS_NAMESPACE, ARCANE_ANVIL_PATH));
        if (typeOpt.isEmpty()) return;
        RecipeType<?> type = typeOpt.get();

        // A new runtime owns a fresh recipe table; the old hide list is meaningless in it.
        if (runtime != lastRuntime) {
            hiddenRecipes.clear();
            lastRuntime = runtime;
        }

        if (!hiddenRecipes.isEmpty()) {
            recipeManager.unhideRecipes((RecipeType) type, (Collection) List.copyOf(hiddenRecipes));
            hiddenRecipes.clear();
        }

        if (!ArcaneAnvilPageConfig.isProxy()) {
            recipeManager.unhideRecipeCategory(type);
            if (JeiArcaneAnvilInfoCategory.hasMissingRegisteredRecipes()) {
                JeiCommandsMod.LOGGER.info("[ArcaneAnvilPage] mode off — startup REMOVE still omitted recipes; restart to restore the full original page");
            } else {
                JeiCommandsMod.LOGGER.info("[ArcaneAnvilPage] mode off — original page fully shown");
            }
            return;
        }

        List<Object> covered = JeiArcaneAnvilInfoCategory.getCoveredRecipes();
        List<Object> unrenderable = JeiArcaneAnvilInfoCategory.getUnrenderableRecipes();
        List<Object> toHide = new ArrayList<>(covered.size() + unrenderable.size());
        toHide.addAll(covered);
        // Recipes whose data is incomplete cannot be drawn by JEI at all (the "该配方已崩溃" box).
        // They are shown on neither page, so leaving them on the vanilla tab only creates error
        // entries; hide them together with the covered ones.
        for (Object recipe : unrenderable) {
            if (!toHide.contains(recipe)) toHide.add(recipe);
        }
        if (!toHide.isEmpty()) {
            recipeManager.hideRecipes((RecipeType) type, (Collection) toHide);
            hiddenRecipes.addAll(toHide);
        }

        // Everything the quick reference can show is gone: hide the now-empty tab itself, which
        // reproduces the old "disable the original page" behaviour without a second switch.
        int visible = recipeManager.createRecipeLookup(type).get().toList().size();
        if (visible == 0) {
            recipeManager.hideRecipeCategory(type);
        } else {
            recipeManager.unhideRecipeCategory(type);
        }
        JeiCommandsMod.LOGGER.info("[ArcaneAnvilPage] mode {} — hid {} covered + {} broken recipes, {} left on the original page",
                ArcaneAnvilPageConfig.getMode().id, covered.size(), toHide.size() - covered.size(), visible);
    }

    /** Tooltip 用：本会话启动时是否已永久省略代理配方。 */
    public static boolean hasMissingRegisteredRecipes() {
        return JeiArcaneAnvilInfoCategory.hasMissingRegisteredRecipes();
    }

    /** Drop the cached hide list when the runtime goes away. */
    public static void clear() {
        hiddenRecipes.clear();
        lastRuntime = null;
    }
}
