package com.xioyim.jeicommands;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Reads every *.json file in config/jei_command/jei_info/ — lets a modpack author add custom JEI
 * "Information" pages for one or more items at once (sharing the same description text),
 * independent of the tag/scoreboard-conditional config/jei_visibility/ system.
 *
 * <p><b>共享目录的两个写入方</b>（2026-10-06 Phase 3 盘点）：
 * <ul>
 *   <li>Healthy Diets 的「导出为固定配置」写 <code>hd_*.json</code>（一个物品一个文件，整份覆盖）。
 *       {@code /jeic}「信息页」页把这些条目也当普通条目管（可改可删）：改了就<b>写回原文件</b>
 *       （{@link #saveHdEntry}）、删了就删文件（{@link #deleteHdEntry}）——不搬进
 *       {@code jeic_custom.json}，好让 HD 的「取消固定配置」仍能完整撤销；</li>
 *   <li>本 mod 的 {@code /jeic}「自定义信息」页把所有可编辑条目统一收进
 *       <code>jeic_custom.json</code> 单文件——首次保存时把 <code>hd_</code> 之外的旧文件
 *       （示例 example.json、手写的文件）的条目并入后删除源文件，之后该文件是唯一写回目标。</li>
 * </ul>
 *
 * <p>加载仍是 HD 契约口径：目录下全部 *.json 按文件名排序合并；这些约定（路径 / 格式 /
 * 排序 / {@code Component.literal} 注册）谁都不许改。
 *
 * <p>Entrees here are exempt from config/jei_info_hide.toml's hiding: {@link JeiInfoHideManager}
 * recognizes "our own" info recipes by comparing their description text against every entry's
 * {@code text} here, so hiding the same item ID in jei_info_hide.toml hides only the *original*
 * info entry and leaves a custom one (with different text) visible — effectively overriding it.
 */
public class JeiCustomInfoConfig {

    /**
     * 一条说明信息页条目；{@code sourceFile} = 它来自哪个 json（本屏新建、还没保存的 = null）。
     * HD 导出的条目（{@code hd_*.json}）**不是只读**：改了写回原文件、删了删原文件（见
     * {@link #saveHdEntry} / {@link #deleteHdEntry}）——它和自建条目的区别只是"写回哪个文件"。
     */
    public record InfoEntry(List<String> items, List<String> text, String sourceFile) {
        public InfoEntry(List<String> items, List<String> text) {
            this(items, text, null);
        }

        /** Healthy Diets 的「导出为固定配置」写的（一个物品一个 {@code hd_<ns>_<path>.json}）。 */
        public boolean fromHd() {
            return sourceFile != null && sourceFile.startsWith(HD_PREFIX);
        }
    }

    public static final Path CONFIG_DIR = JeiCommandsMod.CONFIG_DIR.resolve("jei_info");
    private static final Path CUSTOM_FILE = CONFIG_DIR.resolve("jeic_custom.json");
    private static final String HD_PREFIX = "hd_";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** 全量（hd + own 合并）——recipe 注册 / hide 豁免对照都读它。 */
    private static List<InfoEntry> entries = List.of();
    /** 可编辑部分（非 hd_ 文件来源）。 */
    private static List<InfoEntry> ownEntries = List.of();
    /** ownEntries 的来源文件（保存时把除 jeic_custom.json 外的旧文件删掉）。 */
    private static List<Path> ownFiles = List.of();

    public static List<InfoEntry> getEntries() { return entries; }

    /** 界面用：可编辑条目（hd 的只读条目不在这里）。 */
    public static List<InfoEntry> getOwnEntries() { return ownEntries; }

    public static void load() {
        try {
            if (!Files.exists(CONFIG_DIR)) {
                Files.createDirectories(CONFIG_DIR);
            }

            List<InfoEntry> hd = new ArrayList<>();
            List<InfoEntry> own = new ArrayList<>();
            // 注意：这里**不能**叫 ownFiles —— 会遮蔽同名的静态字段，第 107 行就变成给局部变量赋值，
            // 静态 ownFiles 永远是空的 → setOwnEntries 删不掉旧源文件（example.json 等），
            // 那些条目每保存一次就被再写进 jeic_custom.json 一次（2026-10-07 e38 修）
            List<Path> found = new ArrayList<>();
            try (var stream = Files.list(CONFIG_DIR)) {
                List<Path> files = stream
                        .filter(p -> p.getFileName().toString().endsWith(".json"))
                        .sorted()
                        .collect(Collectors.toList());
                for (Path p : files) {
                    String name = p.getFileName().toString();
                    List<InfoEntry> loaded = loadFile(p);
                    if (name.startsWith(HD_PREFIX)) {
                        hd.addAll(loaded);
                    } else {
                        own.addAll(loaded);
                        found.add(p);
                    }
                }
            }

            ownEntries = unmodifiableCopy(own);
            ownFiles = Collections.unmodifiableList(found);
            entries = unmodifiableCopy(hd, own);

            JeiCommandsMod.LOGGER.info("[JeiCustomInfo] Loaded {} custom info entries ({} writable) from {}",
                    entries.size(), ownEntries.size(), CONFIG_DIR.getFileName());
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiCustomInfo] Failed to load config: {}", e.getMessage());
        }
    }

    /**
     * 整表替换可编辑条目并落盘：写 <code>jeic_custom.json</code>（全量，多物品条目拆成单物品——
     * 语义等价：items 共享同一段 text），随后删除 hd_ 之外的旧来源文件（内容已并入）。
     * Healthy Diets 的 hd_*.json 一律不动。
     */
    public static void setOwnEntries(List<InfoEntry> own) {
        List<InfoEntry> normalized = new ArrayList<>();
        for (InfoEntry e : own) {
            if (e.items().isEmpty() || e.text().isEmpty()) continue; // 空条目不写
            List<String> text = unmodifiableStrings(e.text());
            for (String item : e.items()) {
                normalized.add(new InfoEntry(List.of(item), text)); // 来源统一为 jeic_custom.json
            }
        }

        // 与当前 hd 条目合并为新全量（hd 部分照旧保留内存值）
        List<InfoEntry> hdNow = new ArrayList<>();
        for (InfoEntry e : entries) {
            if (e.fromHd()) hdNow.add(e);
        }
        entries = unmodifiableCopy(hdNow, normalized);
        ownEntries = unmodifiableCopy(normalized);

        try {
            Files.createDirectories(CONFIG_DIR);
            Files.writeString(CUSTOM_FILE, toJson(normalized));
            for (Path p : ownFiles) {
                if (!p.equals(CUSTOM_FILE)) Files.deleteIfExists(p);
            }
            ownFiles = List.of(CUSTOM_FILE);
            JeiCommandsMod.LOGGER.info("[JeiCustomInfo] Saved {} entries to {}", normalized.size(), CUSTOM_FILE.getFileName());
        } catch (IOException e) {
            JeiCommandsMod.LOGGER.error("[JeiCustomInfo] Failed to save config: {}", e.getMessage());
        }
    }

    /**
     * 把一条 HD 导出条目**写回它自己的 {@code hd_*.json}**（整份覆盖，格式与 HD 导出同一套：
     * items/text 两个数组）——不搬进 {@code jeic_custom.json}，这样 HD 的「取消固定配置」
     * （删 exportFile + 移出隐藏名单）仍然能完整撤销它。
     *
     * @return 写成功？
     */
    public static boolean saveHdEntry(InfoEntry e) {
        if (!e.fromHd() || e.items().isEmpty()) return false;
        Path file = CONFIG_DIR.resolve(e.sourceFile());
        try {
            JsonObject entry = new JsonObject();
            JsonArray items = new JsonArray();
            for (String item : e.items()) items.add(item);
            JsonArray text = new JsonArray();
            for (String line : e.text()) text.add(line);
            entry.add("items", items);
            entry.add("text", text);
            JsonObject root = new JsonObject();
            root.addProperty("_comment", "由 Healthy Diets「导出为固定配置」生成、后经 JEI Commands 配置界面修改；"
                    + "重复导出会整份覆盖。重进世界后 JEI 生效。");
            JsonArray entries = new JsonArray();
            entries.add(entry);
            root.add("entries", entries);
            Files.createDirectories(CONFIG_DIR);
            Files.writeString(file, GSON.toJson(root));
            return true;
        } catch (IOException ex) {
            JeiCommandsMod.LOGGER.error("[JeiCustomInfo] Failed to write HD entry {}: {}", e.sourceFile(), ex.getMessage());
            return false;
        }
    }

    /** 删掉某条 HD 导出条目的源文件（= HD「取消固定配置」删文件的那一半）。 */
    public static boolean deleteHdEntry(String sourceFile) {
        if (sourceFile == null || !sourceFile.startsWith(HD_PREFIX)) return false;
        try {
            return Files.deleteIfExists(CONFIG_DIR.resolve(sourceFile));
        } catch (IOException ex) {
            JeiCommandsMod.LOGGER.error("[JeiCustomInfo] Failed to delete HD entry {}: {}", sourceFile, ex.getMessage());
            return false;
        }
    }

    private static List<InfoEntry> loadFile(Path path) {
        try (Reader reader = Files.newBufferedReader(path)) {
            JsonElement root = JsonParser.parseReader(reader);
            if (!root.isJsonObject()) return List.of();
            JsonObject obj = root.getAsJsonObject();
            if (!obj.has("entries")) return List.of();

            List<InfoEntry> result = new ArrayList<>();
            for (JsonElement el : obj.getAsJsonArray("entries")) {
                JsonObject entryObj = el.getAsJsonObject();

                List<String> items = new ArrayList<>();
                if (entryObj.has("items")) {
                    for (JsonElement e : entryObj.getAsJsonArray("items")) items.add(e.getAsString());
                }
                List<String> text = new ArrayList<>();
                if (entryObj.has("text")) {
                    for (JsonElement e : entryObj.getAsJsonArray("text")) text.add(e.getAsString());
                }

                if (items.isEmpty() || text.isEmpty()) {
                    JeiCommandsMod.LOGGER.warn("[JeiCustomInfo] Entry in {} missing items or text — skipped",
                            path.getFileName());
                    continue;
                }
                result.add(new InfoEntry(Collections.unmodifiableList(items),
                        Collections.unmodifiableList(text), path.getFileName().toString()));
            }
            return result;
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiCustomInfo] Failed to parse {}: {}", path.getFileName(), e.getMessage());
            return List.of();
        }
    }

    private static String toJson(List<InfoEntry> own) {
        JsonObject root = new JsonObject();
        root.addProperty("_comment",
                "由 JEI Commands 配置界面（/jeic 自定义信息）生成；Healthy Diets 的导出文件（hd_*.json）不受影响。改动需重进世界才在 JEI 生效。");
        JsonArray entries = new JsonArray();
        for (InfoEntry e : own) {
            JsonObject entry = new JsonObject();
            JsonArray items = new JsonArray();
            for (String item : e.items()) items.add(item);
            JsonArray text = new JsonArray();
            for (String l : e.text()) text.add(l);
            entry.add("items", items);
            entry.add("text", text);
            entries.add(entry);
        }
        root.add("entries", entries);
        return GSON.toJson(root);
    }

    private static List<InfoEntry> unmodifiableCopy(List<InfoEntry> src) {
        List<InfoEntry> out = new ArrayList<>(src);
        return Collections.unmodifiableList(out);
    }

    private static List<InfoEntry> unmodifiableCopy(List<InfoEntry> hd, List<InfoEntry> own) {
        List<InfoEntry> out = new ArrayList<>(hd);
        out.addAll(own);
        return Collections.unmodifiableList(out);
    }

    private static List<String> unmodifiableStrings(List<String> src) {
        return Collections.unmodifiableList(new ArrayList<>(src));
    }

}