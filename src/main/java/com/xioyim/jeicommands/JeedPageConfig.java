package com.xioyim.jeicommands;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 客户端「代理 JEED 药水效果页」配置。
 *
 * <p>{@code ON}（默认）= 隐藏 JEED 自己的 {@code jeed:effect_info} 页签，改由
 * {@link JeiJeedEffectListCategory} 用「一个药水一条」的条目页呈现：每条 {@code 160×30}，
 * 图标 16 + 右侧名称，一屏显示几条由 JEI 按可用高度自动算（同 JEI 自带堆肥页 / 燃料页的做法）。
 * 说明文本不再占页内空间，改由 {@link JeedEffectTooltipText} 常驻进效果 tooltip（含 JEI 书签）。</p>
 *
 * <p>{@code OFF} = 恢复 JEED 原样的「一页一个效果 + 页内说明文本」，本模组的列表页签整页隐藏。
 * 两态都只动 JEI 的显示层（{@code hideRecipeCategory} / {@code unhideRecipeCategory}），
 * 不碰 JEED 的配方索引。</p>
 *
 * <p>本类不引用 JEI / JEED，可安全出现在双端 {@link Configs} 注册表中（T4）。</p>
 */
public final class JeedPageConfig {

    public static final Path CONFIG_PATH =
            JeiCommandsMod.CONFIG_DIR.resolve("jei_jeed_page.toml");

    private static final String KEY_PROXY = "proxy";

    private static final String PROXY_COMMENT =
            " Proxy the JEED potion-effect tab: hide JEED's own page and show a compact list\n"
          + " (one effect per row, icon + name, description moved into the effect tooltip).\n"
          + " true = ON, false = OFF. Takes effect immediately, no restart needed.";

    /** 默认开启：用户要的就是这套紧凑列表，装了就生效。 */
    private static boolean proxy = true;

    private JeedPageConfig() {}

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
            JeiCommandsMod.LOGGER.info("[JeedPage] Loaded — proxy={}", proxy);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeedPage] Failed to load config: {}", e.getMessage());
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
            JeiCommandsMod.LOGGER.error("[JeedPage] Failed to save config: {}", e.getMessage());
        }
    }

    private static void writeConfig() {
        try (CommentedFileConfig cfg = open()) {
            cfg.set(KEY_PROXY, proxy);
            cfg.setComment(KEY_PROXY, PROXY_COMMENT);
            cfg.save();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeedPage] Failed to write default config: {}", e.getMessage());
        }
    }
}
