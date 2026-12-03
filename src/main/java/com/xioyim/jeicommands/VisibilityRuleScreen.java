package com.xioyim.jeicommands;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 单条可见性规则的编辑子屏（从 {@link ConfigScreen} 的可见性页打开，[完成] 把结果交回父屏工作副本）。
 *
 * <p>顶部：名称 + 条件（tag / scoreboard 切换、value、operator、score）。
 * 内容区按内部小 tab 分四块：基本（force_delete + hide_categories）/ 物品 / 配方 / 信息行。
 * 物品列表用 {@link ItemPickerScreen} 选物；配方与信息行是文本行。校验（名称非空唯一、条件值非空）
 * 在 [完成] 时进行，不通过就在底部状态行提示、不关闭。
 */
public class VisibilityRuleScreen extends Screen {

    private static final int PANEL_W = 480;
    private static final int PANEL_H = 240;
    private static final int PAD = 4;
    private static final int ROW_H = 18;
    private static final int TAB_H = 20; // 原版按钮高度（内部 tab 用原版样式，见 TabButton）
    private static final int DEL_W = 16;
    private static final int GAP = 2;

    private static final int C_BG     = 0xFF1C1C1C;
    private static final int C_BORDER = 0xFF555555;
    private static final int C_SEP    = 0xFF3A3A3A;
    private static final int C_LABEL  = 0xFF888888;
    private static final int C_TEXT   = 0xFFDDDDDD;
    private static final int C_ERR    = 0xFFFF5555;

    /** hide_categories 只支持这几个（见 JeiVisibilityConfig 的注释）；CATEGORY_KEYS 是对应的 lang 子键（显示名 / tooltip）。 */
    private static final String[] CATEGORIES = {
            "minecraft:fuel", "minecraft:anvil", "minecraft:brewing", "minecraft:compostable", "jei:information"
    };
    private static final String[] CATEGORY_KEYS = {"fuel", "anvil", "brewing", "compostable", "information"};
    private static final String[] OPERATORS = {">=", ">", "==", "<", "<="};

    private static final String[] TAB_KEYS = {
            "jei_commands.config.visibility.tab.basic",
            "jei_commands.config.visibility.tab.items",
            "jei_commands.config.visibility.tab.recipes",
            "jei_commands.config.visibility.tab.info",
    };

    private final Screen parent;
    private final Consumer<JeiVisibilityConfig.RuleView> onDone;

    // ── 工作副本 ──
    private String  name;
    private String  condType;
    private String  condValue;
    private String  operator;
    private String  scoreText;
    private boolean forceDelete;
    private final List<String> items   = new ArrayList<>();
    private final List<String> recipes = new ArrayList<>();
    private final List<String> info    = new ArrayList<>();
    private final Set<String>  cats    = new LinkedHashSet<>();

    private int activeTab = 0; // 0 基本 / 1 物品 / 2 配方 / 3 信息行
    private int rowScroll = 0;

    private int px, py;
    private int nameY, condY, tabY, sepY, contentTop, contentBottom, statusY, bottomY;

    // ── 控件 ──
    private EditBox nameBox, valueBox, scoreBox;
    private final List<EditBox> rowBoxes = new ArrayList<>(); // 配方 / 信息行的文本框
    private final List<Integer> rowBoxIdx = new ArrayList<>();

    private Component statusMsg = null;
    private boolean   statusError = false;

    public VisibilityRuleScreen(Screen parent, JeiVisibilityConfig.RuleView view,
                                Consumer<JeiVisibilityConfig.RuleView> onDone) {
        super(Component.translatable("jei_commands.config.visibility.editor.title"));
        this.parent = parent;
        this.onDone = onDone;
        JeiVisibilityConfig.Rule r = view.rule();
        this.name       = view.name();
        this.condType   = r.condition().type();
        this.condValue  = r.condition().value();
        this.operator   = r.condition().operator();
        this.scoreText  = String.valueOf(r.condition().score());
        this.forceDelete = r.forceDelete();
        this.items.addAll(r.items());
        this.recipes.addAll(r.recipeIds());
        this.info.addAll(r.info());
        this.cats.addAll(r.hideCategories());
    }

