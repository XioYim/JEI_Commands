package com.xioyim.jeicommands;

import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.vanilla.IJeiFuelingRecipe;
import mezz.jei.api.recipe.vanilla.IJeiIngredientInfoRecipe;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.ClientLanguage;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * {@code /jeic} —— JEIC 配置界面。布局 / 配色照 Healthy_Diets 的 {@code /hdui stage}
 * （StageManageScreen 同款）：无标题栏 480×247 居中面板，顶部两行组页签（原版按钮）、内容区全宽
 * （原左侧栏空间并入）；绿 = 开启、红 = 关闭、金 = 保存。
 *
 * <p>编辑流：开关类点击即存（配置项 set 自带"写内存 + 落盘 + 立即生效"）；列表类走"工作副本"——
 * 输入框内容在滚动 / 增删 / 保存前先 commit 回 workingSet，点金色保存才写盘。
 * 切分组不自动保存（未点保存的编辑丢弃），与 HD 一致。
 *
 * <p>行 1 = 功能合集 / Tooltip管理 / 药水效果管理；行 2 = 信息页管理 / 燃料管理 / 可见性规则。
 * 服务端权威数据（禁用 / 燃烧值 / 可见性规则）从服务端请求（G2 三包）；可见性规则整集另走
 * PacketVisibilitySync 广播（客户端只读快照），单条规则在 {@link VisibilityRuleScreen} 子屏里编辑。
 */
public class ConfigScreen extends Screen {

    // ── 面板尺寸 / 配色（照 /hdui stage）──
    static final int PANEL_W = 480;
    private static final int TAB_ROW_H = 20;
    private static final int BTN_H = TAB_ROW_H - 1;
    private static final int VISIBLE_ROWS = 10;
    private static final int PAD = 3;
    private static final int GAP = 2; // 按钮间距（顶部行距 = 同值，见 TOP_TABS_H）
    private static final int CONTENT_H = PAD + (VISIBLE_ROWS - 1) * TAB_ROW_H + BTN_H + PAD; // 205
    private static final int TOP_TABS_H = PAD + 20 + GAP + 20 + PAD;                      // 顶部两行页签（行距 = 按钮间距）
    static final int PANEL_H = CONTENT_H + TOP_TABS_H;
    private static final int CONTENT_W = PANEL_W - 6; // 474（原侧栏 140 空间并入内容区）

    private static final int C_SIDEBAR = 0xFF1E1E1E;
    private static final int C_CONTENT = 0xFF1C1C1C;
    private static final int C_BORDER  = 0xFF555555;
    private static final int C_SEP     = 0xFF3A3A3A;

    private static final int COL_ON   = 0xFF55FF55;
    private static final int COL_OFF  = 0xFFFF5555;
    private static final int COL_SAVE = 0xFFFFD700;

    private static final int ROW_H = 18; // 列表行距（同 stage 屏 CMD_ROW_H）
    private static final int DEL_W = 16;
    private static final int STATUS_H = 12; // 底部状态行（导出等动作的反馈）
    private static final int MAP_LEFT_W = 118; // 两栏编辑器：左栏（物品列表）宽度
    private static final int MAP_GAP    = 4;   // 两栏之间的间隙（含分隔线）
    private static final int CI_LEFT_W  = 150; // 信息页左栏宽度（比 tooltip 页宽：行里多一个状态按钮）
    private static final long DOUBLE_CLICK_MS = 300; // 信息页行"双击开 JEI 信息页"的判定窗

    // ── 组页签（顶部两行 3+3，固定显示顺序；visibility 编辑器排期中）──
    // 2026-10-08：组内子页签机制整体删除（e39）——燃料合并成一页后，再没有任何组有子页签
    private static final String[] DISPLAY_ORDER = {
            "tools", "tooltip_blacklist", "jeed_effect", "info_page", "fuel_hide", "visibility"
    };

    private final List<Configs.Def> groups = new ArrayList<>();
    private Configs.Def selectedGroup = null;

    // ── 列表编辑器状态（工作副本）──
    private int setListTop = 0;
    private final List<String> workingSet = new ArrayList<>();
    private int setScrollOffset = 0;

    // ── 燃料管理页（一张表两种状态：服务端覆盖 / 客户端隐藏）──
    private final LinkedHashMap<String, Integer> ssFuel = new LinkedHashMap<>(); // 服务端燃烧值工作副本（保持顺序）
    private final LinkedHashSet<String> fuelHidden = new LinkedHashSet<>(); // 客户端隐藏名单工作副本（jei_fuel_hide.toml 的 item_ids）
    private final java.util.Set<String> ssDisabledCache = new LinkedHashSet<>(); // 效果禁用数据缓存（服务端回执）
    private int ssTop = 0;                 // 列表顶部
    private int ssFuelScroll = 0;          // 列表滚动
    private EditBox fuelThresholdBox = null; // 阈值输入（保存按钮右边，留空 = 不按阈值过滤）
    private String fuelThresholdText = null; // 阈值的未保存草稿
    private final List<String> fuelRows = new ArrayList<>(); // 本帧行（物品 ID，顺序 = 服务端表 + 仅隐藏的）
    private final List<EditBox> fuelBoxes = new ArrayList<>();   // 行内燃烧值输入框（与 fuelRowIdx 对应）
    private final List<Integer> fuelRowY = new ArrayList<>();
    private final List<Integer> fuelRowIdx = new ArrayList<>();
    private final List<GuiEventListener> fuelRowWidgets = new ArrayList<>(); // 行控件（重建时只摘这批）
    private int fuelLastClickIdx = -1;     // 行双击判定：上次点的是哪一行
    private long fuelLastClickMs = 0;

    // ── 药水效果管理页（效果管理：行内切换 隐藏中 ⇄ 已禁用；隐藏 = 客户端本地，禁用 = 服务端权威）──
    private final java.util.Set<String> jdDisabled = new LinkedHashSet<>(); // 行状态：已禁用（服务端集）
    private final java.util.Set<String> jdHidden = new LinkedHashSet<>();   // 行状态：隐藏中（客户端集）
    private final List<Integer> jeedRowY = new ArrayList<>();
    private final List<Integer> jeedRowIdx = new ArrayList<>();
    private final List<GuiEventListener> jeedRowWidgets = new ArrayList<>(); // 行控件（筛选变化时只摘这批重建）
    private int jeedLineEndY = 0;          // 水平分割线 y（同 Tooltip 布局，无竖线）
    private String jeedQuery = "";         // 搜索框筛选词（空格分隔多词，全部命中才算）
    private Language jeedEnglishLang = null; // 懒加载的 en_us（筛选"英文名"用，失败则退回当前语言）

    // ── 信息页编辑器状态（物品 → 多行说明文本 + 是否覆盖原信息页；HD 导出的条目只读）──
    private ConfigEntry<List<JeiCustomInfoConfig.InfoEntry>> ciEntry = null;
    private final List<JeiCustomInfoConfig.InfoEntry> ciItems = new ArrayList<>(); // 全量快照（hd + own + 仅隐藏行）
    private final LinkedHashSet<String> ciHide = new LinkedHashSet<>(); // jei_info_hide.toml 工作副本（保存才写盘）
    private final Map<String, String> ciHdFiles = new LinkedHashMap<>(); // 加载时 HD 条目的 物品ID → hd_*.json 文件名

    /** 信息页行状态（三态循环：隐藏 → 并存 → 覆盖 → 隐藏）。落盘仍是「隐藏名单 + 文本有无」两件事，
     *  这个显式状态只在界面会话内记着——切回「隐藏」时文本先留内存、保存时才按无文本处理。 */
    private enum CiState { HIDDEN, COEXIST, OVERWRITE }
    private final Map<String, CiState> ciStates = new LinkedHashMap<>(); // 物品ID → 行状态（工作副本）
    private int ciSelected = -1;
    private int ciLastClickIdx = -1;    // 行双击判定：上次点的是哪一行
    private long ciLastClickMs = 0;
    private int ciScrollOffset = 0;     // 左栏（条目）
    private int ciLineScrollOffset = 0; // 右栏（文本行）
    private int ciTop = 0;
    private final List<String> ciTexts = new ArrayList<>(); // 选中 own 条目的文本工作副本
    private final List<EditBox> ciBoxes = new ArrayList<>();
    private final List<Integer> ciRowY = new ArrayList<>();
    private final List<Integer> ciRowIdx = new ArrayList<>();

    // ── 可见性规则页（服务端权威：整集走 Request/Save/Result + PacketVisibilitySync 广播）──
    private final List<JeiVisibilityConfig.RuleView> visRules = new ArrayList<>(); // 工作副本（带文件名）
    private int visScrollOffset = 0;
    private int visTop = 0;

    // ── 两栏编辑器状态（tooltip 黑名单：物品 → 该物品真实 tooltip 行 + 隐藏开关）──
    private ConfigEntry<Map<String, Set<String>>> mapEntry = null;
    private final LinkedHashSet<String> tbItems = new LinkedHashSet<>(); // 左栏（初值 = 黑名单文件的键；本次会话加入的也在此）
    private String selectedItem = null;
    private int itemScrollOffset = 0;
    private int lineScrollOffset = 0;
    private int mapTop = 0; // 两栏区域顶部
    private String tbLinesFor = null;                        // tbLines 缓存对应的物品
    private final List<String> tbLines = new ArrayList<>();  // 选中物品的原始 tooltip 行（跳过第 0 行 = 物品名）
    private final List<Integer> lineRowY = new ArrayList<>();   // 本帧行文本的屏幕 y（与 lineRowIdx 对应）
    private final List<Integer> lineRowIdx = new ArrayList<>();
    private int mapIconX = 0; // 底部选中物品图标的绘制位置（右对齐、垂直居中）
    private int mapIconY = 0;
    private Item tbIconItem = null;                  // 图标缓存（复用同一 ItemStack 实例：ObscureTooltips 按引用判断动画）
    private ItemStack tbIconStack = ItemStack.EMPTY;
    private boolean tbIconHovered = false;

    // ── 底部状态行（导出等动作的反馈；error = 红字）──
    private Component statusText = null;
    private boolean statusError = false;

    private int px, py, contentLeft, contentTop;

    // ── 顶部页签 tooltip：界面打开后鼠标真正移动过才显示，避免开屏首帧误弹 ──
    private final List<VanillaTabButton> topTabs = new ArrayList<>();
    private boolean mouseMovedSinceOpen = false;

    // ── 外部跳转状态（Healthy_Diets 从 tooltip 编辑器跳进来用；/jeic 直开时全为 null）──
    private Screen returnParent = null;   // 关掉本屏回它（null = 回游戏，同 /jeic 原行为）
    private String pendingGroupId = null; // 首帧要选中的页签 id（用后清空）
    private String pendingItemId = null;  // 首帧要预加 + 选中的物品 id（用后清空）

    public ConfigScreen() {
        super(Component.translatable("jei_commands.config.title"));
    }

    /**
     * 供外部（Healthy_Diets 的 tooltip 编辑器）跳转进来用：指定返回父屏、首帧选中的页签、预加并选中的物品。
     * HD 通过反射调用（不编译期依赖本类）；{@code /jeic} 直开仍走无参构造。
     */
    public static void open(Screen parent, String groupId, String preItemId) {
        ConfigScreen s = new ConfigScreen();
        s.returnParent = parent;
        s.pendingGroupId = groupId;
        s.pendingItemId = preItemId;
        Minecraft.getInstance().setScreen(s);
    }

