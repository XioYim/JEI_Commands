package com.xioyim.jeicommands.mixin;

import com.xioyim.jeicommands.JeiArcaneAnvilInfoCategory;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.recipe.transfer.IRecipeTransferManager;
import mezz.jei.gui.recipes.RecipeGuiLogic;
import mezz.jei.gui.recipes.lookups.ILookupState;
import mezz.jei.gui.recipes.lookups.IngredientLookupState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;

/**
 * R on a level-2+ scroll can match both Iron's scroll forge and our quick-reference tab. Keep JEI's
 * normal category ordering for everything else, but select our tab first for outputs we explicitly
 * claim. This runs before RecipeGuiLogic publishes the new state, so the GUI sees the final tab.
 */
@Mixin(value = RecipeGuiLogic.class, remap = false)
public abstract class RecipeGuiLogicMixin {

    @Redirect(
            method = "showFocus",
            at = @At(
                    value = "INVOKE",
                    target = "Lmezz/jei/gui/recipes/lookups/IngredientLookupState;create("
                            + "Lmezz/jei/api/recipe/IRecipeManager;"
                            + "Lmezz/jei/api/recipe/IFocusGroup;"
                            + "Ljava/util/List;"
                            + "Lmezz/jei/api/recipe/transfer/IRecipeTransferManager;"
                            + ")Lmezz/jei/gui/recipes/lookups/ILookupState;"
            ),
            require = 1,
            remap = false
    )
    private ILookupState createWithArcaneAnvilPriority(
            mezz.jei.api.recipe.IRecipeManager recipeManager,
            IFocusGroup focuses,
            List<IRecipeCategory<?>> recipeCategories,
            IRecipeTransferManager recipeTransferManager) {
        ILookupState state = IngredientLookupState.create(
                recipeManager, focuses, recipeCategories, recipeTransferManager);
        if (!JeiArcaneAnvilInfoCategory.shouldPrioritizeFocus(focuses)) return state;

        for (IRecipeCategory<?> category : state.getRecipeCategories()) {
            if (JeiArcaneAnvilInfoCategory.RECIPE_TYPE.getUid().equals(category.getRecipeType().getUid())) {
                state.moveToRecipeCategory(category);
                break;
            }
        }
        return state;
    }
}
