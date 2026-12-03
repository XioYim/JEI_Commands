package com.xioyim.jeicommands;

import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.vanilla.IJeiFuelingRecipe;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.registries.BuiltInRegistries;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Applies the static fuel-page curation from config/jei_fuel_hide.toml by querying JEI's own
 * already-computed fueling recipes (item + burn time) via {@code RecipeTypes.FUELING} and
 * hiding the ones that match the configured threshold or explicit item ID list.
 */
public class JeiFuelHideManager {

    private static List<IJeiFuelingRecipe> currentlyHidden = List.of();

    /** Re-applies the fuel-page filter. Safe to call repeatedly (e.g. on reload). */
    public static void apply(IJeiRuntime rt) {
        IRecipeManager manager = rt.getRecipeManager();

        if (!currentlyHidden.isEmpty()) {
            manager.unhideRecipes(RecipeTypes.FUELING, currentlyHidden);
            currentlyHidden = List.of();
        }

        int maxBurnTime = JeiFuelHideConfig.getMaxBurnTime();
        List<String> explicitIds = JeiFuelHideConfig.getItemIds();
        if (maxBurnTime <= 0 && explicitIds.isEmpty()) return;

        List<IJeiFuelingRecipe> toHide = new ArrayList<>();
        // Visible entries only. Our own previous hides were undone just above, so they're visible
        // again and get re-evaluated. Entries hidden by others (JeiFuelOverrideManager's stale
        // originals, visibility rules' hide_categories) must stay out of `currentlyHidden`, or the
        // unhide at the top of the next apply() would resurrect them.
        manager.createRecipeLookup(RecipeTypes.FUELING).get().forEach(recipe -> {
            boolean matchesThreshold = maxBurnTime > 0
                    && recipe.getBurnTime() > 0
                    && recipe.getBurnTime() <= maxBurnTime;
            boolean matchesExplicitId = !explicitIds.isEmpty() && recipe.getInputs().stream()
                    .map(ItemStack::getItem)
                    .map(BuiltInRegistries.ITEM::getKey)
                    .filter(Objects::nonNull)
                    .map(ResourceLocation::toString)
                    .anyMatch(explicitIds::contains);
            if (matchesThreshold || matchesExplicitId) toHide.add(recipe);
        });

        if (!toHide.isEmpty()) {
            manager.hideRecipes(RecipeTypes.FUELING, toHide);
            currentlyHidden = toHide;
        }

        JeiCommandsMod.LOGGER.info("[JeiFuelHide] Hid {} fuel entries from JEI", toHide.size());
    }

    /** Clears cached state when the JEI runtime goes away (world unload). */
    public static void clear() {
        currentlyHidden = List.of();
    }

    public static int getHiddenCount() {
        return currentlyHidden.size();
    }
}
