package com.xioyim.jeicommands;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Reads config/jei_info_hide.toml — a static (non-conditional) list of item IDs whose JEI
 * "Information" page should always be hidden, regardless of any config/jei_visibility/ rule.
 * Items covered by a config/jei_info/ custom entry are exempt (see JeiInfoHideManager).
 *
 * <p>该文件 Healthy Diets 的「导出为固定配置」也会写（{@code JeicInfoCompat} 直接改 items），
 * 所以增删都<b>以磁盘当前值为基础</b>合并后写回（add = 磁盘 ∪ {id}，remove = 磁盘 − {id}），
 * 不能拿内存快照整表写盘——否则会把 HD 刚加进来的 ID 冲掉。
 */
public class JeiInfoHideConfig {

    public static final Path CONFIG_PATH = JeiCommandsMod.CONFIG_DIR.resolve("jei_info_hide.toml");

    private static List<String> itemIds = List.of();

    public static List<String> getItemIds() { return itemIds; }

    /** 界面用（set 语义）。 */
    public static Set<String> getItemIdsSet() {
        return new LinkedHashSet<>(itemIds);
    }

    /**
     * Adds an item to the hide list and persists immediately. Returns false if already present.
     * 以磁盘当前 list 为基础合并（不冲掉 Healthy Diets 并发写入的 ID）。
     */
    public static boolean addItem(String id) {
        if (itemIds.contains(id)) return false;
        List<String> disk = readDisk();
        if (disk.contains(id)) { // 别人（HD 导出）已加过，同步内存即可
            itemIds = Collections.unmodifiableList(disk);
            return false;
        }
        disk.add(id);
        write(disk);
        return true;
    }

    /** Removes an item from the hide list and persists immediately. Returns false if not present. */
    public static boolean removeItem(String id) {
        if (!itemIds.contains(id)) return false;
        List<String> disk = readDisk();
        disk.remove(id);
        write(disk);
        return true;
    }

    /** 读磁盘当前 items；失败时退回内存快照（原始实现的行为：写坏不读）。 */
    private static List<String> readDisk() {
        try (CommentedFileConfig cfg = CommentedFileConfig.builder(CONFIG_PATH, TomlFormat.instance()).sync().build()) {
            if (Files.exists(CONFIG_PATH)) cfg.load();
            List<?> raw = cfg.get("items");
            List<String> ids = new ArrayList<>();
            if (raw != null) for (Object o : raw) ids.add(String.valueOf(o));
            return ids;
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiInfoHide] Failed to read config: {}", e.getMessage());
            return new ArrayList<>(itemIds);
        }
    }

    private static void write(List<String> ids) {
        itemIds = Collections.unmodifiableList(ids);
        try (CommentedFileConfig cfg = CommentedFileConfig.builder(CONFIG_PATH, TomlFormat.instance()).sync().build()) {
            cfg.load();
            cfg.set("items", itemIds);
            cfg.save();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiInfoHide] Failed to save config: {}", e.getMessage());
        }
    }

    public static void load() {
        try {
            if (!Files.exists(CONFIG_PATH)) writeDefault();
            itemIds = Collections.unmodifiableList(readDisk());

            JeiCommandsMod.LOGGER.info("[JeiInfoHide] Loaded {} item(s) to hide from jei:information", itemIds.size());
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiInfoHide] Failed to load config: {}", e.getMessage());
        }
    }

    private static void writeDefault() {
        try (CommentedFileConfig cfg = CommentedFileConfig.builder(CONFIG_PATH, TomlFormat.instance()).sync().build()) {
            cfg.set("items", List.of());
            cfg.setComment("items",
                    " Item IDs whose JEI \"Information\" page (jei:information) is always hidden,\n"
                  + " regardless of any config/jei_visibility/ rule condition. Items that also have\n"
                  + " a custom entry in config/jei_info/ are exempt — see that folder to add your\n"
                  + " own Information page for an item instead of just hiding the original one.");
            cfg.save();
            JeiCommandsMod.LOGGER.info("[JeiInfoHide] Wrote default config to {}", CONFIG_PATH);
        }
    }
}