    /** 关屏回 {@link #returnParent}（HD 跳转时 = HD 编辑器；{@code /jeic} 直开时 null = 回游戏，同原行为）。 */
    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(returnParent);
    }

    @Override
    protected void init() {
        px = (this.width  - PANEL_W) / 2;
        py = (this.height - PANEL_H) / 2;
        contentLeft = px; // 原侧栏空间并入内容区
        contentTop  = py + TOP_TABS_H;
        mouseMovedSinceOpen = false; // 开屏/缩放后，鼠标真正移动过才显示页签 tooltip

        groups.clear();
        for (String id : DISPLAY_ORDER) {
            for (Configs.Def d : Configs.all()) {
                if (d.id().equals(id)) { groups.add(d); break; }
            }
        }
        // 外部跳转：把待选页签落到 selectedGroup（并强制重载工作副本）
        boolean reload = false;
        if (pendingGroupId != null) {
            for (Configs.Def d : groups) { if (d.id().equals(pendingGroupId)) { selectedGroup = d; break; } }
            pendingGroupId = null;
            reload = true;
        }
        if (selectedGroup == null || !groups.contains(selectedGroup)) {
            selectedGroup = groups.isEmpty() ? null : groups.get(0);
            reload = true;
        }
        if (reload) loadWorkingSet(); // 只在选择变化时重载；窗口缩放走 init() 不应丢未保存的编辑
        refreshUI();
        // 外部跳转：预加 + 选中物品（只做一次；addItem 自带 refreshUI）
        if (pendingItemId != null) {
            String id = pendingItemId;
            pendingItemId = null;
            addItem(id);
        }
    }

    private void refreshUI() {
        clearWidgets();
        buildTopTabs();
        buildContent();
    }

    /** 顶部组页签：两行各 3 个，间距统一（行距 = 按钮间距），两排左右边缘对齐。 */
    private void buildTopTabs() {
        // 可用宽 = PANEL_W - 2*PAD = 474；每行 3 按钮 + 2 间距（156/156/158）。两行总宽都 = 474。
        // 注意：x 累计用「行步长」（156+GAP），不能用 widths[i]+GAP——第 3 个按钮宽 158，
        // 按自身宽度累计会把它的间距算成 158+2，导致间距变 6px 且右缘溢出。
        int[] widths = {156, 156, 158, 156, 156, 158};
        topTabs.clear();

        for (int i = 0; i < groups.size(); i++) {
            int row = i < 3 ? 0 : 1;
            int col = i < 3 ? i : i - 3;
            int step = 156 + GAP;
            int x = px + PAD + col * step;
            int y = py + PAD + row * (20 + GAP); // 行距 = 按钮间距（GAP）
            Configs.Def def = groups.get(i);
            VanillaTabButton btn = new VanillaTabButton(x, y, widths[i],
                    Component.translatable("jei_commands.config.group." + def.id()),
                    () -> selectGroup(def), () -> def == selectedGroup,
                    Component.translatable("jei_commands.config.group." + def.id() + ".tip"));
            topTabs.add(btn);
            addRenderableWidget(btn);
        }
    }

    /** 原版按钮样式的组页签：选中 = 原版置灰（active=false 的灰色纹理），不画外框。 */
    private static final class VanillaTabButton extends Button {
        private final BooleanSupplier selected;
        private final Component tooltip;

        VanillaTabButton(int x, int y, int w, Component label, Runnable onClick, BooleanSupplier selected,
                         Component tooltip) {
            super(x, y, w, 20, label, b -> onClick.run(), DEFAULT_NARRATION);
            this.selected = selected;
            this.tooltip = tooltip;
        }

        Component tooltip() { return tooltip; }

        @Override
        public void renderWidget(GuiGraphics g, int mx, int my, float pt) {
            this.active = !selected.getAsBoolean(); // 选中组 → 原版禁用（灰）样式
            super.renderWidget(g, mx, my, pt);
        }
    }

    private void selectGroup(Configs.Def def) {
        if (def == selectedGroup) return;
        selectedGroup = def;
        setScrollOffset = 0;
        statusText = null;
        statusError = false;
        loadWorkingSet(); // 切组丢弃未保存的编辑（同 HD）
        refreshUI();
        // 组内服务端权威子页的数据从服务端请求（op 权限检查在服务端；进组即取一份新鲜数据）
        if ("fuel_hide".equals(def.id())) {
            Network.CHANNEL.sendToServer(new PacketRequestServerConfig(ServerConfigType.FUEL_BURN_TIMES));
        }
        if ("jeed_effect".equals(def.id())) {
            Network.CHANNEL.sendToServer(new PacketRequestServerConfig(ServerConfigType.JEED_DISABLED));
        }
        if ("visibility".equals(def.id())) {
            Network.CHANNEL.sendToServer(new PacketRequestServerConfig(ServerConfigType.VISIBILITY_RULES));
        }
    }

    /** 把选中组的列表 / 地图 / 条目列表类条目加载进工作副本；开关类条目直接从配置读，无副本。 */
    private void loadWorkingSet() {
        workingSet.clear();
        mapEntry = null;
        ciEntry = null;
        ciItems.clear();
        ciHide.clear();
        ciHdFiles.clear();
        ciStates.clear();
        ciSelected = -1;
        ciScrollOffset = 0;
        ciLineScrollOffset = 0;
        ciTexts.clear();
        ssFuel.clear();
        fuelHidden.clear();
        ssDisabledCache.clear();
        jdDisabled.clear();
        jdHidden.clear();
        jeedRowY.clear();
        jeedRowIdx.clear();
        jeedRowWidgets.clear();
        jeedQuery = "";
        ssFuelScroll = 0;
        fuelThresholdBox = null;
        fuelThresholdText = null;
        fuelRows.clear();
        fuelBoxes.clear();
        fuelRowY.clear();
        fuelRowIdx.clear();
        fuelRowWidgets.clear();
        fuelLastClickIdx = -1;
        tbItems.clear();
        selectedItem = null;
        itemScrollOffset = 0;
        lineScrollOffset = 0;
        tbLinesFor = null;
        if (selectedGroup == null) return;
        if ("visibility".equals(selectedGroup.id())) {
            // 规则集本身是服务端权威：先用客户端只读快照展示（人人可见），op 收到回执后可编辑保存
            visRules.clear();
            visRules.addAll(JeiVisibilityConfig.getRuleViews());
            visScrollOffset = 0;
            return;
        }
        if ("fuel_hide".equals(selectedGroup.id())) {
            // 燃料管理：服务端燃烧值（等回执填）+ 客户端隐藏名单，合成一张表
            fuelHidden.addAll(JeiFuelHideConfig.getItemIdsSet());
            return;
        }
        if ("info_page".equals(selectedGroup.id())) {
            // 进组先重读磁盘快照：HD 的「导出 / 移除固定配置」直接改文件不经过本 mod，
            // 只读 mod init 的静态内存会把已被外部删掉的条目照旧列出来（日志【JEIC1.20.1-0001】修）
            Configs.loadInfoPage();
            // 信息页：说明条目（HD 导出 + 自建）∪ 隐藏名单，合成一张表——「覆盖」= 两处同时命中
            ciHide.addAll(JeiInfoHideConfig.getItemIdsSet());
            for (ConfigEntry<?> entry : selectedGroup.entries()) {
                if (entry.kind() == ConfigEntry.Kind.ENTRY_LIST) {
                    @SuppressWarnings("unchecked")
                    ConfigEntry<List<JeiCustomInfoConfig.InfoEntry>> ce =
                            (ConfigEntry<List<JeiCustomInfoConfig.InfoEntry>>) entry;
                    ciEntry = ce;
                    break;
                }
            }
            rememberHdFiles(); // 记下这批 HD 条目来自哪个 hd_*.json（保存时判断谁被删了）
            buildInfoRows();
            return;
        }
        if ("jeed_effect".equals(selectedGroup.id())) {
            // 效果管理页：先以本地隐藏集打底（禁用集等服务端回执后合并）
            workingSet.clear();
            workingSet.addAll(JeedEffectConfig.getHidden());
            jdHidden.addAll(JeedEffectConfig.getHidden());
            return;
        }
        for (ConfigEntry<?> entry : selectedGroup.entries()) {
            if (entry.kind() == ConfigEntry.Kind.STRING_MAP) {
                @SuppressWarnings("unchecked")
                ConfigEntry<Map<String, Set<String>>> me = (ConfigEntry<Map<String, Set<String>>>) entry;
                mapEntry = me;
                tbItems.addAll(me.get().keySet());
                ensureSelection();
                break;
            }
            if (entry.kind() == ConfigEntry.Kind.ENTRY_LIST) {
                @SuppressWarnings("unchecked")
                ConfigEntry<List<JeiCustomInfoConfig.InfoEntry>> ce =
                        (ConfigEntry<List<JeiCustomInfoConfig.InfoEntry>>) entry;
                ciEntry = ce;
                ciItems.addAll(JeiCustomInfoConfig.getEntries()); // 全量（HD 只读条目也列出）
                break;
            }
        }
    }

    /** 保证 selectedItem 要么为 null（空表）要么指向左栏里存在的物品。 */
    private void ensureSelection() {
        if (selectedItem != null && tbItems.contains(selectedItem)) return;
        selectedItem = tbItems.isEmpty() ? null : tbItems.iterator().next();
    }

    private void buildContent() {
        if (selectedGroup == null) return;
        if ("visibility".equals(selectedGroup.id())) {
            buildVisibilityList();
            return;
        }
        if ("jeed_effect".equals(selectedGroup.id())) {
            buildJeedManager(); // 单一禁用管理页（无子页签、无本地条目）
            return;
        }
        if ("fuel_hide".equals(selectedGroup.id())) {
            buildFuelManager();
            return;
        }

        int cursor = contentTop + 3;
        // 功能合集：按钮高 16、行距 20（按钮间距 4px）；第一个按钮与上方分割线的间距同为 4px
        boolean toolsGroup = "tools".equals(selectedGroup.id());
        int btnH = toolsGroup ? 16 : 14;
        int rowGap = toolsGroup ? 20 : ROW_H;
        if (toolsGroup) cursor = contentTop + 3 + 2; // 分割线(1px) + 间距 4px
        for (ConfigEntry<?> entry : selectedGroup.entries()) {
            if (entry.kind() == ConfigEntry.Kind.BOOL) {
                @SuppressWarnings("unchecked")
                ConfigEntry<Boolean> be = (ConfigEntry<Boolean>) entry;
                boolean on = Boolean.TRUE.equals(be.get());
                boolean arcaneToggle = "arcane_anvil_page.proxy".equals(be.id());
                boolean anvilToggle  = "anvil_page.proxy".equals(be.id());
                boolean jeedToggle   = "jeed_page.proxy".equals(be.id());
                // 没装 JEED 就没有可代理的页签，别摆一个点了没反应的开关。
                if (jeedToggle && !JeedEffectIndex.isAvailable()) continue;
                Component label;
                if (arcaneToggle) {
                    // 标签同时显示三态模式和查询显示方式：左键切模式，右键切显示方式。
                    label = Component.translatable("jei_commands.config.arcane_anvil_page.proxy",
                            modeLabel(),
                            Component.translatable(ArcaneAnvilPageConfig.getDisplayMode()
                                    == ArcaneAnvilPageConfig.DisplayMode.SOLO
                                    ? "jei_commands.config.arcane_anvil_page.proxy.display.solo"
                                    : "jei_commands.config.arcane_anvil_page.proxy.display.highlight"));
                } else if (anvilToggle) {
                    // 三态，与奥术铁砧一致：左键 OFF → ON → REMOVE。
                    label = Component.translatable("jei_commands.config.anvil_page.proxy",
                            anvilModeLabel());
                } else if (jeedToggle) {
                    // 同样是两态：ON = 列表页（说明进 tooltip），OFF = JEED 原页（说明在页内）。
                    label = Component.translatable("jei_commands.config.jeed_page.proxy",
                            Component.translatable(on
                                    ? "jei_commands.config.jeed_page.proxy.on"
                                    : "jei_commands.config.jeed_page.proxy.off"));
                } else {
                    label = boolLabel(be, on);
                }
                FlatButton btn = new FlatButton(contentLeft + 3, cursor, CONTENT_W, btnH,
                        label, () -> {
                    if (arcaneToggle) {
                        ArcaneAnvilPageConfig.cycleMode();
                        ClientArcaneAnvilPage.apply();
                    } else if (anvilToggle) {
                        // 铁砧页有三十多万条配方，运行时 apply() 要么 hide 全量、要么
                        // unhide 再 hide 一遍，玩家点一下就卡死几十秒。三态切换一律只写盘，
                        // 由聊天栏提示重启生效；进世界时的隐藏仍走正常的 apply()。
                        AnvilPageConfig.ProxyMode before = AnvilPageConfig.getMode();
                        AnvilPageConfig.cycleMode();
                        notifyAnvilRestart(before, AnvilPageConfig.getMode());
                    } else if (jeedToggle) {
                        be.set(!Boolean.TRUE.equals(be.get()));
                        ClientJeedPage.apply();
                    } else {
                        be.set(!Boolean.TRUE.equals(be.get()));
                    }
                    refreshUI();
                });
                if (arcaneToggle) {
                    btn.rightClick(() -> {
                        ArcaneAnvilPageConfig.cycleDisplayMode();
                        refreshUI();
                    });
                }
                // 文案描述当前状态（HD 教训：别写动作）；铁魔法页开关用史诗浅紫标识
                btn.textColor(arcaneToggle ? 0xFFFF55FF : anvilToggle ? 0xFF55FFFF : (on ? COL_ON : COL_OFF));
                btn.setTooltip(Tooltip.create(arcaneToggle ? arcaneProxyTooltip()
                        : anvilToggle ? anvilProxyTooltip()
                        : Component.translatable("jei_commands.config." + be.id() + ".tip")));
                addRenderableWidget(btn);
                cursor += rowGap;
            } else if (entry.kind() == ConfigEntry.Kind.STRING_MAP) {
                mapTop = cursor + 3;
                cursor = mapTop;
            } else if (entry.kind() == ConfigEntry.Kind.ENTRY_LIST) {
                ciTop = cursor + 3;
                cursor = ciTop;
            }
        }
        // 客户端侧动作（如"功能合集"的四个导出）——见 ClientConfigActions（T4：不挂公共 Configs）
        for (ClientConfigActions.Action action : ClientConfigActions.forGroup(selectedGroup.id())) {
            FlatButton btn = FlatButton.ofKey(contentLeft + 3, cursor, CONTENT_W, btnH,
                    "jei_commands.config.action." + action.id(), () -> runAction(action));
            btn.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.action." + action.id() + ".tip")));
            addRenderableWidget(btn);
            cursor += rowGap;
        }
        if (mapEntry != null) buildMapEditor();
        if (ciEntry != null) buildCiEditor();
    }

    private static Component anvilModeLabel() {
        String key = switch (AnvilPageConfig.getMode()) {
            case OFF -> "jei_commands.config.anvil_page.proxy.off";
            case ON -> "jei_commands.config.anvil_page.proxy.on";
            case REMOVE -> "jei_commands.config.anvil_page.proxy.remove";
        };
        return Component.translatable(key);
    }

    /**
     * 铁砧三态切换只在重启后生效（REMOVE 靠建索引截断，ON/OFF 靠全量 hide/unhide，
     * 三十多万条配方运行时做不了）。用聊天栏说清楚，别让玩家以为按钮点了没反应。
     */
    private static void notifyAnvilRestart(AnvilPageConfig.ProxyMode before,
                                           AnvilPageConfig.ProxyMode after) {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        String suffix;
        if (after == AnvilPageConfig.ProxyMode.REMOVE) {
            suffix = ".restart.enter";
        } else if (before == AnvilPageConfig.ProxyMode.REMOVE) {
            suffix = ".restart.exit";
        } else {
            suffix = ".restart.generic";
        }
        Component line = Component.translatable(
                "jei_commands.config.anvil_page.proxy" + suffix, anvilModeLabel())
                .withStyle(ChatFormatting.YELLOW);
        player.displayClientMessage(line, false);
    }

    private static Component anvilProxyTooltip() {
        String base = "jei_commands.config.anvil_page.proxy";
        AnvilPageConfig.ProxyMode mode = AnvilPageConfig.getMode();
        String currentKey = switch (mode) {
            case OFF -> base + ".tip.current.off";
            case ON -> base + ".tip.current.on";
            case REMOVE -> base + ".tip.current.remove";
        };
        String nextKey = base + ".tip.next." + mode.id;
        return Component.translatable(base + ".tip", anvilModeLabel(),
                Component.translatable(currentKey), Component.translatable(nextKey));
    }

    private static Component modeLabel() {
        String key = switch (ArcaneAnvilPageConfig.getMode()) {
            case OFF -> "jei_commands.config.arcane_anvil_page.proxy.off";
            case ON -> "jei_commands.config.arcane_anvil_page.proxy.on";
            case REMOVE -> "jei_commands.config.arcane_anvil_page.proxy.remove";
        };
        return Component.translatable(key);
    }

    private static Component arcaneProxyTooltip() {
        String base = "jei_commands.config.arcane_anvil_page.proxy";
        String currentKey = switch (ArcaneAnvilPageConfig.getMode()) {
            case OFF -> ClientArcaneAnvilPage.hasMissingRegisteredRecipes()
                    ? base + ".tip.current.off_incomplete" : base + ".tip.current.off";
            case ON -> base + ".tip.current.on";
            case REMOVE -> base + ".tip.current.remove";
        };
        String nextKey = base + ".tip.next." + ArcaneAnvilPageConfig.getMode().id;
        Component display = Component.translatable(ArcaneAnvilPageConfig.getDisplayMode()
                == ArcaneAnvilPageConfig.DisplayMode.SOLO
                ? base + ".display.solo" : base + ".display.highlight");
        return Component.translatable(base + ".tip", modeLabel(), display,
                Component.translatable(currentKey), Component.translatable(nextKey));
    }

    // ── 两栏编辑器（地图类条目：tooltip 黑名单 = 物品 → 该物品真实 tooltip 行 + 隐藏开关）──

    private void buildMapEditor() {
        int btnY = setButtonsY();
        int viewBottom = btnY - 4;
        int visible = Math.max(1, (viewBottom - mapTop) / ROW_H);

        // 左栏：已加入的物品（中文名，悬浮英文 ID；可滚动，选中项白框）
        int leftX = contentLeft + 3;
        int maxItemScroll = Math.max(0, (tbItems.size() - visible) * ROW_H);
        itemScrollOffset = clamp(itemScrollOffset, 0, maxItemScroll);
        int iy0 = mapTop - itemScrollOffset;
        int i = 0;
        for (String itemId : tbItems) {
            int y = iy0 + i * ROW_H;
            i++;
            if (y < mapTop || y + (ROW_H - 2) > viewBottom) continue;
            final String id = itemId;
            FlatButton b = FlatButton.tab(leftX, y, MAP_LEFT_W, ROW_H - 2,
                    font.plainSubstrByWidth(itemDisplayName(itemId), MAP_LEFT_W - 6),
                    () -> selectItem(id), () -> id.equals(selectedItem));
            b.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.tb.row.tip", itemId)));
            addRenderableWidget(b);
        }

        // 右栏：选中物品的真实 tooltip 行（第 0 行 = 物品名，过滤器不动它、不列出），每行一个 [隐藏/显示]
        lineRowY.clear();
        lineRowIdx.clear();
        ensureTbLines();
        if (selectedItem == null) { buildMapButtons(btnY); return; }

        int rightX = contentLeft + 3 + MAP_LEFT_W + MAP_GAP;
        int rightW = CONTENT_W - MAP_LEFT_W - MAP_GAP;
        int btnW = Math.max(font.width(Component.translatable("jei_commands.config.tb.line.hide")),
                            font.width(Component.translatable("jei_commands.config.tb.line.show"))) + 6;
        int maxLineScroll = Math.max(0, (tbLines.size() - visible) * ROW_H);
        lineScrollOffset = clamp(lineScrollOffset, 0, maxLineScroll);
        int ly0 = mapTop - lineScrollOffset;

        Set<String> hiddenSet = mapEntry.get().getOrDefault(selectedItem, Set.of());
        for (int k = 0; k < tbLines.size(); k++) {
            int y = ly0 + k * ROW_H;
            if (y < mapTop || y + (ROW_H - 2) > viewBottom) continue;
            String text = tbLines.get(k);
            boolean hidden = hiddenSet.contains(text);

            String key = hidden ? "jei_commands.config.tb.line.show" : "jei_commands.config.tb.line.hide";
            FlatButton toggle = FlatButton.ofKey(rightX + rightW - btnW, y, btnW, ROW_H - 2, key,
                    () -> toggleLine(text));
            toggle.textColor(hidden ? COL_ON : COL_OFF); // 显示=绿（可恢复），隐藏=红
            toggle.setTooltip(Tooltip.create(Component.translatable(key + ".tip")));
            addRenderableWidget(toggle);

            lineRowY.add(y);
            lineRowIdx.add(k);
        }
        buildMapButtons(btnY);
    }

    /** 物品的显示名（lang 中文名）；物品不在注册表时退回裸 ID。 */
    private String itemDisplayName(String itemId) {
        ResourceLocation rl = ResourceLocation.tryParse(itemId);
        Item item = rl == null ? null : ForgeRegistries.ITEMS.getValue(rl);
        if (item == null) return itemId;
        return new ItemStack(item).getHoverName().getString();
    }

    /**
     * 取选中物品的原始 tooltip 行（{@link TooltipInspector#peek}：不过滤、且不覆盖 /tooltipdump 的快照），
     * <b>跳过第 0 行</b>（物品名，{@link TooltipFilterHandler} 本来就不隐藏它）、
     * <b>再滤掉 HD 加的行</b>（{@link HdTooltipLineFilter}：那些行归 HD 自己的编辑器管）。按物品缓存。
     */
    private void ensureTbLines() {
        if (selectedItem == null) { tbLinesFor = null; tbLines.clear(); return; }
        if (selectedItem.equals(tbLinesFor)) return;
        tbLinesFor = selectedItem;
        tbLines.clear();

        var player = Minecraft.getInstance().player;
        ResourceLocation rl = ResourceLocation.tryParse(selectedItem);
        Item item = rl == null ? null : ForgeRegistries.ITEMS.getValue(rl);
        if (player == null || item == null) return;
        List<Component> dump = TooltipInspector.peek(player, new ItemStack(item));
        for (int j = 1; j < dump.size(); j++) {
            Component c = dump.get(j);
            if (HdTooltipLineFilter.isHdLine(c)) continue; // HD 行不列出（HD 的 own() 标记，须在 peek 返回后当场查）
            tbLines.add(c.getString());
        }
    }

    /** [↻ 重新采集]：清掉行缓存重采——按住Shift时点此按钮，可采到按住Shift才显示的行（如 Aquaculture 的描述行）。 */
    private void rescanTbLines() {
        tbLinesFor = null;
        lineScrollOffset = 0;
        ensureTbLines();
        refreshUI();
    }

    /** 两栏编辑器底部按钮：[＋增加物品][－移除所选]。 */
    private void buildMapButtons(int btnY) {
        // 垂直居中范围 = 水平分割线（最后一行框底 +2px）~ 底部状态条上沿（用户拍板）
        int viewBottom = btnY - 4;
        int visibleRows = Math.max(1, (viewBottom - mapTop) / ROW_H);
        int lineEndY = mapTop + (visibleRows - 1) * ROW_H + (ROW_H - 2) + 2;
        int barTop = lineEndY + 1;
        int barBottom = contentTop + CONTENT_H - STATUS_H; // 底部状态条上沿（常驻分隔线）
        int barH = Math.max(1, barBottom - barTop);
        // 按钮拉高到 16px（与图标同高）：可用区减按钮高 = 余 8 → 上下各 4px 平均
        int centerY = barTop + Math.max(0, (barH - 16) / 2);

        int x = contentLeft + 3;
        int w1 = font.width(Component.translatable("jei_commands.config.tb.btn.add_item")) + 8;
        FlatButton addItem = FlatButton.ofKey(x, centerY, w1, 16, "jei_commands.config.tb.btn.add_item",
                () -> openItemPicker(this::addItem));
        addItem.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.tb.btn.add_item.tip")));
        addRenderableWidget(addItem);

        x += w1 + GAP;
        int w2 = font.width(Component.translatable("jei_commands.config.tb.btn.remove_item")) + 8;
        FlatButton rm = FlatButton.ofKey(x, centerY, w2, 16, "jei_commands.config.tb.btn.remove_item", this::removeSelectedItem);
        rm.active = selectedItem != null;
        rm.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.tb.btn.remove_item.tip")));
        addRenderableWidget(rm);

        x += w2 + GAP;
        FlatButton cp = copyPathButton(x, centerY, TooltipBlacklistConfig.getPath());
        addRenderableWidget(cp);

        // [↻ 重新采集]：行列表按选中物品缓存，Shift 行平时采不到——按住Shift点此按钮重采即可列出
        x += cp.getWidth() + GAP;
        int w3 = font.width(Component.translatable("jei_commands.config.tb.btn.rescan")) + 8;
        FlatButton rescan = FlatButton.ofKey(x, centerY, w3, 16,
                "jei_commands.config.tb.btn.rescan", this::rescanTbLines);
        rescan.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.tb.btn.rescan.tip")));
        rescan.active = selectedItem != null;
        addRenderableWidget(rescan);

        // 选中物品 16×16 图标：右对齐到面板右缘、与按钮同一区域垂直居中
        mapIconX = px + PANEL_W - 20; // 右侧留 4px 边距
        mapIconY = barTop + Math.max(0, (barH - 16) / 2);
    }

    private void selectItem(String id) {
        if (id.equals(selectedItem)) return;
        selectedItem = id;
        lineScrollOffset = 0;
        refreshUI();
    }

    /** [隐藏]/[显示] 切换：立即写黑名单并落盘（与 /tooltiphide 同语义，无保存按钮）。 */
    private void toggleLine(String text) {
        if (selectedItem == null) return;
        boolean hidden = TooltipBlacklistConfig.getHidden(selectedItem).contains(text);
        if (hidden) {
            TooltipBlacklistConfig.show(selectedItem, text);
            setStatus(Component.translatable("jei_commands.config.tb.line_restored"), false);
        } else {
            TooltipBlacklistConfig.hide(selectedItem, text);
            setStatus(Component.translatable("jei_commands.config.tb.line_hidden"), false);
        }
        refreshUI();
    }

    /** 打开背包选物屏（复刻 Spatial_Blueprint 的 9×4 格）；选中物品交给 onPick 回调。 */
    private void openItemPicker(Consumer<String> onPick) {
        Minecraft.getInstance().setScreen(new ItemPickerScreen(this, onPick));
    }

    /** 把物品加进左栏并选中；重复则直接选中它。"已加入"反馈会带上"该物品没有可列出的行"的附注。 */
    private void addItem(String key) {
        boolean existed = tbItems.contains(key);
        if (!existed) {
            tbItems.add(key);
            itemScrollOffset = Integer.MAX_VALUE;
        }
        selectedItem = key;
        lineScrollOffset = 0;
        ensureTbLines(); // 提前取行，判断有没有可列出的
        Component base = Component.translatable(
                existed ? "jei_commands.config.status.already" : "jei_commands.config.tb.item_added",
                itemDisplayName(key));
        if (tbLines.isEmpty()) {
            base = base.copy().append(Component.translatable("jei_commands.config.tb.no_lines_suffix"));
        }
        setStatus(base, false);
        refreshUI();
    }

    /** [－移除所选]：移除该物品的条目（其隐藏的行全部恢复显示）。 */
    private void removeSelectedItem() {
        if (selectedItem == null) return;
        TooltipBlacklistConfig.removeItem(selectedItem);
        tbItems.remove(selectedItem);
        ensureSelection();
        refreshUI();
    }

    /** 画两栏编辑器的非控件部分（中缝 / 行文本 / 空态提示）；返回悬浮行的完整文本（截断时才有）。 */
    private String drawMapEditor(GuiGraphics g, int mx, int my) {
        int viewBottom = setButtonsY() - 4;
        int rightX = contentLeft + 3 + MAP_LEFT_W + MAP_GAP;
        int rightW = CONTENT_W - MAP_LEFT_W - MAP_GAP;
        // 中缝竖线：上端拉到顶部按钮区分割线（contentTop），下端到"最后一行行框底 + 2px"（用户拍板）
        int visible = Math.max(1, (viewBottom - mapTop) / ROW_H);
        int lineEndY = mapTop + (visible - 1) * ROW_H + (ROW_H - 2) + 2;
        g.fill(rightX - 2, contentTop, rightX - 1, lineEndY, C_SEP);
        // 竖线下方一条水平分割线（贯穿整个面板宽，到两侧边框）：把两栏内容区和底部按钮区隔开
        g.fill(px, lineEndY, px + PANEL_W, lineEndY + 1, C_SEP);

        // 底部：选中物品的 16×16 图标（右对齐、垂直居中）；悬浮 = 物品自己的完整 tooltip（hdui 同款）
        if (selectedItem != null) {
            ResourceLocation rl = ResourceLocation.tryParse(selectedItem);
            Item iconItem = rl == null ? null : ForgeRegistries.ITEMS.getValue(rl);
            if (iconItem != tbIconItem) {
                tbIconItem = iconItem;
                tbIconStack = (iconItem == null || iconItem == Items.AIR)
                        ? ItemStack.EMPTY : new ItemStack(iconItem);
            }
            if (!tbIconStack.isEmpty()) g.renderItem(tbIconStack, mapIconX, mapIconY);
            tbIconHovered = !tbIconStack.isEmpty()
                    && mx >= mapIconX && mx < mapIconX + 16 && my >= mapIconY && my < mapIconY + 16;
        } else {
            tbIconHovered = false;
        }

        int btnW = Math.max(font.width(Component.translatable("jei_commands.config.tb.line.hide")),
                            font.width(Component.translatable("jei_commands.config.tb.line.show"))) + 6;
        int textW = rightW - GAP - btnW;
        Set<String> hiddenSet = mapEntry.get().getOrDefault(selectedItem, Set.of());

        String hover = null;
        for (int k = 0; k < lineRowY.size(); k++) {
            int y = lineRowY.get(k);
            String text = tbLines.get(lineRowIdx.get(k));
            boolean hidden = hiddenSet.contains(text);

            boolean hov = mx >= rightX && mx < rightX + textW && my >= y && my < y + (ROW_H - 2);
            if (hov) {
                g.fill(rightX, y, rightX + textW, y + (ROW_H - 2), 0xFF2A3040);
            }
            // 固定宽度内截断，超出用 "…"；悬浮显示完整文本
            String shown = text;
            if (font.width(text) > textW - 2) {
                shown = font.plainSubstrByWidth(text, textW - 2 - font.width("…")) + "…";
                if (hov) hover = text;
            }
            g.drawString(font, shown, rightX + 1, y + 4, hidden ? 0xFF6B7280 : 0xFFDDDDDD, false);
        }
        return hover;
    }

    /** 效果的 lang 显示名；不在注册表时退回裸 ID（文本显示默认为 lang）。 */
    private String effectDisplayName(String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        MobEffect effect = rl == null ? null : ForgeRegistries.MOB_EFFECTS.getValue(rl);
        if (effect == null) return id;
        return effect.getDisplayName().getString();
    }

    /** 效果的说明文字（与 /jeiexport effects、效果选择器同一套：effect.<ns>.<path>.description，兜底 JEED 缺失键）。 */
    private String effectDescription(String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null) return id;
        return JeedEffectConfig.getEffectDescription(rl);
    }

    private void setStatus(Component text, boolean error) {
        statusText = text;
        statusError = error;
    }

    /** 跑一个动作：结果上面板状态行；有路径则自动复制。 */
    private void runAction(ClientConfigActions.Action action) {
        ClientConfigActions.ActionResult r = action.perform().get();
        if (r.clipboard() != null) Minecraft.getInstance().keyboardHandler.setClipboard(r.clipboard());
        statusText = r.message();
        statusError = r.error();
        refreshUI();
    }

    /** 打开 picker 式添加（如效果选择器）；选中项追加进工作副本，返回时 init() 会重建界面。 */
    private void openPicker(ClientConfigActions.PickerFactory picker) {
        Minecraft.getInstance().setScreen(picker.create(this, id -> {
            if (workingSet.contains(id)) {
                statusText = Component.translatable("jei_commands.config.status.already", id);
            } else {
                workingSet.add(id);
                setScrollOffset = Integer.MAX_VALUE; // 滚到底部显示新行，buildSetRows 里会 clamp 修正
                statusText = Component.translatable("jei_commands.config.status.added", id);
            }
            statusError = false;
        }));
    }

    private Component boolLabel(ConfigEntry<Boolean> entry, boolean on) {
        return Component.translatable("jei_commands.config." + entry.id(),
                Component.translatable(on ? "jei_commands.config.state.on" : "jei_commands.config.state.off"));
    }

    private void removeSetRow(int idx) {
        if (idx >= 0 && idx < workingSet.size()) {
            String removed = workingSet.get(idx);
            workingSet.remove(idx);
            if (selectedGroup != null && "jeed_effect".equals(selectedGroup.id())) {
                jdDisabled.remove(removed); // 行移除后其两种状态一并清掉
                jdHidden.remove(removed);
            }
        }
        refreshUI();
    }

    /** 立即应用 jei_info_hide.toml（hideRecipes/unhideRecipes 实时 API；runtime 可能还没就绪）。 */
    private void applyInfoHide() {
        IJeiRuntime runtime = JeiCommandsPlugin.runtime;
        if (runtime != null) JeiInfoHideManager.apply(runtime);
    }

    private static int parseIntBox(EditBox box) {
        if (box == null) return 0;
        String t = box.getValue().trim();
        if (t.isEmpty()) return 0;
        try {
            return Math.max(0, Integer.parseInt(t));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * 药水效果管理页（禁用管理）：行 = [未禁用/已禁用 切换] [效果名] [✕]；
     * 数据 = 服务端禁用集（进组请求）；底部 [＋选择效果][保存(金)][搜索框]，
     * 分割线同 Tooltip 页布局（贯穿面板宽、按钮垂直居中），无中缝竖线。
     */
    private void buildJeedManager() {
        int btnY = setButtonsY();
        setListTop = contentTop + 3;
        int viewBottom = btnY - 4;
        int visible = Math.max(1, (viewBottom - setListTop) / ROW_H);
        int rowH = ROW_H - 2;

        // 行控件（切换 + ✕）：单独一个方法——筛选词变化时只重建这批，输入框不失焦
        jeedBuildRows();

        // 水平分割线（同 Tooltip 布局：最后一行框底 +2px，贯穿面板宽）
        jeedLineEndY = setListTop + (visible - 1) * ROW_H + rowH + 2;

        // 底部按钮：[＋选择效果][保存(金)][搜索框]，在分割线 ~ 状态条之间垂直居中（16px 高）
        int barTop = jeedLineEndY + 1;
        int barBottom = contentTop + CONTENT_H - STATUS_H;
        int centerY = barTop + Math.max(0, (barBottom - barTop - 16) / 2);

        ClientConfigActions.PickerFactory picker = ClientConfigActions.pickerFor("jeed_effect.hidden");
        if (picker != null) {
            int x = contentLeft + 3;
            String addKey = "jei_commands.config.btn.add_effect";
            int addW = font.width(Component.translatable(addKey)) + 8;
            FlatButton add = FlatButton.ofKey(x, centerY, addW, 16, addKey, () -> openPicker(picker));
            add.setTooltip(Tooltip.create(Component.translatable(addKey + ".tip")));
            addRenderableWidget(add);
            x += addW + GAP;

            int saveW = font.width(Component.translatable("jei_commands.config.btn.save")) + 8;
            FlatButton save = FlatButton.ofKey(x, centerY, saveW, 16, "jei_commands.config.btn.save", this::saveJeedDisabled);
            save.textColor(COL_SAVE);
            save.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.ss.save.tip")));
            addRenderableWidget(save);
            x += saveW + GAP;

            FlatButton cpHide = copyPathButton(x, centerY, JeedEffectConfig.getHiddenPath(), "jeed_hide");
            addRenderableWidget(cpHide);
            x += cpHide.getWidth() + GAP;
            FlatButton cpDis = copyPathButton(x, centerY, JeedEffectConfig.getDisabledPath(), "jeed_disable");
            addRenderableWidget(cpDis);
            x += cpDis.getWidth() + GAP;

            // 搜索框：占满保存按钮右侧剩余宽度；输入即筛选（不重建输入框本身）
            int searchW = Math.max(40, contentLeft + CONTENT_W - 3 - x);
            EditBox box = new EditBox(font, x, centerY, searchW, 16, Component.empty());
            box.setMaxLength(64);
            box.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.jeed.search_hint")));
            box.setValue(jeedQuery);                 // 先填值再挂 responder，避免重建时回调重入
            box.setResponder(this::onJeedQueryChanged);
            addRenderableWidget(box);
        }
    }

    /** 效果管理页的行控件（左侧状态切换 + 右侧 ✕）。每次调用都先摘掉上一批控件再重建。 */
    private void jeedBuildRows() {
        for (GuiEventListener w : jeedRowWidgets) removeWidget(w);
        jeedRowWidgets.clear();

        List<Integer> idxs = jeedFilteredIndices();
        int viewBottom = setButtonsY() - 4;
        int visible = Math.max(1, (viewBottom - setListTop) / ROW_H);
        int rowH = ROW_H - 2;

        // 列表滚动 + 行控件：左侧切换按钮 + 右侧 ✕（文本在 render 里画）
        int maxScroll = Math.max(0, (idxs.size() - visible) * ROW_H);
        setScrollOffset = clamp(setScrollOffset, 0, maxScroll);
        int y0 = setListTop - setScrollOffset;
        int barX = contentLeft + 3;
        int boxW = CONTENT_W - GAP - DEL_W;
        int switchW = Math.max(font.width(Component.translatable("jei_commands.config.jeed.toggle.on")),
                font.width(Component.translatable("jei_commands.config.jeed.toggle.off"))) + 12;

        jeedRowY.clear();
        jeedRowIdx.clear();
        for (int n = 0; n < idxs.size(); n++) {
            int y = y0 + n * ROW_H;
            if (y < setListTop || y + rowH > viewBottom) continue;
            int idx = idxs.get(n);
            String id = workingSet.get(idx);
            boolean dis = jdDisabled.contains(id);
            final int rowIdx = idx;
            FlatButton sw = FlatButton.ofKey(barX, y, switchW, rowH,
                    dis ? "jei_commands.config.jeed.toggle.on" : "jei_commands.config.jeed.toggle.off",
                    () -> toggleJeedRow(rowIdx));
            sw.textColor(dis ? COL_OFF : 0xFFFFA500); // 已禁用=红 / 隐藏中=橙
            sw.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.jeed.toggle.tip")));
            addRenderableWidget(sw);
            FlatButton del = FlatButton.of(barX + boxW + GAP, y, DEL_W, rowH, "✕", () -> removeSetRow(rowIdx));
            del.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.btn.delete.tip")));
            addRenderableWidget(del);
            jeedRowWidgets.add(sw);
            jeedRowWidgets.add(del);
            jeedRowY.add(y);
            jeedRowIdx.add(idx);
        }
    }

    /** 搜索框输入：只重建行控件（不 clearWidgets），键盘焦点留在输入框里。 */
    private void onJeedQueryChanged(String q) {
        jeedQuery = q;
        setScrollOffset = 0;
        jeedBuildRows();
    }

    /** 命中的 workingSet 下标（空词 = 全部）；筛选不改变行状态，只改变显示哪些行。 */
    private List<Integer> jeedFilteredIndices() {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < workingSet.size(); i++) {
            if (jeedMatches(workingSet.get(i))) out.add(i);
        }
        return out;
    }

    /** 行是否命中搜索词：空格分隔多词，**全部**命中才算（词可在 ID / 中文名 / 英文名任意一处命中）。 */
    private boolean jeedMatches(String id) {
        String q = jeedQuery.trim();
        if (q.isEmpty()) return true;
        String hay = jeedSearchText(id);
        for (String word : q.split("\\s+")) {
            if (!hay.contains(word.toLowerCase(Locale.ROOT))) return false;
        }
        return true;
    }

    /** 搜索用文本（小写）：效果 ID + 当前语言显示名 + en_us 显示名。 */
    private String jeedSearchText(String id) {
        StringBuilder sb = new StringBuilder(id.toLowerCase(Locale.ROOT));
        sb.append('\n').append(effectDisplayName(id).toLowerCase(Locale.ROOT));
        String en = effectEnglishName(id);
        if (en != null) sb.append('\n').append(en.toLowerCase(Locale.ROOT));
        return sb.toString();
    }

    /**
     * 效果的 en_us 显示名（客户端可能正跑 zh_cn，注册表拿不到英文名）；查键 = {@code effect.<ns>.<path>}。
     * 首次用到时懒加载一份 en_us（一次几十毫秒），失败就退回当前语言（不再提供英文匹配，不影响中文 / ID）。
     */
    private String effectEnglishName(String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        MobEffect effect = rl == null ? null : ForgeRegistries.MOB_EFFECTS.getValue(rl);
        if (effect == null) return null;
        if (jeedEnglishLang == null) {
            try {
                jeedEnglishLang = ClientLanguage.loadFrom(
                        Minecraft.getInstance().getResourceManager(), List.of("en_us"), false);
            } catch (Exception e) {
                JeiCommandsMod.LOGGER.warn("[ConfigScreen] en_us 语言加载失败，搜索只匹配当前语言名与 ID: {}",
                        e.getMessage());
                jeedEnglishLang = Language.getInstance(); // 兜底：当前语言（至少不崩、不空指针）
                return null;
            }
        }
        String key = effect.getDescriptionId();
        return jeedEnglishLang.has(key) ? jeedEnglishLang.getOrDefault(key) : null;
    }

    /** 行内切换：已禁用 ⇄ 隐藏中（新行默认隐藏中）。 */
    private void toggleJeedRow(int idx) {
        if (idx < 0 || idx >= workingSet.size()) return;
        String id = workingSet.get(idx);
        if (jdDisabled.remove(id)) {
            jdHidden.add(id); // 已禁用 → 隐藏中
        } else if (jdHidden.remove(id)) {
            jdDisabled.add(id); // 隐藏中 → 已禁用
        } else {
            jdHidden.add(id); // 无状态（picker 新加）→ 默认隐藏中
        }
        refreshUI();
    }

    /**
     * 保存效果管理：[隐藏中] 行 → 客户端隐藏集（本地落盘 + 刷 JEI，即时）；
     * [已禁用] 行 → 服务端禁用集（save 包，落盘 + 广播全服）。
     */
    private void saveJeedDisabled() {
        LinkedHashSet<String> hidden = new LinkedHashSet<>();
        LinkedHashSet<String> disabled = new LinkedHashSet<>();
        for (String s : workingSet) {
            // 行只有两种状态：已禁用（服务端）或隐藏中（客户端本地）。picker 新加的行还没有状态标记，
            // 但界面/切换/回执重建都把它当「隐藏中」（drawJeedRows / toggleJeedRow / applyServerConfig）——
            // 这里必须同口径，否则新加的行两边都不进、保存后被丢掉（2026-10-08 实机 bug，e46）。
            if (jdDisabled.contains(s)) disabled.add(s);
            else hidden.add(s);
        }
        JeedEffectConfig.setHiddenAll(hidden); // 整表替换（空 = 清空隐藏集）
        Network.CHANNEL.sendToServer(new PacketSaveServerConfig(ServerConfigType.JEED_DISABLED,
                ServerConfigPayloads.GSON.toJson(disabled)));
        setStatus(Component.translatable("jei_commands.config.ss.saving"), false);
    }

    /** 药水效果管理页行文本（效果名；已禁用 = 红色斜体）+ 水平分割线；返回悬浮行描述。 */
    private String drawJeedRows(GuiGraphics g, int mx, int my) {
        if (selectedGroup == null || !"jeed_effect".equals(selectedGroup.id())) return null;
        int barX = contentLeft + 3;
        int boxW = CONTENT_W - GAP - DEL_W;
        int switchW = Math.max(font.width(Component.translatable("jei_commands.config.jeed.toggle.on")),
                font.width(Component.translatable("jei_commands.config.jeed.toggle.off"))) + 12;
        int textX = barX + switchW + GAP;
        int textW = boxW - switchW - GAP;
        String hover = null;
        for (int k = 0; k < jeedRowY.size(); k++) {
            int y = jeedRowY.get(k);
            String id = workingSet.get(jeedRowIdx.get(k));
            boolean dis = jdDisabled.contains(id);

            boolean hov = mx >= textX && mx < textX + textW && my >= y && my < y + (ROW_H - 2);
            if (hov) {
                g.fill(textX, y, textX + textW, y + (ROW_H - 2), 0xFF2A3040);
                hover = effectDescription(id);
            }
            String name = effectDisplayName(id);
            String shown = name;
            if (font.width(name) > textW - 4) {
                shown = font.plainSubstrByWidth(name, textW - 6 - font.width("…")) + "…";
            }
            // 已禁用 = 红色 + 斜体；隐藏中 = 橙色
            g.drawString(font, Component.literal(shown).withStyle(s -> s.withItalic(dis)),
                    textX + 1, y + 4, dis ? COL_OFF : 0xFFFFA500);
        }
        // 水平分割线（Tooltip 同款，贯穿面板宽；无中缝竖线）
        g.fill(px, jeedLineEndY, px + PANEL_W, jeedLineEndY + 1, C_SEP);
        return hover;
    }

    // ── PacketServerConfigResult 回执（S2C，客户端线程）──

    public void onServerConfigInitial(ServerConfigType type, String json) {
        applyServerConfig(type, json, true);
    }

    public void onServerConfigSaved(ServerConfigType type, String json) {
        applyServerConfig(type, json, false);
    }

    public void onServerConfigFailed(ServerConfigType type, Component message) {
        setStatus(message, true);
        refreshUI();
    }

    private void applyServerConfig(ServerConfigType type, String json, boolean initial) {
        switch (type) {
            case FUEL_BURN_TIMES -> {
                java.util.Map<String, Integer> map = ServerConfigPayloads.fuelFromJson(json);
                if (map != null) {
                    ssFuel.clear();
                    ssFuel.putAll(map);
                    setStatus(Component.translatable(initial
                            ? "jei_commands.config.ss.fuel.loaded" : "jei_commands.config.ss.saved", ssFuel.size()), false);
                }
            }
            case JEED_DISABLED -> {
                java.util.Set<String> set = ServerConfigPayloads.disabledFromJson(json);
                if (set != null) {
                    ssDisabledCache.clear();
                    ssDisabledCache.addAll(set);
                    // 效果管理页：工作副本 = 本地隐藏集 ∪ 服务端禁用集；行状态按来源标记
                    jdDisabled.clear();
                    jdDisabled.addAll(ssDisabledCache);
                    jdHidden.clear();
                    LinkedHashSet<String> merged = new LinkedHashSet<>(JeedEffectConfig.getHidden());
                    merged.addAll(ssDisabledCache);
                    workingSet.clear();
                    workingSet.addAll(merged);
                    for (String s : workingSet) {
                        if (!jdDisabled.contains(s)) jdHidden.add(s);
                    }
                    setStatus(Component.translatable(initial
                            ? "jei_commands.config.ss.disabled.loaded" : "jei_commands.config.ss.saved",
                            workingSet.size()), false);
                }
            }
            case VISIBILITY_RULES -> {
                List<JeiVisibilityConfig.RuleView> views = ServerConfigPayloads.visibilityFromJson(json);
                if (views != null) {
                    visRules.clear();
                    visRules.addAll(views);
                    setStatus(Component.translatable(initial
                            ? "jei_commands.config.visibility.loaded" : "jei_commands.config.visibility.saved",
                            views.size()), false);
                }
            }
        }
        refreshUI();
    }

    // ── 燃料管理页（一张表：每个物品都同时写「服务端覆盖 + 客户端隐藏」）──────────

    /**
     * 燃料管理页：行 = [隐藏中/显示中 切换][物品名（拉长）][燃烧值输入框][✕]，**整行撑满面板宽**（无中缝竖线）。
     * 数据 = 服务端燃烧值表（{@code jei_burn_times.toml}，三包同步）∪ 客户端隐藏名单
     * （{@code jei_fuel_hide.toml} 的 {@code item_ids}）：**每个物品都进服务端燃烧值表**；行状态决定它是否
     * 进客户端隐藏名单（隐藏中 = 进，显示中 = 只覆盖燃烧值、照常出现在你自己的 JEI 燃料页）。
     * 阈值框写同一文件的 {@code max_burn_time}。**双击行名**开该物品的 JEI 燃料页。
     */
    private void buildFuelManager() {
        ssTop = contentTop + 3;
        int btnY = setButtonsY();
        fuelBuildRows();

        // 底部：[＋ 增加/查询物品][保存(金)][阈值框]（16px、垂直居中，同 Tooltip 页；阈值框贴保存右侧）
        int centerY = editorButtonsY(btnY, ssTop);
        int x = contentLeft + 3;
        String addKey = "jei_commands.config.fuel.add";
        int addW = font.width(Component.translatable(addKey)) + 8;
        FlatButton add = FlatButton.ofKey(x, centerY, addW, 16, addKey, () -> openItemPicker(this::addFuelItem));
        add.setTooltip(Tooltip.create(Component.translatable(addKey + ".tip")));
        addRenderableWidget(add);
        x += addW + GAP;

        int saveW = font.width(Component.translatable("jei_commands.config.btn.save")) + 8;
        FlatButton save = FlatButton.ofKey(x, centerY, saveW, 16, "jei_commands.config.btn.save", this::saveFuelPage);
        save.textColor(COL_SAVE);
        save.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.fuel.save.tip")));
        addRenderableWidget(save);
        // 「复制路径」×2 紧跟在保存右侧：燃烧值（服务端权威）与显示过滤（本地）；阈值框仍右对齐到面板右缘
        int cpX = x + saveW + GAP;
        FlatButton cpBurn = copyPathButton(cpX, centerY, JeiBurnTimeConfig.CONFIG_PATH, "fuel_burn");
        addRenderableWidget(cpBurn);
        cpX += cpBurn.getWidth() + GAP;
        addRenderableWidget(copyPathButton(cpX, centerY, JeiFuelHideConfig.CONFIG_PATH, "fuel_hide"));

        // 阈值框右对齐到面板右缘（与行尾 ✕ 的右缘同一条线）
        int thresholdW = 52;
        int thresholdX = contentLeft + 3 + (CONTENT_W - GAP - DEL_W) + GAP + DEL_W - thresholdW;
        fuelThresholdBox = new EditBox(font, thresholdX, centerY, thresholdW, 16, Component.empty());
        fuelThresholdBox.setMaxLength(6);
        fuelThresholdBox.setFilter(t -> t.isEmpty() || t.matches("\\d*")); // 只允许非负整数
        int cur = JeiFuelHideConfig.getMaxBurnTime();
        String shown = fuelThresholdText != null ? fuelThresholdText : (cur > 0 ? String.valueOf(cur) : "");
        fuelThresholdBox.setValue(shown);                           // 先填值再挂 responder，避免重建时回调重入
        fuelThresholdBox.setResponder(t -> fuelThresholdText = t);   // 草稿留着，滚列表不会丢
        fuelThresholdBox.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.fuel.threshold.tip")));
        addRenderableWidget(fuelThresholdBox);
    }

    /** 重建行控件：[隐藏中/显示中 切换] + 行名（拉长）+ 该行的燃烧值输入框 + ✕。 */
    private void fuelBuildRows() {
        for (GuiEventListener w : fuelRowWidgets) removeWidget(w);
        fuelRowWidgets.clear();
        fuelBoxes.clear();
        fuelRowY.clear();
        fuelRowIdx.clear();

        fuelRows.clear();
        fuelRows.addAll(ssFuel.keySet());
        for (String id : fuelHidden) {
            if (!ssFuel.containsKey(id)) fuelRows.add(id);
        }

        int viewBottom = setButtonsY() - 4;
        int visible = Math.max(1, (viewBottom - ssTop) / ROW_H);
        int rowH = ROW_H - 2;
        int maxScroll = Math.max(0, (fuelRows.size() - visible) * ROW_H);
        ssFuelScroll = clamp(ssFuelScroll, 0, maxScroll);
        int y0 = ssTop - ssFuelScroll;
        int barX = contentLeft + 3;
        int totalW = CONTENT_W - GAP - DEL_W; // 行内容总宽（不含 ✕）
        int burnW = 90;                       // 燃烧值输入框
        int switchW = Math.max(font.width(Component.translatable("jei_commands.config.fuel.state.hidden")),
                font.width(Component.translatable("jei_commands.config.fuel.state.shown"))) + 10;
        int nameX = barX + switchW + GAP;
        int boxX = barX + totalW - burnW;
        int nameW = Math.max(20, boxX - GAP - nameX); // 物品名吃掉剩下的宽度

        for (int n = 0; n < fuelRows.size(); n++) {
            int y = y0 + n * ROW_H;
            if (y < ssTop || y + rowH > viewBottom) continue;
            String id = fuelRows.get(n);
            final int idx = n;

            // 行状态：隐藏中（进客户端隐藏名单）⇄ 显示中（只覆盖燃烧值，照常出现在你自己的 JEI 燃料页）
            boolean hidden = fuelHidden.contains(id);
            FlatButton st = FlatButton.ofKey(barX, y, switchW, rowH,
                    hidden ? "jei_commands.config.fuel.state.hidden" : "jei_commands.config.fuel.state.shown",
                    () -> toggleFuelRow(idx));
            st.textColor(hidden ? 0xFFFFA500 : COL_ON); // 隐藏中 = 橙，显示中 = 绿（开/关配色）
            st.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.fuel.state.tip")));
            addRenderableWidget(st);
            fuelRowWidgets.add(st);

            FlatButton name = FlatButton.of(nameX, y, nameW, rowH,
                    font.plainSubstrByWidth(itemDisplayName(id), nameW - 6),
                    () -> onFuelRowClick(idx));
            name.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.fuel.row.tip", id)));
            addRenderableWidget(name);
            fuelRowWidgets.add(name);

            EditBox box = new EditBox(font, boxX, y, burnW, rowH, Component.empty());
            box.setMaxLength(10);
            box.setFilter(s -> s.isEmpty() || s.matches("\\d*")); // 只允许非负整数
            // 服务端表里没值 → 预填它**当前**的燃烧值（否则"两处都写"会把物品悄悄改成 0 = 禁止作燃料）
            Integer v = ssFuel.get(id);
            box.setValue(String.valueOf(v != null ? v : currentBurnTime(id)));
            box.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.fuel.burn.tip")));
            addRenderableWidget(box);
            fuelRowWidgets.add(box);
            fuelBoxes.add(box);
            fuelRowY.add(y);
            fuelRowIdx.add(n);

            FlatButton del = FlatButton.of(barX + totalW + GAP, y, DEL_W, rowH, "✕", () -> removeFuelRow(idx));
            del.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.btn.delete.tip")));
            addRenderableWidget(del);
            fuelRowWidgets.add(del);
        }
    }

    /** 行内输入框的值写回工作副本（滚动 / 增删 / 保存前）。 */
    private void commitFuelBoxes() {
        for (int i = 0; i < fuelBoxes.size(); i++) {
            int idx = fuelRowIdx.get(i);
            if (idx >= 0 && idx < fuelRows.size()) {
                ssFuel.put(fuelRows.get(idx), parseIntBox(fuelBoxes.get(i)));
            }
        }
    }

    /**
     * 行状态切换：隐藏中（进客户端隐藏名单 {@code jei_fuel_hide.toml}，从你自己的 JEI 燃料页隐藏）
     * ⇄ 显示中（不进名单，照常出现，燃烧值照样按框里填的生效）。**只改工作副本**，保存才落盘。
     * 服务端燃烧值表两种状态都写——状态只管"你自己的 JEI 显示"。
     */
    private void toggleFuelRow(int idx) {
        if (idx < 0 || idx >= fuelRows.size()) return;
        commitFuelBoxes();                      // 行内输入框的值先落回工作副本，别丢
        String id = fuelRows.get(idx);
        if (!fuelHidden.remove(id)) fuelHidden.add(id);
        fuelBuildRows();                        // 只重建行控件：整屏 refreshUI 会换掉阈值框、丢掉没保存的阈值
    }

    /** 行名按钮：**双击**开该物品的 JEI 燃料页（单击不做别的）。 */
    private void onFuelRowClick(int idx) {
        long now = System.currentTimeMillis();
        boolean doubleClick = idx == fuelLastClickIdx && now - fuelLastClickMs <= DOUBLE_CLICK_MS;
        fuelLastClickIdx = doubleClick ? -1 : idx;
        fuelLastClickMs = now;
        if (doubleClick && idx >= 0 && idx < fuelRows.size()) openJeiFuelPage(fuelRows.get(idx));
    }

    /**
     * 双击行名：打开该物品的 JEI 燃料页 —— 与 {@code /jeiitemu <id> category minecraft:fuel} 完全同一条路
     *（USAGE focus + 切 fuel tab 的正规路径）。直接拿 includeHidden 查出来的页调 showRecipes 会触发
     * JEI 那边的 bug，所以这里只用查页做"有没有"的判断（隐藏中的也算，includeHidden），真开页走命令同路。
     */
    private void openJeiFuelPage(String itemId) {
        IJeiRuntime rt = JeiCommandsPlugin.runtime;
        ResourceLocation rl = ResourceLocation.tryParse(itemId);
        if (rt == null || rl == null) {
            setStatus(Component.translatable("jei_commands.common.jei_not_loaded"), true);
            return;
        }
        boolean hasPage = rt.getRecipeManager()
                .createRecipeLookup(RecipeTypes.FUELING).includeHidden().get()
                .filter(r -> r.getInputs().stream()
                        .map(ItemStack::getItem)
                        .map(ForgeRegistries.ITEMS::getKey)
                        .anyMatch(rl::equals))
                .findAny().isPresent();
        if (!hasPage) {
            setStatus(Component.translatable("jei_commands.config.fuel.no_jei_page", itemDisplayName(itemId)), true);
            return;
        }
        ClientCommandHelper.execute(PacketOpenJei.Action.USAGE, rl,
                PacketOpenJei.TabMode.CATEGORY, RecipeTypes.FUELING.getUid());
    }

    /** [＋ 增加/查询物品]：已在表里就提示已在；否则新增一行（进服务端燃烧值表），默认「显示中」（绿，不进隐藏名单）。 */
    private void addFuelItem(String key) {
        commitFuelBoxes();
        if (ssFuel.containsKey(key) || fuelHidden.contains(key)) {
            setStatus(Component.translatable("jei_commands.config.status.already", itemDisplayName(key)), false);
        } else {
            ssFuel.put(key, currentBurnTime(key)); // 先带出它当前的燃烧值，再在行内那个框里改
            ssFuelScroll = Integer.MAX_VALUE;      // fuelBuildRows 里 clamp 修正，滚到新行
            setStatus(Component.translatable("jei_commands.config.fuel.added", itemDisplayName(key)), false);
        }
        fuelBuildRows();
    }

    /** 行 ✕：把该物品从两处一起撤掉（不再覆盖燃烧值、也不再隐藏）。 */
    private void removeFuelRow(int idx) {
        if (idx < 0 || idx >= fuelRows.size()) return;
        String id = fuelRows.get(idx);
        commitFuelBoxes();
        ssFuel.remove(id);
        fuelHidden.remove(id);
        fuelBuildRows();
    }

    /**
     * [保存(金)]：两处一起提交——① 服务端燃烧值表发保存包（服务端校验 / 落盘 / 广播全服，**所有行都进**）；
     * ② 客户端隐藏名单 {@code item_ids} 只收「隐藏中」的行（{@code fuelHidden} 工作副本）+ 阈值写
     * {@code max_burn_time}（留空 = 0 = 不按阈值过滤）。② 是本地项，写完立刻刷 JEI 燃料页；① 等回执。
     */
    private void saveFuelPage() {
        commitFuelBoxes();
        for (String id : fuelRows) ssFuel.putIfAbsent(id, currentBurnTime(id)); // 没渲染到的行也补上值
        JeiFuelHideConfig.setAll(fuelHidden); // 隐藏名单 = 标记「隐藏中」的行（不再无条件等于服务端表）
        JeiFuelHideConfig.setMaxBurnTime(parseIntBox(fuelThresholdBox));
        IJeiRuntime rt = JeiCommandsPlugin.runtime;
        if (rt != null) {
            JeiFuelOverrideManager.apply(rt); // 先按新值重建燃料条目，再按阈值过滤（顺序不能反）
            JeiFuelHideManager.apply(rt);
        }
        Network.CHANNEL.sendToServer(new PacketSaveServerConfig(ServerConfigType.FUEL_BURN_TIMES,
                ServerConfigPayloads.GSON.toJson(ssFuel)));
        fuelThresholdText = null; // 已落盘，草稿作废
        setStatus(Component.translatable("jei_commands.config.fuel.saved",
                ssFuel.size(), fuelHidden.size()), false);
        refreshUI();
    }

    /**
     * 该物品**当前**的燃烧值（JEI 燃料页里显示的那个，含已下发的服务端覆盖）——给"服务端表里还没有值"
     * 的行预填输入框用；查不到 = 0。本页管的物品在 JEI 里是隐藏的，所以查询必须带 includeHidden。
     */
    private int currentBurnTime(String itemId) {
        IJeiRuntime rt = JeiCommandsPlugin.runtime;
        ResourceLocation rl = ResourceLocation.tryParse(itemId);
        if (rt == null || rl == null) return 0;
        return rt.getRecipeManager().createRecipeLookup(RecipeTypes.FUELING).includeHidden().get()
                .filter(r -> r.getInputs().stream()
                        .map(ItemStack::getItem)
                        .map(ForgeRegistries.ITEMS::getKey)
                        .anyMatch(rl::equals))
                .mapToInt(IJeiFuelingRecipe::getBurnTime)
                .findFirst().orElse(0);
    }

    /** 燃料管理页只画一条贯穿面板宽的水平分割线（内容区 ~ 底部按钮区）；没有中缝竖线。 */
    private void drawFuelExtras(GuiGraphics g) {
        int viewBottom = setButtonsY() - 4;
        int visible = Math.max(1, (viewBottom - ssTop) / ROW_H);
        int lineEndY = ssTop + (visible - 1) * ROW_H + (ROW_H - 2) + 2;
        g.fill(px, lineEndY, px + PANEL_W, lineEndY + 1, C_SEP);
    }

    // ── 信息页编辑器（物品 → 多行说明文本 + 覆盖/并存；HD 导出的条目同样可改可删）──

    private void buildCiEditor() {
        int btnY = setButtonsY();
        int viewBottom = btnY - 4;
        int visible = Math.max(1, (viewBottom - ciTop) / ROW_H);

        // 左栏：一行一个物品 = [隐藏/并存/覆盖 切换][物品名][✕]（HD 导出的条目同样可改可删）
        // 名字按钮：单击选中；**双击打开该物品的 JEI 信息页**；悬浮显示物品 ID
        int leftX = contentLeft + 3;
        int rowH = ROW_H - 2;
        int switchW = Math.max(font.width(Component.translatable("jei_commands.config.info.state.overwrite")),
                Math.max(font.width(Component.translatable("jei_commands.config.info.state.coexist")),
                        font.width(Component.translatable("jei_commands.config.info.state.hidden")))) + 10;
        int maxItemScroll = Math.max(0, (ciItems.size() - visible) * ROW_H);
        ciScrollOffset = clamp(ciScrollOffset, 0, maxItemScroll);
        int iy0 = ciTop - ciScrollOffset;
        for (int i = 0; i < ciItems.size(); i++) {
            int y = iy0 + i * ROW_H;
            if (y < ciTop || y + rowH > viewBottom) continue;
            JeiCustomInfoConfig.InfoEntry e = ciItems.get(i);
            final int idx = i;
            String itemId = e.items().isEmpty() ? "" : e.items().get(0);
            CiState state = ciStateOf(i);

            String stateKey = switch (state) {
                case HIDDEN -> "jei_commands.config.info.state.hidden";
                case COEXIST -> "jei_commands.config.info.state.coexist";
                case OVERWRITE -> "jei_commands.config.info.state.overwrite";
            };
            FlatButton st = FlatButton.ofKey(leftX, y, switchW, rowH, stateKey, () -> toggleInfoRow(idx));
            st.textColor(switch (state) {
                case HIDDEN -> COL_OFF;
                case COEXIST -> 0xFF6B7280;
                case OVERWRITE -> 0xFFFFA500;
            });
            st.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.info.state.tip")));
            addRenderableWidget(st);

            int nameW = CI_LEFT_W - switchW - GAP - DEL_W - GAP;
            FlatButton b = FlatButton.tab(leftX + switchW + GAP, y, nameW, rowH,
                    font.plainSubstrByWidth(itemDisplayName(itemId), nameW - 4),
                    () -> onInfoRowClick(idx), () -> idx == ciSelected);
            b.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.info.row_tip", itemId)));
            addRenderableWidget(b);

            FlatButton del = FlatButton.of(leftX + CI_LEFT_W - DEL_W, y, DEL_W, rowH,
                    "✕", () -> removeCiEntryAt(idx));
            del.setTooltip(Tooltip.create(Component.translatable(e.fromHd()
                    ? "jei_commands.config.info.delete_hd_tip"
                    : "jei_commands.config.btn.delete.tip")));
            addRenderableWidget(del);
        }

        // 右栏：每行一个 EditBox + ✕ 删行（HD 导出的条目同样可编辑，保存时写回它自己的文件）；
        // 「隐藏」态不写说明 → 右栏锁定（只画提示，见 drawCiEditor）
        ciRowY.clear();
        ciRowIdx.clear();
        ciBoxes.clear();
        boolean ciEditable = ciSelected >= 0 && ciSelected < ciItems.size()
                && ciStateOf(ciSelected) != CiState.HIDDEN;
        if (ciEditable) {
            int rightX = contentLeft + 3 + CI_LEFT_W + MAP_GAP;
            int rightW = CONTENT_W - CI_LEFT_W - MAP_GAP;
            int boxW = rightW - DEL_W - GAP;
            int maxLineScroll = Math.max(0, (ciTexts.size() - visible) * ROW_H);
            ciLineScrollOffset = clamp(ciLineScrollOffset, 0, maxLineScroll);
            int ly0 = ciTop - ciLineScrollOffset;
            for (int k = 0; k < ciTexts.size(); k++) {
                int y = ly0 + k * ROW_H;
                if (y < ciTop || y + rowH > viewBottom) continue;
                final int idx = k;
                EditBox box = new EditBox(font, rightX, y, boxW, rowH, Component.literal(""));
                box.setMaxLength(10000);
                box.setValue(ciTexts.get(k));
                box.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.ci.line.tip")));
                addRenderableWidget(box);
                ciBoxes.add(box);
                FlatButton del = FlatButton.of(rightX + boxW + GAP, y, DEL_W, rowH, "✕",
                        () -> removeCiLine(idx));
                del.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.btn.delete.tip")));
                addRenderableWidget(del);
                ciRowY.add(y);
                ciRowIdx.add(k);
            }
        }
        buildCiButtons(btnY);
    }

    /** 底部按钮行：[＋增加/查询物品][＋添加行][保存(金)]（16px、在「分割线 ~ 状态条」区间垂直居中，同 Tooltip 页）。 */
    private void buildCiButtons(int btnY) {
        int centerY = editorButtonsY(btnY, ciTop);
        int x = contentLeft + 3;
        boolean ownSelected = ciSelected >= 0 && ciSelected < ciItems.size();

        String addKey = "jei_commands.config.ci.btn.add_entry";
        int addW = font.width(Component.translatable(addKey)) + 8;
        FlatButton add = FlatButton.ofKey(x, centerY, addW, 16, addKey, () -> openItemPicker(this::ciAddEntry));
        add.setTooltip(Tooltip.create(Component.translatable(addKey + ".tip")));
        addRenderableWidget(add);
        x += addW + GAP;

        String lineKey = "jei_commands.config.ci.btn.add_line";
        int lineW = font.width(Component.translatable(lineKey)) + 8;
        FlatButton addLine = FlatButton.ofKey(x, centerY, lineW, 16, lineKey, this::addCiLine);
        addLine.active = ownSelected && ciStateOf(ciSelected) != CiState.HIDDEN;
        addLine.setTooltip(Tooltip.create(Component.translatable(lineKey + ".tip")));
        addRenderableWidget(addLine);
        x += lineW + GAP;

        int saveW = font.width(Component.translatable("jei_commands.config.btn.save")) + 8;
        FlatButton save = FlatButton.ofKey(x, centerY, saveW, 16,
                "jei_commands.config.btn.save", this::saveInfoPage);
        save.textColor(COL_SAVE);
        save.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.ci.save.tip")));
        addRenderableWidget(save);

        x += saveW + GAP;
        FlatButton cpHide = copyPathButton(x, centerY, JeiInfoHideConfig.CONFIG_PATH, "info_hide");
        addRenderableWidget(cpHide);
        x += cpHide.getWidth() + GAP;
        // 「条目文件」按钮**跟着选中行走**：复制那一行说明实际存在哪个文件——HD 导出的物品各自一个
        // hd_*.json，界面里自建 / 手写的条目在 jeic_custom.json。不再一律指向 jeic_custom.json。
        boolean rowSelected = ciSelected >= 0 && ciSelected < ciItems.size();
        Path entryFile = selectedInfoFile();
        FlatButton cpText = copyPathButton(x, centerY, entryFile, "info_entry");
        cpText.active = rowSelected;
        cpText.setTooltip(Tooltip.create(rowSelected
                ? Component.translatable("jei_commands.config.file.info_entry.tip")
                : Component.translatable("jei_commands.config.file.info_entry.none.tip")));
        addRenderableWidget(cpText);
    }

    /**
     * 「复制路径：条目文件」的目标 = **当前选中那一行说明所在的文件**：HD 导出的条目各自一个
     * {@code hd_*.json}，界面里自建的条目保存在 {@code jeic_custom.json}。没选中、或选中行是
     * 「只在隐藏名单里、没有说明」的空壳（sourceFile 为 null）→ 落到 {@code jeic_custom.json}。
     */
    private Path selectedInfoFile() {
        if (ciSelected >= 0 && ciSelected < ciItems.size()) {
            String src = ciItems.get(ciSelected).sourceFile();
            if (src != null && !src.isBlank()) return JeiCustomInfoConfig.CONFIG_DIR.resolve(src);
        }
        return JeiCustomInfoConfig.CONFIG_DIR.resolve("jeic_custom.json");
    }

    /**
     * 列表页底部按钮的 y —— 与 Tooltip 页同款：16px 高，在「水平分割线（最后一行框底 +2px）
     * ~ 底部状态条上沿」之间垂直居中。{@code areaTop} = 该页内容区起点（ciTop / ssTop / mapTop）。
     */
    private int editorButtonsY(int btnY, int areaTop) {
        int viewBottom = btnY - 4;
        int visibleRows = Math.max(1, (viewBottom - areaTop) / ROW_H);
        int lineEndY = areaTop + (visibleRows - 1) * ROW_H + (ROW_H - 2) + 2;
        int barTop = lineEndY + 1;
        int barBottom = contentTop + CONTENT_H - STATUS_H;
        return barTop + Math.max(0, (barBottom - barTop - 16) / 2);
    }

    /** 信息页行 = jei_info 条目（HD 导出 + 自建）∪ 隐藏名单里没有条目的物品（补一条无文本行）。 */
    private void buildInfoRows() {
        ciItems.clear();
        ciItems.addAll(JeiCustomInfoConfig.getEntries());
        Set<String> withEntry = new LinkedHashSet<>();
        for (JeiCustomInfoConfig.InfoEntry e : ciItems) withEntry.addAll(e.items());
        for (String id : ciHide) {
            if (!withEntry.contains(id)) {
                ciItems.add(new JeiCustomInfoConfig.InfoEntry(List.of(id), List.of()));
            }
        }
        // 行状态：状态文件里显式记的优先（e58；文本不删、三个状态都保存）；没记的按老口径推导：
        // 有文本 + 在隐藏名单 = 覆盖；有文本 + 不在 = 并存；无文本（不管在不在）= 隐藏
        ciStates.clear();
        for (JeiCustomInfoConfig.InfoEntry e : ciItems) {
            if (e.items().isEmpty()) continue;
            String id = e.items().get(0);
            CiState st = ciStateFromStored(JeiInfoStateConfig.get(id));
            if (st == null) {
                st = hasInfoText(e)
                        ? (ciHide.contains(id) ? CiState.OVERWRITE : CiState.COEXIST)
                        : CiState.HIDDEN;
            }
            ciStates.put(id, st);
        }
    }

    /** 状态文件里的字符串 → 界面状态；没记 / 非法值 = null（调用方按老口径推导）。 */
    private static CiState ciStateFromStored(String stored) {
        if (JeiInfoStateConfig.HIDDEN.equals(stored)) return CiState.HIDDEN;
        if (JeiInfoStateConfig.COEXIST.equals(stored)) return CiState.COEXIST;
        if (JeiInfoStateConfig.OVERWRITE.equals(stored)) return CiState.OVERWRITE;
        return null;
    }

    /** 界面状态 → 状态文件里的字符串。 */
    private static String ciStateToStored(CiState st) {
        return switch (st) {
            case HIDDEN -> JeiInfoStateConfig.HIDDEN;
            case COEXIST -> JeiInfoStateConfig.COEXIST;
            case OVERWRITE -> JeiInfoStateConfig.OVERWRITE;
        };
    }

    /** 第 idx 行的当前状态（越界 / 空行 = 隐藏）。 */
    private CiState ciStateOf(int idx) {
        if (idx < 0 || idx >= ciItems.size() || ciItems.get(idx).items().isEmpty()) return CiState.HIDDEN;
        return ciStates.getOrDefault(ciItems.get(idx).items().get(0), CiState.HIDDEN);
    }

    /**
     * 行状态切换（隐藏 → 并存 → 覆盖 → 隐藏）——只改工作副本，保存才落盘。
     * 「隐藏」= 只隐藏原信息页、不写自己的说明（右栏锁定）；切回「隐藏」时已写的文本**先在内存里留着**，
     * 保存时才按无文本处理（误点可切回去找回）。
     */
    private void toggleInfoRow(int idx) {
        if (idx < 0 || idx >= ciItems.size()) return;
        JeiCustomInfoConfig.InfoEntry e = ciItems.get(idx);
        if (e.items().isEmpty()) return;
        commitCiBoxes();
        writeBackCiTexts();
        String id = e.items().get(0);
        CiState next = switch (ciStates.getOrDefault(id, CiState.HIDDEN)) {
            case HIDDEN -> CiState.COEXIST;
            case COEXIST -> CiState.OVERWRITE;
            case OVERWRITE -> CiState.HIDDEN;
        };
        ciStates.put(id, next);
        if (next == CiState.COEXIST) ciHide.remove(id);
        else ciHide.add(id);
        refreshUI();
    }

    /** 行名字按钮：单击选中；**双击打开该物品的 JEI 信息页**（照客户端双击物品的用法）。 */
    private void onInfoRowClick(int idx) {
        long now = System.currentTimeMillis();
        boolean doubleClick = idx == ciLastClickIdx && now - ciLastClickMs <= DOUBLE_CLICK_MS;
        ciLastClickIdx = doubleClick ? -1 : idx;
        ciLastClickMs = now;
        if (doubleClick) {
            openJeiInfoPage(idx);
            return;
        }
        selectCi(idx);
    }

    /**
     * 打开该物品的 JEI「信息页」（{@code jei:information}）：只列**当前可见**的信息页——
     * 玩家在 JEI 里 U 一个物品会看到什么，这里就显示什么（自己刚写、还没重进世界的说明不算）。
     * 一条都没有就在状态行说清楚，不弹 JEI。
     */
    private void openJeiInfoPage(int idx) {
        if (idx < 0 || idx >= ciItems.size()) return;
        JeiCustomInfoConfig.InfoEntry e = ciItems.get(idx);
        if (e.items().isEmpty()) return;
        String itemId = e.items().get(0);
        ResourceLocation rl = ResourceLocation.tryParse(itemId);
        IJeiRuntime rt = JeiCommandsPlugin.runtime;
        if (rt == null || rl == null) {
            setStatus(Component.translatable("jei_commands.common.jei_not_loaded"), true);
            return;
        }
        // 与 JeiInfoHideManager 同一套识别：信息页的槽位是 OUTPUT（JEI 内部 addInvisibleIngredients），
        // 这里不按 role 取 focus，直接按物品 ID 过滤 INFORMATION 分类的配方，最稳。
        List<IJeiIngredientInfoRecipe> pages = rt.getRecipeManager()
                .createRecipeLookup(RecipeTypes.INFORMATION).get()
                .filter(r -> r.getIngredients().stream()
                        .map(ITypedIngredient::getItemStack)
                        .filter(Optional::isPresent)
                        .map(Optional::get)
                        .map(ItemStack::getItem)
                        .map(ForgeRegistries.ITEMS::getKey)
                        .anyMatch(rl::equals))
                .toList();
        if (pages.isEmpty()) {
            setStatus(Component.translatable("jei_commands.config.info.no_jei_page", itemDisplayName(itemId)), true);
            return;
        }
        var category = rt.getRecipeManager().getRecipeCategory(RecipeTypes.INFORMATION);
        rt.getRecipesGui().showRecipes(category, pages, List.of());
    }

    /** 条目里有没有真正的说明文字（全空白 = 没有）。 */
    private static boolean hasInfoText(JeiCustomInfoConfig.InfoEntry e) {
        for (String line : e.text()) {
            if (!line.isBlank()) return true;
        }
        return false;
    }

    private void selectCi(int idx) {
        if (idx < 0 || idx == ciSelected) return;
        commitCiBoxes();    // 旧选中条目的输入先落回工作副本
        writeBackCiTexts();
        ciSelected = idx;
        ciLineScrollOffset = 0;
        loadCiTexts();
        refreshUI();
    }

    /** [＋增加/查询物品]：已在表里就选中它（不改状态）；否则新建一条空说明条目并默认「隐藏」。 */
    private void ciAddEntry(String key) {
        for (int i = 0; i < ciItems.size(); i++) {
            JeiCustomInfoConfig.InfoEntry e = ciItems.get(i);
            if (!e.items().isEmpty() && e.items().get(0).equals(key)) {
                selectCi(i);
                setStatus(Component.translatable("jei_commands.config.status.already", itemDisplayName(key)), false);
                return;
            }
        }
        ciItems.add(new JeiCustomInfoConfig.InfoEntry(List.of(key), new ArrayList<>(List.of(""))));
        ciHide.add(key);
        ciStates.put(key, CiState.HIDDEN);
        selectCi(ciItems.size() - 1);
        setStatus(Component.translatable("jei_commands.config.ci.entry_added", itemDisplayName(key)), false);
    }

    /** 左栏 ✕：移除该条目——两处一起撤：条目 + 隐藏名单（保存时 HD 条目的文件也一并删掉）。 */
    private void removeCiEntryAt(int idx) {
        if (idx < 0 || idx >= ciItems.size()) return;
        commitCiBoxes();
        JeiCustomInfoConfig.InfoEntry e = ciItems.remove(idx);
        if (!e.items().isEmpty()) {
            ciHide.remove(e.items().get(0));
            ciStates.remove(e.items().get(0));
        }
        if (idx == ciSelected) {
            ciSelected = -1;
            ciTexts.clear();
            ciLineScrollOffset = 0;
        } else if (idx < ciSelected) {
            ciSelected--;
        }
        setStatus(Component.translatable("jei_commands.config.ci.removed"), false);
        refreshUI();
    }

    /** [＋添加行]：当前条目文本末尾加一行并滚到底。 */
    private void addCiLine() {
        if (ciSelected < 0 || ciSelected >= ciItems.size()) return;
        commitCiBoxes();
        ciTexts.add("");
        writeBackCiTexts();
        ciLineScrollOffset = Integer.MAX_VALUE; // buildCiEditor 里 clamp 修正
        refreshUI();
    }

    /** 行 ✕：删除当前选中 own 条目的第 idx 行文本。 */
    private void removeCiLine(int idx) {
        if (ciSelected < 0 || ciSelected >= ciItems.size()) return;
        commitCiBoxes();
        if (idx < 0 || idx >= ciTexts.size()) return;
        ciTexts.remove(idx);
        writeBackCiTexts();
        refreshUI();
    }

    /**
     * [保存(金)]：按每行显式状态提交（状态落 {@link JeiInfoStateConfig}）——
     * 「隐藏」= 进隐藏名单（JEI 里原页和自己的说明都不显示）；「并存」= 移出隐藏名单；
     * 「覆盖」= 进隐藏名单。**三个状态都照常保存文本（e58：永不删文本）**：
     * ① HD 导出条目写回它自己的 hd_*.json、删了的删文件（不搬进 jeic_custom.json，
     *    这样 HD 的「取消固定配置」仍能完整撤销）；
     * ② 自建条目走 {@link JeiCustomInfoConfig#setOwnEntries}（写 jeic_custom.json + 删旧源文件）；
     * ③ 隐藏名单按工作副本的差量走 {@link JeiInfoHideConfig#addItem}/{@link JeiInfoHideConfig#removeItem}
     *    （以磁盘为准合并，不冲掉 HD 并发写入的 ID）。
     * 名单 + 状态是运行时 API，保存后立即在 JEI 生效（隐藏态连自家页一起藏）；说明文本要重进世界。
     */
    private void saveInfoPage() {
        if (ciEntry == null) return;
        commitCiBoxes();
        writeBackCiTexts();

        Set<String> hdNow = new LinkedHashSet<>();
        List<JeiCustomInfoConfig.InfoEntry> own = new ArrayList<>();
        Map<String, String> stateOut = new LinkedHashMap<>();
        for (JeiCustomInfoConfig.InfoEntry e : ciItems) {
            if (e.items().isEmpty()) continue;
            String id = e.items().get(0);
            CiState st = ciStates.getOrDefault(id, CiState.HIDDEN);
            ciStates.put(id, st);
            stateOut.put(id, ciStateToStored(st));
            if (st == CiState.COEXIST) ciHide.remove(id);
            else ciHide.add(id); // HIDDEN / OVERWRITE 都进隐藏名单

            // e58：文本任何状态都照常保存（三个状态只决定显示，不删文本）
            if (e.fromHd()) {
                JeiCustomInfoConfig.saveHdEntry(e);
                hdNow.add(id);
            } else if (hasInfoText(e)) {
                own.add(e); // 没有文本的自建条目本来就没东西可存
            }
        }
        for (Map.Entry<String, String> hd : ciHdFiles.entrySet()) { // 加载时是 HD 的、现在不在表里 = 被删了
            if (!hdNow.contains(hd.getKey())) JeiCustomInfoConfig.deleteHdEntry(hd.getValue());
        }
        ciEntry.set(own); // 无文本的自建条目由 setOwnEntries 跳过

        Set<String> onDisk = JeiInfoHideConfig.getItemIdsSet();
        int touched = 0;
        for (String id : ciHide) {
            if (!onDisk.contains(id) && JeiInfoHideConfig.addItem(id)) touched++;
        }
        for (String id : onDisk) {
            if (!ciHide.contains(id) && JeiInfoHideConfig.removeItem(id)) touched++;
        }
        JeiInfoStateConfig.setAll(stateOut); // 状态先落盘：applyInfoHide 靠它判断「隐藏态连自家页一起藏」
        applyInfoHide();

        JeiCustomInfoConfig.load(); // 文件已改，重读一份新鲜快照（HD 条目文本 / 新删的文件都反映进去）
        ciHide.clear();
        ciHide.addAll(JeiInfoHideConfig.getItemIdsSet());
        ciHdFiles.clear();
        rememberHdFiles();
        buildInfoRows();
        ciSelected = -1;
        ciTexts.clear();
        ciLineScrollOffset = 0;
        setStatus(Component.translatable("jei_commands.config.info.saved", own.size(), touched), false);
        refreshUI();
    }

    /** 记下"加载时哪些条目来自 HD 导出文件"（保存时据此判断哪些被删了 → 删文件）。 */
    private void rememberHdFiles() {
        for (JeiCustomInfoConfig.InfoEntry e : JeiCustomInfoConfig.getEntries()) {
            if (e.fromHd() && !e.items().isEmpty()) ciHdFiles.put(e.items().get(0), e.sourceFile());
        }
    }

    /** EditBox 内容落回 ciTexts（滚动 / 切换 / 保存前调用）。 */
    private void commitCiBoxes() {
        for (int i = 0; i < ciBoxes.size(); i++) {
            int idx = ciRowIdx.get(i);
            if (idx >= 0 && idx < ciTexts.size()) ciTexts.set(idx, ciBoxes.get(i).getValue());
        }
    }

    /** ciTexts 写回 ciItems 里当前选中条目（换条目 / 保存前）。sourceFile 保留 —— 决定保存时写回哪个文件。 */
    private void writeBackCiTexts() {
        if (ciSelected < 0 || ciSelected >= ciItems.size()) return;
        JeiCustomInfoConfig.InfoEntry old = ciItems.get(ciSelected);
        ciItems.set(ciSelected,
                new JeiCustomInfoConfig.InfoEntry(old.items(), new ArrayList<>(ciTexts), old.sourceFile()));
    }

    private void loadCiTexts() {
        ciTexts.clear();
        if (ciSelected >= 0 && ciSelected < ciItems.size()) {
            ciTexts.addAll(ciItems.get(ciSelected).text());
        }
    }

    /** 画信息页的非控件部分：中缝竖线 + 水平分割线（同 Tooltip 页）+ 空条目（还没写字）的一行提示。 */
    private void drawCiEditor(GuiGraphics g) {
        if (ciEntry == null) return;
        int viewBottom = setButtonsY() - 4;
        int rightX = contentLeft + 3 + CI_LEFT_W + MAP_GAP;
        int visible = Math.max(1, (viewBottom - ciTop) / ROW_H);
        int lineEndY = ciTop + (visible - 1) * ROW_H + (ROW_H - 2) + 2;
        g.fill(rightX - 2, contentTop, rightX - 1, lineEndY, C_SEP); // 中缝竖线（上端拉到顶部分割线，同 Tooltip 页）
        g.fill(px, lineEndY, px + PANEL_W, lineEndY + 1, C_SEP);     // 水平分割线：把内容区与底部按钮区隔开

        if (ciSelected < 0 || ciSelected >= ciItems.size()) return;
        if (ciStateOf(ciSelected) == CiState.HIDDEN) {
            // 多行提示按右栏宽自动换行绘制（lang 里已带 § 色与 \n，drawWordWrap 两者都认）
            int wrapW = CONTENT_W - CI_LEFT_W - MAP_GAP - 4;
            g.drawWordWrap(font, Component.translatable("jei_commands.config.info.hidden_hint"),
                    rightX + 2, ciTop + 4, wrapW, 0xFF6B7280);
            return;
        }
        if (ciTexts.isEmpty()) {
            g.drawString(font, Component.translatable("jei_commands.config.info.no_text_hint"),
                    rightX + 2, ciTop + 4, 0xFF6B7280, false);
        }
    }

    /** 列表编辑器底部按钮行的 y（状态行之上）。 */
    private int setButtonsY() {
        return contentTop + CONTENT_H - STATUS_H - 15;
    }

    // ── 可见性规则页（服务端权威；单条规则在 VisibilityRuleScreen 子屏编辑）──────

    private void buildVisibilityList() {
        visTop = contentTop + 3;
        int btnY = setButtonsY();
        int viewBottom = btnY - 4;
        int visible = Math.max(1, (viewBottom - visTop) / ROW_H);
        int rowH = ROW_H - 2;

        int maxScroll = Math.max(0, (visRules.size() - visible) * ROW_H);
        visScrollOffset = clamp(visScrollOffset, 0, maxScroll);
        int y0 = visTop - visScrollOffset;
        for (int i = 0; i < visRules.size(); i++) {
            int y = y0 + i * ROW_H;
            if (y < visTop || y + rowH > viewBottom) continue;
            final int idx = i;
            JeiVisibilityConfig.RuleView rv = visRules.get(i);
            String label = rv.name() + "  " + conditionSummary(rv.rule());
            int nameW = CONTENT_W - DEL_W - GAP;
            FlatButton b = FlatButton.of(contentLeft + 3, y, nameW, rowH,
                    font.plainSubstrByWidth(label, nameW - 4), () -> openVisibilityEditor(idx));
            b.setTooltip(Tooltip.create(visibilityRowTip(rv)));
            addRenderableWidget(b);

            FlatButton del = FlatButton.of(contentLeft + 3 + CONTENT_W - DEL_W, y, DEL_W, rowH, "✕",
                    () -> removeVisibilityRule(idx));
            del.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.btn.delete.tip")));
            addRenderableWidget(del);
        }

        int centerY = editorButtonsY(btnY, visTop);
        int x = contentLeft + 3;
        String addKey = "jei_commands.config.visibility.btn.add";
        int addW = font.width(Component.translatable(addKey)) + 8;
        FlatButton add = FlatButton.ofKey(x, centerY, addW, 16, addKey, this::newVisibilityRule);
        add.setTooltip(Tooltip.create(Component.translatable(addKey + ".tip")));
        addRenderableWidget(add);
        x += addW + GAP;

        int saveW = font.width(Component.translatable("jei_commands.config.btn.save")) + 8;
        FlatButton save = FlatButton.ofKey(x, centerY, saveW, 16,
                "jei_commands.config.btn.save", this::saveVisibilityRules);
        save.textColor(COL_SAVE);
        save.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.visibility.save.tip")));
        addRenderableWidget(save);
    }

    /** 可见性页只画一条贯穿面板宽的水平分割线（无中缝竖线）+ 空态提示。 */
    private void drawVisibilityList(GuiGraphics g) {
        int viewBottom = setButtonsY() - 4;
        int visible = Math.max(1, (viewBottom - visTop) / ROW_H);
        int lineEndY = visTop + (visible - 1) * ROW_H + (ROW_H - 2) + 2;
        g.fill(px, lineEndY, px + PANEL_W, lineEndY + 1, C_SEP);
        if (visRules.isEmpty()) {
            g.drawCenteredString(font, Component.translatable("jei_commands.config.visibility.empty"),
                    px + PANEL_W / 2, visTop + 20, 0xFF6B7280);
        }
    }

    private static String conditionSummary(JeiVisibilityConfig.Rule r) {
        JeiVisibilityConfig.Condition c = r.condition();
        return "scoreboard".equals(c.type())
                ? "[" + c.value() + " " + c.operator() + " " + c.score() + "]"
                : "[tag:" + c.value() + "]";
    }

    private static Component visibilityRowTip(JeiVisibilityConfig.RuleView rv) {
        JeiVisibilityConfig.Rule r = rv.rule();
        Component tip = Component.translatable("jei_commands.config.visibility.row_tip",
                conditionSummary(r), r.items().size(), r.recipeIds().size(), r.hideCategories().size());
        if (r.forceDelete()) {
            tip = tip.copy().append(Component.literal("\n"))
                    .append(Component.translatable("jei_commands.config.visibility.force_delete_suffix"));
        }
        return tip;
    }

    /** 打开单条规则的编辑子屏；[完成] 回填工作副本（不落盘——保存仍走本页的金色保存）。 */
    private void openVisibilityEditor(int idx) {
        if (idx < 0 || idx >= visRules.size()) return;
        JeiVisibilityConfig.RuleView rv = visRules.get(idx);
        Minecraft.getInstance().setScreen(new VisibilityRuleScreen(this, rv, updated -> {
            if (idx >= 0 && idx < visRules.size()) {
                visRules.set(idx, updated);
                refreshUI();
            }
        }));
    }

    /** [＋ 新建规则]：加一条默认规则（tag + 空值，条件值由子屏校验），并直接进编辑。 */
    private void newVisibilityRule() {
        visRules.add(new JeiVisibilityConfig.RuleView(uniqueRuleName(),
                new JeiVisibilityConfig.Rule(
                        new JeiVisibilityConfig.Condition("tag", "", ">=", 1),
                        List.of(), List.of(), List.of(), false, List.of())));
        visScrollOffset = Integer.MAX_VALUE; // buildVisibilityList 里 clamp 修正
        refreshUI();
        openVisibilityEditor(visRules.size() - 1);
    }

    private String uniqueRuleName() {
        Set<String> used = new LinkedHashSet<>();
        for (JeiVisibilityConfig.RuleView v : visRules) used.add(v.name());
        for (int n = 1; ; n++) {
            String cand = "rule_" + n;
            if (!used.contains(cand)) return cand;
        }
    }

    private void removeVisibilityRule(int idx) {
        if (idx < 0 || idx >= visRules.size()) return;
        visRules.remove(idx);
        setStatus(Component.translatable("jei_commands.config.visibility.removed"), false);
        refreshUI();
    }

    /** [保存(金)]：整集发服务端（服务端清洗 / 落盘 / 广播全服），等回执刷状态行。 */
    private void saveVisibilityRules() {
        Network.CHANNEL.sendToServer(new PacketSaveServerConfig(ServerConfigType.VISIBILITY_RULES,
                ServerConfigPayloads.visibilityToJson(visRules)));
        setStatus(Component.translatable("jei_commands.config.visibility.saving"), false);
        refreshUI();
    }

    // ── 「复制路径」（各配置页：把该页主配置文件的位置复制到剪贴板）──────────────

    /** 复制 + 状态行提示。 */
    private void copyConfigPath(Path path) {
        String p = path.toAbsolutePath().toString();
        Minecraft.getInstance().keyboardHandler.setClipboard(p);
        setStatus(Component.translatable("jei_commands.config.copy_path.done"), false);
        refreshUI();
    }

    /** 造一个「复制路径」按钮（16px 高，与同排按钮一致）。 */
    private FlatButton copyPathButton(int x, int y, Path path) {
        String key = "jei_commands.config.btn.copy_path";
        FlatButton b = FlatButton.ofKey(x, y, font.width(Component.translatable(key)) + 8, 16,
                key, () -> copyConfigPath(path));
        b.setTooltip(Tooltip.create(Component.translatable(key + ".tip")));
        return b;
    }

    /**
     * 「复制路径」·带名字版（一页有两份配置文件时用）：label = 「复制路径：<短名>」，
     * tooltip 取 {@code file.<nameKey>.tip}（写清那个文件叫什么、是干什么的）。
     */
    private FlatButton copyPathButton(int x, int y, Path path, String nameKey) {
        String label = Component.translatable("jei_commands.config.btn.copy_path.named",
                Component.translatable("jei_commands.config.file." + nameKey)).getString();
        FlatButton b = FlatButton.of(x, y, font.width(label) + 8, 16, label, () -> copyConfigPath(path));
        b.setTooltip(Tooltip.create(Component.translatable("jei_commands.config.file." + nameKey + ".tip")));
        return b;
    }

    // ── 渲染 ─────────────────────────────────────────────────────

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        renderBackground(g);
        drawPanel(g);
        // 两栏编辑器（中缝 / 行文本 / 空态）；被截断行的完整文本工具提示画在控件之后
        String hoverLine = mapEntry != null ? drawMapEditor(g, mx, my) : null;
        // 信息页（中缝竖线 + 空条目提示）
        if (ciEntry != null) drawCiEditor(g);
        // 燃料管理（中缝竖线 + 右栏提示 / 单位说明）
        if (selectedGroup != null && "fuel_hide".equals(selectedGroup.id())) drawFuelExtras(g);
        // 药水效果管理页行文本（已禁用红斜体）+ 水平分割线
        String hoverSs = drawJeedRows(g, mx, my);
        // 可见性规则页：水平分割线 + 空态提示
        if (selectedGroup != null && "visibility".equals(selectedGroup.id())) drawVisibilityList(g);
        // 底部状态行：常驻分隔线（布局稳定），有反馈才写字
        int stripY = contentTop + CONTENT_H - STATUS_H;
        g.fill(px, stripY, px + PANEL_W, stripY + 1, C_SEP);
        if (statusText != null) {
            String s = font.plainSubstrByWidth(statusText.getString(), CONTENT_W - 6);
            g.drawCenteredString(font, Component.literal(s), px + PANEL_W / 2, stripY + 3,
                    statusError ? COL_OFF : COL_ON);
        }
        super.render(g, mx, my, pt);
        if (hoverLine != null) g.renderTooltip(font, Component.literal(hoverLine), mx, my);
        if (hoverSs != null) g.renderTooltip(font, Component.literal(hoverSs), mx, my);
        if (tbIconHovered && !tbIconStack.isEmpty()) {
            g.renderTooltip(font, tbIconStack, mx, my); // hdui 同款：物品自己的 tooltip
        }
        // 页签 tooltip 走这里而不是原版 setTooltip：开屏首帧鼠标未移动时不弹，之后仅悬停显示
        if (mouseMovedSinceOpen) {
            for (VanillaTabButton tab : topTabs) {
                if (tab.isHovered()) {
                    List<FormattedCharSequence> lines = font.split(tab.tooltip(), 220);
                    g.renderTooltip(font, lines, mx, my);
                    break;
                }
            }
        }
    }

    @Override
    public void mouseMoved(double mx, double my) {
        mouseMovedSinceOpen = true;
        super.mouseMoved(mx, my);
    }

    @Override
    public void renderBackground(GuiGraphics g) {
        // 压暗分四块：上带 + 左条 + 右条 + 下带——保证「面板内顶部按钮区」完全透明，什么都不画
        g.fill(0, 0, this.width, py, 0x88000000);                                // 上（屏顶到面板顶）
        g.fill(0, py, px, this.height, 0x88000000);                              // 左条
        g.fill(px + PANEL_W, py, this.width, this.height, 0x88000000);           // 右条
        g.fill(px, py + TOP_TABS_H, px + PANEL_W, this.height, 0x88000000);      // 下（内容区）
    }

    private void drawPanel(GuiGraphics g) {
        // 边框四边各 1px（不能用整块矩形填充——那会把顶部按钮区盖成 C_BORDER 浅灰）
        g.fill(px - 1, py - 1, px + PANEL_W + 1, py, C_BORDER);                            // 上
        g.fill(px - 1, py + PANEL_H, px + PANEL_W + 1, py + PANEL_H + 1, C_BORDER);        // 下
        g.fill(px - 1, py, px, py + PANEL_H, C_BORDER);                                    // 左
        g.fill(px + PANEL_W, py, px + PANEL_W + 1, py + PANEL_H, C_BORDER);                // 右
        // 顶部两排按钮区域：深灰色背景（区别于内容区 C_CONTENT）
        g.fill(px, py, px + PANEL_W, py + TOP_TABS_H, C_SIDEBAR);
        // 内容区背景从 contentTop 才开始
        g.fill(px, py + TOP_TABS_H, px + PANEL_W, py + PANEL_H, C_CONTENT);
        // 顶部按钮区底部分割线：距第二行按钮底 3px（= 第一行按钮距面板顶的同款间距）
        g.fill(px, py + TOP_TABS_H, px + PANEL_W, py + TOP_TABS_H + 1, C_SEP);
        // 滚动条不绘制（照 HD，2026-09-27 用户拍板隐藏）；列表仍可用滚轮滚动
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        // 药水效果管理页：列表滚动
        if (selectedGroup != null && "jeed_effect".equals(selectedGroup.id())) {
            int btnY2 = setButtonsY();
            int visible2 = Math.max(1, (btnY2 - 4 - setListTop) / ROW_H);
            int max2 = Math.max(0, (jeedFilteredIndices().size() - visible2) * ROW_H); // 按命中行数滚
            if (max2 > 0
                    && mx >= contentLeft + 3 && mx <= contentLeft + 3 + CONTENT_W
                    && my >= setListTop && my <= setListTop + visible2 * ROW_H) {
                setScrollOffset = clamp(setScrollOffset - (int) delta * ROW_H, 0, max2);
                jeedBuildRows(); // 只重建行控件：整屏 refreshUI 会把搜索框换掉、焦点留在旧实例上
                return true;
            }
        }
        // 两栏编辑器（左：物品列表；右：tooltip 行）
        if (mapEntry != null) {
            int viewBottom = setButtonsY() - 4;
            int visible = Math.max(1, (viewBottom - mapTop) / ROW_H);
            if (mx >= contentLeft + 3 && mx <= contentLeft + 3 + MAP_LEFT_W
                    && my >= mapTop && my <= viewBottom) {
                int max = Math.max(0, (tbItems.size() - visible) * ROW_H);
                if (max > 0) {
                    itemScrollOffset = clamp(itemScrollOffset - (int) delta * ROW_H, 0, max);
                    refreshUI();
                    return true;
                }
            }
            if (selectedItem != null && !tbLines.isEmpty()
                    && mx >= contentLeft + 3 + MAP_LEFT_W && mx <= contentLeft + 3 + CONTENT_W
                    && my >= mapTop && my <= viewBottom) {
                int max = Math.max(0, (tbLines.size() - visible) * ROW_H);
                if (max > 0) {
                    lineScrollOffset = clamp(lineScrollOffset - (int) delta * ROW_H, 0, max);
                    refreshUI();
                    return true;
                }
            }
        }
        // 燃料管理页（左栏行列表——滚动前先把燃烧值输入 commit 回工作副本）
        if ("fuel_hide".equals(selectedGroup != null ? selectedGroup.id() : null)) {
            int viewBottom = setButtonsY() - 4;
            int visible = Math.max(1, (viewBottom - ssTop) / ROW_H);
            if (mx >= contentLeft + 3 && mx <= contentLeft + 3 + CI_LEFT_W
                    && my >= ssTop && my <= viewBottom) {
                int max = Math.max(0, (fuelRows.size() - visible) * ROW_H);
                if (max > 0) {
                    commitFuelBoxes();
                    ssFuelScroll = clamp(ssFuelScroll - (int) delta * ROW_H, 0, max);
                    fuelBuildRows(); // 只重建行控件：整屏 refreshUI 会把阈值框换掉、丢掉没保存的阈值
                    return true;
                }
            }
        }
        // 信息页（左：条目；右：文本行——滚动前先把输入 commit 回工作副本）
        if (ciEntry != null) {
            int viewBottom = setButtonsY() - 4;
            int visible = Math.max(1, (viewBottom - ciTop) / ROW_H);
            if (mx >= contentLeft + 3 && mx <= contentLeft + 3 + CI_LEFT_W
                    && my >= ciTop && my <= viewBottom) {
                int max = Math.max(0, (ciItems.size() - visible) * ROW_H);
                if (max > 0) {
                    ciScrollOffset = clamp(ciScrollOffset - (int) delta * ROW_H, 0, max);
                    refreshUI();
                    return true;
                }
            }
            if (ciSelected >= 0 && ciSelected < ciItems.size()
                    && mx >= contentLeft + 3 + CI_LEFT_W + MAP_GAP
                    && mx <= contentLeft + 3 + CONTENT_W
                    && my >= ciTop && my <= viewBottom) {
                int max = Math.max(0, (ciTexts.size() - visible) * ROW_H);
                if (max > 0) {
                    commitCiBoxes();
                    writeBackCiTexts();
                    ciLineScrollOffset = clamp(ciLineScrollOffset - (int) delta * ROW_H, 0, max);
                    refreshUI();
                    return true;
                }
            }
        }
        // 可见性规则页（单栏列表）
        if ("visibility".equals(selectedGroup != null ? selectedGroup.id() : null)) {
            int viewBottom = setButtonsY() - 4;
            int visible = Math.max(1, (viewBottom - visTop) / ROW_H);
            if (mx >= contentLeft + 3 && mx <= contentLeft + 3 + CONTENT_W
                    && my >= visTop && my <= viewBottom) {
                int max = Math.max(0, (visRules.size() - visible) * ROW_H);
                if (max > 0) {
                    visScrollOffset = clamp(visScrollOffset - (int) delta * ROW_H, 0, max);
                    refreshUI();
                    return true;
                }
            }
        }
        return super.mouseScrolled(mx, my, delta);
    }

    private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }

    @Override
    public boolean isPauseScreen() { return false; }
}
