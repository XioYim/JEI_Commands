package com.xioyim.jeicommands.mixin;

import com.xioyim.jeicommands.JeiArcaneAnvilInfoCategory;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.gui.recipes.RecipeGuiLogic;
import mezz.jei.gui.recipes.lookups.ILookupState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * R on a level-2+ scroll can match both Iron's scroll forge and our quick-reference tab. Keep JEI's
 * normal category ordering for everything else, but select our tab first for outputs we explicitly
 * claim.
 *
 * <p><b>Why this no longer redirects {@code IngredientLookupState.create}.</b> JEI 19.70 changed
 * that factory's fourth parameter from the public {@code IRecipeTransferManager} to the internal
 * {@code mezz.jei.common.transfer.RecipeTransferService}. The descriptor-targeted {@code @Redirect}
 * then matched nothing and mixin treated it as a fatal injection failure, so the client crashed at
 * {@code new RecipesGui(...)} — a hard crash before the main menu, not a degraded feature. Targeting
 * the new signature would only move the breakage to the next refactor, so this hook now uses members
 * that are identical in 19.51 / 19.70 / 19.76: {@code showFocus(IFocusGroup)}, the {@code state}
 * field, and {@code setState(ILookupState, boolean)}.
 *
 * <p>The category is re-pointed after {@code showFocus} built and published the new state. Mutating
 * the already-published state (instead of constructing a different one) leaves JEI's own focus
 * filtering and bookmark wiring untouched; the follow-up {@code setState} carries
 * {@code recordAction = false} so the navigation history gains exactly one entry, not two.
 */
@Mixin(value = RecipeGuiLogic.class, remap = false)
public abstract class RecipeGuiLogicMixin {

    @Shadow
    private ILookupState state;

    @Shadow
    private boolean setState(ILookupState state, boolean recordAction) {
        throw new AssertionError("shadow");
    }

    @Inject(method = "showFocus", at = @At("RETURN"), require = 1, remap = false)
    private void jeic$prioritizeArcaneAnvil(IFocusGroup focuses, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ()) return;
        if (!JeiArcaneAnvilInfoCategory.shouldPrioritizeFocus(focuses)) return;

        ILookupState current = this.state;
        if (current == null) return;

        for (IRecipeCategory<?> category : current.getRecipeCategories()) {
            if (JeiArcaneAnvilInfoCategory.RECIPE_TYPE.getUid().equals(category.getRecipeType().getUid())) {
                if (current.moveToRecipeCategory(category)) {
                    this.setState(current, false);
                }
                break;
            }
        }
    }
}
