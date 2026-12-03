package com.xioyim.jeicommands;

import com.mojang.blaze3d.platform.InputConstants;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.inputs.IJeiInputHandler;
import mezz.jei.api.gui.inputs.IJeiUserInput;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;

import java.util.ArrayList;
import java.util.List;

/**
 * 「药水效果」页每条右侧那颗 13×13 的三态按钮。
 *
 * <p>外观照抄 1.20.1 的幽灵按钮（{@code RecipeGhostButton}）：1px 黑框 → 1px 透明缝 →
 * 9×9 状态色块 → 1px 透明缝 → 1px 黑框。缝<b>故意不填</b>，填了就成了「第二道黑边」，
 * 看起来像贴了块黑贴纸（那边的 0049 号日志踩过）。</p>
 *
 * <p>状态是<b>推</b>出来的，不存：{@code DISABLED} → 红，否则 {@code HIDDEN} → 橙，否则绿。
 * 判定顺序不能反 —— {@link JeedEffectConfig#isHidden} 内部包含 disabled，先判它红色永远出不来。</p>
 *
 * <p><b>三态循环</b>（用户 2026-11-29 拍板：红色再点直接回绿，不走「红→橙→绿」）：</p>
 * <ol>
 *   <li>绿 → 橙：{@code setHidden(true)} + {@code refresh}，纯客户端，与 {@code /jeedeffect hide} 同一条路；</li>
 *   <li>橙 → 红：C2S {@link PacketEffectAdminAction}，服务端复查权限后写 {@code DISABLED} 并广播；</li>
 *   <li>红 → 绿：先本地清 {@code HIDDEN}（否则会掉到橙色），再发同一个包把 {@code DISABLED} 关掉。</li>
 * </ol>
 *
 * <p><b>「假显示」</b>：三种状态的效果都不在 JEI 的摄取物表里（被 {@link JeedEffectManager} 移除了），
 * 但配方仍在，{@link ClientJeedPage} 会绕过可见性检查把它们放进页里 —— 所以图标照常画、
 * 按 U 照常查，只是左侧物品列表里搜不到。这正是幽灵条目要的效果。</p>
 *
 * <p><b>权限</b>：{@code canManage}（服务端算的 op≥2）+ 客户端 {@code isCreative}，两者都满足才画按钮。
 * 在专用服务器上客户端算不出 op —— 原版从不同步 op 等级，{@code LocalPlayer#hasPermissions} 恒为 0。</p>
 */
final class EffectStateButton {

    /** 与 1.20.1 幽灵按钮同尺寸。 */
    static final int SIZE = 13;

    /** 贴条目右端：右留 4，名称区因此要收窄。 */
    static final int X = JeiJeedEffectListCategory.WIDTH - 4 - SIZE;
    /** 条目可视高 28 内竖直居中：(28 - 13) / 2 = 7。 */
    static final int Y = (JeiJeedEffectListCategory.ROW_H - 2 - SIZE) / 2;

    private static final int FRAME = 0xFF000000;
    /** 卡片状态遮罩透明度：0x33 = 20%，与 F14 幽灵配方遮罩同一口径。 */
    private static final int WASH_ALPHA = 0x33;
    /** JEI 的 RecipeLayout 背景在类别矩形外再扩 4px（15/19 两版都是 iconst_4）。 */
    private static final int CARD_BORDER = 4;

    /** 服务端下发的 op 等级判定结果；true 才可能画按钮（还要看创造模式）。 */
    private static volatile boolean canManage;

    private EffectStateButton() {}

    /** 三态；颜色取自 1.20.1 {@code GhostButtonState} 的绿/橙/红。 */
    enum State {
        /** 正常显示：在 JEI 里能看到，也能正常获得。 */
        NORMAL(0xFF3FB950, "normal"),
        /** 隐藏中：JEI 里看不到（本页除外），游戏里仍能获得。 */
        HIDDEN(0xFFE3802A, "hidden"),
        /** 禁用中：任何途径都无法获得，JEI 里也看不到。 */
        DISABLED(0xFFD24B3E, "disabled");

        final int color;
        final String key;

        State(int color, String key) {
            this.color = color;
            this.key = key;
        }

        /** 左键点下去会变成的状态（红 → 绿，用户拍板）。 */
        State next() {
            return switch (this) {
                case NORMAL -> HIDDEN;
                case HIDDEN -> DISABLED;
                case DISABLED -> NORMAL;
            };
        }

        MutableComponent label() {
            return Component.translatable("jei_commands.jeed_effect_page.state." + key)
                    .withStyle(style -> style.withColor(TextColor.fromRgb(color)));
        }
    }

    static void setCanManage(boolean value) {
        canManage = value;
    }

    static boolean canManage() {
        return canManage;
    }

    /** 按钮是否该出现：服务端说能管 + 本地是创造模式。 */
    static boolean available() {
        if (!canManage) return false;
        LocalPlayer player = Minecraft.getInstance().player;
        return player != null && player.isCreative();
    }

    static State stateOf(Holder<MobEffect> effect) {
        ResourceLocation id = BuiltInRegistries.MOB_EFFECT.getKey(effect.value());
        return id == null ? State.NORMAL : stateOf(id.toString());
    }

    static State stateOf(String effectId) {
        // 顺序不能反：isHidden 内部含 disabled。
        if (JeedEffectConfig.isDisabled(effectId)) return State.DISABLED;
        if (JeedEffectConfig.isHidden(effectId)) return State.HIDDEN;
        return State.NORMAL;
    }

    /** 鼠标是否压在这颗按钮上（坐标相对配方矩形）。 */
    static boolean isHovered(double localX, double localY) {
        return localX >= X && localX < X + SIZE && localY >= Y && localY < Y + SIZE;
    }

