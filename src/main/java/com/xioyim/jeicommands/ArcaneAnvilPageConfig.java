package com.xioyim.jeicommands;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;

import javax.annotation.Nullable;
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

    /**
     * 上一次 JEI {@code collect()} 时<b>实际读到</b>的两个开关取值；{@code null} = 本进程还没收集过
     * （还没进过世界）。这两个键只在 JEI 重建配方索引时被读取，{@code /jeireload} 改不了它们，
     * 靠这份记录才能发现「改完等于没改」。
     */
    private static volatile Boolean appliedSupportIndex = null;
    private static volatile Boolean appliedRemoveRegistered = null;

    private ArcaneAnvilPageConfig() {}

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

    /**
     * 完整重建（注册期建索引）时调用：这一代索引已按当前两个开关建出来，两个值都算生效。
     * 只在注册换代处调，与主线（1.20.1）同规格。
     */
    public static void markApplied() {
        markSupportIndexApplied();
        markRemoveRegisteredApplied();
    }

    /** JEI {@code collect()} 读 {@code support_index} 时调用。 */
    public static void markSupportIndexApplied() {
        appliedSupportIndex = supportIndexEnabled;
    }

    /** JEI 建立配方索引读 {@code remove_registered} 时调用。 */
    public static void markRemoveRegisteredApplied() {
        appliedRemoveRegistered = isRemoveRegistered();
    }

    /**
     * 与「上次 collect 时的生效值」比对：不一致说明玩家改过 toml，但改动只有在 JEI 重建配方表时
     * 才会被读到，重启前不会再生效 —— 返回给玩家的一条提示；一致 / 本进程还没 collect 过时返回
     * {@code null}（没进过世界就不该误报）。
     */
    @Nullable
    public static String restartHint() {
        Boolean appliedSupport = appliedSupportIndex;
        Boolean appliedRemove = appliedRemoveRegistered;
        if (appliedSupport == null || appliedRemove == null) return null;

        boolean supportNow = supportIndexEnabled;
        boolean removeNow = isRemoveRegistered();
        if (appliedSupport == supportNow && appliedRemove == removeNow) return null;

        JeiCommandsMod.LOGGER.warn("[ArcaneAnvilPage] support_index {} -> {}, remove_registered {} -> {} "
                        + "— 只在 JEI 重建配方表时读取，本次 /jeireload 不生效，需重启客户端",
                appliedSupport, supportNow, appliedRemove, removeNow);
        return "[jei_commands] support_index / remove_registered 只在 JEI 重建配方时读取，"
                + "需重启客户端（或让 JEI 重载配方）后生效";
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
