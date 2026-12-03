package com.xioyim.jeicommands;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 客户端「代理奥术铁砧」配置。
 *
 * <p>{@code OFF} 完整显示原版页；{@code ON} 仅在运行时隐藏速查页可表达的配方；
 * {@code REMOVE} 当前同样隐藏，并在下次启动建立 JEI 索引前过滤这些配方。
 * 左键依次切换 OFF → ON → REMOVE → OFF，右键切换查询页的高亮 / 独显。</p>
 *
 * <p>磁盘继续保留 {@code proxy} 布尔项以兼容旧配置，新增 {@code remove_registered}
 * 表达第三态。本类不引用 JEI，可安全出现在双端 {@link Configs} 注册表中（T4）。</p>
 */
public final class ArcaneAnvilPageConfig {

    public static final Path CONFIG_PATH =
            JeiCommandsMod.CONFIG_DIR.resolve("jei_arcane_anvil_page.toml");

    /** 查询页标记查询物的方式。 */
    public enum DisplayMode {
        /** 冻结匹配格并绘制红色背景。 */
        HIGHLIGHT("highlight"),
        /** 只保留查询物所在格。 */
        SOLO("solo");

        public final String id;

        DisplayMode(String id) {
            this.id = id;
        }
    }

    /** 原版奥术铁砧页的代理方式。 */
    public enum ProxyMode {
        OFF("off"),
        ON("on"),
        REMOVE("remove");

        public final String id;

        ProxyMode(String id) {
            this.id = id;
        }

        public ProxyMode next() {
            return switch (this) {
                case OFF -> ON;
                case ON -> REMOVE;
                case REMOVE -> OFF;
            };
        }
    }

    private static final String KEY_PROXY = "proxy";
    private static final String KEY_REMOVE = "remove_registered";
    private static final String KEY_DISPLAY = "display_mode";
    private static final String KEY_SUPPORT_INDEX = "support_index";

    private static final String PROXY_COMMENT =
            " Proxy the original Arcane Anvil tab: hide recipes the quick reference can show.\n"
          + " false = OFF, true = ON unless remove_registered is also true.\n"
          + " Left click the /jeic row to cycle OFF -> ON -> REMOVE.";

    private static final String REMOVE_COMMENT =
            " REMOVE mode: filter covered recipes before JEI builds its recipe index.\n"
          + " Takes effect on the next game start; the current session still uses runtime hiding.\n"
          + " Switching back to OFF cannot restore recipes omitted during this session's startup.\n"
          + " Requires a client restart to take effect (read only while JEI rebuilds its recipe list).";

    private static final String DISPLAY_COMMENT =
            " How a query-opened quick reference page marks the queried item.\n"
          + " \"highlight\" = freeze that cell and draw a red slot background under it;\n"
          + " \"solo\" = keep only the queried item. Right click the /jeic row to switch.\n"
          + " Only used while the proxy mode is not OFF.";

    private static final String SUPPORT_INDEX_COMMENT =
            " Build the mutual-support index (equipment <-> scrolls) for the quick reference page.\n"
          + " false stops collecting it entirely: no support page, and those Imbue recipes stay\n"
          + " visible on the original tab. Use it as an emergency valve on very large packs;\n"
          + " turning the proxy mode off does NOT stop collection.\n"
          + " Requires a client restart to take effect (read only while JEI rebuilds its recipe list).";

    private static ProxyMode proxyMode = ProxyMode.OFF;
    private static DisplayMode displayMode = DisplayMode.HIGHLIGHT;
    private static boolean supportIndexEnabled = true;

    // ─── 「上次实际生效值」——用于识别"改了 toml 但 /jeireload 看不到效果" ──────────
    //
    // support_index 只在 JEI collect 时读，remove_registered 只在 JEI 建立配方索引
    // （mixin 注册期）时读；两者都不会被 /jeireload silent 的 Configs.loadAll() 重新消费。
    // 记下上次真正被读到的值，当前值与它不一致就说明"改了但还没生效"，只能重启客户端
    // （或让 JEI 整轮重建配方）才生效。
    //
    // 两个字段分开记、分开盖：它们的消费点不同（collect / 注册），合并成一个标记会让
    // "启动时 remove_registered=false，之后改成 true 再打开一次页面" 的情况误判为已生效。
    /** null = 还没 collect 过（此时不该报"需重启"，因为还没有任何一次读取可比较）。 */
    private static volatile Boolean appliedSupportIndex = null;
    /** null = 还没建立过配方索引（同上）。 */
    private static volatile Boolean appliedRemoveRegistered = null;

