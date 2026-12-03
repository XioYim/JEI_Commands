package com.xioyim.jeicommands;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 客户端「代理原版铁砧」配置，三态，与奥术铁砧一致：
 *
 * <ul>
 *   <li>{@code OFF} —— 完整显示原版铁砧页；</li>
 *   <li>{@code ON} —— 运行时 {@code hideRecipes} 只隐藏「铁砧功能速查」页能表达的配方
 *       （书中附魔、修复形状），其余原版配方保留；</li>
 *   <li>{@code REMOVE} —— 在 {@code ON} 的基础上，JEI 建索引前截断附魔书配方的生成。
 *       原版铁砧页只剩修理类，速查页不受影响。</li>
 * </ul>
 *
 * <p>原版铁砧配方由 JEI 自己的 vanilla 插件生成（{@code IJeiAnvilRecipe}），不在本模组
 * {@code registerRecipes()} 的入参里，所以不能像奥术铁砧那样在注册期按 UID 过滤。但附魔书那
 * 30 万条是 {@code AnvilRecipeMaker.getBookEnchantmentRecipes} 现算出来的，可以从生成阶段
 * 拦：Mixin 在该方法 HEAD 直接返回空流，等于一次都不算——这是唯一真正省时省内存的做法，
 * {@code hideRecipes} 只能藏已经生成好的对象。</p>
 *
 * <p>修理类不裁：速查页的修理条目是从 JEI 已生成的原版配方按形状派生的（见
 * {@link JeiAnvilInfoCategory#buildRepairEntries}），裁掉等于把速查页自己的数据源也砍了；
 * 而且它只有两百多条，没有生成成本。</p>
 *
 * <p>磁盘继续用 {@code proxy} + {@code skip_generated_enchantment_recipes} 两个布尔项表达三态，
 * 兼容旧配置与手改 toml。本类不引用 JEI，可安全出现在双端 {@link Configs} 注册表中（T4）。</p>
 */
public final class AnvilPageConfig {

    public static final Path CONFIG_PATH =
            JeiCommandsMod.CONFIG_DIR.resolve("jei_anvil_page.toml");

    /** 原版铁砧页的代理方式；左键依次 OFF → ON → REMOVE → OFF。 */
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
    private static final String KEY_SKIP_ENCHANT = "skip_generated_enchantment_recipes";

    private static final String PROXY_COMMENT =
            " Proxy the original Anvil tab: hide only the recipes the quick reference can show.\n"
          + " false = OFF, true = ON unless skip_generated_enchantment_recipes is also true.\n"
          + " Defaults to REMOVE (both true): the vanilla Anvil tab keeps repair recipes only.\n"
          + " Left click the /jeic row to cycle OFF -> ON -> REMOVE.";

    private static final String SKIP_ENCHANT_COMMENT =
            " REMOVE mode: do not generate the vanilla book-enchanting anvil recipes at all.\n"
          + " JEI builds one recipe per item x enchantment x level: on a large pack that is\n"
          + " hundreds of thousands of objects and tens of seconds of startup. Turning this on\n"
          + " leaves only repair recipes on the vanilla Anvil tab; the quick-reference tab is NOT\n"
          + " affected and still lists every enchantment.\n"
          + " Requires a client restart to take effect (read while JEI builds its recipe list).\n"
          + " Switching back to OFF/ON also requires a restart to restore those recipes.";

    /** 默认 REMOVE：用户在 /jeic 里要的就是「开启并移除」，装完即按最省资源的方式跑。 */
    private static ProxyMode proxyMode = ProxyMode.REMOVE;

    /** null = 还没建过配方索引；用于 /jeireload 识别「改了 REMOVE 但没重启」。 */
    private static volatile Boolean appliedRemove = null;

    private AnvilPageConfig() {}

    /** JEI 建配方索引读 REMOVE 时调用（Mixin 注入点）。 */
    public static void markApplied() {
        appliedRemove = isSkipGeneratedEnchantmentRecipes();
    }

    /**
     * 当前值与上次实际生效值不一致时返回一句提示，否则 null。
     * appliedRemove 为 null（还没进过世界）时不报，免得开机第一句就是误报。
     */
    public static String restartHint() {
        if (appliedRemove == null || appliedRemove == isSkipGeneratedEnchantmentRecipes()) return null;
        return "[jei_commands] skip_generated_enchantment_recipes（铁砧「开启并移除」）"
                + " 只在 JEI 建立配方索引时读取，需重启客户端（或让 JEI 重载配方）后生效";
    }

    public static ProxyMode getMode() {
        return proxyMode;
    }

    public static boolean isProxy() {
        return proxyMode != ProxyMode.OFF;
    }

    /** true = 本次启动完全不生成附魔书铁砧配方（原版页只剩修理类）。 */
    public static boolean isSkipGeneratedEnchantmentRecipes() {
        return proxyMode == ProxyMode.REMOVE;
    }

    /** 兼容旧布尔入口：true → ON，false → OFF。界面三态切换请用 {@link #cycleMode()}。 */
    public static void setProxy(boolean value) {
        saveMode(value ? ProxyMode.ON : ProxyMode.OFF);
    }

    /** 兼容旧调用，等价于切到 ON / OFF。 */
    public static void toggle() {
        cycleMode();
    }

    /** 左键循环 OFF → ON → REMOVE → OFF，一次性持久化两个关联字段。 */
    public static void cycleMode() {
        saveMode(proxyMode.next());
    }

    /** 加载或重读磁盘配置，可随时调用。 */
    public static void load() {
        try {
            if (!Files.exists(CONFIG_PATH)) {
                proxyMode = ProxyMode.REMOVE;
                writeConfig();
                return;
            }
            try (CommentedFileConfig cfg = open()) {
                cfg.load();
                // 旧配置只有 proxy、没有 skip 键：按新默认视为 REMOVE，随后把 skip 补写成 true。
                boolean removeRegistered = cfg.getOrElse(KEY_SKIP_ENCHANT, true);
                proxyMode = removeRegistered
                        ? ProxyMode.REMOVE
                        : cfg.getOrElse(KEY_PROXY, true) ? ProxyMode.ON : ProxyMode.OFF;

                boolean normalizedProxy = proxyMode != ProxyMode.OFF;
                boolean normalizedRemove = proxyMode == ProxyMode.REMOVE;
                boolean dirty = false;
                if (cfg.getOrElse(KEY_PROXY, !normalizedProxy) != normalizedProxy
                        || cfg.getOrElse(KEY_SKIP_ENCHANT, !normalizedRemove) != normalizedRemove) {
                    dirty = true;
                }
                if (!cfg.contains(KEY_PROXY) || !cfg.contains(KEY_SKIP_ENCHANT)) dirty = true;
                cfg.set(KEY_PROXY, normalizedProxy);
                cfg.setComment(KEY_PROXY, PROXY_COMMENT);
                cfg.set(KEY_SKIP_ENCHANT, normalizedRemove);
                cfg.setComment(KEY_SKIP_ENCHANT, SKIP_ENCHANT_COMMENT);
                if (dirty) cfg.save();
            }
            JeiCommandsMod.LOGGER.info("[AnvilPage] Loaded — mode={} (proxy={} skipGeneratedEnchantmentRecipes={})",
                    proxyMode.id, isProxy(), isSkipGeneratedEnchantmentRecipes());
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[AnvilPage] Failed to load config: {}", e.getMessage());
        }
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
            cfg.set(KEY_SKIP_ENCHANT, mode == ProxyMode.REMOVE);
            cfg.setComment(KEY_SKIP_ENCHANT, SKIP_ENCHANT_COMMENT);
            cfg.save();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[AnvilPage] Failed to save mode {}: {}", mode.id, e.getMessage());
        }
    }

    private static void writeConfig() {
        try (CommentedFileConfig cfg = open()) {
            cfg.set(KEY_PROXY, isProxy());
            cfg.setComment(KEY_PROXY, PROXY_COMMENT);
            cfg.set(KEY_SKIP_ENCHANT, isSkipGeneratedEnchantmentRecipes());
            cfg.setComment(KEY_SKIP_ENCHANT, SKIP_ENCHANT_COMMENT);
            cfg.save();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[AnvilPage] Failed to write default config: {}", e.getMessage());
        }
    }
}
