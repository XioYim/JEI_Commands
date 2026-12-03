package com.xioyim.jeicommands;

import com.mojang.blaze3d.platform.InputConstants;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.common.input.IInputTarget;
import mezz.jei.common.input.IInternalKeyMappings;
import mezz.jei.common.input.UserInput;
import mezz.jei.common.input.interaction.IInputInteraction;
import mezz.jei.common.input.interaction.ReleaseInsideBounds;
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
 * <p><b>Input model changed in JEI 19.76.</b> The old {@code IUserInputHandler} contract
 * ({@code handleUserInput} called twice with {@code SIMULATE} then {@code EXECUTE}) no longer
 * exists. It was replaced by {@code IInputTarget.beginInput}, which is asked once on press and
 * answers with an {@code IInputInteraction} that JEI completes on release:
 * <ul>
 *   <li>press → {@code beginInput} returns non-empty and the click is claimed by JEI;</li>
 *   <li>release → {@code complete(UserInput)} runs the action.</li>
 * </ul>
 * The claim-on-press rule is the structural fix for the exact bug the old comment described — the
 * handler used to swallow {@code SIMULATE} and then do nothing on {@code EXECUTE}. Here a press
 * that returns non-empty is guaranteed to get its {@code complete} call.
 *
 * <p>{@link ReleaseInsideBounds} adds the one thing the raw contract lacks: if the player presses
 * the button, drags away and releases outside, the interaction is cancelled instead of firing.
 *
 * <p>Left button queues the snapshot change, right button triggers the reload. Both share one
 * cooldown so a double-click cannot flip the snapshot twice or stack reloads.
 */
public record GhostButtonInputHandler(IRecipeLayoutDrawable<?> layout) implements IInputTarget {

    @Override
    public Optional<IInputInteraction> beginInput(Screen screen, UserInput input, IInternalKeyMappings keyBindings) {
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
        if (!inside(r, input.getMouseX(), input.getMouseY())) return Optional.empty();

        // beginInput is only reached on press, so the action is deferred to complete() and never
        // runs twice. `simulate = false` because nothing is predicted here.
        IInputInteraction action = release -> {
            if (button == 1) {
                RecipeGhostButton.requestReload(layout, false);
            } else {
                RecipeGhostButton.toggle(layout, false);
            }
        };
        return Optional.of(new ReleaseInsideBounds(action, (mx, my) -> inside(r, mx, my)));
    }

    private static boolean inside(Rect2i r, double mx, double my) {
        return mx >= r.getX() && mx < r.getX() + r.getWidth()
                && my >= r.getY() && my < r.getY() + r.getHeight();
    }
}
