package com.xioyim.jeicommands;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Client-local lang overrides written by the right-click description editor.
 *
 * <p>Only the client reads/writes this file — it changes what JEI displays, never gameplay.
 * Keys are real lang keys ({@code effect.<ns>.<path>.description} / {@code <enchant id>.desc}),
 * values are plain text (newlines allowed). The overlay is applied at lookup time by
 * {@code ClientLanguageMixin}; saving an empty value removes the override, which restores the
 * original JEI/JEED text immediately.
 */
public final class DescOverrideStore {

    /** config/jei_commands_desc_overrides.json (derived from the mod's existing config dir). */
    public static final Path FILE = JeiCommandsMod.CONFIG_DIR.getParent()
            .resolve("jei_commands_desc_overrides.json");

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /**
     * 不可变快照整体替换（铁律 T2 同款）：读方在渲染线程每帧都会调 {@link #get}，不能走锁；
     * 写方只改这一整个 map 引用。
     */
    private static volatile Map<String, String> overrides = Map.of();

    private DescOverrideStore() {}

    /** Called once from the client-only event subscriber. Never touches JEI classes. */
    public static synchronized void init() {
        LinkedHashMap<String, String> loaded = new LinkedHashMap<>();
        if (Files.exists(FILE)) {
            try {
                String json = Files.readString(FILE, StandardCharsets.UTF_8);
                JsonObject root = JsonParser.parseString(json).getAsJsonObject();
                JsonObject entries = root.getAsJsonObject("overrides");
                if (entries != null) {
                    for (Map.Entry<String, com.google.gson.JsonElement> e : entries.entrySet()) {
                        if (e.getValue().isJsonPrimitive()) {
                            loaded.put(e.getKey(), e.getValue().getAsString());
                        }
                    }
                }
            } catch (Exception e) {
                JeiCommandsMod.LOGGER.warn("[DescOverrideStore] Failed to read {}: {}", FILE, e.toString());
            }
        }
        overrides = Collections.unmodifiableMap(loaded);
    }

    /** @return the saved override, or {@code null} when the key has never been edited. */
    public static String get(String key) {
        return key == null ? null : overrides.get(key);
    }

    public static Map<String, String> snapshot() {
        return overrides;
    }

    /**
     * Writes the override to disk. The live language table is not touched here: Forge 47.4.x's
     * {@code ClientLanguage} stores an {@code ImmutableMap} (javap-verified), so the old
     * "put into Language.getLanguageData()" approach threw {@link UnsupportedOperationException}
     * and silently did nothing. The overlay is applied by {@code ClientLanguageMixin} instead,
     * which reads this map on every lookup.
     * An empty / null value removes the override (restores the original text).
     */
    public static synchronized void put(String key, String value) {
        if (key == null || key.isEmpty()) return;
        LinkedHashMap<String, String> copy = new LinkedHashMap<>(overrides);
        if (value == null || value.trim().isEmpty()) {
            copy.remove(key);
        } else {
            copy.put(key, value);
        }
        overrides = Collections.unmodifiableMap(copy);
        save();
    }

    private static void save() {
        JsonObject entries = new JsonObject();
        for (Map.Entry<String, String> e : overrides.entrySet()) {
            entries.addProperty(e.getKey(), e.getValue());
        }
        JsonObject root = new JsonObject();
        root.add("overrides", entries);
        Path tmp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.warn("[DescOverrideStore] Failed to write {}: {}", FILE, e.toString());
        }
    }
}
