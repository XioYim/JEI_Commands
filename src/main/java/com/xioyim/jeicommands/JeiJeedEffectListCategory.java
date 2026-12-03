package com.xioyim.jeicommands;

import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.AbstractRecipeCategory;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * 「药水效果」页 —— 代理 JEED 原页的紧凑版本，一个药水 = 一条配方 = 一页。
 *
 * <p>照 JEI 自带堆肥页 / 燃料页的做法：页高只有 {@link #HEIGHT}，
 * 一屏放几条交给 {@code RecipesGui.updateLayout()} 用
 * {@code getVisibleRecipeLayoutsWithButtons(areaHeight, ...)} 自己算，窗口大小一变就重排。</p>
 *
 * <p>每条挂三个槽：可见 OUTPUT 图标（点击 / tooltip）、隐藏 INPUT 效果本身（对效果按 U）、
 * 隐藏 INPUT 产出该效果的物品（对药水/食物按 U 查效果）。隐藏槽放 {@code (10000,10000)}。</p>
 *
 * <p><b>1.20.1 / JEI 15 适配</b>（javap 逐条核实）：
 * <ul>
 *   <li>{@code IRecipeExtrasBuilder} 在 JEI 15 不存在 —— 三态按钮改由 {@link #draw} 直接画 +
 *       {@code RecipeLayoutWithButtonsGhostButtonMixin} 注入输入链（同 F14 幽灵按钮）。</li>
 *   <li>{@code MobEffectInstance#getEffect()} 返回 {@code MobEffect} 本体，不是 Holder。</li>
 *   <li>{@code ITooltipBuilder.addAll} 接受 {@code Collection<? extends FormattedText>}，
 *       {@code addRichTooltipCallback} 在 JEI 15 存在。</li>
 * </ul>
 */
public class JeiJeedEffectListCategory extends AbstractRecipeCategory<JeiJeedEffectListCategory.Page> {

    public static final RecipeType<Page> RECIPE_TYPE =
            RecipeType.create(JeiCommandsMod.MOD_ID, "jeed_effect_list", Page.class);

    public static final int WIDTH = 160;
    public static final int ROW_H = 30;
    public static final int HEIGHT = ROW_H;

    private static final int SLOT_X = 4;
    private static final int SLOT_Y = 6;

    /**
     * 图标真实坐标：JEED 的 {@code EffectRenderer.render} 把 18×18 精灵画在 {@code (x-1, y-1)}。
     * JEI 15 的 {@code RecipeSlot.draw} / {@code SafeIngredientUtil.render} 是否再 +1 内缩无法离线取证
     * （javap 无映射 jar），先按支线已实测的 {@code SLOT-1} 落；实机量像素，若四边间距不等再改。
     */
    private static final int ICON_X = SLOT_X - 1;
    private static final int ICON_Y = SLOT_Y - 1;

    private static final int BG_X = ICON_X - 3;
    private static final int BG_Y = ICON_Y - 3;

    private static final int NAME_X = ICON_X + 18 + 6;
    private static final int NAME_Y = ICON_Y + 9 - 4;
    private static final int PAD = 4;
    private static final int HIDDEN_SLOT = 10_000;

    /** 条目可视高（底色收 2px 留缝）；状态遮罩现在覆盖整卡含 JEI 边框，不再用这个常量。 */
    static final int ROW_BOTTOM = ROW_H - 2;
    private static final int ROW_FILL = 0xFFC6C6C6;
    private static final int EFFECT_BG_SIZE = 24;

    /**
     * 药水图标底：MC 1.20.1 没有 {@code blitSprite}（1.20.2+ 才有），
     * 也没有 {@code hud/effect_background} 这张精灵图。改用 JEED 2.2.5 {@code EffectBox}
     * 的同一张原版纹理 —— 背包 GUI 的 {@code inventory.png}，UV (141,166) 那块 24×24 深色槽位底
     * （javap -c 核实：{@code EffectBox.draw} 就是 {@code blit(ContainerScreen.resource, x,y, 141,166, 24,24, 256,256)}）。
     */
    private static final ResourceLocation EFFECT_BACKGROUND =
            new ResourceLocation("minecraft", "textures/gui/container/inventory.png");
    private static final int EFFECT_BG_U = 141;
    private static final int EFFECT_BG_V = 166;
    /** JEED 原版页签图标 {@code jeed:textures/gui/effects.png}，15×16。 */
    private static final ResourceLocation TAB_ICON =
            new ResourceLocation("jeed", "textures/gui/effects.png");

    private static final Component EDIT_HINT = JeedEffectTooltipText.EDIT_HINT;

    @Nullable
    static volatile IIngredientType<MobEffectInstance> ingredientType;

    /** 一个药水 = 一条配方；providers 是产出该效果的物品，可能为空表。 */
    public static final class Page {
        private final MobEffect effect;
        private final MobEffectInstance instance;
        private final List<ItemStack> providers;

        Page(MobEffect effect, MobEffectInstance instance, List<ItemStack> providers) {
            this.effect = effect;
            this.instance = instance;
            this.providers = List.copyOf(providers);
        }

        public MobEffect effect() {
            return effect;
        }

        List<MobEffectInstance> instances() {
            return List.of(instance);
        }
    }

    public JeiJeedEffectListCategory(IGuiHelper guiHelper) {
        super(RECIPE_TYPE,
                Component.translatable("jei_commands.jeed_effect_page.title"),
                new JeedTabIcon(),
                WIDTH, HEIGHT);
    }

    /** JEED 原版页签图标：15×16，纹理尺寸就填 15×16，1:1 贴（不能用默认 256）。 */
    private static final class JeedTabIcon implements IDrawable {
        @Override public int getWidth() { return 15; }
        @Override public int getHeight() { return 16; }
        @Override
        public void draw(GuiGraphics guiGraphics, int x, int y) {
            guiGraphics.blit(TAB_ICON, x, y, 0, 0.0F, 0.0F, 15, 16, 15, 16);
        }
    }

    /** 鼠标是否落在「图标 + 名称」这条带上（右侧空白与三态按钮都不算）。 */
    public boolean isBodyHovered(Page page, double localX, double localY) {
        if (localX < 0 || localX > WIDTH || localY < 0 || localY > HEIGHT) return false;
        if (EffectStateButton.isHovered(localX, localY)) return false;
        Font font = Minecraft.getInstance().font;
        int nameRight = Math.min(NAME_X + font.width(nameOf(page)), EffectStateButton.X - PAD);
        return localX >= ICON_X && localX <= nameRight;
    }

    private static Component nameOf(Page page) {
        return page.effect().getDisplayName();
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, Page recipe, IFocusGroup focuses) {
        IIngredientType<MobEffectInstance> type = ingredientType;
        if (type == null) return;

        builder.addSlot(RecipeIngredientRole.OUTPUT, SLOT_X, SLOT_Y)
                .setSlotName("jeedRow")
                .addIngredient(type, recipe.instance)
                .addRichTooltipCallback((slotView, tooltip) -> {
                    tooltip.add(JeedEffectTooltipText.BLANK);
                    tooltip.add(EDIT_HINT);
                });

        if (!recipe.providers.isEmpty()) {
            builder.addSlot(RecipeIngredientRole.INPUT, HIDDEN_SLOT, HIDDEN_SLOT)
                    .addItemStacks(recipe.providers);
        }
    }

    @Override
    public void draw(Page recipe, IRecipeSlotsView recipeSlotsView, GuiGraphics guiGraphics,
                     double mouseX, double mouseY) {
        guiGraphics.fill(0, 0, WIDTH, ROW_BOTTOM, ROW_FILL);
        // 隐藏 / 禁用的状态色铺满整卡（含 JEI 4px 外框）；精灵图、名称与 JEI 随后画的图标槽都在它上面。
        EffectStateButton.drawCardWash(guiGraphics, EffectStateButton.stateOf(recipe.effect));
        guiGraphics.blit(EFFECT_BACKGROUND, BG_X, BG_Y,
                EFFECT_BG_U, EFFECT_BG_V, EFFECT_BG_SIZE, EFFECT_BG_SIZE, 256, 256);

        Font font = Minecraft.getInstance().font;
        Component name = nameOf(recipe).copy().withStyle(ChatFormatting.BOLD);
        int color = EffectNameColor.of(recipe.effect.getColor());
        guiGraphics.drawString(font, clip(font, name), NAME_X, NAME_Y, color, true);

        // 三态按钮：widget 挂载口在 JEI 15 不存在，直接在类别 draw 里画。
        // draw 的 mouseX/mouseY 是配方相对坐标，按钮 draw 需要一个绝对起点 ——
        // 但这里 guiGraphics 已经平移到配方原点，所以直接传相对坐标 X/Y 即可。
        EffectStateButton.draw(guiGraphics, EffectStateButton.X, EffectStateButton.Y, recipe.effect);
    }

    /** 名称超宽就截断加省略号，右侧给三态按钮留出位置。 */
    private static Component clip(Font font, Component name) {
        int room = EffectStateButton.X - PAD - NAME_X;
        if (font.width(name) <= room) return name;
        return Component.literal(font.plainSubstrByWidth(name.getString(), room - 6) + "…")
                .withStyle(name.getStyle());
    }

    @Override
    public void getTooltip(ITooltipBuilder tooltip, Page recipe, IRecipeSlotsView recipeSlotsView,
                           double mouseX, double mouseY) {
        if (EffectStateButton.isHovered(mouseX, mouseY)) {
            if (!EffectStateButton.available()) return;
            tooltip.addAll(EffectStateButton.tooltip(recipe.effect));
            return;
        }
        if (!isBodyHovered(recipe, mouseX, mouseY)) return;
        tooltip.addAll(JeedEffectTooltipText.decorate(recipe.instance, List.of()));
        tooltip.add(JeedEffectTooltipText.BLANK);
        tooltip.add(EDIT_HINT);
    }

    /** 一个效果一条配方；providers 与 effects 一一对应，可能为空表。 */
    static List<Page> build(List<MobEffect> effects, List<List<ItemStack>> providers) {
        List<Page> pages = new ArrayList<>(effects.size());
        for (int i = 0; i < effects.size(); i++) {
            MobEffect effect = effects.get(i);
            List<ItemStack> provided = i < providers.size() ? providers.get(i) : List.of();
            pages.add(new Page(effect, new MobEffectInstance(effect), provided));
        }
        return pages;
    }

    public static String describeSize() {
        return WIDTH + "x" + HEIGHT;
    }
}