    @Override
    protected void init() {
        px = (width  - PANEL_W) / 2;
        py = (height - PANEL_H) / 2;

        commitBoxes(); // 窗口缩放重生控件前，先把已输入内容落回工作副本

        nameY        = py + PAD;
        condY        = nameY + 22;
        tabY         = condY + 22;
        sepY         = tabY + TAB_H + 3;   // tab 行下方 3px 处的分割线
        contentTop   = sepY + 1 + 3;       // 分割线 1px + 内容区上方 3px（与 tab 侧等距）
        bottomY      = py + PANEL_H - PAD - 16;
        statusY      = bottomY - 12;
        contentBottom = statusY - 4;

        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        rowBoxes.clear();
        rowBoxIdx.clear();

        FlatButton close = FlatButton.of(px + PANEL_W - PAD - 14, nameY, 14, 16, "✕", this::onClose);
        close.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.visibility.cancel.tip")));
        addRenderableWidget(close);

        int labelW = 40;
        int boxX = px + PAD + labelW;
        int boxW = PANEL_W - PAD - labelW - PAD - 18; // 右侧留 ✕ 的位置
        nameBox = new EditBox(font, boxX, nameY, boxW, 16, Component.empty());
        nameBox.setMaxLength(48);
        nameBox.setValue(name);
        nameBox.setHint(Component.translatable("jei_commands.config.visibility.name_hint"));
        nameBox.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.visibility.name.tip")));
        addRenderableWidget(nameBox);

        buildCondRow();

        // 内部小 tab：4 个原版按钮，均分面板宽（拉长到整个 UI 宽度）
        int tabAreaX = px + PAD;
        int tabW = (PANEL_W - 2 * PAD - (TAB_KEYS.length - 1) * GAP) / TAB_KEYS.length;
        for (int i = 0; i < TAB_KEYS.length; i++) {
            final int tab = i;
            TabButton btn = new TabButton(tabAreaX + i * (tabW + GAP), tabY, tabW, TAB_H,
                    Component.translatable(TAB_KEYS[i]),
                    () -> { commitBoxes(); activeTab = tab; rowScroll = 0; rebuild(); },
                    () -> activeTab == tab);
            btn.setTooltip(Tooltip.create(Component.translatable(TAB_KEYS[i] + ".tip")));
            addRenderableWidget(btn);
        }

        buildContentWidgets();

        // 底部：[内容相关的添加按钮] … [复制路径][完成]
        FlatButton done = FlatButton.ofKey(px + PANEL_W - PAD - 60, bottomY, 60, 16,
                "jei_commands.config.visibility.done", this::onDonePressed);
        done.textColor(0xFF55FF55);
        done.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.visibility.done.tip")));
        addRenderableWidget(done);

        // 「复制路径」：紧挨「完成」左侧，复制这条规则的 .toml 位置
        String cpKey = "jei_commands.config.btn.copy_path";
        int cpW = font.width(Component.translatable(cpKey)) + 8;
        FlatButton cp = FlatButton.ofKey(px + PANEL_W - PAD - 60 - GAP - cpW, bottomY, cpW, 16,
                cpKey, this::copyRulePath);
        cp.setTooltip(Tooltip.create(Component.translatable(cpKey + ".tip")));
        addRenderableWidget(cp);

        if (activeTab == 1) {
            String k = "jei_commands.config.visibility.btn.add_item";
            int w = font.width(Component.translatable(k)) + 8;
            FlatButton add = FlatButton.ofKey(px + PAD, bottomY, w, 16, k,
                    () -> Minecraft.getInstance().setScreen(new ItemPickerScreen(this, items::add)));
            add.setTooltip(Tooltip.create(Component.translatable(k + ".tip")));
            addRenderableWidget(add);
        } else if (activeTab == 2) {
            String k = "jei_commands.config.visibility.btn.add_recipe";
            int w = font.width(Component.translatable(k)) + 8;
            FlatButton add = FlatButton.ofKey(px + PAD, bottomY, w, 16, k, () -> addRow(recipes));
            add.setTooltip(Tooltip.create(Component.translatable(k + ".tip")));
            addRenderableWidget(add);
        } else if (activeTab == 3) {
            String k = "jei_commands.config.visibility.btn.add_info";
            int w = font.width(Component.translatable(k)) + 8;
            FlatButton add = FlatButton.ofKey(px + PAD, bottomY, w, 16, k, () -> addRow(info));
            add.setTooltip(Tooltip.create(Component.translatable(k + ".tip")));
            addRenderableWidget(add);
        }
    }