    // 不含 § 颜色码：提示要走 Component.literal 发给玩家，原生组件不解析 §，
    // 颜色由调用方用 ChatFormatting 指定（见 JeiVisibilityCommand#warnIfRestartNeeded）。
    private static final String RESTART_HINT_PREFIX = "[jei_commands] ";
    private static final String RESTART_HINT_SUFFIX =
            " 只在 JEI 重建配方时读取，需重启客户端（或让 JEI 重载配方）后生效";

    private ArcaneAnvilPageConfig() {}

    /**
     * 记下"当前值已被 JEI 实际读取过"。完整重建（注册期）时两个值同时被消费，用这个；
     * 只重跑 collect 时只该盖 {@link #markSupportIndexApplied()}。
     */
    public static void markApplied() {
        markSupportIndexApplied();
        markRemoveRegisteredApplied();
    }

    /** JEI collect 读 {@code support_index} 时调用。 */
    public static void markSupportIndexApplied() {
        appliedSupportIndex = supportIndexEnabled;
    }

    /** JEI 建立配方索引读 {@code remove_registered} 时调用。 */
    public static void markRemoveRegisteredApplied() {
        appliedRemoveRegistered = isRemoveRegistered();
    }

    /**
     * 当前值与"上次实际生效值"不一致时返回一句可直接发给玩家的提示，否则 null。
     * 任一 applied 值仍是 null（还没进过世界 / 还没收集过）时不报，免得开机第一句就是误报。
     */
    public static String restartHint() {
        boolean supportStale = appliedSupportIndex != null
                && appliedSupportIndex != supportIndexEnabled;
        boolean removeStale = appliedRemoveRegistered != null
                && appliedRemoveRegistered != isRemoveRegistered();
        if (!supportStale && !removeStale) return null;

        String keys = supportStale && removeStale
                ? "support_index / remove_registered"
                : supportStale ? "support_index" : "remove_registered";
        return RESTART_HINT_PREFIX + keys + RESTART_HINT_SUFFIX;
    }

    public static ProxyMode getMode() {
        return proxyMode;
    }

    public static boolean isProxy() {
        return proxyMode != ProxyMode.OFF;
    }

    public static boolean isRemoveRegistered() {
        return proxyMode == ProxyMode.REMOVE;
    }

    /** 支持索引总开关；关闭即完全不收集依赖关系，用于超大整合包紧急止血。 */
    public static boolean isSupportIndexEnabled() {
        return supportIndexEnabled;
    }

    public static DisplayMode getDisplayMode() {
        return displayMode;
    }

    /** 加载或重读磁盘配置，可随时调用。 */
    public static void load() {
        try {
            if (!Files.exists(CONFIG_PATH)) {
                proxyMode = ProxyMode.OFF;
                displayMode = DisplayMode.HIGHLIGHT;
                writeDefaults();
                return;
            }
            boolean dirty = false;
            try (CommentedFileConfig cfg = open()) {
                cfg.load();

                if (!cfg.contains(KEY_PROXY)) {
                    // 2.9.173 及更早版本迁移：关闭整页或只留扩展配方都最接近代理开启。
                    boolean legacyProxy = !cfg.getOrElse("enabled", true)
                            || cfg.getOrElse("keep_addons_only", false);
                    cfg.set(KEY_PROXY, legacyProxy);
                    cfg.setComment(KEY_PROXY, PROXY_COMMENT);
                    dirty = true;
                }

                boolean removeRegistered = cfg.getOrElse(KEY_REMOVE, false);
                proxyMode = removeRegistered
                        ? ProxyMode.REMOVE
                        : cfg.getOrElse(KEY_PROXY, false) ? ProxyMode.ON : ProxyMode.OFF;

                boolean normalizedProxy = proxyMode != ProxyMode.OFF;
                boolean normalizedRemove = proxyMode == ProxyMode.REMOVE;
                if (cfg.getOrElse(KEY_PROXY, !normalizedProxy) != normalizedProxy
                        || cfg.getOrElse(KEY_REMOVE, !normalizedRemove) != normalizedRemove) {
                    dirty = true;
                }
                if (!cfg.contains(KEY_REMOVE)) dirty = true;
                cfg.set(KEY_PROXY, normalizedProxy);
                cfg.setComment(KEY_PROXY, PROXY_COMMENT);
                cfg.set(KEY_REMOVE, normalizedRemove);
                cfg.setComment(KEY_REMOVE, REMOVE_COMMENT);

                Object rawMode = cfg.get(KEY_DISPLAY);
                displayMode = rawMode instanceof String s ? parseMode(s) : DisplayMode.HIGHLIGHT;
                if (!(rawMode instanceof String s) || !displayMode.id.equals(s)) {
                    cfg.set(KEY_DISPLAY, displayMode.id);
                    cfg.setComment(KEY_DISPLAY, DISPLAY_COMMENT);
                    dirty = true;
                }

                if (cfg.contains(KEY_SUPPORT_INDEX)) {
                    supportIndexEnabled = cfg.getOrElse(KEY_SUPPORT_INDEX, true);
                } else {
                    supportIndexEnabled = true;
                    cfg.set(KEY_SUPPORT_INDEX, true);
                    cfg.setComment(KEY_SUPPORT_INDEX, SUPPORT_INDEX_COMMENT);
                    dirty = true;
                }

                if (cfg.contains("enabled")) {
                    cfg.remove("enabled");
                    dirty = true;
                }
                if (cfg.contains("keep_addons_only")) {
                    cfg.remove("keep_addons_only");
                    dirty = true;
                }
                if (dirty) cfg.save();
            }
            JeiCommandsMod.LOGGER.info("[ArcaneAnvilPage] Loaded — mode={} display={} supportIndex={}",
                    proxyMode.id, displayMode.id, supportIndexEnabled);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[ArcaneAnvilPage] Failed to load config: {}", e.getMessage());
        }
    }

