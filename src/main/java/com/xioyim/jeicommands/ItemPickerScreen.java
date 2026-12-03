package com.xioyim.jeicommands;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.function.Consumer;

/**
 * 背包选物屏 —— 版式复刻 Spatial_Blueprint 的 {@code MaterialItemPickerScreen}：
 * 9×4 格、格 18px、前三行 = 主背包槽 9–35、第四行 = 热键栏 0–8（之间一条分隔线），
 * 只画图标不画数量、悬浮高亮 + 悬浮显示名字（外加一行灰色注册 ID）；
 * 去掉它的数量对话框 —— JEIC 只需要物品 ID，点击非空格即选取并返回父屏。
 * 配色改用 JEIC 自己的（与 /jeic、效果选择器一致）。
 */
public class ItemPickerScreen extends Screen {

    private static final int SLOT_SIZE = 18;
    private static final int GRID_COLS = 9;
    private static final int GRID_ROWS = 4;
    private static final int PANEL_PAD = 10;

    private static final int C_BG        = 0xFF1C1C1C;
    private static final int C_BORDER    = 0xFF555555;
    private static final int C_SEP       = 0xFF3A3A3A;
    private static final int C_SLOT_EMPTY = 0xFF151515;
    private static final int C_SLOT_ITEM  = 0xFF2A2A2A;
    private static final int C_HOVER     = 0x60FFFFFF;
    private static final int C_TITLE     = 0xFFFFAA;

    private final Screen parent;
    private final Consumer<String> onSelect;

    private int px, py, gx, gy;

    public ItemPickerScreen(Screen parent, Consumer<String> onSelect) {
        super(Component.translatable("jei_commands.item_picker.title"));
        this.parent = parent;
        this.onSelect = onSelect;
    }

    @Override
    protected void init() {
        gx = (width  - GRID_COLS * SLOT_SIZE) / 2;
        gy = (height - GRID_ROWS * SLOT_SIZE) / 2 - 8;
        int titleH = font.lineHeight + 6;
        px = gx - PANEL_PAD;
        py = gy - titleH - PANEL_PAD / 2;

        // ✕ 关闭（与 /jeic、效果选择器一致）
        int panelW = GRID_COLS * SLOT_SIZE + PANEL_PAD * 2;
        FlatButton close = FlatButton.of(px + panelW - 15, py + 2, 12, 12, "✕", this::onClose);
        close.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.btn.close.tip")));
        addRenderableWidget(close);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        g.fill(0, 0, this.width, this.height, 0x88000000);

        Inventory inv = Minecraft.getInstance().player != null
                ? Minecraft.getInstance().player.getInventory() : null;

        int panelW = GRID_COLS * SLOT_SIZE + PANEL_PAD * 2;
        int titleH = font.lineHeight + 6;
        int panelH = titleH + GRID_ROWS * SLOT_SIZE + PANEL_PAD;

        // 面板：边框 + 底
        g.fill(px - 1, py - 1, px + panelW + 1, py + panelH + 1, C_BORDER);
        g.fill(px, py, px + panelW, py + panelH, C_BG);

        // 标题
        String title = getTitle().getString();
        g.drawString(font, title, px + (panelW - font.width(title)) / 2, py + PANEL_PAD / 2, C_TITLE, false);

        // 9×4 格：前三行主背包（槽 9–35），第四行热键栏（槽 0–8）
        String hoverName = null;
        String hoverId = null;
        if (inv != null) {
            for (int row = 0; row < GRID_ROWS; row++) {
                for (int col = 0; col < GRID_COLS; col++) {
                    int slotIndex = (row < 3) ? (9 + row * 9 + col) : col;
                    ItemStack item = inv.getItem(slotIndex);
                    int sx = gx + col * SLOT_SIZE;
                    int sy = gy + row * SLOT_SIZE;

                    g.fill(sx, sy, sx + SLOT_SIZE - 1, sy + SLOT_SIZE - 1,
                            item.isEmpty() ? C_SLOT_EMPTY : C_SLOT_ITEM);

                    if (!item.isEmpty()) {
                        boolean hov = mx >= sx && mx < sx + SLOT_SIZE && my >= sy && my < sy + SLOT_SIZE;
                        if (hov) {
                            g.fill(sx, sy, sx + SLOT_SIZE - 1, sy + SLOT_SIZE - 1, C_HOVER);
                            hoverName = item.getHoverName().getString();
                            ResourceLocation id = BuiltInRegistries.ITEM.getKey(item.getItem());
                            hoverId = id == null ? null : id.toString();
                        }
                        g.renderItem(item, sx + 1, sy + 1);
                    }
                }
            }
        }

        // 热键栏与主背包之间的分割线
        int sepY = gy + 3 * SLOT_SIZE;
        g.fill(gx, sepY - 1, gx + GRID_COLS * SLOT_SIZE, sepY, C_SEP);

        super.render(g, mx, my, pt);

        if (hoverName != null) {
            Component tip = hoverId == null
                    ? Component.literal(hoverName)
                    : Component.literal(hoverName)
                            .append(Component.literal("\n"))
                            .append(Component.literal(hoverId).withStyle(ChatFormatting.GRAY));
            g.renderTooltip(font, tip, mx, my);
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            Inventory inv = Minecraft.getInstance().player != null
                    ? Minecraft.getInstance().player.getInventory() : null;
            if (inv != null) {
                for (int row = 0; row < GRID_ROWS; row++) {
                    for (int col = 0; col < GRID_COLS; col++) {
                        int sx = gx + col * SLOT_SIZE;
                        int sy = gy + row * SLOT_SIZE;
                        if (mx >= sx && mx < sx + SLOT_SIZE && my >= sy && my < sy + SLOT_SIZE) {
                            int slotIndex = (row < 3) ? (9 + row * 9 + col) : col;
                            ItemStack item = inv.getItem(slotIndex);
                            if (!item.isEmpty()) {
                                ResourceLocation id = BuiltInRegistries.ITEM.getKey(item.getItem());
                                if (id != null) {
                                    onSelect.accept(id.toString());
                                    onClose();
                                }
                            }
                            return true; // 空格子吞掉点击，不穿透
                        }
                    }
                }
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // The dim overlay is already drawn before the panel in render().
    }

    @Override
    public void onClose() { Minecraft.getInstance().setScreen(parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