    private void buildCondRow() {
        int labelW = 40;
        int x = px + PAD + labelW;
        String tagKey = "jei_commands.config.visibility.cond.tag";
        String sbKey  = "jei_commands.config.visibility.cond.scoreboard";
        int tagW = font.width(Component.translatable(tagKey)) + 10;
        int sbW  = font.width(Component.translatable(sbKey)) + 10;
        int opW  = 30;
        int scoreW = 44;
        int valueW = PANEL_W - PAD - labelW - PAD - tagW - sbW - opW - scoreW - 4 * GAP;

        FlatButton tag = FlatButton.tabKey(x, condY, tagW, 16, tagKey,
                () -> setCondType("tag"), () -> "tag".equals(condType));
        tag.setTooltip(Tooltip.create(Component.translatable(tagKey + ".tip")));
        addRenderableWidget(tag);
        x += tagW + GAP;
        FlatButton scoreboard = FlatButton.tabKey(x, condY, sbW, 16, sbKey,
                () -> setCondType("scoreboard"), () -> "scoreboard".equals(condType));
        scoreboard.setTooltip(Tooltip.create(Component.translatable(sbKey + ".tip")));
        addRenderableWidget(scoreboard);
        x += sbW + GAP;

        valueBox = new EditBox(font, x, condY, valueW, 16, Component.empty());
        valueBox.setMaxLength(120);
        valueBox.setValue(condValue);
        valueBox.setHint(Component.translatable("jei_commands.config.visibility.value_hint"));
        valueBox.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.visibility.value.tip")));
        addRenderableWidget(valueBox);
        x += valueW + GAP;

        boolean sb = "scoreboard".equals(condType);
        FlatButton opBtn = FlatButton.of(x, condY, opW, 16, operator, this::cycleOperator);
        opBtn.active = sb;
        opBtn.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.visibility.op.tip")));
        addRenderableWidget(opBtn);
        x += opW + GAP;

        scoreBox = new EditBox(font, x, condY, scoreW, 16, Component.empty());
        scoreBox.setMaxLength(9);
        scoreBox.setValue(scoreText);
        scoreBox.setFilter(s -> s.matches("\\d*"));
        scoreBox.active = sb;
        scoreBox.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.visibility.score.tip")));
        addRenderableWidget(scoreBox);
    }

