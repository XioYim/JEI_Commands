package com.xioyim.jeicommands;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 客户端「代理原版铁砧」配置。
 *
 * <p>{@code OFF} 完整显示原版铁砧页；{@code ON} 只隐藏「铁砧功能速查」页已经能表达的配方
 * （书中附魔、修复形状），其余原版配方全部保留。见 {@link JeiAnvilInfoCategory#recipesToHide}。</p>
 *
 * <p><b>只有两态，没有 REMOVE。</b>原版铁砧配方由 JEI 自己的 vanilla 插件生成
 * （{@code IJeiAnvilRecipe}），不在本模组 {@code registerRecipes()} 的入参里，
 * 因此无法像奥术铁砧那样在 JEI 建索引前过滤，只能运行时 {@code hideRecipes} /
 * {@code unhideRecipes}。</p>
 *
 * <p>本类不引用 JEI，可安全出现在双端 {@link Configs} 注册表中（T4）。</p>
 */
public final class AnvilPageConfig {

    public static final Path CONFIG_PATH =
            JeiCommandsMod.CONFIG_DIR.resolve("jei_anvil_page.toml");

    private static final String KEY_PROXY = "proxy";

    private static final String PROXY_COMMENT =
            " Proxy the original Anvil tab: hide only the recipes the quick reference can show\n"
          + " (book enchanting, repair-shaped), leaving every other vanilla anvil recipe visible.\n"
          + " true = ON, false = OFF. Takes effect immediately, no restart needed.";

    /** 默认开启：与加开关之前的既有行为一致，升级不改变用户看到的内容。 */
    private static boolean proxy = true;

    private AnvilPageConfig() {}

    public static boolean isProxy() {
        return proxy;
    }

    public static void setProxy(boolean value) {
        proxy = value;
        save();
    }

    /** 左键切换 ON / OFF 并立即持久化。 */
    public static void toggle() {
        setProxy(!proxy);
    }

    /** 加载或重读磁盘配置，可随时调用。 */
    public static void load() {
        try {
            if (!Files.exists(CONFIG_PATH)) {
                proxy = true;
                writeConfig();
                return;
            }
            try (CommentedFileConfig cfg = open()) {
                cfg.load();
                proxy = cfg.getOrElse(KEY_PROXY, true);
                if (!cfg.contains(KEY_PROXY)) {
                    cfg.set(KEY_PROXY, proxy);
                    cfg.setComment(KEY_PROXY, PROXY_COMMENT);
                    cfg.save();
                }
            }
            JeiCommandsMod.LOGGER.info("[AnvilPage] Loaded — proxy={}", proxy);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[AnvilPage] Failed to load config: {}", e.getMessage());
        }
    }

    /** T12：始终使用 sync 构建器，异步变体可能在关闭集成服务器时卡住。 */
    private static CommentedFileConfig open() {
        return CommentedFileConfig.builder(CONFIG_PATH, TomlFormat.instance()).sync().build();
    }

    private static void save() {
        try (CommentedFileConfig cfg = open()) {
            cfg.load();
            cfg.set(KEY_PROXY, proxy);
            cfg.setComment(KEY_PROXY, PROXY_COMMENT);
            cfg.save();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[AnvilPage] Failed to save config: {}", e.getMessage());
        }
    }

    private static void writeConfig() {
        try (CommentedFileConfig cfg = open()) {
            cfg.set(KEY_PROXY, proxy);
            cfg.setComment(KEY_PROXY, PROXY_COMMENT);
            cfg.save();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[AnvilPage] Failed to write default config: {}", e.getMessage());
        }
    }
}
