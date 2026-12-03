package com.xioyim.jeicommands;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Reads every *.toml rule file in config/jei_command/jei_visibility/ and exposes the combined rule list.
 *
 * Each rule file has:
 *   - condition       : tag or scoreboard check
 *   - items           : item IDs to hide/show in the ingredient list
 *   - recipe_ids      : recipe ResourceLocation IDs to hide/unhide in JEI recipe views
 *   - hide_categories : JEI "synthetic" category IDs (see JeiSpecialCategoryRegistry) whose
 *                       recipes should also be hidden/shown for this rule's items — needed for
 *                       pages like fuel/anvil/brewing/composting that recipe_ids can't reach
 *   - force_delete    : when true, this rule's items are deleted from a player's inventory
 *                       on sight while the condition is false (server-side, once per second)
 *   - info            : free-form extra tooltip lines the author writes themselves, shown in
 *                       the creative-mode tooltip for this rule's items (one line per entry)
 *
 * Default: all listed items and recipes are HIDDEN.
 * When the condition is true the items/recipes become VISIBLE.
 */
public class JeiVisibilityConfig {

    public record Condition(
            String type,      // "tag" | "scoreboard"
            String value,     // tag name  OR  scoreboard objective name
            String operator,  // scoreboard: ">=" | ">" | "==" | "<" | "<="
            int    score      // scoreboard: threshold value
    ) {
        /** Localized description of when this condition is satisfied, used in creative-mode tooltips. */
        public MutableComponent describe() {
            return switch (type) {
                case "tag"        -> Component.translatable("jei_commands.visibility.describe_tag", value);
                case "scoreboard" -> Component.translatable("jei_commands.visibility.describe_scoreboard", value, operator, score);
                default           -> Component.translatable("jei_commands.visibility.describe_unknown", type);
            };
        }
    }

    public record Rule(
            Condition    condition,
            List<String> items,          // item IDs  (may be empty)
            List<String> recipeIds,      // recipe ResourceLocation strings (may be empty)
            List<String> hideCategories, // JEI synthetic category IDs, e.g. "minecraft:anvil" (may be empty)
            boolean      forceDelete,    // this rule's items are force-deleted while the condition is false
            List<String> info            // free-form extra tooltip lines, author-written (may be empty)
    ) {}

    /** 一条规则 + 它的来源文件名（不含 .toml 扩展名）。文件名就是规则身份（一文件一规则）。 */
    public record RuleView(String name, Rule rule) {}

    // volatile: in singleplayer the client-side /jeireload replaces this while the server
    // tick thread (ServerForceDeleteHandler / ServerTickHandler) is reading it.
    private static volatile List<RuleView> diskViews = List.of();
    private static volatile List<Rule>     rules     = List.of(); // derived from diskViews

    // 服务端下发的规则集快照（客户端只读；null = 尚未同步，用盘上规则兜底）。铁律 T1 / T2。
    private static volatile List<RuleView> syncedViews = null;
    private static volatile List<Rule>     syncedRules = List.of(); // derived from syncedViews

    public static final Path CONFIG_DIR =
            JeiCommandsMod.CONFIG_DIR.resolve("jei_visibility");

    /** 生效规则 = 有服务端快照只信快照，否则读盘规则（语义同 C2 燃料）。 */
    public static List<Rule> getRules() {
        return syncedViews != null ? syncedRules : rules;
    }

    /** 编辑器 / 序列化用：当前生效的规则集（带文件名）。客户端优先用服务端快照。 */
    public static List<RuleView> getRuleViews() {
        List<RuleView> synced = syncedViews;
        return synced != null ? synced : diskViews;
    }

    /**
     * **服务端**要用这个：盘上的规则（权威）。别在服务端用 {@link #getRuleViews()} ——
     * 单机里客户端与服务端同一个 JVM、共用静态字段，客户端登录时收到的快照会把 {@code syncedViews}
     * 填上，服务端再读它就拿到**旧规则**（e50 保存后回退的 bug 根因）。
     */
    public static List<RuleView> getDiskRuleViews() {
        return diskViews;
    }

    /**
     * 服务端玩法判定用：盘上的规则（权威），与 {@link #getDiskRuleViews()} 同源。
     * 凡是服务端要「按规则做事」（强制删除、算同步目标、统计条数）都走这里，
     * 不要走 {@link #getRules()}——单机里它可能是客户端快照（铁律 T13 / e50）。
     */
    public static List<Rule> getDiskRules() {
        return rules;
    }

