package com.xioyim.jeicommands;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reads config/jei_copy_id.toml — a single on/off switch for the "hold Alt to copy ID"
 * feature (JEI ingredient list / bookmark overlay + hovered inventory/container slots).
 * Off by default; toggle in-game with /jeicopyid.
 */
public class CopyIdConfig {

    public static final Path CONFIG_PATH = JeiCommandsMod.CONFIG_DIR.resolve("jei_copy_id.toml");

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

            JeiCommandsMod.LOGGER.info("[CopyId] Loaded — enabled={}", enabled);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[CopyId] Failed to load config: {}", e.getMessage());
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
            JeiCommandsMod.LOGGER.error("[CopyId] Failed to save config: {}", e.getMessage());
        }
    }

    private static void writeDefault() {
        try (CommentedFileConfig cfg = CommentedFileConfig.builder(CONFIG_PATH, TomlFormat.instance()).sync().build()) {
            cfg.set("enabled", false);
            cfg.setComment("enabled",
                    " Hold Alt while hovering a JEI ingredient (list/bookmark overlay) or an\n"
                  + " inventory/container slot to copy its registry ID to the clipboard.\n"
                  + " Off by default. Toggle in-game with /jeicopyid on|off|toggle.");
            cfg.save();
            JeiCommandsMod.LOGGER.info("[CopyId] Wrote default config to {}", CONFIG_PATH);
        }
    }
}
