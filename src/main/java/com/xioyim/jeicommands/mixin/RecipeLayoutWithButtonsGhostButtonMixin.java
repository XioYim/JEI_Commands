package com.xioyim.jeicommands.mixin;

import com.xioyim.jeicommands.GhostButtonInputHandler;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.common.input.IInputTarget;
import mezz.jei.common.input.handlers.InputGroup;
import mezz.jei.gui.recipes.RecipeLayoutWithButtons;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Adds the removal button's click handler to each recipe's input chain.
 *
 * <p><b>Target moved in JEI 19.76.</b> {@code createUserInputHandler()} (returning
 * {@code mezz.jei.gui.input.IUserInputHandler}) was replaced by two methods returning
 * {@code mezz.jei.common.input.IInputTarget}: {@code createControlsInputHandler()} for JEI's own
 * buttons and {@code createApiInputHandler()} for third-party ones. The removal button is our own
 * control, so it belongs on the controls chain. Pointing at the old name is what killed the client
 * after JEI 19.70 — nothing matched and mixin failed the injection outright.
 *
 * <p>Wrapping JEI's handler in an {@code InputGroup} (formerly {@code CombinedInputHandler}) rather
 * than replacing it keeps bookmark, transfer and recipe-slot clicks working.
 */
@Mixin(value = RecipeLayoutWithButtons.class, remap = false)
public abstract class RecipeLayoutWithButtonsGhostButtonMixin {

    /** JEI 19 renamed the accessor from {@code recipeLayout()} to the interface's {@code getRecipeLayout()}. */
    @Shadow
    public abstract IRecipeLayoutDrawable<?> getRecipeLayout();

    @Inject(method = "createControlsInputHandler", at = @At("RETURN"), cancellable = true, remap = false)
    private void jeic$addGhostButtonHandler(CallbackInfoReturnable<IInputTarget> cir) {
        IInputTarget base = cir.getReturnValue();
        if (base == null) return;
        cir.setReturnValue(new InputGroup(
                "jeic-ghost-button",
                new GhostButtonInputHandler(getRecipeLayout()),
                base));
    }
}