    /**
     * 卡片状态遮罩：20% 状态色铺底 + 1px 同色边，覆盖整张卡片（含 JEI 的 4px 外围框）。
     *
     * <p>必须从类别 {@code draw} 以负坐标扩到类别矩形之外，否则只会染到灰底那一小块，
     * 橙色矩形比灰色外框小一圈。JEI 15/19 的 {@code RecipeLayout} 都是
     * {@code area.expandBy(4)} 后画背景，所以这里用同样的 4px。</p>
     *
     * <p>调用点仍在灰底之后、精灵图与名称之前。JEI 的绘制顺序是
     * 「背景 → 类别 draw → 槽位（图标）→ 控件」，因此扩出去的遮罩只压背景，
     * 不会盖住效果精灵、文字或右侧按钮。</p>
     *
     * <p>F14 遮罩画在 {@code RecipeGuiLayouts.draw} 的 RETURN、故意盖住整条配方；药水页要保留
     * 图标可读性，不能照搬那个注入点。</p>
     */
    static void drawCardWash(GuiGraphics graphics, State state) {
        if (!available() || state == State.NORMAL) return;

        int left = -CARD_BORDER;
        int top = -CARD_BORDER;
        int right = JeiJeedEffectListCategory.WIDTH + CARD_BORDER;
        int bottom = JeiJeedEffectListCategory.HEIGHT + CARD_BORDER;
        int rgb = state.color & 0xFFFFFF;
        int wash = (WASH_ALPHA << 24) | rgb;
        int line = (0xFF << 24) | rgb;

        graphics.fill(left, top, right, bottom, wash);
        graphics.fill(left, top, right, top + 1, line);
        graphics.fill(left, bottom - 1, right, bottom, line);
        graphics.fill(left, top, left + 1, bottom, line);
        graphics.fill(right - 1, top, right, bottom, line);
    }

    /** 左键落地：三态推进一格。 */
    private static void click(Holder<MobEffect> effect) {
        ResourceLocation key = BuiltInRegistries.MOB_EFFECT.getKey(effect.value());
        if (key == null) return;
        String id = key.toString();

        switch (stateOf(id)) {
            case NORMAL -> {
                // 纯客户端：与 /jeedeffect hide 完全同一条路，不用往返服务端。
                JeedEffectConfig.setHidden(id, true);
                JeedEffectManager.refresh(id);
            }
            case HIDDEN -> Network.sendEffectAdminAction(id, true);
            case DISABLED -> {
                // 先清本地隐藏，否则「禁用」一撤销就掉到橙色而不是绿色。
                JeedEffectConfig.setHidden(id, false);
                Network.sendEffectAdminAction(id, false);
            }
        }
    }

    /** 绘制：只在有权限时画，没权限整颗不出现（隐藏 UI 不是权限控制，服务端另有复查）。 */
    static final class Drawable implements IDrawable {

        private final Holder<MobEffect> effect;

        Drawable(Holder<MobEffect> effect) {
            this.effect = effect;
        }

        @Override
        public int getWidth() {
            return SIZE;
        }

        @Override
        public int getHeight() {
            return SIZE;
        }

        @Override
        public void draw(GuiGraphics graphics, int x, int y) {
            if (!available()) return;
            // IDrawable.draw 拿不到鼠标位置，所以不做悬停反色；可点性靠 tooltip 说明。
            int frame = FRAME;

            graphics.fill(x, y, x + SIZE, y + 1, frame);                            // 顶
            graphics.fill(x, y + SIZE - 1, x + SIZE, y + SIZE, frame);               // 底
            graphics.fill(x, y + 1, x + 1, y + SIZE - 1, frame);                     // 左
            graphics.fill(x + SIZE - 1, y + 1, x + SIZE, y + SIZE - 1, frame);       // 右
            graphics.fill(x + 2, y + 2, x + SIZE - 2, y + SIZE - 2, stateOf(effect).color);
        }
    }

    /**
     * 输入：JEI 一次点击派发两趟（simulate = 按下试探，execute = 真正落地），
     * 两趟都要吃掉，但只有 execute 那趟改状态，否则会连跳两态。
     */
    static final class Input implements IJeiInputHandler {

        private final Holder<MobEffect> effect;

        Input(Holder<MobEffect> effect) {
            this.effect = effect;
        }

        @Override
        public ScreenRectangle getArea() {
            // 相对配方矩形 —— JEI 的 RecipeLayoutInputHandler 已经减过一次 getRect()。
            return new ScreenRectangle(X, Y, SIZE, SIZE);
        }

        @Override
        public boolean handleInput(double mouseX, double mouseY, IJeiUserInput input) {
            if (!available()) return false;
            InputConstants.Key key = input.getKey();
            if (key.getType() != InputConstants.Type.MOUSE || key.getValue() != 0) return false;
            if (!input.isSimulate()) click(effect);
            return true;
        }
    }

    /** 按钮 tooltip：黄字提示 + 当前态 + 下一态 + 空行 + 灰字解释。 */
    static List<Component> tooltip(Holder<MobEffect> effect) {
        State state = stateOf(effect);
        List<Component> out = new ArrayList<>(5);
        out.add(Component.translatable("jei_commands.jeed_effect_page.state.click")
                .withStyle(ChatFormatting.YELLOW));
        out.add(Component.translatable("jei_commands.jeed_effect_page.state.current", state.label()));
        out.add(Component.translatable("jei_commands.jeed_effect_page.state.next", state.next().label()));
        out.add(JeedEffectTooltipText.BLANK);
        out.add(Component.translatable("jei_commands.jeed_effect_page.state.desc." + state.key)
                .withStyle(ChatFormatting.GRAY));
        return out;
    }
}
