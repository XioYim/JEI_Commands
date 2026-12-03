package com.xioyim.jeicommands;

import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IFocusFactory;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;

@OnlyIn(Dist.CLIENT)
public class ClientCommandHelper {

    public static void execute(PacketOpenJei.Action action, ResourceLocation id,
                               PacketOpenJei.TabMode tabMode, @Nullable ResourceLocation tabTarget) {
        switch (action) {
            case RECIPE -> openItemRecipe(id, tabMode, tabTarget);
            case USAGE  -> openItemUsage(id, tabMode, tabTarget);
            case EFFECT -> openEffect(id);
        }
    }

    private static void openItemRecipe(ResourceLocation itemId,
                                       PacketOpenJei.TabMode tabMode, @Nullable ResourceLocation tabTarget) {
        Item item = ForgeRegistries.ITEMS.getValue(itemId);
        if (item == null || item == Items.AIR) return;
        IJeiRuntime runtime = JeiCommandsPlugin.runtime;
        if (runtime == null) return;

        List<IFocus<?>> focuses = List.of(
                runtime.getJeiHelpers().getFocusFactory()
                        .createFocus(RecipeIngredientRole.OUTPUT, VanillaTypes.ITEM_STACK, new ItemStack(item))
        );
        showWithTab(runtime, focuses, tabMode, tabTarget);
    }

    private static void openItemUsage(ResourceLocation itemId,
                                      PacketOpenJei.TabMode tabMode, @Nullable ResourceLocation tabTarget) {
        Item item = ForgeRegistries.ITEMS.getValue(itemId);
        if (item == null || item == Items.AIR) return;
        IJeiRuntime runtime = JeiCommandsPlugin.runtime;
        if (runtime == null) return;

        ItemStack stack = new ItemStack(item);
        IFocusFactory focusFactory = runtime.getJeiHelpers().getFocusFactory();
        List<IFocus<?>> focuses = List.of(
                focusFactory.createFocus(RecipeIngredientRole.INPUT,    VanillaTypes.ITEM_STACK, stack),
                focusFactory.createFocus(RecipeIngredientRole.CATALYST, VanillaTypes.ITEM_STACK, stack)
        );
        showWithTab(runtime, focuses, tabMode, tabTarget);
    }

    private static void openEffect(ResourceLocation effectId) {
        if (JeedEffectConfig.isHidden(effectId.toString())) return; // 隐藏/禁用的效果，/jeiiteme 也当它不存在
        MobEffect effect = ForgeRegistries.MOB_EFFECTS.getValue(effectId);
        if (effect == null) return;
        IJeiRuntime runtime = JeiCommandsPlugin.runtime;
        if (runtime == null) return;

        try {
            Optional<IIngredientType<MobEffectInstance>> typeOpt =
                    runtime.getIngredientManager().getIngredientTypeChecked(MobEffectInstance.class);
            if (typeOpt.isPresent()) {
                IFocus<MobEffectInstance> focus = runtime.getJeiHelpers().getFocusFactory()
                        .createFocus(RecipeIngredientRole.INPUT, typeOpt.get(), new MobEffectInstance(effect));
                runtime.getRecipesGui().show(focus);
            }
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.debug("Error querying JEED MobEffectInstance ingredient type", e);
        }
    }

    private static void showWithTab(IJeiRuntime runtime, List<IFocus<?>> focuses,
                                    PacketOpenJei.TabMode tabMode, @Nullable ResourceLocation tabTarget) {
        runtime.getRecipesGui().show(focuses);

        if (tabMode == PacketOpenJei.TabMode.DEFAULT) return;

        Screen screen = Minecraft.getInstance().screen;
        if (screen == null) return;

        try {
            Field logicField = screen.getClass().getDeclaredField("logic");
            logicField.setAccessible(true);
            Object logic = logicField.get(screen);

            Method getCategories = logic.getClass().getMethod("getRecipeCategories");
            @SuppressWarnings("unchecked")
            List<IRecipeCategory<?>> categories = (List<IRecipeCategory<?>>) getCategories.invoke(logic);
            if (categories.isEmpty()) return;

            IRecipeCategory<?> target = findCategoryById(categories, tabTarget);
            if (target == null) return;

            Method setCategory = logic.getClass().getMethod("setRecipeCategory", IRecipeCategory.class);
            setCategory.invoke(logic, target);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.debug("Failed to switch JEI tab", e);
        }
    }

    @Nullable
    private static IRecipeCategory<?> findCategoryById(
            List<IRecipeCategory<?>> categories, @Nullable ResourceLocation categoryId) {
        if (categoryId == null) return null;
        for (IRecipeCategory<?> category : categories) {
            if (categoryId.equals(category.getRecipeType().getUid())) return category;
        }
        return null;
    }
}