    private void buildContentWidgets() {
        int rowH = ROW_H - 2;
        int visible = Math.max(1, (contentBottom - contentTop) / ROW_H);
        if (activeTab == 0) {
            // 基本页 6 个按钮（强制删除 + 5 个分类）：全部等宽、水平居中
            String fdKey = forceDelete
                    ? "jei_commands.config.visibility.force_delete.on"
                    : "jei_commands.config.visibility.force_delete.off";
            int w = font.width(Component.translatable(fdKey)) + 20;
            for (String k : CATEGORY_KEYS) {
                w = Math.max(w, font.width("\u2610 " + Component.translatable(
                        "jei_commands.config.visibility.cat." + k).getString()) + 20);
            }
            int cx = px + (PANEL_W - w) / 2;

            int y = contentTop;
            FlatButton fd = FlatButton.of(cx, y, w, 16, Component.translatable(fdKey).getString(),
                    () -> { forceDelete = !forceDelete; rebuild(); });
            fd.textColor(forceDelete ? 0xFFFF5555 : 0xFF6B7280);
            fd.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.visibility.force_delete.tip")));
            addRenderableWidget(fd);
            y += 22;
            for (int i = 0; i < CATEGORIES.length; i++) {
                final String c = CATEGORIES[i];
                String nameKey = "jei_commands.config.visibility.cat." + CATEGORY_KEYS[i];
                boolean on = cats.contains(c);
                FlatButton cb = FlatButton.tab(cx, y, w, 16,
                        (on ? "\u2611 " : "\u2610 ") + Component.translatable(nameKey).getString(),
                        () -> { if (!cats.remove(c)) cats.add(c); rebuild(); },
                        () -> cats.contains(c));
                cb.setTooltip(Tooltip.create(Component.translatable(nameKey + ".tip")));
                addRenderableWidget(cb);
                y += 18;
            }
        } else if (activeTab == 1) {
            int maxScroll = Math.max(0, (items.size() - visible) * ROW_H);
            rowScroll = clamp(rowScroll, 0, maxScroll);
            int y0 = contentTop - rowScroll;
            for (int i = 0; i < items.size(); i++) {
                int y = y0 + i * ROW_H;
                if (y < contentTop || y + rowH > contentBottom) continue;
                final int idx = i;
                FlatButton del = FlatButton.of(px + PANEL_W - PAD - DEL_W, y, DEL_W, rowH, "✕",
                        () -> { items.remove(idx); rebuild(); });
                del.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.btn.delete.tip")));
                addRenderableWidget(del);
            }
        } else {
            List<String> src = activeTab == 2 ? recipes : info;
            int maxScroll = Math.max(0, (src.size() - visible) * ROW_H);
            rowScroll = clamp(rowScroll, 0, maxScroll);
            int y0 = contentTop - rowScroll;
            for (int i = 0; i < src.size(); i++) {
                int y = y0 + i * ROW_H;
                if (y < contentTop || y + rowH > contentBottom) continue;
                final int idx = i;
                int boxW = PANEL_W - 2 * PAD - DEL_W - GAP;
                EditBox box = new EditBox(font, px + PAD, y, boxW, rowH, Component.empty());
                box.setMaxLength(200);
                box.setValue(src.get(i));
                box.setTooltip(Tooltip.create(Component.translatable(activeTab == 2
                        ? "jei_commands.config.visibility.recipe.tip" : "jei_commands.config.visibility.info.tip")));
                addRenderableWidget(box);
                rowBoxes.add(box);
                rowBoxIdx.add(idx);
                FlatButton del = FlatButton.of(px + PAD + boxW + GAP, y, DEL_W, rowH, "✕",
                        () -> { commitBoxes(); src.remove(idx); rebuild(); });
                del.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.btn.delete.tip")));
                addRenderableWidget(del);
            }
        }
    }

    // ── 工作副本同步 ──

    private void commitBoxes() {
        if (nameBox != null) name = nameBox.getValue();
        if (valueBox != null) condValue = valueBox.getValue();
        if (scoreBox != null) scoreText = scoreBox.getValue();
        List<String> src = activeTab == 2 ? recipes : (activeTab == 3 ? info : null);
        if (src != null) {
            for (int i = 0; i < rowBoxes.size(); i++) {
                int idx = rowBoxIdx.get(i);
                if (idx >= 0 && idx < src.size()) src.set(idx, rowBoxes.get(i).getValue());
            }
        }
    }

    private void setCondType(String t) {
        commitBoxes();
        condType = t;
        rebuild();
    }

    private void cycleOperator() {
        int i = 0;
        for (int k = 0; k < OPERATORS.length; k++) if (OPERATORS[k].equals(operator)) { i = k; break; }
        operator = OPERATORS[(i + 1) % OPERATORS.length];
        rebuild();
    }

    private void addRow(List<String> src) {
        commitBoxes();
        src.add("");
        rowScroll = Integer.MAX_VALUE; // buildContentWidgets 里 clamp 修正
        rebuild();
    }

    /** [复制路径]：把这条规则的文件位置复制到剪贴板（文件名 = 当前名称，与 [完成] 同一口径）。 */
    private void copyRulePath() {
        commitBoxes();
        String n = (name == null || name.isBlank()) ? "rule" : name.trim();
        String p = JeiVisibilityConfig.CONFIG_DIR.resolve(n + ".toml").toAbsolutePath().toString();
        Minecraft.getInstance().keyboardHandler.setClipboard(p);
        setStatus(Component.translatable("jei_commands.config.copy_path.done"), false);
        rebuild();
    }

    private void onDonePressed() {
        commitBoxes();
        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) { setStatus(Component.translatable("jei_commands.config.visibility.err.name"), true); return; }
        String v = condValue == null ? "" : condValue.trim();
        if (v.isEmpty()) { setStatus(Component.translatable("jei_commands.config.visibility.err.value"), true); return; }

        int score = 0;
        try { score = Math.max(0, Integer.parseInt(scoreText == null ? "" : scoreText.trim())); }
        catch (NumberFormatException ignored) { /* 空 / 非数字 → 0 */ }

