package com.xioyim.jeicommands;

import com.mojang.blaze3d.platform.InputConstants;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.gui.input.IUserInputHandler;
import mezz.jei.gui.input.UserInput;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.List;

/**
 * 「药水效果」页每条右侧那颗 13×13 的三态按钮。
 *
 * <p>外观照抄 1.20.1 幽灵按钮（{@link RecipeGhostButton}）：1px 黑框 → 1px 透明缝 →
 * 9×9 状态色块 → 1px 透明缝 → 1px 黑框。缝故意不填，填了就成了「第二道黑边」。</p>
 *
 * <p>状态是<b>推</b>出来的，不存：{@code DISABLED} → 红，否则 {@code HIDDEN} → 橙，否则绿。
 * 判定顺序不能反 —— {@link JeedEffectConfig#isHidden} 内部包含 disabled，先判它红色永远出不来。</p>
 *
 * <p><b>三态循环</b>：绿→橙 纯客户端 {@code setHidden(true)} + {@code refresh}；
 * 橙→红 C2S {@link PacketEffectAdminAction}；红→绿 先本地清 HIDDEN 再发同一个包关 DISABLED。</p>
 *
 * <p><b>1.20.1 适配</b>：JEI 15 没有 {@code IRecipeExtrasBuilder} / widget 挂载口，
 * 所以照 F14 的现成骨架来 —— 绘制由类别 {@code draw} 直接调本类 {@code draw}，
 * 点击由 {@link #inputHandler(IRecipeLayoutDrawable)} 交给
 * {@code RecipeLayoutWithButtonsGhostButtonMixin} 注入的输入链（{@code IUserInputHandler}）。
 * 按钮坐标是配方相对值，屏幕命中要加 {@code layout.getRect()} 的绝对原点。</p>
 */
public final class EffectStateButton {

    static final int SIZE = 13;
    static final int X = JeiJeedEffectListCategory.WIDTH - 4 - SIZE;
    static final int Y = (JeiJeedEffectListCategory.ROW_H - 2 - SIZE) / 2;

    private static final int FRAME = 0xFF000000;
    /** 卡片状态遮罩透明度：0x33 = 20%，与 F14 幽灵配方遮罩同一口径。 */
    private static final int WASH_ALPHA = 0x33;
    /** JEI 的 RecipeLayout 背景在类别矩形外再扩 4px（15/19 两版都是 iconst_4）。 */
    private static final int CARD_BORDER = 4;

    enum State {
        NORMAL(0xFF3FB950, "normal"),
        HIDDEN(0xFFE3802A, "hidden"),
        DISABLED(0xFFD24B3E, "disabled");

        final int color;
        final String key;

        State(int color, String key) {
            this.color = color;
            this.key = key;
        }

        State next() {
            return switch (this) {
                case NORMAL -> HIDDEN;
                case HIDDEN -> DISABLED;
                case DISABLED -> NORMAL;
            };
        }

        net.minecraft.network.chat.MutableComponent label() {
            return net.minecraft.network.chat.Component.translatable(
                            "jei_commands.jeed_effect_page.state." + key)
                    .withStyle(style -> style.withColor(
                            net.minecraft.network.chat.TextColor.fromRgb(color)));
        }
    }

    private EffectStateButton() {}

    /**
     * 服务端算出来的「这个玩家能管药水效果状态」。
     *
     * <p>由 {@link PacketEffectDisableSync} 在登录全量快照里下发（服务端按
     * {@code player.hasPermissions(2)} 判定）。客户端算不出来：Forge 1.20.1 只有开 LAN
     * （{@code IntegratedServer#publishServer} → {@code LocalPlayer.setPermissionLevel}）
     * 时才把 op 等级写进客户端玩家，纯单机与专用服务器客户端恒为 0。</p>
     */
    private static volatile boolean canManage;

    static void setCanManage(boolean value) {
        canManage = value;
    }

    /**
     * 按钮是否该出现：服务端说能管 + 本地是创造模式。
     *
     * <p>显示与否不是权限边界 —— {@link PacketEffectAdminAction} 在服务端独立复核
     * {@code hasPermissions(2)}，这里只决定画不画。</p>
     */
    static boolean available() {
        if (!canManage) return false;
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.isCreative();
    }

    static State stateOf(MobEffect effect) {
        ResourceLocation id = ForgeRegistries.MOB_EFFECTS.getKey(effect);
        return id == null ? State.NORMAL : stateOf(id.toString());
    }

    static State stateOf(String effectId) {
        // 顺序不能反：isHidden 内部含 disabled。
        if (JeedEffectConfig.isDisabled(effectId)) return State.DISABLED;
        if (JeedEffectConfig.isHidden(effectId)) return State.HIDDEN;
        return State.NORMAL;
    }