    /** 客户端收到服务端广播的规则集快照。null = 清空快照（断线回退看盘上规则）。 */
    public static void receiveVisibilitySync(List<RuleView> views) {
        if (views == null) {
            syncedViews = null;
            syncedRules = List.of();
            return;
        }
        List<RuleView> copy    = Collections.unmodifiableList(new ArrayList<>(views));
        List<Rule>     derived = new ArrayList<>(copy.size());
        for (RuleView v : copy) derived.add(v.rule());
        syncedViews = copy;
        syncedRules = Collections.unmodifiableList(derived);
    }

    /** Load (or reload) config from disk. Safe to call at any time. */
    public static void load() {
        try {
            if (!Files.exists(CONFIG_DIR)) {
                Files.createDirectories(CONFIG_DIR);
            }

            List<RuleView> loaded = new ArrayList<>();
            try (var stream = Files.list(CONFIG_DIR)) {
                List<Path> ruleFiles = stream
                        .filter(p -> p.getFileName().toString().endsWith(".toml"))
                        .sorted()
                        .collect(Collectors.toList());
                for (Path p : ruleFiles) {
                    Rule rule = loadRule(p);
                    if (rule == null) continue;
                    String fn = p.getFileName().toString();
                    loaded.add(new RuleView(fn.substring(0, fn.length() - ".toml".length()), rule));
                }
            }

            List<Rule> derived = new ArrayList<>(loaded.size());
            for (RuleView v : loaded) derived.add(v.rule());
            diskViews = Collections.unmodifiableList(loaded);
            rules     = Collections.unmodifiableList(derived);
            JeiCommandsMod.LOGGER.info("[JeiVisibility] Loaded {} rules from {}",
                    rules.size(), CONFIG_DIR.getFileName());

        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiVisibility] Failed to load config: {}", e.getMessage());
        }
    }

    private static Rule loadRule(Path path) {
        try (CommentedFileConfig cfg = CommentedFileConfig.builder(path, TomlFormat.instance()).sync().build()) {
            cfg.load();

            String type = cfg.getOrElse("condition.type", "");
            if (type.isEmpty()) {
                JeiCommandsMod.LOGGER.warn("[JeiVisibility] Rule file {} missing condition.type — skipped",
                        path.getFileName());
                return null;
            }
            String value    = cfg.getOrElse("condition.value", "");
            String operator = cfg.getOrElse("condition.operator", ">=");
            int    score    = cfg.getOrElse("condition.score", 1);
            Condition cond  = new Condition(type, value, operator, score);

            List<?> rawItems          = cfg.get("items");
            List<?> rawRecipeIds      = cfg.get("recipe_ids");
            List<?> rawHideCategories = cfg.get("hide_categories");
            List<?> rawInfo           = cfg.get("info");
            List<String> items          = rawItems          != null ? toStringList(rawItems)          : List.of();
            List<String> recipeIds      = rawRecipeIds      != null ? toStringList(rawRecipeIds)      : List.of();
            List<String> hideCategories = rawHideCategories != null ? toStringList(rawHideCategories) : List.of();
            List<String> info           = rawInfo           != null ? toStringList(rawInfo)           : List.of();
            boolean forceDelete    = cfg.getOrElse("force_delete", false);

            return new Rule(cond, items, recipeIds, hideCategories, forceDelete, info);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiVisibility] Failed to parse rule file {}: {}",
                    path.getFileName(), e.getMessage());
            return null;
        }
    }

    private static List<String> toStringList(List<?> raw) {
        List<String> out = new ArrayList<>(raw.size());
        for (Object o : raw) out.add(String.valueOf(o));
        return Collections.unmodifiableList(out);
    }

    // ------------------------------------------------------------------ server-side save (editor)

    private static final int MAX_RULES = 200;   // 规则条数上限
    private static final int MAX_LIST  = 200;   // 每张列表条数上限
    private static final int MAX_TEXT  = 4096;  // 单个字符串长度上限

    /**
     * 服务端权威保存：清洗 → 滚动备份 → 整目录重写 → 删除不在集合内的旧规则文件 → 回读。
     * 只在服务端调用（编辑器保存包）。
     *
     * <p><b>异常分两类，调用方要分开回执</b>：数据不合法（空名字 / 重名 / 类型错 / 拒绝清空）
     * 抛 {@link IllegalArgumentException}（→ "配置无效"）；<b>写盘 IO 失败</b>抛
     * {@link UncheckedIOException}（→ "保存失败"），见 JEIC-BUG-0007。
     * <b>返回清洗后真正落盘的那一份</b>——调用方（保存包）必须用它来回执 / 广播，别再去读
     * {@link #getRuleViews()}（单机会拿到客户端的旧快照，见 {@link #getDiskRuleViews()}）。
     */
    public static List<RuleView> saveRules(List<RuleView> incoming) {
        if (incoming == null) throw new IllegalArgumentException("null rule set");
        if (incoming.size() > MAX_RULES) throw new IllegalArgumentException("too many rules");

        List<RuleView> cleaned    = new ArrayList<>();
        Set<String>    usedNames  = new LinkedHashSet<>();
        for (RuleView v : incoming) {
            String name = sanitizeName(v.name());
            if (name.isEmpty()) throw new IllegalArgumentException("empty rule name");
            if (!usedNames.add(name)) throw new IllegalArgumentException("duplicate rule name: " + name);
            cleaned.add(new RuleView(name, cleanRule(v.rule())));
        }

        // 防误清空：集合为空而磁盘仍有规则文件 → 拒绝（避免一次坏保存抹掉全部规则）
        if (cleaned.isEmpty() && hasRuleFiles()) {
            throw new IllegalArgumentException("refusing to delete all rules");
        }

        try {
            Files.createDirectories(CONFIG_DIR);
            backupRulesDir(); // 写前滚动备份到 jei_visibility_backup/（每次覆盖）

            for (RuleView v : cleaned) {
                writeRuleFile(CONFIG_DIR.resolve(v.name() + ".toml"), v.rule());
            }

            Set<String> keep = new LinkedHashSet<>();
            for (RuleView v : cleaned) keep.add(v.name());
            try (var stream = Files.list(CONFIG_DIR)) {
                List<Path> old = stream
                        .filter(p -> p.getFileName().toString().endsWith(".toml"))
                        .collect(Collectors.toList());
                for (Path p : old) {
                    String fn = p.getFileName().toString();
                    if (!keep.contains(fn.substring(0, fn.length() - ".toml".length()))) Files.delete(p);
                }
            }
        } catch (IOException e) {
            // 写盘失败必须让上层看见（保存包要回 "保存失败" 而不是 "已保存"），所以这里不再
            // 换成 IllegalArgumentException —— 那会和"数据不合法"混成同一个回执键。
            throw new UncheckedIOException("io error: " + e.getMessage(), e);
        }

        load(); // 回读刷新 diskViews / rules
        JeiCommandsMod.LOGGER.info("[JeiVisibility] Saved {} rules to {}", cleaned.size(), CONFIG_DIR.getFileName());
        return Collections.unmodifiableList(cleaned);
    }

    /**
     * 规则文件名清洗：**允许中文等 Unicode**，只剔掉 Windows 非法文件名字符与控制字符，
     * 再去掉首尾的点/空格（Windows 不允许），长度上限 48。拉丁字母统一小写（保持旧行为）。
     * 空串 = 非法（调用方抛异常）。注意：Windows 保留设备名（CON/PRN/NUL/COM1…）未特判，
     * 用它们当名字会在写盘时报 io error、界面红字——不致命。
     */
    private static String sanitizeName(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length() && sb.length() < 48; i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F) continue;              // 控制字符
            if ("\\/:*?\"<>|".indexOf(c) >= 0) continue;      // Windows 非法文件名字符
            sb.append(c);
        }
        String out = sb.toString();
        int b = 0, e = out.length();
        while (b < e && (out.charAt(b) == '.' || out.charAt(b) == ' ')) b++;
        while (e > b && (out.charAt(e - 1) == '.' || out.charAt(e - 1) == ' ')) e--;
        return out.substring(b, e);
    }

    /** 单条规则清洗：条件类型 / 操作符 / 分数 / 各列表。非法 → 抛异常。 */
    private static Rule cleanRule(Rule r) {
        if (r == null || r.condition() == null) throw new IllegalArgumentException("null rule/condition");
        Condition c    = r.condition();
        String    type = c.type() == null ? "" : c.type().trim().toLowerCase(Locale.ROOT);
        if (!type.equals("tag") && !type.equals("scoreboard"))
            throw new IllegalArgumentException("bad condition type: " + type);
        String value = c.value() == null ? "" : c.value().trim();
        if (value.isEmpty()) throw new IllegalArgumentException("empty condition value");
        String op = c.operator() == null ? ">=" : c.operator().trim();
        if (!List.of(">=", ">", "==", "<", "<=").contains(op)) op = ">=";
        int score = Math.max(0, c.score());
        return new Rule(new Condition(type, value, op, score),
                cleanList(r.items()), cleanList(r.recipeIds()), cleanList(r.hideCategories()),
                r.forceDelete(), cleanList(r.info()));
    }

    private static List<String> cleanList(List<String> in) {
        if (in == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String s : in) {
            if (s == null) continue;
            String t = s.trim();
            if (t.isEmpty()) continue;
            if (t.length() > MAX_TEXT) t = t.substring(0, MAX_TEXT);
            out.add(t);
            if (out.size() >= MAX_LIST) break;
        }
        return Collections.unmodifiableList(out);
    }

    private static boolean hasRuleFiles() {
        if (!Files.exists(CONFIG_DIR)) return false;
        try (var stream = Files.list(CONFIG_DIR)) {
            return stream.anyMatch(p -> p.getFileName().toString().endsWith(".toml"));
        } catch (IOException e) {
            return false;
        }
    }

    /** 把 jei_visibility/ 下的规则文件复制到同级的 jei_visibility_backup/（每次保存覆盖，只留最近一份）。 */
    private static void backupRulesDir() {
        Path bak = JeiCommandsMod.CONFIG_DIR.resolve("jei_visibility_backup");
        try {
            if (Files.exists(bak)) {
                try (var s = Files.list(bak)) {
                    for (Path p : s.collect(Collectors.toList())) Files.delete(p);
                }
            } else {
                Files.createDirectories(bak);
            }
            try (var s = Files.list(CONFIG_DIR)) {
                List<Path> tomls = s
                        .filter(p -> p.getFileName().toString().endsWith(".toml"))
                        .collect(Collectors.toList());
                for (Path p : tomls) {
                    Files.copy(p, bak.resolve(p.getFileName()),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException e) {
            JeiCommandsMod.LOGGER.warn("[JeiVisibility] Rule backup failed: {}", e.getMessage());
        }
    }

    /** 按 read 的格式写一个规则文件。 */
    private static void writeRuleFile(Path path, Rule rule) throws IOException {
        try (CommentedFileConfig cfg = CommentedFileConfig.builder(path, TomlFormat.instance()).sync().build()) {
            cfg.set("condition.type", rule.condition().type());
            cfg.set("condition.value", rule.condition().value());
            if ("scoreboard".equals(rule.condition().type())) {
                cfg.set("condition.operator", rule.condition().operator());
                cfg.set("condition.score", rule.condition().score());
            }
            cfg.setComment("condition", " condition types: \"tag\" | \"scoreboard\"");
            cfg.set("items", rule.items());
            cfg.set("recipe_ids", rule.recipeIds());
            cfg.setComment("recipe_ids", " recipe_ids use vanilla ResourceLocation format");
            cfg.set("hide_categories", rule.hideCategories());
            cfg.setComment("hide_categories",
                    " JEI synthetic categories to also hide this rule's items from — only these are\n"
                  + " supported: \"minecraft:fuel\", \"minecraft:anvil\", \"minecraft:brewing\", \"minecraft:compostable\",\n"
                  + " \"jei:information\". Not needed for crafting/smelting/smoking/blasting/stonecutting/smithing —\n"
                  + " use recipe_ids for those.");
            cfg.set("force_delete", rule.forceDelete());
            cfg.setComment("force_delete",
                    " When true, this rule's items are deleted from a player's inventory on sight\n"
                  + " while the condition is false (server-side, checked once per second).\n"
                  + " Creative-mode players are exempt.");
            cfg.set("info", rule.info());
            cfg.setComment("info",
                    " Free-form extra tooltip lines, written by you, shown in the creative-mode tooltip\n"
                  + " for this rule's items (above the force_delete warning, if any). One entry per line.");
            cfg.save();
        }
    }

}
