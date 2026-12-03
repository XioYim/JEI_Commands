package com.xioyim.jeicommands;

import com.mojang.blaze3d.platform.InputConstants;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.common.input.IInternalKeyMappings;
import mezz.jei.gui.input.IUserInputHandler;
import mezz.jei.gui.input.UserInput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;

import java.util.Optional;

/**
 * Click handling for one recipe's removal button.
 *
 * <p>Inserted in front of JEI's own handler chain (see {@code RecipeLayoutWithButtonsGhostButtonMixin}).
 * It sits in front only because the button is outside every other JEI hitbox, so ordering cannot
 * steal a click; if that ever stops being true, this must move behind the bookmark handler.
 *
 * <p><b>Input types.</b> JEI's mouse pipeline is two-phase and does <em>not</em> use
 * {@code IMMEDIATE} for mice at all:
 * <ul>
 *   <li>{@code RecipesGui#mouseClicked} dispatches {@code SIMULATE} — "would you handle this?"</li>
 *   <li>{@code RecipesGui#mouseReleased} dispatches {@code EXECUTE} — "now actually do it"</li>
 * </ul>
 * {@code IMMEDIATE} only ever comes from the keyboard path. An earlier version of this handler
 * ignored {@code EXECUTE} on the assumption it was a post-unlock re-dispatch; the result was that
 * the button looked clickable, swallowed the click on {@code SIMULATE}, and then did nothing on
 * release. Both phases must be handled here.
 *
 * <p>Left button queues the snapshot change, right button triggers the reload. Both share one
 * cooldown so a double-click cannot flip the snapshot twice or stack reloads.
 */
public record GhostButtonInputHandler(IRecipeLayoutDrawable<?> layout) implements IUserInputHandler {

    @Override
    public Optional<IUserInputHandler> handleUserInput(Screen screen, UserInput input, IInternalKeyMappings keyBindings) {
        if (input.getKey().getType() != InputConstants.Type.MOUSE) return Optional.empty();
        int button = input.getKey().getValue();
        if (button != 0 && button != 1) return Optional.empty();

        if (!RecipeGhostButton.available()) return Optional.empty();
        if (RecipeGhostButton.stateOf(layout) == null) {
            // Inside the box but the recipe id cannot be resolved: the click would silently leak to
            // whatever sits underneath. Worth a line, it is indistinguishable from a broken button.
            JeiCommandsMod.LOGGER.info("[GhostButton] click on the button box but the recipe id did not resolve — click leaked");
            return Optional.empty();
        }

        Rect2i r = RecipeGhostButton.rectOf(layout);
        double mx = input.getMouseX();
        double my = input.getMouseY();
        boolean inside = mx >= r.getX() && mx < r.getX() + r.getWidth()
                && my >= r.getY() && my < r.getY() + r.getHeight();
        if (!inside) return Optional.empty();

        if (button == 1) {
            RecipeGhostButton.requestReload(layout, input.isSimulate());
        } else {
            RecipeGhostButton.toggle(layout, input.isSimulate());
        }
        return Optional.of(this);
    }
}
