package com.xioyim.jeicommands;

import mezz.jei.api.gui.IRecipeLayoutDrawable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Right-click a JEI description to edit it. Pure client, no gameplay / network changes.
 *
 * <p>Registered as its own subscriber so the pre-existing creative-only
 * {@link ClientTabInfoHandler} keeps working on category tabs. Both handlers listen to the same
 * event; this one only cancels when a known editable description was actually under the cursor.</p>
 *
 * <p>JEED 2.3.4 (NeoForge 1.21.1) reflective contract — javap-verified 2026-11-27:
 * {@code net.mehvahdjukaar.jeed.plugin.jei.display.EffectInfoRecipe} extends
 * {@code net.mehvahdjukaar.jeed.common.EffectInfo}; {@code create(Holder<MobEffect>)} returns a
 * {@code List<EffectInfoRecipe>}; {@code getEffect()} returns {@code MobEffectInstance}; the cached
 * {@code description} field is {@code List<FormattedText>} on {@code common.EffectInfo}.
 * There is no {@code EffectWindowEntry} class in this version.</p>
 */
@EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, value = Dist.CLIENT)
public final class DescEditHandler {

    private static final int RIGHT_BUTTON = 1;
    private static final String RECIPES_GUI = "mezz.jei.gui.recipes.RecipesGui";
    private static final String EFFECT_RECIPE_CLASS =
            "net.mehvahdjukaar.jeed.plugin.jei.display.EffectInfoRecipe";
    private static final String EFFECT_INFO_CLASS =
            "net.mehvahdjukaar.jeed.common.EffectInfo";

    private static Class<?> effectRecipeClass;
    private static Method createRecipes;
    private static Method getEffect;
    private static Field descriptionField;
    private static boolean jeedProbeDone;

    private DescEditHandler() {}

    @SubscribeEvent
    public static void onMouseButtonPressed(ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getButton() != RIGHT_BUTTON) return;
        Screen screen = event.getScreen();
        if (screen == null || !RECIPES_GUI.equals(screen.getClass().getName())) return;

        DescEditHitTester.Hit hit = DescEditHitTester.find(screen, event.getMouseX(), event.getMouseY());
        if (hit == null) return;

        event.setCanceled(true);
        Minecraft.getInstance().setScreen(new DescriptionEditScreen(hit.langKey(), hit.initialText(), screen));
    }

    /**
     * JEED parses the description into cached {@code FormattedText} lines when its recipe is built,
     * so writing the lang map alone is not enough on that page. Re-run JEED's own
     * {@code EffectInfoRecipe.create(holder)} and copy the freshly parsed description into every
     * visible recipe for that effect. All access is reflective so the mod works without JEED.
     */
    public static void refreshJeedDescriptions(Screen jeiScreen, String langKey) {
        if (langKey == null || !langKey.startsWith("effect.") || !langKey.endsWith(".description")) return;
        if (!probeJeed()) return;

        try {
            List<Object> targets = new ArrayList<>();
            Holder<MobEffect> effectHolder = null;
            for (IRecipeLayoutDrawable<?> layout : DescEditHitTester.layouts(jeiScreen)) {
                Object recipe = layout.getRecipe();
                if (recipe == null || !effectRecipeClass.isInstance(recipe)) continue;
                Object instance = getEffect.invoke(recipe);
                if (!(instance instanceof MobEffectInstance effectInstance)) continue;
                Holder<MobEffect> holder = effectInstance.getEffect();
                var key = holder.unwrapKey().orElse(null);
                if (key == null) continue;
                String lang = "effect." + key.location().getNamespace() + "." + key.location().getPath() + ".description";
                if (!lang.equals(langKey)) continue;
                if (!targets.contains(recipe)) targets.add(recipe);
                if (effectHolder == null) effectHolder = holder;
            }
            if (targets.isEmpty() || effectHolder == null) return;

            Object fresh = createRecipes.invoke(null, effectHolder);
            if (!(fresh instanceof List<?> freshList) || freshList.isEmpty()) return;
            for (int i = 0; i < targets.size(); i++) {
                Object cachedLines = descriptionField.get(freshList.get(Math.min(i, freshList.size() - 1)));
                descriptionField.set(targets.get(i), cachedLines); // final instance field: javap-verified writable
            }
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.warn("[DescEditHandler] JEED description refresh failed (reopen JEI to see it): {}", e.toString());
        }
    }

    private static boolean probeJeed() {
        if (jeedProbeDone) return effectRecipeClass != null;
        jeedProbeDone = true;
        try {
            effectRecipeClass = Class.forName(EFFECT_RECIPE_CLASS);
            createRecipes = effectRecipeClass.getMethod("create", Holder.class);
            getEffect = effectRecipeClass.getMethod("getEffect"); // inherited from EffectInfo, returns MobEffectInstance
            descriptionField = Class.forName(EFFECT_INFO_CLASS).getDeclaredField("description");
            descriptionField.setAccessible(true);
            return true;
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.debug("[DescEditHandler] JEED not available for description refresh: {}", e.toString());
            effectRecipeClass = null;
            return false;
        }
    }
}
