package com.xioyim.jeicommands;

import mezz.jei.api.gui.IRecipeLayoutDrawable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.enchantment.Enchantment;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Maps a mouse position inside JEI's RecipesGui to a description lang key.
 *
 * <p>JEI has no public "right-click a recipe icon" event. javap of JEI 15.20.0.105 shows
 * {@code RecipesGui.layouts.recipeLayoutsWithButtons}, and each record exposes a public
 * {@code recipeLayout()} → {@link IRecipeLayoutDrawable} with public {@code isMouseOver} /
 * {@code getRecipe} / {@code getRecipeCategory}. No slot-coordinate maths are needed.
 *
 * <p>Everything is reflective or guarded: JEI/JEED may be absent or updated, and a failure must
 * only log — never crash the game.
 */
public final class DescEditHitTester {

    private static final String RECIPES_GUI = "mezz.jei.gui.recipes.RecipesGui";
    private static final String JEED_RECIPE = "net.mehvahdjukaar.jeed.plugin.jei.display.EffectInfoRecipe";
    private static final String JEED_CATEGORY_ID = "jeed:effect_info";

    private DescEditHitTester() {}

    public record Hit(String langKey, String initialText, Screen parent, boolean jeedEffect) {}

    /** @return the description under the cursor, or null if this click is not on an editable entry. */
    public static Hit find(Screen screen, double mouseX, double mouseY) {
        if (screen == null || !RECIPES_GUI.equals(screen.getClass().getName())) return null;
        for (IRecipeLayoutDrawable<?> layout : layouts(screen)) {
            try {
                if (!layout.isMouseOver(mouseX, mouseY)) continue;
                Object recipe = layout.getRecipe();
                var category = layout.getRecipeCategory();
                ResourceLocation uid = category.getRecipeType().getUid();

                if (uid.equals(JeiAnvilInfoCategory.RECIPE_TYPE.getUid())) {
                    if (!(recipe instanceof JeiAnvilInfoCategory.Entry entry)) continue;
                    if (!(category instanceof JeiAnvilInfoCategory anvilCategory)) continue;
                    net.minecraft.core.Holder<Enchantment> enchantment = entry.enchantment();
                    if (enchantment == null) continue;
                    // Match the label hover area used by the category's own tooltip.
                    var rect = layout.getRect();
                    if (!anvilCategory.isLabelHovered(entry, mouseX - rect.getX(), mouseY - rect.getY())) {
                        continue;
                    }
                    String key = enchantmentDescriptionKey(enchantment);
                    // 没有 .desc / .description lang 键时无可编辑文本；与药水分支一样跳过，
                    // 否则 tooltip 会显示「右键以修改文案」却打开一个 langKey=null 的编辑窗。
                    if (key == null) continue;
                    return new Hit(key, initialText(key), screen, false);
                }

                // 药水效果列表页：右键某行的图标 / 名称 = 编辑该效果的说明文本。
                // 说明文本已经搬进 tooltip，页内没有可点的文字了，这里是唯一入口。
                if (uid.equals(JeiJeedEffectListCategory.RECIPE_TYPE.getUid())
                        && recipe instanceof JeiJeedEffectListCategory.Page page
                        && category instanceof JeiJeedEffectListCategory listCategory) {
                    var rect = layout.getRect();
                    double localX = mouseX - rect.getX();
                    double localY = mouseY - rect.getY();
                    if (!listCategory.isBodyHovered(page, localX, localY)) continue;
                    String key = JeedEffectTooltipText.key(page.effect());
                    if (key == null) continue;
                    return new Hit(key, initialText(key), screen, true);
                }

                if (JEED_CATEGORY_ID.equals(uid.toString()) && recipe != null
                        && JEED_RECIPE.equals(recipe.getClass().getName())) {                    Method getEffect = recipe.getClass().getMethod("getEffect");
                    Object instance = getEffect.invoke(recipe);
                    if (!(instance instanceof MobEffectInstance effectInstance)) continue;
                    var effectHolder = effectInstance.getEffect();
                    var resKey = effectHolder.unwrapKey().orElse(null);
                    if (resKey == null) continue;
                    ResourceLocation id = resKey.location();
                    String key = "effect." + id.getNamespace() + "." + id.getPath() + ".description";
                    return new Hit(key, initialText(key), screen, true);
                }
            } catch (Exception e) {
                JeiCommandsMod.LOGGER.warn("[DescEditHitTester] Could not inspect a JEI recipe: {}", e.toString());
            }
        }
        return null;
    }

    /** All visible recipe layouts of the current JEI page (used to refresh JEED's cached text). */
    public static List<IRecipeLayoutDrawable<?>> layouts(Screen screen) {
        List<IRecipeLayoutDrawable<?>> result = new ArrayList<>();
        if (screen == null || !RECIPES_GUI.equals(screen.getClass().getName())) return result;
        try {
            Object recipeGuiLayouts = field(screen, "layouts");
            if (recipeGuiLayouts == null) return result;
            Object list = field(recipeGuiLayouts, "recipeLayoutsWithButtons");
            if (!(list instanceof List<?> entries)) return result;
            for (Object entry : entries) {
                Object layout = invoke(entry, "getRecipeLayout");
                if (layout instanceof IRecipeLayoutDrawable<?> drawable) result.add(drawable);
            }
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.warn("[DescEditHitTester] JEI layout internals changed: {}", e.toString());
        }
        return result;
    }

    /** Shares the exact key resolution with {@link JeiAnvilInfoCategory#enchantmentDescriptionKey}. */
    private static String enchantmentDescriptionKey(net.minecraft.core.Holder<Enchantment> enchantment) {
        return JeiAnvilInfoCategory.enchantmentDescriptionKey(enchantment);
    }

    private static String initialText(String key) {
        String saved = DescOverrideStore.get(key);
        if (saved != null) return saved;
        String current = LangOverrideApplier.current(key);
        if (current == null || current.equals(key)) return "";
        return Component.translatable(key).getString();
    }

    private static Object field(Object target, String name) throws Exception {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            }
        }
        return null;
    }

    private static Object invoke(Object target, String name) throws Exception {
        Method method = target.getClass().getMethod(name);
        return method.invoke(target);
    }
}
