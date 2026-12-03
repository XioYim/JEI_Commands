package com.xioyim.jeicommands;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Small modal editor for one lang key. EditBox is single-line in 1.20.1, so a description is
 * edited as one row per line: only rows that actually have content get a box (plus a single
 * empty box when there is nothing yet), extra rows come from the "add row" button, and the
 * list scrolls with the mouse wheel once it is taller than the panel. Empty trailing rows are
 * dropped and the rest are joined with {@code \n} when saved. Clearing every row removes the
 * override (restores vanilla/JEED text).
 */
public class DescriptionEditScreen extends Screen {

    private static final int VISIBLE_ROWS = 12;
    private static final int ROW_H = 18;
    private static final int BOX_H = 16;
    private static final int PANEL_W = 440;
    private static final int TOP_H = 30;
    private static final int BOTTOM_H = 40;
    private static final int PANEL_H = TOP_H + VISIBLE_ROWS * ROW_H + BOTTOM_H;
    private static final int BUTTON_GAP = 6;

    private static final int C_PANEL = 0xFF202020;
    private static final int C_BORDER = 0xFF555555;
    private static final int C_TEXT = 0xFFFFFFFF;
    private static final int C_MUTED = 0xFFAAAAAA;

    /** Button background tints, multiplied over the vanilla gray button texture. */
    private static final int TINT_SAVE = 0xFF7DE07D; // 浅绿
    private static final int TINT_ADD = 0xFFF2E35C; // 黄
    private static final int TINT_RESET = 0xFFF59E2C; // 橙

    private final String langKey;
    private final Screen parent;
    private final List<String> initialLines;
    private final List<EditBox> boxes = new ArrayList<>();
    private int scrollOffset;

