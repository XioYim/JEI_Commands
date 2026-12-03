package com.xioyim.jeicommands;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.function.BooleanSupplier;

/**
 * 纯色块按钮，绕过原版纹理渲染 —— 从 Healthy_Diets 的 {@code client/screen/FlatButton} 精简搬来
 * （去掉稀有度渐变 / 物品图标 / 动态标签等 HD 专用链），配色与语义照旧：
 * 底色 0xFF242424、悬停 0xFF383838、选中白框；文字色可用 {@link #textColor} 覆盖
 * （HD 约定：绿 = 开启 / 跳转，红 = 关闭 / 删除，金 = 保存）。
 */
public class FlatButton extends AbstractButton {

    private final Runnable action;
    /** 可选：右键动作（如 /jeic 代理行切换显示模式）；不设置时右键无反应。 */
    private Runnable rightAction = null;
    /** 可选：返回 true 表示此按钮处于"选中"状态，显示白色边框。 */
    private BooleanSupplier activeCheck = null;
    /** 可选：覆盖默认文字颜色（0 = 使用默认）。 */
    private int customTextColor = 0;

    // ── 颜色常量（照 HD）──
    static final int BG_NORMAL = 0xFF242424;
    static final int BG_HOVER  = 0xFF383838;
    static final int BD_NORMAL = 0xFF484848;
    static final int BD_HOVER  = 0xFF686868;
    static final int BD_ACTIVE = 0xFFFFFFFF;
    static final int TXT_COLOR = 0xFFDDDDDD;
    static final int TXT_ACT   = 0xFFFFFFFF;

    public FlatButton(int x, int y, int w, int h, Component label, Runnable action) {
        super(x, y, w, h, label);
        this.action = action;
    }

    /** 链式设置激活判断（用于标签页等需要"选中"状态的按钮）。 */
    public FlatButton active(BooleanSupplier check) {
        this.activeCheck = check;
        return this;
    }

    /** 链式设置自定义文字颜色（ARGB，0 = 使用默认灰/白）。 */
    public FlatButton textColor(int argb) {
        this.customTextColor = argb;
        return this;
    }

    /** 链式设置右键动作；不设置时右键照旧无反应。 */
    public FlatButton rightClick(Runnable action) {
        this.rightAction = action;
        return this;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 1 && rightAction != null && isActive() && visible && clicked(mx, my)) {
            playDownSound(Minecraft.getInstance().getSoundManager());
            rightAction.run();
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public void onPress() {
        if (action != null) action.run();
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput neo) {
        defaultButtonNarrationText(neo);
    }

    @Override
    public void renderWidget(GuiGraphics g, int mx, int my, float pt) {
        int x1 = getX(), y1 = getY(), x2 = x1 + getWidth(), y2 = y1 + getHeight();
        var font = Minecraft.getInstance().font;

        // 禁用态：整体压暗
        if (!isActive()) {
            g.fill(x1, y1, x2, y2, 0xFF181818);
            g.fill(x1,     y1,     x2, y1 + 1, 0xFF303030);
            g.fill(x1, y2 - 1,     x2, y2,     0xFF303030);
            g.fill(x1,     y1, x1 + 1, y2,     0xFF303030);
            g.fill(x2 - 1, y1,     x2, y2,     0xFF303030);
            int tx = x1 + (getWidth() - font.width(getMessage())) / 2;
            int ty = y1 + (getHeight() - 8) / 2;
            g.drawString(font, getMessage(), tx, ty, 0xFF4A4A4A, false);
            return;
        }

        boolean hov    = mx >= x1 && mx < x2 && my >= y1 && my < y2;
        boolean active = activeCheck != null && activeCheck.getAsBoolean();

        // 背景
        g.fill(x1, y1, x2, y2, hov ? BG_HOVER : BG_NORMAL);

        // 边框（选中 = 白框）
        int bc = active ? BD_ACTIVE : (hov ? BD_HOVER : BD_NORMAL);
        g.fill(x1,     y1,     x2, y1 + 1, bc);
        g.fill(x1, y2 - 1,     x2, y2,     bc);
        g.fill(x1,     y1, x1 + 1, y2,     bc);
        g.fill(x2 - 1, y1,     x2, y2,     bc);

        // 文字（带阴影，水平 / 垂直居中）
        int tx = x1 + (getWidth() - font.width(getMessage())) / 2;
        int ty = y1 + (getHeight() - 8) / 2;
        int txtCol = customTextColor != 0 ? customTextColor : (active ? TXT_ACT : TXT_COLOR);
        g.drawString(font, getMessage(), tx, ty, txtCol, true);
    }

    // ── 工厂辅助（简化内联调用） ──

    /** 普通平面按钮（字面量字符串）。 */
    public static FlatButton of(int x, int y, int w, int h, String label, Runnable action) {
        return new FlatButton(x, y, w, h, Component.literal(label), action);
    }

    /** 普通平面按钮（语言键）。 */
    public static FlatButton ofKey(int x, int y, int w, int h, String key, Runnable action) {
        return new FlatButton(x, y, w, h, Component.translatable(key), action);
    }

    /** 带激活状态的标签按钮（字面量字符串）。 */
    public static FlatButton tab(int x, int y, int w, int h, String label,
                                  Runnable action, BooleanSupplier activeCheck) {
        return new FlatButton(x, y, w, h, Component.literal(label), action).active(activeCheck);
    }

    /** 带激活状态的标签按钮（语言键）。 */
    public static FlatButton tabKey(int x, int y, int w, int h, String key,
                                     Runnable action, BooleanSupplier activeCheck) {
        return new FlatButton(x, y, w, h, Component.translatable(key), action).active(activeCheck);
    }
}
