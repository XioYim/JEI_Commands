package com.xioyim.jeicommands;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reads config/jei_test_log.toml — master switch for diagnostic test logs.
 * Off by default; toggle in-game from the /jeic "tools" page.
 *
 * <p>All test logs go through {@link #log(String, Object...)} so nothing is written
 * while the switch is off. Keep call sites at event boundaries only (packet receive,
 * config save, reload, login snapshot) — never per tick or per frame.
 */
public class TestLogConfig {

    public static final Path CONFIG_PATH = JeiCommandsMod.CONFIG_DIR.resolve("jei_test_log.toml");

    private static boolean enabled = false;

    public static boolean isEnabled() { return enabled; }

    /** Load (or reload) config from disk. Safe to call at any time. */
    public static void load() {
        try {
            if (!Files.exists(CONFIG_PATH)) writeDefault();

            try (CommentedFileConfig cfg = CommentedFileConfig.builder(CONFIG_PATH, TomlFormat.instance()).sync().build()) {
                cfg.load();
                enabled = cfg.getOrElse("enabled", false);
            }

            JeiCommandsMod.LOGGER.info("[TestLog] Loaded — enabled={}", enabled);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[TestLog] Failed to load config: {}", e.getMessage());
        }
    }

    /** Set and persist the switch. */
    public static void setEnabled(boolean value) {
        enabled = value;
        try (CommentedFileConfig cfg = CommentedFileConfig.builder(CONFIG_PATH, TomlFormat.instance()).sync().build()) {
            cfg.load();
            cfg.set("enabled", value);
            cfg.save();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[TestLog] Failed to save config: {}", e.getMessage());
        }
    }

    /** Emit a diagnostic line only when the switch is on. */
    public static void log(String format, Object... args) {
        if (enabled) JeiCommandsMod.LOGGER.info("[JEIC-TEST] " + format, args);
    }

    private static void writeDefault() {
        try (CommentedFileConfig cfg = CommentedFileConfig.builder(CONFIG_PATH, TomlFormat.instance()).sync().build()) {
            cfg.set("enabled", false);
            cfg.setComment("enabled",
                    " Emit diagnostic JEIC test logs for network packets, config saves and reloads.\n"
                  + " Off by default; no test log is written while off. Keep it off in normal play.\n"
                  + " Toggle in-game from the /jeic \"tools\" page.");
            cfg.save();
            JeiCommandsMod.LOGGER.info("[TestLog] Wrote default config to {}", CONFIG_PATH);
        }
    }
}
