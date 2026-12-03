package com.xioyim.jeicommands;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * JEI Commands 信息页的**行状态**（隐藏 / 并存 / 覆盖），独立小文件持久化：
 * {@code config/jei_command/jeic_info_state.json}。
 *
 * <p>为什么不放进 {@code jei_info/*.json} 或 {@code jei_info_hide.toml}：那两份是 HD 契约
 * （路径 + 格式不能动）；而状态与「隐藏名单 + 有没有文本」是两个正交维度——「隐藏 + 有文本」
 * 和「覆盖 + 有文本」在旧存储里长得一模一样，推导不出来，只能显式记。
 *
 * <p>三个状态的显示口径（配合 {@link JeiInfoHideManager} / {@code ConfigScreen}）：
 * <ul>
 *   <li>{@code hidden} —— 该物品在 JEI 里**不显示任何信息页**（原页 + 自己的说明都藏）；</li>
 *   <li>{@code coexist} —— 原信息页 + 自己的说明都显示；</li>
 *   <li>{@code overwrite} —— 只显示自己的说明（原页藏）。</li>
 * </ul>
 * <b>任何状态都不删文本、都照常保存文本</b>——文本本身存在 {@code jei_info/*.json}，
 * 本文件只决定该物品在 JEI 里怎么显示。
 *
 * <p>文件里没有的物品 = 无显式状态，按老口径推导（有文本 + 在隐藏名单 = overwrite；
 * 有文本 + 不在 = coexist；无文本 = hidden），保证 HD 新导出的 hd_*.json 等照旧工作。
 */
public class JeiInfoStateConfig {

    public static final Path CONFIG_PATH = JeiCommandsMod.CONFIG_DIR.resolve("jeic_info_state.json");

    public static final String HIDDEN = "hidden";
    public static final String COEXIST = "coexist";
    public static final String OVERWRITE = "overwrite";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** itemId → 状态（合法值只有上面三个）；客户端单线程读写，整体替换。 */
    private static Map<String, String> states = Map.of();

    public static void load() {
        states = readFile();
        JeiCommandsMod.LOGGER.info("[JeiInfoState] Loaded {} explicit info-page state(s)", states.size());
    }

    /** 显式状态；null = 没有（调用方按老口径推导）。 */
    public static String get(String itemId) {
        return states.get(itemId);
    }

    /** 状态是不是「隐藏」（在 JEI 里什么都不显示）。 */
    public static boolean isHidden(String itemId) {
        return HIDDEN.equals(states.get(itemId));
    }

    public static Map<String, String> getAll() {
        return states;
    }

    /** 整表替换并落盘（{@code /jeic} 信息页保存用）；非法状态 / 空 id 丢弃。 */
    public static void setAll(Map<String, String> next) {
        Map<String, String> cleaned = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : next.entrySet()) {
            String id = e.getKey();
            String st = e.getValue();
            if (id == null || id.isBlank()) continue;
            if (!HIDDEN.equals(st) && !COEXIST.equals(st) && !OVERWRITE.equals(st)) continue;
            cleaned.put(id, st);
        }
        states = Collections.unmodifiableMap(cleaned);
        writeFile(cleaned);
    }

    private static Map<String, String> readFile() {
        if (!Files.exists(CONFIG_PATH)) return Map.of();
        try {
            String raw = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonElement root = JsonParser.parseString(raw);
            if (!root.isJsonObject()) return Map.of();
            JsonObject obj = root.getAsJsonObject();
            if (!obj.has("states") || !obj.get("states").isJsonObject()) return Map.of();
            Map<String, String> out = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> e : obj.getAsJsonObject("states").entrySet()) {
                String st = e.getValue().getAsString();
                if (!HIDDEN.equals(st) && !COEXIST.equals(st) && !OVERWRITE.equals(st)) continue;
                out.put(e.getKey(), st);
            }
            return Collections.unmodifiableMap(out);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiInfoState] Failed to read {}: {}",
                    CONFIG_PATH.getFileName(), e.getMessage());
            return Map.of();
        }
    }

    private static void writeFile(Map<String, String> values) {
        try {
            JsonObject statesObj = new JsonObject();
            for (Map.Entry<String, String> e : values.entrySet()) statesObj.addProperty(e.getKey(), e.getValue());
            JsonObject root = new JsonObject();
            root.addProperty("_comment",
                    "由 JEI Commands(/jeic 信息页)维护：每个物品的行状态 —— hidden=隐藏(原页和自己的说明都不显示) / "
                  + "coexist=并存 / overwrite=覆盖。说明文本存在 jei_info/*.json 里，任何状态都不删除；"
                  + "本文件只决定该物品在 JEI 里怎么显示。");
            root.add("states", statesObj);
            Files.createDirectories(CONFIG_PATH.getParent());
            Files.writeString(CONFIG_PATH, GSON.toJson(root), StandardCharsets.UTF_8);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiInfoState] Failed to save {}: {}",
                    CONFIG_PATH.getFileName(), e.getMessage());
        }
    }
}