    /** 鼠标是否压在这颗按钮上（配方相对坐标）。 */
    static boolean isHovered(double localX, double localY) {
        return localX >= X && localX < X + SIZE && localY >= Y && localY < Y + SIZE;
    }

    /** 屏幕绝对命中区 = 配方原点 + 相对坐标。 */
    private static Rect2i screenRect(IRecipeLayoutDrawable<?> layout) {
        Rect2i base = layout.getRect();
        return new Rect2i(base.getX() + X, base.getY() + Y, SIZE, SIZE);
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
     * 绝不会盖住效果精灵、文字或按钮。</p>
     *
     * <p>与 F14 遮罩的区别：F14 画在 {@code RecipeGuiLayouts.draw} 的 RETURN，故意盖住整条配方；
     * 药水页要保留图标可读性，不能照搬那个注入点。</p>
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

    /** 绘制：由类别 draw 调用，x/y 是配方原点的绝对屏幕坐标。 */
    static void draw(GuiGraphics graphics, int x, int y, MobEffect effect) {
        if (!available()) return;
        graphics.fill(x, y, x + SIZE, y + 1, FRAME);
        graphics.fill(x, y + SIZE - 1, x + SIZE, y + SIZE, FRAME);
        graphics.fill(x, y + 1, x + 1, y + SIZE - 1, FRAME);
        graphics.fill(x + SIZE - 1, y + 1, x + SIZE, y + SIZE - 1, FRAME);
        graphics.fill(x + 2, y + 2, x + SIZE - 2, y + SIZE - 2, stateOf(effect).color);
    }

    /** 左键落地：三态推进一格。 */
    private static void click(MobEffect effect) {
        ResourceLocation key = ForgeRegistries.MOB_EFFECTS.getKey(effect);
        if (key == null) return;
        String id = key.toString();

        switch (stateOf(id)) {
            case NORMAL -> {
                JeedEffectConfig.setHidden(id, true);
                JeedEffectManager.refresh(id);
            }
            case HIDDEN -> Network.sendEffectAdminAction(id, true);
            case DISABLED -> {
                JeedEffectConfig.setHidden(id, false);
                Network.sendEffectAdminAction(id, false);
            }
        }
    }

    /**
     * 输入处理器：由 {@code RecipeLayoutWithButtonsGhostButtonMixin} 包进 JEI 输入链。
     * 只认药水页的配方类型，其余配方直接放行；两趟派发都吃掉，只有 execute 那趟改状态。
     */
    public static IUserInputHandler inputHandler(IRecipeLayoutDrawable<?> layout) {
        return new EffectInput(layout);
    }

    private record EffectInput(IRecipeLayoutDrawable<?> layout) implements IUserInputHandler {

        @Override
        public java.util.Optional<IUserInputHandler> handleUserInput(
                net.minecraft.client.gui.screens.Screen screen, UserInput input,
                mezz.jei.common.input.IInternalKeyMappings keyBindings) {
            if (input.getKey().getType() != InputConstants.Type.MOUSE) {
                return java.util.Optional.empty();
            }
            if (input.getKey().getValue() != 0) return java.util.Optional.empty();
            if (!available()) return java.util.Optional.empty();

            // 只处理「药水效果列表页」的配方；别的配方让给 F14 幽灵按钮 / JEI 自己。
            Object recipe = layout.getRecipe();
            if (!(recipe instanceof JeiJeedEffectListCategory.Page page)) {
                return java.util.Optional.empty();
            }

            Rect2i r = screenRect(layout);
            double mx = input.getMouseX();
            double my = input.getMouseY();
            boolean inside = mx >= r.getX() && mx < r.getX() + r.getWidth()
                    && my >= r.getY() && my < r.getY() + r.getHeight();
            if (!inside) return java.util.Optional.empty();

            if (!input.isSimulate()) click(page.effect());
            return java.util.Optional.of(this);
        }
    }

    /** 按钮 tooltip：黄字提示 + 当前态 + 下一态 + 空行 + 灰字解释。 */
    static List<net.minecraft.network.chat.Component> tooltip(MobEffect effect) {
        State state = stateOf(effect);
        List<net.minecraft.network.chat.Component> out = new ArrayList<>(5);
        out.add(net.minecraft.network.chat.Component.translatable(
                        "jei_commands.jeed_effect_page.state.click")
                .withStyle(ChatFormatting.YELLOW));
        out.add(net.minecraft.network.chat.Component.translatable(
                "jei_commands.jeed_effect_page.state.current", state.label()));
        out.add(net.minecraft.network.chat.Component.translatable(
                "jei_commands.jeed_effect_page.state.next", state.next().label()));
        out.add(JeedEffectTooltipText.BLANK);
        out.add(net.minecraft.network.chat.Component.translatable(
                        "jei_commands.jeed_effect_page.state.desc." + state.key)
                .withStyle(ChatFormatting.GRAY));
        return out;
    }
}
