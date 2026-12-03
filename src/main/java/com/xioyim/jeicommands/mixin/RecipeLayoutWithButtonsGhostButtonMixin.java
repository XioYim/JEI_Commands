package com.xioyim.jeicommands.mixin;

import com.xioyim.jeicommands.EffectStateButton;
import com.xioyim.jeicommands.GhostButtonInputHandler;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.gui.input.IUserInputHandler;
import mezz.jei.gui.input.handlers.CombinedInputHandler;
import mezz.jei.gui.recipes.RecipeLayoutWithButtons;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Adds the removal button's click handler to each recipe's input chain.
 *
 * <p>Targets {@code createUserInputHandler}, a method the record owns — not an inherited or MC
 * override — so {@code remap = false} resolves it by name at runtime. Wrapping JEI's own
 * {@code CombinedInputHandler} instead of replacing it keeps bookmark, transfer and recipe-slot
 * clicks working.
 */
@Mixin(value = RecipeLayoutWithButtons.class, remap = false)
public abstract class RecipeLayoutWithButtonsGhostButtonMixin {

    @Shadow
    public abstract IRecipeLayoutDrawable<?> recipeLayout();

    @Inject(method = "createUserInputHandler", at = @At("RETURN"), cancellable = true, remap = false)
    private void jeic$addGhostButtonHandler(CallbackInfoReturnable<IUserInputHandler> cir) {
        IUserInputHandler base = cir.getReturnValue();
        if (base == null) return;
        // 两个按钮共用这条输入链：各自只在自己的页/命中区生效，其余情况放行。
        // 药水三态按钮只在 jeed_effect_list 配方上生效（见 EffectInput 的类型判断），
        // F14 幽灵按钮只在 jar 可见的配方上有状态（stateOf == null 时放行）。
        IUserInputHandler withJeed = new CombinedInputHandler(
                "jeic-jeed-effect-button",
                EffectStateButton.inputHandler(recipeLayout()),
                base);
        cir.setReturnValue(new CombinedInputHandler(
                "jeic-ghost-button",
                new GhostButtonInputHandler(recipeLayout()),
                withJeed));
    }
}