    /** 兼容旧布尔入口：true → ON，false → OFF。界面三态切换请用 {@link #cycleMode()}。 */
    public static void setProxy(boolean value) {
        saveMode(value ? ProxyMode.ON : ProxyMode.OFF);
    }

    /** 左键循环 OFF → ON → REMOVE → OFF，并一次性持久化两个关联字段。 */
    public static void cycleMode() {
        saveMode(proxyMode.next());
    }

    /** 切换高亮 / 独显并持久化；只影响布局，不需要重新应用原版页可见性。 */
    public static void cycleDisplayMode() {
        displayMode = displayMode == DisplayMode.HIGHLIGHT ? DisplayMode.SOLO : DisplayMode.HIGHLIGHT;
        save(KEY_DISPLAY, displayMode.id, DISPLAY_COMMENT);
    }

    private static DisplayMode parseMode(String raw) {
        return DisplayMode.SOLO.id.equalsIgnoreCase(raw) ? DisplayMode.SOLO : DisplayMode.HIGHLIGHT;
    }

    /** T12：始终使用 sync 构建器，异步变体可能在关闭集成服务器时卡住。 */
    private static CommentedFileConfig open() {
        return CommentedFileConfig.builder(CONFIG_PATH, TomlFormat.instance()).sync().build();
    }

    private static void saveMode(ProxyMode mode) {
        proxyMode = mode;
        try (CommentedFileConfig cfg = open()) {
            cfg.load();
            cfg.set(KEY_PROXY, mode != ProxyMode.OFF);
            cfg.setComment(KEY_PROXY, PROXY_COMMENT);
            cfg.set(KEY_REMOVE, mode == ProxyMode.REMOVE);
            cfg.setComment(KEY_REMOVE, REMOVE_COMMENT);
            cfg.save();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[ArcaneAnvilPage] Failed to save mode {}: {}",
                    mode.id, e.getMessage());
        }
    }

    private static void save(String key, Object value, String comment) {
        try (CommentedFileConfig cfg = open()) {
            cfg.load();
            cfg.set(key, value);
            cfg.setComment(key, comment);
            cfg.save();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[ArcaneAnvilPage] Failed to save config: {}", e.getMessage());
        }
    }

    private static void writeDefaults() {
        try (CommentedFileConfig cfg = open()) {
            cfg.set(KEY_PROXY, false);
            cfg.setComment(KEY_PROXY, PROXY_COMMENT);
            cfg.set(KEY_REMOVE, false);
            cfg.setComment(KEY_REMOVE, REMOVE_COMMENT);
            cfg.set(KEY_DISPLAY, displayMode.id);
            cfg.setComment(KEY_DISPLAY, DISPLAY_COMMENT);
            cfg.set(KEY_SUPPORT_INDEX, supportIndexEnabled);
            cfg.setComment(KEY_SUPPORT_INDEX, SUPPORT_INDEX_COMMENT);
            cfg.save();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[ArcaneAnvilPage] Failed to write default config: {}", e.getMessage());
        }
    }
}
