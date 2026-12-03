package com.xioyim.jeicommands.mixin;

import com.xioyim.jeicommands.GhostButtonState;
import com.xioyim.jeicommands.RecipeGhostButton;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.gui.recipes.IRecipeLayoutWithButtons;
import mezz.jei.gui.recipes.RecipeGuiLayouts;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Optional;

/**
 * Paints the per-recipe state marker: a translucent wash plus a 1px border over the whole recipe
 * rect, coloured by the same {@link GhostButtonState} the button shows.
 *
 * <p>A removed recipe browses exactly like a live one — same layout, same slots — so without a mark
 * the player will gather the ingredients, try to craft, and fail. That is why the wash exists at
 * all, and it is why the wash belongs to the recipe and not to the 13×13 button: the button is
 * chrome, the recipe is the thing whose state matters.
 *
 * <p>Colour follows the state machine one for one: no wash when normal, orange while a removal is
 * queued, red once the recipe is gone (ghost), blue while a restore is queued. The 20% alpha is
 * chosen so the slots stay readable — a mark that hides the ingredients defeats its own purpose.
 *
 * <p>Nothing else is drawn on the recipe: the corner cross was dropped because it covered part of
 * the output slot, and the tooltip was dropped because it fought JEI's own ingredient tooltips — the
 * slot under the cursor decides which text wins, so the hint disappeared exactly when the player
 * pointed at an ingredient. That wording now lives on the button, which owns its own hover area.
 *
 * <p>Hooked into {@code RecipeGuiLayouts} rather than {@code RecipesGui#render} on purpose:
 * {@code draw} is JEI's own method and keeps its name at runtime, while {@code RecipesGui#render}
 * overrides {@code Screen#render} and is renamed to a srg id, which is why a {@code remap = false}
 * injection there could not find its target.
 */
@Mixin(value = RecipeGuiLayouts.class, remap = false)
public abstract class RecipeGuiLayoutsGhostMixin {

    /** 0x33 = 20% alpha: enough to tint the whole recipe, light enough to read the slots. */
    private static final int WASH_ALPHA = 0x33;
    /** Border is full alpha — a 1px line has no room to be subtle. */
    private static final int LINE_ALPHA = 0xFF;

    /**
     * JEI 19 widened the field to the {@code IRecipeLayoutWithButtons} interface (the concrete
     * {@code RecipeLayoutWithButtons} is now a final record-like implementation created through a
     * factory, and {@code RecipeLayoutWithButtonsErrored} shares the same interface). Shadowing the
     * interface keeps this working for every implementation that reaches the list.
     */
    @Shadow
    @Final
    private List<IRecipeLayoutWithButtons<?>> recipeLayoutsWithButtons;

    @Inject(method = "draw", at = @At("RETURN"), remap = false)
    private void jeic$markRecipeState(GuiGraphics g, int mouseX, int mouseY,
                                      CallbackInfoReturnable<Optional<IRecipeLayoutDrawable<?>>> cir) {
        // Both the buttons and the washes are gated on the same permission as the feature itself.
        // Drawn at RETURN of JEI's own layout pass, so nothing JEI draws afterwards can cover them.
        if (!RecipeGhostButton.available()) return;

        for (IRecipeLayoutWithButtons<?> entry : recipeLayoutsWithButtons) {
            RecipeGhostButton.draw(g, entry.getRecipeLayout(), mouseX, mouseY);
        }

        for (IRecipeLayoutWithButtons<?> entry : recipeLayoutsWithButtons) {
            GhostButtonState state = RecipeGhostButton.stateOf(entry.getRecipeLayout());
            if (state == null || state == GhostButtonState.NORMAL) continue;

            Rect2i rect = entry.getRecipeLayout().getRectWithBorder();
            int x0 = rect.getX();
            int y0 = rect.getY();
            int x1 = x0 + rect.getWidth();
            int y1 = y0 + rect.getHeight();

            int rgb = state.color & 0xFFFFFF;
            int wash = (WASH_ALPHA << 24) | rgb;
            int line = (LINE_ALPHA << 24) | rgb;

            g.fill(x0, y0, x1, y1, wash);
            g.fill(x0, y0, x1, y0 + 1, line);
            g.fill(x0, y1 - 1, x1, y1, line);
            g.fill(x0, y0, x0 + 1, y1, line);
            g.fill(x1 - 1, y0, x1, y1, line);
        }
    }
}
