package com.xioyim.jeicommands;

import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.vanilla.IJeiAnvilRecipe;
import mezz.jei.api.runtime.IJeiRuntime;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Applies {@link AnvilPageConfig} to JEI: with the proxy switch on, hides only the vanilla anvil
 * recipes the "铁砧功能速查" tab already expresses (see {@link JeiAnvilInfoCategory#recipesToHide}),
 * so every recipe the quick reference cannot show stays on the original page. Client-only (JEI
 * imports) — never reference this from the common {@link Configs} table.
 *
 * <p>Hidden recipes are tracked and un-hidden again whenever the switch is turned off or the
 * runtime changes, so nothing leaks across sessions. Only recipes we hid ourselves are ever
 * un-hidden: the lookup deliberately excludes already-hidden entries, so a recipe removed by
 * another mod (KubeJS' {@code removeRecipes} uses the same {@code hideRecipes} channel) is never
 * claimed and never resurrected.</p>
 */
public final class ClientAnvilPage {

    /** Recipes this class currently has hidden. Never contains another mod's entries. */
    private static final List<IJeiAnvilRecipe> hiddenRecipes = new ArrayList<>();
    @Nullable
    private static IJeiRuntime lastRuntime;

    private ClientAnvilPage() {}

    public static void apply() {
        apply(JeiCommandsPlugin.runtime);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void apply(@Nullable IJeiRuntime runtime) {
        if (runtime == null) return;

        IRecipeManager recipeManager = runtime.getRecipeManager();

        // A new runtime owns a fresh recipe table; the old hide list is meaningless in it.
        if (runtime != lastRuntime) {
            hiddenRecipes.clear();
            lastRuntime = runtime;
        }

        if (!hiddenRecipes.isEmpty()) {
            recipeManager.unhideRecipes((RecipeType) RecipeTypes.ANVIL, (Collection) List.copyOf(hiddenRecipes));
            hiddenRecipes.clear();
        }

        if (!AnvilPageConfig.isProxy()) {
            JeiCommandsMod.LOGGER.info("[AnvilPage] mode off — full vanilla anvil page shown");
            return;
        }

        // Only currently visible recipes: already-hidden ones belong to someone else.
        List<IJeiAnvilRecipe> visible = recipeManager.createRecipeLookup(RecipeTypes.ANVIL)
                .get()
                .toList();
        List<IJeiAnvilRecipe> toHide = JeiAnvilInfoCategory.recipesToHide(visible);
        if (!toHide.isEmpty()) {
            recipeManager.hideRecipes(RecipeTypes.ANVIL, toHide);
            hiddenRecipes.addAll(toHide);
        }
        JeiCommandsMod.LOGGER.info(
                "[AnvilPage] mode on — proxied {} covered recipes, {} left on the original page",
                toHide.size(), visible.size() - toHide.size());
    }

    /** Drop the cached hide list when the runtime goes away. */
    public static void clear() {
        hiddenRecipes.clear();
        lastRuntime = null;
    }
}
