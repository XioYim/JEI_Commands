package com.xioyim.jeicommands;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 4 一次性迁移：把 2.7.0 之前的 {@code jei_fuel.toml}（一个文件三段）拆成
 * {@code jei_burn_times.toml}（[burn_times] 段，服务端权威）与 {@code jei_fuel_hide.toml}
 * （max_burn_time / item_ids，客户端显示过滤），然后旧文件改名 {@code jei_fuel_legacy.toml} 留档
 * （不删：里面是用户手写注释与示例清单）。新文件已存在 / 旧文件不存在 = 已迁移或全新安装，不动。
 */
final class FuelConfigMigration {

    private FuelConfigMigration() {}

    static void migrate() {
        Path legacy = JeiCommandsMod.CONFIG_DIR.resolve("jei_fuel.toml");
        if (!Files.exists(legacy)) return;

        try {
            int maxBurnTime = 0;
            List<?> rawIds = List.of();
            Map<String, Integer> burnTimes = new HashMap<>();
            try (CommentedFileConfig cfg = CommentedFileConfig.builder(legacy, TomlFormat.instance()).sync().build()) {
                cfg.load();
                maxBurnTime = Math.max(0, cfg.getOrElse("max_burn_time", 0));
                rawIds = cfg.get("item_ids");
                Object rawSection = cfg.get("burn_times");
                if (rawSection instanceof UnmodifiableConfig section) {
                    for (UnmodifiableConfig.Entry entry : section.entrySet()) {
                        Object rawValue = entry.getValue();
                        if (!(rawValue instanceof Number number)) continue;
                        int burnTime = number.intValue();
                        if (burnTime < 0) continue;
                        String key = entry.getKey();
                        if (!key.contains(":")) key = "minecraft:" + key;
                        burnTimes.put(key, burnTime);
                    }
                }
            }

            Path burnPath = JeiBurnTimeConfig.CONFIG_PATH;
            Path hidePath = JeiFuelHideConfig.CONFIG_PATH;
            if (Files.exists(burnPath) || Files.exists(hidePath)) {
                // 新文件已存在（半途迁移 / 手动建过）——只把旧文件改名，不覆盖新文件
                Files.move(legacy, legacy.resolveSibling("jei_fuel_legacy.toml"), StandardCopyOption.REPLACE_EXISTING);
                JeiCommandsMod.LOGGER.warn("[JeiFuelMigrate] New fuel files already exist; legacy jei_fuel.toml renamed only");
                return;
            }

            if (burnTimes.isEmpty() && maxBurnTime == 0 && (rawIds == null || rawIds.isEmpty())) {
                // 旧文件是空的默认形态——直接改名，不产生两个空文件
                Files.move(legacy, legacy.resolveSibling("jei_fuel_legacy.toml"), StandardCopyOption.REPLACE_EXISTING);
                JeiCommandsMod.LOGGER.info("[JeiFuelMigrate] Legacy jei_fuel.toml was empty; renamed to jei_fuel_legacy.toml");
                return;
            }

            try (CommentedFileConfig cfg = CommentedFileConfig.builder(burnPath, TomlFormat.instance()).sync().build()) {
                cfg.setComment("burn_times",
                        " 由 JEI Commands 2.8.0+ 从旧 jei_fuel.toml 迁移；原文件见 jei_fuel_legacy.toml");
                // 同 JeiBurnTimeConfig#setBurnTimes：子表必须给 Config，给 Map 会在 save() 抛
                // "Unsupported value type"（开发日志 e54）。旧文件里有真实值的升级用户会走到这里。
                CommentedConfig section = cfg.createSubConfig();
                for (Map.Entry<String, Integer> e : burnTimes.entrySet()) {
                    section.set(List.of(e.getKey()), e.getValue());
                }
                cfg.set("burn_times", section);
                cfg.save();
            }
            try (CommentedFileConfig cfg = CommentedFileConfig.builder(hidePath, TomlFormat.instance()).sync().build()) {
                cfg.set("max_burn_time", maxBurnTime);
                if (rawIds != null) cfg.set("item_ids", rawIds); else cfg.set("item_ids", List.of());
                cfg.save();
            }
            Files.move(legacy, legacy.resolveSibling("jei_fuel_legacy.toml"), StandardCopyOption.REPLACE_EXISTING);
            JeiCommandsMod.LOGGER.info("[JeiFuelMigrate] Split jei_fuel.toml -> jei_burn_times.toml ({} entries)"
                    + " + jei_fuel_hide.toml (max_burn_time={}, {} ids); legacy renamed to jei_fuel_legacy.toml",
                    burnTimes.size(), maxBurnTime, rawIds == null ? 0 : rawIds.size());
        } catch (IOException e) {
            JeiCommandsMod.LOGGER.error("[JeiFuelMigrate] Failed to migrate legacy fuel config: {}", e.getMessage());
        }
    }
}