package com.xioyim.jeicommands;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 纯客户端显示过滤（燃料页整理）：读取 {@code config/jei_command/jei_fuel_hide.toml} 的
 * {@code max_burn_time}（隐藏燃烧值 ≤ 该值的物品）与 {@code item_ids}（无条件隐藏的 ID）。
 * 各端各读自己的文件，不影响服务端玩法。{@link JeiFuelHideManager} 在 JEI 燃料页应用它。
 *
 * <p>Phase 4 拆分：旧 {@code jei_fuel.toml} 的显示段迁至此文件（迁移见 {@link JeiCommandsMod}）。
 * 界面（{@code /jeic}「燃料页隐藏」组）通过 {@link #setMaxBurnTime} / {@link #setAll} 整表写回。
 */
public class JeiFuelHideConfig {

    public static final Path CONFIG_PATH = JeiCommandsMod.CONFIG_DIR.resolve("jei_fuel_hide.toml");

    private static int maxBurnTime = 0;
    private static List<String> hiddenFuelItemIds = List.of();

    public static int getMaxBurnTime() {
        return maxBurnTime;
    }

    public static List<String> getItemIds() {
        return hiddenFuelItemIds;
    }

    /** 界面用（set 语义）。 */
    public static Set<String> getItemIdsSet() {
        return new LinkedHashSet<>(hiddenFuelItemIds);
    }

    /** 整表替换并落盘（0 = 禁用该过滤；负数夹 0）。 */
    public static void setMaxBurnTime(int value) {
        maxBurnTime = Math.max(0, value);
        write();
    }

    /** 整表替换并落盘（空串过滤）。 */
    public static void setAll(Collection<String> ids) {
        List<String> next = new ArrayList<>();
        for (String s : ids) {
            if (s != null && !s.isBlank()) next.add(s);
        }
        hiddenFuelItemIds = Collections.unmodifiableList(next);
        write();
    }

    public static void load() {
        try {
            if (!Files.exists(CONFIG_PATH)) writeDefault();

            try (CommentedFileConfig cfg = CommentedFileConfig.builder(CONFIG_PATH, TomlFormat.instance()).sync().build()) {
                cfg.load();
                maxBurnTime = Math.max(0, cfg.getOrElse("max_burn_time", 0));
                List<?> rawIds = cfg.get("item_ids");
                List<String> ids = new ArrayList<>();
                if (rawIds != null) for (Object o : rawIds) ids.add(String.valueOf(o));
                hiddenFuelItemIds = Collections.unmodifiableList(ids);
            }

            JeiCommandsMod.LOGGER.info("[JeiFuelHide] Loaded — max_burn_time={}, {} hidden item(s)",
                    maxBurnTime, hiddenFuelItemIds.size());
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiFuelHide] Failed to load config: {}", e.getMessage());
        }
    }

    private static void write() {
        try (CommentedFileConfig cfg = CommentedFileConfig.builder(CONFIG_PATH, TomlFormat.instance()).sync().build()) {
            if (Files.exists(CONFIG_PATH)) cfg.load();
            cfg.set("max_burn_time", maxBurnTime);
            cfg.set("item_ids", hiddenFuelItemIds);
            cfg.save();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiFuelHide] Failed to save config: {}", e.getMessage());
        }
    }

    private static void writeDefault() {
        String content = """
                # JEI Commands — Fuel Page Curation / 燃料页整理
                # 纯客户端显示过滤，各端各自生效；不影响服务端玩法。
                #
                # Items whose burn time (in ticks) is > 0 and <= this value are hidden from JEI's fuel page.
                # 0 disables this filter. Run /jeiexport fuel to export all burn times.
                # 燃烧值（tick）大于 0 且小于等于此值的物品会从 JEI 燃料页隐藏，0 禁用。
                max_burn_time = 0

                # Explicit item IDs to always hide from JEI's fuel page, regardless of burn time.
                # 无论燃烧值多少，始终从 JEI 燃料页隐藏的物品 ID。
                item_ids = []
                """;
        try {
            Files.writeString(CONFIG_PATH, content);
            JeiCommandsMod.LOGGER.info("[JeiFuelHide] Wrote default config to {}", CONFIG_PATH);
        } catch (IOException e) {
            JeiCommandsMod.LOGGER.error("[JeiFuelHide] Failed to create default config: {}", e.getMessage());
        }
    }
}