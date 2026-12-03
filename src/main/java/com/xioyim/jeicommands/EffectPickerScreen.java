package com.xioyim.jeicommands;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * 效果选择器 —— 布局照 Healthy_Diets 的 {@code PotionPickerScreen}（300×218 面板、标题栏 + ✕、
 * 搜索框、16px 滚动行、ID 左灰 / 显示名右白、点击即选即返回）；另外加了"刷新列表"按钮与底部计数行。
 *
 * <p>数据来源 = {@code /jeiexport effects} 的产物 {@code config/jei_command/effect_list.txt}
 * （{@code id\tdisplay\tdescription}，{@code #} 行是头注释）——文件优先；不存在就现场跑一次导出核心
 * 再读（同 HD {@code loadPotionList / scanAndSavePotionList} 的先例）。行的悬浮提示显示描述列。
 */
public class EffectPickerScreen extends Screen {

    private static final int PANEL_W = 300;
    /** 218 = HD 版 210 + 8：给底部计数行让出整行空间，使列表区正好 10 行（见 CONTENT_H）。 */
    private static final int PANEL_H = 218;
    private static final int HEADER_H = 24;
    private static final int SEARCH_H = 22;
    private static final int FOOTER_H = 12; // 底部计数行（本屏比 HD 多的一条）
    /** 必须是 ROW_H 的整数倍——否则非整行滚动时末行会被底部计数行切掉一半。 */
    private static final int CONTENT_H = PANEL_H - HEADER_H - SEARCH_H - FOOTER_H; // 160 = 10 行
    private static final int ROW_H = 16;

    private static final int C_BG     = 0xFF1C1C1C;
    private static final int C_HEADER = 0xFF181818;
    private static final int C_SEARCH = 0xFF161616;
    private static final int C_BORDER = 0xFF555555;
    private static final int C_SEP    = 0xFF3A3A3A;
    private static final int C_TEXT   = 0xFFDDDDDD;
    private static final int C_LABEL  = 0xFF888888;
    private static final int C_HOVER  = 0xFF2A3040;

    private record Entry(String id, String name, String description) {}

    private final Screen parent;
    private final Consumer<String> onSelect;
    private List<Entry> allEntries;
    private List<Entry> filtered;

    private int px, py, contentTop;
    private int scrollOffset = 0;
    private EditBox searchBox;
    private String query = "";

    public EffectPickerScreen(Screen parent, Consumer<String> onSelect) {
        super(Component.translatable("jei_commands.effects.picker.title"));
        this.parent = parent;
        this.onSelect = onSelect;
        this.allEntries = loadEntries();
        this.filtered = new ArrayList<>(allEntries);
    }

    /** 文件优先；不存在就现场跑一次 {@code /jeiexport effects} 的核心再读。 */
    private static List<Entry> loadEntries() {
        Path file = effectListPath();
        if (!Files.exists(file)) ClientExportCommand.exportEffectsCore();
        if (!Files.exists(file)) return List.of();

        List<Entry> out = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] parts = line.split("\t", 3);
                if (parts.length < 2 || parts[0].isBlank()) continue;
                out.add(new Entry(parts[0], parts[1], parts.length > 2 ? parts[2] : ""));
            }
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[EffectPicker] Failed to read {}: {}", file, e.getMessage());
            return List.of();
        }
        return out;
    }

    private static Path effectListPath() {
        return JeiCommandsMod.CONFIG_DIR.resolve("effect_list.txt");
    }

    @Override
    protected void init() {
        px = (width  - PANEL_W) / 2;
        py = (height - PANEL_H) / 2;
        contentTop = py + HEADER_H + SEARCH_H;

        searchBox = new EditBox(font, px + 4, py + HEADER_H + 4, PANEL_W - 8, 14, Component.empty());
        searchBox.setMaxLength(100);
        searchBox.setHint(Component.translatable("jei_commands.effects.picker.search_hint"));
        searchBox.setTooltip(Tooltip.create(Component.translatable("jei_commands.effects.picker.search.tip")));
        searchBox.setResponder(q -> { query = q; applyFilter(q); });
        searchBox.setValue(query);
        applyFilter(query);
        addRenderableWidget(searchBox);

        int refreshW = font.width(Component.translatable("jei_commands.effects.picker.refresh")) + 8;
        FlatButton refresh = FlatButton.ofKey(px + PANEL_W - 18 - 2 - refreshW, py + 5, refreshW, 14,
                "jei_commands.effects.picker.refresh", this::refreshList);
        refresh.setTooltip(Tooltip.create(Component.translatable("jei_commands.effects.picker.refresh.tip")));
        addRenderableWidget(refresh);

        FlatButton close = FlatButton.of(px + PANEL_W - 18, py + 5, 14, 14, "✕", this::onClose);
        close.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.btn.close.tip")));
        addRenderableWidget(close);
    }

    /** 强制重导一次（等同 /jeiexport effects）再重读文件；底部计数行即刷新结果的反馈。 */
    private void refreshList() {
        ClientExportCommand.exportEffectsCore();
        allEntries = loadEntries();
        scrollOffset = 0;
        applyFilter(query);
    }

    private void applyFilter(String rawQuery) {
        String q = rawQuery.toLowerCase().trim();
        filtered = q.isEmpty()
                ? new ArrayList<>(allEntries)
                : allEntries.stream()
                    .filter(e -> e.id().toLowerCase().contains(q) || e.name().toLowerCase().contains(q))
                    .collect(Collectors.toList());
        scrollOffset = 0;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        // Dim overlay
        g.fill(0, 0, width, height, 0x88000000);
        // Border + panel
        g.fill(px - 1, py - 1, px + PANEL_W + 1, py + PANEL_H + 1, C_BORDER);
        g.fill(px, py, px + PANEL_W, py + PANEL_H, C_BG);
        // Header
        g.fill(px, py, px + PANEL_W, py + HEADER_H, C_HEADER);
        g.drawCenteredString(font, getTitle(), px + PANEL_W / 2, py + 8, C_TEXT);
        g.fill(px, py + HEADER_H, px + PANEL_W, py + HEADER_H + 1, C_SEP);
        // Search bar
        g.fill(px, py + HEADER_H, px + PANEL_W, py + HEADER_H + SEARCH_H, C_SEARCH);
        g.fill(px, py + HEADER_H + SEARCH_H - 1, px + PANEL_W, py + HEADER_H + SEARCH_H, C_SEP);

        // Rows
        String hoverDesc = null;
        g.enableScissor(px, contentTop, px + PANEL_W, contentTop + CONTENT_H);
        if (filtered.isEmpty()) {
            g.drawCenteredString(font, Component.translatable("jei_commands.effects.picker.empty"),
                    px + PANEL_W / 2, contentTop + CONTENT_H / 2 - 4, C_LABEL);
        } else {
            int y = contentTop - scrollOffset;
            for (Entry e : filtered) {
                if (y + ROW_H > contentTop && y < contentTop + CONTENT_H) {
                    boolean hov = mx >= px && mx < px + PANEL_W && my >= y && my < y + ROW_H;
                    if (hov) {
                        g.fill(px, y, px + PANEL_W, y + ROW_H, C_HOVER);
                        if (!e.description().isBlank()) hoverDesc = e.description();
                    }
                    g.drawString(font, e.id(), px + 4, y + 4, C_LABEL, false);
                    int nw = font.width(e.name());
                    g.drawString(font, e.name(), px + PANEL_W - 4 - nw, y + 4, C_TEXT, false);
                }
                y += ROW_H;
            }
        }
        g.disableScissor();
        g.fill(px, contentTop + CONTENT_H, px + PANEL_W, contentTop + CONTENT_H + 1, C_SEP);

        // Footer: count line（刷新 / 过滤后的即时反馈）
        g.drawString(font, Component.translatable("jei_commands.effects.picker.count", filtered.size()),
                px + 4, py + PANEL_H - 10, C_LABEL, false);

        super.render(g, mx, my, pt);
        if (hoverDesc != null) g.renderTooltip(font, Component.literal(hoverDesc), mx, my);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // The dim overlay is already drawn before the panel; suppress the 1.21 blur pass.
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        if (btn == 0 && mx >= px && mx < px + PANEL_W
                && my >= contentTop && my < contentTop + CONTENT_H) {
            int y = contentTop - scrollOffset;
            for (Entry e : filtered) {
                if (my >= y && my < y + ROW_H) {
                    onSelect.accept(e.id());
                    onClose();
                    return true;
                }
                y += ROW_H;
            }
        }
        return super.mouseClicked(mx, my, btn);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double delta) {
        int maxScroll = Math.max(0, filtered.size() * ROW_H - CONTENT_H);
        scrollOffset = (int) Math.max(0, Math.min(maxScroll, scrollOffset - delta * ROW_H));
        return true;
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
