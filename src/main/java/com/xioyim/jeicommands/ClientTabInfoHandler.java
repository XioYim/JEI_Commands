package com.xioyim.jeicommands;

import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Creative-mode only: right-clicking a JEI recipe category tab (the icon row at the top of the
 * recipes GUI, e.g. crafting/anvil/furnace/campfire) prints its category ID with quick-fill
 * actions for hiding it or setting its sort position. Matches the mod's existing convention of
 * gating extra debug/admin info behind creative mode (see {@link ClientItemTooltipHandler}).
 *
 * JEI has no public API for this — the tab widgets are internal implementation classes
 * (mezz.jei.gui.recipes.RecipeGuiTabs / RecipeCategoryTab), so this reflects into them by field
 * name, the same fragile-but-working approach {@link ClientCategoryCommand} already uses for
 * {@code /jeicategory move}. A JEI update that renames/restructures these fields would silently
 * stop this feature working (no crash — it just won't find a match).
 */
@Mod.EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public class ClientTabInfoHandler {

    private static final String RECIPES_GUI_CLASS = "mezz.jei.gui.recipes.RecipesGui";
    private static final int MOUSE_BUTTON_RIGHT = 1;

    @SubscribeEvent
    public static void onMouseButtonPressed(ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getButton() != MOUSE_BUTTON_RIGHT) return;

        var player = Minecraft.getInstance().player;
        if (player == null || !player.isCreative()) return;

        Screen screen = event.getScreen();
        if (!screen.getClass().getName().equals(RECIPES_GUI_CLASS)) return;

        IRecipeCategory<?> category = findHoveredCategory(screen, event.getMouseX(), event.getMouseY());
        if (category == null) return;

        event.setCanceled(true);
        sendTabInfo(category.getRecipeType().getUid().toString());
    }

    private static IRecipeCategory<?> findHoveredCategory(Screen recipesGui, double mouseX, double mouseY) {
        try {
            Object recipeGuiTabs = getField(recipesGui, "recipeGuiTabs");
            if (recipeGuiTabs == null) return null;

            Object tabsFieldValue = getField(recipeGuiTabs, "tabs");
            if (!(tabsFieldValue instanceof List<?> tabs)) return null;

            for (Object tab : tabs) {
                Method isMouseOver = tab.getClass().getMethod("isMouseOver", double.class, double.class);
                boolean hovered = (boolean) isMouseOver.invoke(tab, mouseX, mouseY);
                if (!hovered) continue;

                Object categoryField = getField(tab, "category");
                if (categoryField instanceof IRecipeCategory<?> category) return category;
                return null; // hovered tab isn't a category tab (e.g. no "category" field)
            }
        } catch (NoSuchMethodException | NoSuchFieldException e) {
            JeiCommandsMod.LOGGER.warn("[ClientTabInfoHandler] JEI internals changed, tab info unavailable: {}", e.toString());
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[ClientTabInfoHandler] Failed to inspect JEI tabs: {}", e.toString());
        }
        return null;
    }

    private static Object getField(Object target, String fieldName) throws NoSuchFieldException, IllegalAccessException {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void sendTabInfo(String categoryId) {
        var player = Minecraft.getInstance().player;
        if (player == null) return;

        boolean hidden = false;
        int position = -1;
        IJeiRuntime runtime = JeiCommandsPlugin.runtime;
        ResourceLocation categoryRl = ResourceLocation.tryParse(categoryId);
        if (runtime != null && categoryRl != null) {
            IRecipeManager manager = runtime.getRecipeManager();

            List<ResourceLocation> allIds = manager.createRecipeCategoryLookup()
                    .includeHidden()
                    .get()
                    .map(c -> c.getRecipeType().getUid())
                    .collect(Collectors.toList());
            int idx = allIds.indexOf(categoryRl);
            position = idx >= 0 ? idx + 1 : -1;

            Set<ResourceLocation> visibleIds = manager.createRecipeCategoryLookup()
                    .get()
                    .map(c -> c.getRecipeType().getUid())
                    .collect(Collectors.toSet());
            hidden = !visibleIds.contains(categoryRl);
        }

        Component hideStatus = Component.translatable(
                hidden ? "jei_commands.tab_info.current_hidden" : "jei_commands.tab_info.current_visible");
        Component hideHover = hideStatus.copy().append("\n")
                .append(Component.translatable("jei_commands.tab_info.hide_hover"));

        Component orderHover = Component.translatable("jei_commands.tab_info.current_position", position >= 0 ? position : "?")
                .append("\n")
                .append(Component.translatable("jei_commands.tab_info.set_order_hover"));

        MutableComponent line = Component.translatable("jei_commands.tab_info.label").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(categoryId).withStyle(ChatFormatting.AQUA))
                .append(Component.literal(" ["))
                .append(suggestAction("jei_commands.tab_info.hide", "/jeicategory hide " + categoryId, hideHover))
                .append(Component.literal("] ["))
                .append(suggestAction("jei_commands.tab_info.set_order", "/jeicategory move " + categoryId + " ", orderHover))
                .append(Component.literal("]"));

        player.sendSystemMessage(line);
    }

    private static MutableComponent suggestAction(String labelKey, String commandToFill, Component hoverText) {
        return Component.translatable(labelKey)
                .withStyle(style -> style
                        .withColor(ChatFormatting.RED)
                        .withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, commandToFill))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                hoverText.copy().withStyle(ChatFormatting.YELLOW))));
    }
}