        JeiVisibilityConfig.Rule rule = new JeiVisibilityConfig.Rule(
                new JeiVisibilityConfig.Condition(
                        "scoreboard".equals(condType) ? "scoreboard" : "tag", v, operator, score),
                clean(items), clean(recipes), new ArrayList<>(cats), forceDelete, clean(info));
        onDone.accept(new JeiVisibilityConfig.RuleView(n, rule));
        Minecraft.getInstance().setScreen(parent);
    }

    private static List<String> clean(List<String> in) {
        List<String> out = new ArrayList<>();
        for (String s : in) if (s != null && !s.isBlank()) out.add(s.trim());
        return out;
    }

    private void setStatus(Component msg, boolean error) {
        statusMsg = msg;
        statusError = error;
    }

    // ── 渲染 ──

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        g.fill(0, 0, width, height, 0x88000000);
        g.fill(px - 1, py - 1, px + PANEL_W + 1, py + PANEL_H + 1, C_BORDER);
        g.fill(px, py, px + PANEL_W, py + PANEL_H, C_BG);

        g.drawString(font, Component.translatable("jei_commands.config.visibility.lbl.name"),
                px + PAD, nameY + 5, C_LABEL, false);
        g.drawString(font, Component.translatable("jei_commands.config.visibility.lbl.cond"),
                px + PAD, condY + 5, C_LABEL, false);
        // tab 行下的分割线（内容区起点）
        g.fill(px, sepY, px + PANEL_W, sepY + 1, C_SEP);

        if (activeTab == 1) {
            if (items.isEmpty()) {
                g.drawCenteredString(font, Component.translatable("jei_commands.config.visibility.empty_items"),
                        px + PANEL_W / 2, contentTop + 20, C_LABEL);
            } else {
                int maxScroll = Math.max(0, (items.size() - Math.max(1, (contentBottom - contentTop) / ROW_H)) * ROW_H);
                int y0 = contentTop - clamp(rowScroll, 0, maxScroll);
                for (int i = 0; i < items.size(); i++) {
                    int y = y0 + i * ROW_H;
                    if (y < contentTop || y + ROW_H - 2 > contentBottom) continue;
                    g.drawString(font, font.plainSubstrByWidth(itemDisplayName(items.get(i)), PANEL_W - 2 * PAD - DEL_W - 4),
                            px + PAD + 2, y + 4, C_TEXT, false);
                }
            }
        }

        if (statusMsg != null) {
            g.drawCenteredString(font, statusMsg, px + PANEL_W / 2, statusY, statusError ? C_ERR : C_LABEL);
        }

        super.render(g, mx, my, pt);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // The dim overlay is already drawn before the panel; suppress the 1.21 blur pass.
    }

    private String itemDisplayName(String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        Item item = rl != null && BuiltInRegistries.ITEM.containsKey(rl) ? BuiltInRegistries.ITEM.get(rl) : null;
        return item == null ? id : new ItemStack(item).getHoverName().getString();
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double delta) {
        int visible = Math.max(1, (contentBottom - contentTop) / ROW_H);
        int size = activeTab == 1 ? items.size() : (activeTab == 2 ? recipes.size() : (activeTab == 3 ? info.size() : 0));
        int max = Math.max(0, (size - visible) * ROW_H);
        if (max > 0 && mx >= px && mx <= px + PANEL_W && my >= contentTop && my <= contentBottom) {
            commitBoxes();
            rowScroll = clamp(rowScroll - (int) delta * ROW_H, 0, max);
            rebuild();
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, delta);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    /** 原版按钮样式的内部小 tab：选中 = 原版置灰（active=false），不画外框（同 /jeic 顶部页签）。 */
    private static final class TabButton extends Button {
        private final BooleanSupplier selected;

        TabButton(int x, int y, int w, int h, Component label, Runnable onClick, BooleanSupplier selected) {
            super(x, y, w, h, label, b -> onClick.run(), DEFAULT_NARRATION);
            this.selected = selected;
        }

        @Override
        public void renderWidget(GuiGraphics g, int mx, int my, float pt) {
            this.active = !selected.getAsBoolean(); // 选中 → 原版禁用（灰）样式
            super.renderWidget(g, mx, my, pt);
        }
    }

    private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }
}