    public DescriptionEditScreen(String langKey, String initialText, Screen parent) {
        super(Component.translatable("jei_commands.desc_edit.title"));
        this.langKey = langKey;
        this.parent = parent;
        List<String> lines = initialText == null || initialText.isEmpty()
                ? new ArrayList<>()
                : new ArrayList<>(Arrays.asList(initialText.split("\n", -1)));
        while (!lines.isEmpty() && lines.get(lines.size() - 1).trim().isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        this.initialLines = lines;
    }

    @Override
    protected void init() {
        // Screen clears its widget lists before calling init() again (e.g. on window resize),
        // so rebuild our boxes from the live values instead of the initial text.
        List<String> values = boxes.isEmpty() ? new ArrayList<>(initialLines) : currentValues();
        boxes.clear();
        if (values.isEmpty()) values.add("");

        int x = (this.width - PANEL_W) / 2;
        int contentY = (this.height - PANEL_H) / 2 + TOP_H;
        int boxW = PANEL_W - 20;
        for (String value : values) {
            EditBox box = new EditBox(this.font, x + 10, contentY, boxW, BOX_H, Component.empty());
            box.setMaxLength(1000);
            box.setValue(value);
            this.boxes.add(box);
            this.addRenderableWidget(box);
        }

        int y = (this.height - PANEL_H) / 2;
        int buttonY = y + TOP_H + VISIBLE_ROWS * ROW_H + 10;
        int totalW = PANEL_W - 20;
        int buttonW = (totalW - BUTTON_GAP * 3) / 4;
        int bx = x + 10;
        Button save = new TintedButton(bx, buttonY, buttonW, 20,
                Component.translatable("jei_commands.desc_edit.save"), b -> save(), TINT_SAVE);
        save.setTooltip(Tooltip.create(Component.translatable("jei_commands.desc_edit.hint")));
        this.addRenderableWidget(save);
        bx += buttonW + BUTTON_GAP;
        this.addRenderableWidget(new TintedButton(bx, buttonY, buttonW, 20,
                Component.translatable("jei_commands.desc_edit.reset"), b -> reset(), TINT_RESET));
        bx += buttonW + BUTTON_GAP;
        this.addRenderableWidget(new TintedButton(bx, buttonY, buttonW, 20,
                Component.translatable("jei_commands.desc_edit.add_row"), b -> addRow(), TINT_ADD));
        bx += buttonW + BUTTON_GAP;
        // Last button takes whatever width is left so the four always fill the row exactly.
        this.addRenderableWidget(Button.builder(Component.translatable("jei_commands.desc_edit.cancel"), b -> onClose())
                .bounds(bx, buttonY, x + PANEL_W - 10 - bx, 20).build());

        scrollOffset = Mth.clamp(scrollOffset, 0, maxScroll());
        layoutBoxes();
        this.setInitialFocus(this.boxes.get(scrollOffset));
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // 1.21.1: Screen.render() calls renderBackground() itself; leave it empty so the
        // panel drawn in render() is not blurred/dimmed a second time after being painted.
        // Same pattern as ConfigScreen / ItemPickerScreen / VisibilityRuleScreen / EffectPickerScreen.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int x = (this.width - PANEL_W) / 2;
        int y = (this.height - PANEL_H) / 2;

        // 1px 边框线，每边只画中间一半，四角留空（原来是一整圈 2px 实框）。
        int bx0 = x - 1, bx1 = x + PANEL_W + 1;
        int by0 = y - 1, by1 = y + PANEL_H + 1;
        int halfW = (bx1 - bx0) / 4;
        int halfH = (by1 - by0) / 4;
        graphics.fill(bx0 + halfW, by0, bx1 - halfW, by0 + 1, C_BORDER); // 上
        graphics.fill(bx0 + halfW, by1 - 1, bx1 - halfW, by1, C_BORDER); // 下
        graphics.fill(bx0, by0 + halfH, bx0 + 1, by1 - halfH, C_BORDER); // 左
        graphics.fill(bx1 - 1, by0 + halfH, bx1, by1 - halfH, C_BORDER); // 右
        graphics.fill(x, y, x + PANEL_W, y + PANEL_H, C_PANEL);
        graphics.drawString(this.font, this.title, x + 10, y + 8, C_TEXT);
        graphics.drawString(this.font, Component.translatable("jei_commands.desc_edit.key", langKey),
                x + 10, y + 19, C_MUTED);
        if (maxScroll() > 0) {
            String range = (scrollOffset + 1) + "-" + Math.min(scrollOffset + VISIBLE_ROWS, boxes.size())
                    + "/" + boxes.size();
            graphics.drawString(this.font, range, x + PANEL_W - 10 - this.font.width(range), y + 8, C_MUTED);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        int max = maxScroll();
        if (max > 0 && isInContent(mouseX, mouseY)) {
            int next = Mth.clamp(scrollOffset - (int) Math.signum(delta), 0, max);
            if (next != scrollOffset) {
                scrollOffset = next;
                // Don't leave keyboard focus on a box that just scrolled out of view.
                if (getFocused() instanceof EditBox) setFocused(null);
                layoutBoxes();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, delta);
    }

    private boolean isInContent(double mouseX, double mouseY) {
        int x = (this.width - PANEL_W) / 2;
        int contentY = (this.height - PANEL_H) / 2 + TOP_H;
        return mouseX >= x && mouseX <= x + PANEL_W
                && mouseY >= contentY && mouseY <= contentY + VISIBLE_ROWS * ROW_H;
    }

    private int maxScroll() {
        return Math.max(0, boxes.size() - VISIBLE_ROWS);
    }

    private void layoutBoxes() {
        int x = (this.width - PANEL_W) / 2;
        int contentY = (this.height - PANEL_H) / 2 + TOP_H;
        for (int i = 0; i < boxes.size(); i++) {
            EditBox box = boxes.get(i);
            int row = i - scrollOffset;
            if (row >= 0 && row < VISIBLE_ROWS) {
                box.setX(x + 10);
                box.setY(contentY + row * ROW_H);
                box.visible = true;
                box.active = true;
            } else {
                box.visible = false;
                box.active = false;
            }
        }
    }

    private List<String> currentValues() {
        List<String> values = new ArrayList<>(boxes.size());
        for (EditBox box : boxes) values.add(box.getValue());
        return values;
    }

    private void addRow() {
        int x = (this.width - PANEL_W) / 2;
        EditBox box = new EditBox(this.font, x + 10, 0, PANEL_W - 20, BOX_H, Component.empty());
        box.setMaxLength(1000);
        this.boxes.add(box);
        this.addRenderableWidget(box);
        scrollOffset = maxScroll();
        layoutBoxes();
        this.setFocused(box);
    }

    private void save() {
        List<String> lines = currentValues();
        while (!lines.isEmpty() && lines.get(lines.size() - 1).trim().isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        String text = String.join("\n", lines);
        DescOverrideStore.put(langKey, text);
        DescEditHandler.refreshJeedDescriptions(parent, langKey);
        if (Minecraft.getInstance().player != null) {
            Minecraft.getInstance().player.sendSystemMessage(Component.translatable(lines.isEmpty()
                    ? "jei_commands.desc_edit.restored"
                    : "jei_commands.desc_edit.saved"));
        }
        onClose();
    }

    /**
     * 一键重置：删除这条覆盖并立即关闭，让 JEI 回到原版 / 模组自带的描述。
     */
    private void reset() {
        DescOverrideStore.put(langKey, "");
        DescEditHandler.refreshJeedDescriptions(parent, langKey);
        if (Minecraft.getInstance().player != null) {
            Minecraft.getInstance().player.sendSystemMessage(
                    Component.translatable("jei_commands.desc_edit.restored"));
        }
        onClose();
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) this.minecraft.setScreen(parent);
    }

    /**
     * Vanilla button with a coloured label — no background tint. The message carries the colour
     * in its style, so the vanilla nine-slice texture and hover/disabled states stay untouched;
     * only the text changes colour. (Original 1.20.1 code painted a translucent background fill
     * instead; that read as "the button changed colour" rather than "the text changed colour".)
     */
    private static final class TintedButton extends Button {
        TintedButton(int x, int y, int width, int height, Component message, OnPress onPress, int tint) {
            super(x, y, width, height,
                    message.copy().withStyle(style -> style.withColor(tint)),
                    onPress, narration -> narration.get());
        }
    }
}
