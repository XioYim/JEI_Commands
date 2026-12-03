package com.xioyim.jeicommands;

import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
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
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * 「药水效果」页 —— 代理 JEED 原页的紧凑版本，<b>一个药水 = 一条配方 = 一页</b>。
 *
 * <p>这里是照着 JEI 自带的堆肥页 / 燃料页做的：{@code CompostableRecipeCategory} 只有 120×18、
 * 页内就一个 {@code addInputSlot(1,1)}；{@code FurnaceFuelCategory} 是 (18+20+文字宽)×34、一个槽。
 * 它们「一屏显示很多条」靠的不是页内多行，而是 <b>页矮</b>——JEI 的
 * {@code RecipesGui.updateLayout()} 每次都会用 {@code getRecipeLayoutsArea().getHeight()}
 * 调 {@code getVisibleRecipeLayoutsWithButtons(areaHeight, 4, ...)}，里面
 * {@code recipesPerPage = max(1, areaHeight / (pageHeight + 1))}。</p>
 *
 * <p>所以「一屏放几条」由 JEI 自己按可用高度算，窗口大小一变就重算，不需要重开游戏。
 * 本类只管把一条配方做成一行：药水图标（原版 HUD 效果框做底）+ 带阴影的名称，铺一层灰底，
 * <b>不画边线、不做悬停高亮</b>。</p>
 *
 * <p>每条挂三个槽：</p>
 * <ol>
 *   <li>可见 {@code OUTPUT}：图标本身，负责点击 / 右键 / 收藏 / tooltip；</li>
 *   <li>隐藏 {@code INPUT}：效果自己，保住「对效果按 U」的查询；</li>
 *   <li>隐藏 {@code INPUT}：产出该效果的物品（{@link JeedEffectIndex#providers}），
 *       保住「对药水/食物按 U 查效果」——JEED 原页签被隐藏后这条路只剩这里撑着。</li>
 * </ol>
 *
 * <p>隐藏槽放在 {@link #HIDDEN_SLOT} 处：参与 JEI 的索引，但不在页面上占位、不参与绘制。</p>
 *
 * <p>说明文本不再画在页内，改由 {@link JeedEffectTooltipText} 常驻进 tooltip。</p>
 */
public class JeiJeedEffectListCategory extends AbstractRecipeCategory<JeiJeedEffectListCategory.Page> {

    public static final RecipeType<Page> RECIPE_TYPE =
            RecipeType.create(JeiCommandsMod.MOD_ID, "jeed_effect_list", Page.class);

    public static final int WIDTH = 160;
    /** 一条的高度：24×24 药水框 + 上下各 2 + 底部 2px 缝（框画 28，剩 2 让相邻条分开）。 */
    public static final int ROW_H = 30;
    /** 页高 = 一条高。JEI 用它算「一屏几条」，改这里就等于改疏密。 */
    public static final int HEIGHT = ROW_H;

    /** 槽位（18×18）的左上角。 */
    private static final int SLOT_X = 4;
    private static final int SLOT_Y = 6;

    /**
     * 图标真正被画到哪里 —— <b>不是</b>槽位左上角。
     *
     * <p>JEED 注册给这个摄取物类型的是 {@code EffectInstanceRenderer.INSTANCE}（{@code offset = true}），
     * 它的 {@code EffectRenderer.render} 是
     * {@code blit(x - 1, y - 1, 0, 0, w + 2, h + 2, sprite)} —— 即把 18×18 的效果精灵往左上挪 1px。
     * 而 JEI 19 的 {@code RecipeSlot.draw} 直接用槽位左上角调 {@code renderer.render(g, ingredient, x, y)}，
     * <b>不再给 +1 内缩</b>（{@code SafeIngredientUtil.render} 一路透传，javap 核实）。
     * 所以图标实际占 {@code [SLOT_X-1, SLOT_X+17) × [SLOT_Y-1, SLOT_Y+17)}。</p>
     */
    private static final int ICON_X = SLOT_X - 1;
    private static final int ICON_Y = SLOT_Y - 1;

    /**
     * 24×24 药水框的位置：图标外扩 3px。按图标真实坐标算，不能再拿槽位坐标减 3 ——
     * 那样会得到 2/4 的上下间距（就是之前看着没居中的原因）。现在四边都是 3。
     */
    private static final int BG_X = ICON_X - 3;
    private static final int BG_Y = ICON_Y - 3;

    /** 名称起点：图标右边缘（ICON_X + 18）再留 6。 */
    private static final int NAME_X = ICON_X + 18 + 6;
    /** 名称垂直居中于图标：字形高 8，图标中心 ICON_Y + 9。 */
    private static final int NAME_Y = ICON_Y + 9 - 4;
    /** 名称右侧留白。 */
    private static final int PAD = 4;
    private static final int HIDDEN_SLOT = 10_000;

    /** 条目底色比页高少 2，留出条与条之间的缝。 */
    /** 条目可视高（底色收 2px 留缝）；状态遮罩现在覆盖整卡含 JEI 边框，不再用这个常量。 */
    static final int ROW_BOTTOM = ROW_H - 2;
    /** 条目底色：只铺一层标准灰，不画任何边线。 */
    private static final int ROW_FILL = 0xFFC6C6C6;

    /** 药水图标底边长；JEED 的 {@code EffectBox} 就是 24×24。 */
    private static final int EFFECT_BG_SIZE = 24;

    /**
     * 药水图标底：JEED 用的<B>原版</B> HUD 效果框精灵图 {@code minecraft:hud/effect_background}，
     * 是一张 24×24 的纯深色方块（无边框线），图标在正中留 3px。
     */
    private static final ResourceLocation EFFECT_BACKGROUND =
            ResourceLocation.withDefaultNamespace("hud/effect_background");

    /** 页签图标：JEED 原版 {@code textures/gui/effects.png}，15×16，跟被代理掉的页签一模一样。 */
    private static final ResourceLocation TAB_ICON =
            ResourceLocation.fromNamespaceAndPath("jeed", "textures/gui/effects.png");

    /** tooltip 末行那句浅灰斜体提示；定义与拼装都在 {@link JeedEffectTooltipText}，这里只借用。 */
    private static final Component EDIT_HINT = JeedEffectTooltipText.EDIT_HINT;

    /** 由 {@link ClientJeedPage} 在每次运行时可用时填好；没填就什么槽都不建（防 NPE）。 */
    @Nullable
    static volatile IIngredientType<MobEffectInstance> ingredientType;

    /**
     * 一个药水 = 一条配方。
     * {@code providers} 是产出该效果的物品，可能为空表。
     */
    public static final class Page {

        private final Holder<MobEffect> effect;
        private final MobEffectInstance instance;
        private final List<ItemStack> providers;

        Page(Holder<MobEffect> effect, MobEffectInstance instance, List<ItemStack> providers) {
            this.effect = effect;
            this.instance = instance;
            this.providers = List.copyOf(providers);
        }

        public Holder<MobEffect> effect() {
            return effect;
        }

        List<MobEffectInstance> instances() {
            return List.of(instance);
        }
    }

    /**
     * 构造器。
     *
     * <p>页签图标<b>不能</b>用 {@code guiHelper.createDrawable(TAB_ICON, 0, 0, 15, 16)}：
     * JEI 的 {@code DrawableBuilder} 默认 {@code textureWidth/textureHeight = 256}，
     * 对 15×16 的小图会把 UV 算成 {@code 0..15/256}，实际只取左上角不到 1 个像素的一条 ——
     * 页签上看起来就不是 JEED 的图标（javap 核实：{@code DrawableBuilder.<init>} 里
     * {@code sipush 256} 两次）。这里照抄 JEED {@code TabIcon} 的 {@code blit} 参数，
     * 纹理尺寸就填 15×16，1:1 贴。</p>
     */
    public JeiJeedEffectListCategory(IGuiHelper guiHelper) {
        super(
                RECIPE_TYPE,
                Component.translatable("jei_commands.jeed_effect_page.title"),
                new JeedTabIcon(),
                WIDTH,
                HEIGHT
        );
    }

    /** JEED 原版页签图标：{@code jeed:textures/gui/effects.png}，15×16，无缩放。 */
    private static final class JeedTabIcon implements IDrawable {

        @Override
        public int getWidth() {
            return 15;
        }

        @Override
        public int getHeight() {
            return 16;
        }

        @Override
        public void draw(GuiGraphics guiGraphics, int x, int y) {
            guiGraphics.blit(TAB_ICON, x, y, 0, 0.0F, 0.0F, 15, 16, 15, 16);
        }
    }

    /** 鼠标是否落在「图标 + 名称」这条可右键编辑的带子上（右侧空白与三态按钮都不算）。 */
    public boolean isBodyHovered(Page page, double localX, double localY) {
        if (localX < 0 || localX > WIDTH || localY < 0 || localY > HEIGHT) return false;
        if (EffectStateButton.isHovered(localX, localY)) return false;
        Font font = Minecraft.getInstance().font;
        int nameRight = Math.min(NAME_X + font.width(nameOf(page)), EffectStateButton.X - PAD);
        return localX >= ICON_X && localX <= nameRight;
    }

    private static Component nameOf(Page page) {
        return page.effect().value().getDisplayName();
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, Page recipe, IFocusGroup focuses) {
        IIngredientType<MobEffectInstance> type = ingredientType;
        if (type == null) return;

        MobEffectInstance instance = recipe.instance;

        // 图标槽：标题 / 正文由 JeedEffectTooltipText 的 mixin 拼好（所有 MobEffectInstance
        // tooltip 共用），这里补「空行 + 右键提示」—— 只有本页右键才真能编辑文案。
        builder.addSlot(RecipeIngredientRole.OUTPUT, SLOT_X, SLOT_Y)
                .setSlotName("jeedRow")
                .addIngredient(type, instance)
                .addRichTooltipCallback((slotView, tooltip) -> {
                    tooltip.add(JeedEffectTooltipText.BLANK);
                    tooltip.add(EDIT_HINT);
                });

        // 对效果按 U：JEED 原页靠这个隐形 INPUT 让「用途」查得到效果页。
        builder.addSlot(RecipeIngredientRole.INPUT, HIDDEN_SLOT, HIDDEN_SLOT)
                .addIngredient(type, instance);

        // 对物品按 U：产出该效果的物品也挂在这里，否则 JEED 页签被隐藏后就查不到任何东西。
        if (!recipe.providers.isEmpty()) {
            builder.addSlot(RecipeIngredientRole.INPUT, HIDDEN_SLOT, HIDDEN_SLOT)
                    .addItemStacks(recipe.providers);
        }
    }

    /**
     * 右侧那颗三态按钮（绿/橙/红）+ 它的点击处理。
     *
     * <p>JEI 19 没有「配方侧边按钮」API（{@code IRecipeExtrasBuilder} 里没有 addSideButton 之类），
     * 所以按钮只能挂在配方内部 —— 页高只有 30，放到配方矩形外面会压到上一条。
     * {@code getRecipeBookmarkButtonArea()} 给的是配方之外的位置，那是常规配方页的做法，
     * 我们用不了。</p>
     *
     * <p>widget 与 input handler <b>无条件挂</b>：没权限时绘制 / 输入各自返回空，
     * 这样 {@code /op} 之后不需要重建页面按钮就会自己出现（权限变化时服务端会补发快照，
     * 见 {@code ServerTickHandler#pushCanManageIfChanged}）。</p>
     */
    @Override
    public void createRecipeExtras(IRecipeExtrasBuilder builder, Page recipe, IFocusGroup focuses) {
        // 不给 widget 设 tooltip：按钮的状态提示由类别 getTooltip 输出（见下），
        // 两处都设就会出现两份。widget 只负责画。
        builder.addDrawableWidget(new EffectStateButton.Drawable(recipe.effect()))
                .setPosition(EffectStateButton.X, EffectStateButton.Y);
        builder.addInputHandler(new EffectStateButton.Input(recipe.effect()));
    }

    @Override
    public void draw(Page recipe, IRecipeSlotsView recipeSlotsView, GuiGraphics guiGraphics,
                     double mouseX, double mouseY) {
        // 整条底色：一层灰，不画边线、不做悬停变色。
        guiGraphics.fill(0, 0, WIDTH, ROW_BOTTOM, ROW_FILL);

        // 隐藏 / 禁用的状态色铺满整卡（含 JEI 4px 外框）；精灵图、名称与 JEI 随后画的图标槽、按钮都在它上面。
        EffectStateButton.drawCardWash(guiGraphics, EffectStateButton.stateOf(recipe.effect()));
        // 药水图标底：24×24 深色方块，四边各留 3px 把 18×18 图标夹在正中。
        guiGraphics.blitSprite(EFFECT_BACKGROUND, BG_X, BG_Y, EFFECT_BG_SIZE, EFFECT_BG_SIZE);

        Font font = Minecraft.getInstance().font;
        Component name = nameOf(recipe).copy().withStyle(ChatFormatting.BOLD);
        int color = EffectNameColor.of(recipe.effect.value().getColor());
        guiGraphics.drawString(font, clip(font, name), NAME_X, NAME_Y, color, true);
    }

    /** 名称超宽就截断加省略号，右侧给三态按钮留出位置，不留半截字也不压按钮。 */
    private static Component clip(Font font, Component name) {
        int room = EffectStateButton.X - PAD - NAME_X;
        if (font.width(name) <= room) return name;
        return Component.literal(font.plainSubstrByWidth(name.getString(), room - 6) + "…")
                .withStyle(name.getStyle());
    }

    /**
     * 鼠标在「图标 + 名称」这条带子上、且没压在槽位上时才会走到这里（压在槽位上 JEI 只画槽位 tooltip，
     * 见 {@code RecipeLayout} 的 {@code slotUnderMouse != null ? slot.drawTooltip : category.getTooltip}）。
     *
     * <p>两条路径输出同一个结构：{@link JeedEffectTooltipText#decorate} 统一拼
     * 「着色标题 + 白色正文」，本方法再补「空行 + 右键提示」，所以悬停图标和悬停空白处
     * 看到的 tooltip 完全一致。</p>
     */
    @Override
    public void getTooltip(ITooltipBuilder tooltip, Page recipe, IRecipeSlotsView recipeSlotsView,
                           double mouseX, double mouseY) {
        // 三态按钮：只说状态和下一步，不混效果说明。
        if (EffectStateButton.isHovered(mouseX, mouseY)) {
            if (!EffectStateButton.available()) return;
            tooltip.addAll(EffectStateButton.tooltip(recipe.effect()));
            return;
        }
        if (!isBodyHovered(recipe, mouseX, mouseY)) return;
        tooltip.addAll(JeedEffectTooltipText.decorate(recipe.instance, List.of()));
        tooltip.add(JeedEffectTooltipText.BLANK);
        tooltip.add(EDIT_HINT);
    }

    /** 一个效果一条配方；{@code providers} 与 {@code effects} 一一对应，可能为空表。 */
    static List<Page> build(List<Holder<MobEffect>> effects, List<List<ItemStack>> providers) {
        List<Page> pages = new ArrayList<>(effects.size());
        for (int i = 0; i < effects.size(); i++) {
            Holder<MobEffect> effect = effects.get(i);
            List<ItemStack> provided = i < providers.size() ? providers.get(i) : List.of();
            pages.add(new Page(effect, new MobEffectInstance(effect), provided));
        }
        return pages;
    }

    /** 日志用：一条配方占多少像素。 */
    public static String describeSize() {
        return WIDTH + "x" + HEIGHT;
    }
}
