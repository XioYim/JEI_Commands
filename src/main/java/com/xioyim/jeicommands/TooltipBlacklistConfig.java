package com.xioyim.jeicommands;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

// 客户端本地黑名单：{ 物品ID: [要隐藏的 tooltip 纯文本, ...] }
// 只影响本地渲染显示，不改配方/不改标签，纯粹是"这行字我不想再看到"的开关。
public class TooltipBlacklistConfig {

    private static Path configPath;

    /** 配置文件路径（供 /jeic「复制路径」按钮用；load() 之前也能给出）。 */
    public static Path getPath() {
        return configPath != null ? configPath : JeiCommandsMod.CONFIG_DIR.resolve("tooltip_blacklist.json");
    }

    private static final Map<String, Set<String>> HIDDEN = new LinkedHashMap<>();
    private static boolean loaded = false;

    /**
     * 强制从磁盘重读（mod init 与 {@code /jeireload} 用）——本类最初只在首次访问时惰性读一次、
     * 永不重读，手改文件后 reload 不生效（Phase 0 盘点"发现 1"）；进 {@link Configs} 注册表时补上。
     */
    public static void load() {
        HIDDEN.clear();
        loaded = false;
        ensureLoaded();
    }

    /** 整表替换（配置界面用）：一次落盘，条目保持插入顺序。 */
    public static void setAll(Map<String, ? extends Collection<String>> map) {
        ensureLoaded();
        HIDDEN.clear();
        for (Map.Entry<String, ? extends Collection<String>> e : map.entrySet()) {
            HIDDEN.put(e.getKey(), new LinkedHashSet<>(e.getValue()));
        }
        save();
    }

    private static void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        configPath = JeiCommandsMod.CONFIG_DIR.resolve("tooltip_blacklist.json");

        if (!Files.exists(configPath)) {
            save();
            return;
        }

        try {
            String raw = Files.readString(configPath, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : root.entrySet()) {
                Set<String> set = new LinkedHashSet<>();
                for (JsonElement el : e.getValue().getAsJsonArray()) {
                    set.add(el.getAsString());
                }
                HIDDEN.put(e.getKey(), set);
            }
        } catch (Exception ex) {
            JeiCommandsMod.LOGGER.error("[JeiCommands] tooltip 黑名单加载失败: {}", ex.getMessage());
        }
    }

    public static Set<String> getHidden(String itemId) {
        ensureLoaded();
        return HIDDEN.getOrDefault(itemId, Collections.emptySet());
    }

    public static void hide(String itemId, String text) {
        ensureLoaded();
        HIDDEN.computeIfAbsent(itemId, k -> new LinkedHashSet<>()).add(text);
        save();
    }

    public static void show(String itemId, String text) {
        ensureLoaded();
        Set<String> set = HIDDEN.get(itemId);
        if (set == null) return;
        set.remove(text);
        if (set.isEmpty()) HIDDEN.remove(itemId);
        save();
    }

    /** 移除某物品的全部隐藏条目（配置界面"移除所选"用；无变化不落盘）。 */
    public static void removeItem(String itemId) {
        ensureLoaded();
        if (HIDDEN.remove(itemId) != null) save();
    }

    public static Map<String, Set<String>> all() {
        ensureLoaded();
        return HIDDEN;
    }

    private static void save() {
        try {
            Files.createDirectories(configPath.getParent());
            JsonObject root = new JsonObject();
            for (Map.Entry<String, Set<String>> e : HIDDEN.entrySet()) {
                JsonArray arr = new JsonArray();
                e.getValue().forEach(arr::add);
                root.add(e.getKey(), arr);
            }
            Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
            Files.writeString(configPath, gson.toJson(root), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            JeiCommandsMod.LOGGER.error("[JeiCommands] tooltip 黑名单保存失败: {}", ex.getMessage());
        }
    }
}
