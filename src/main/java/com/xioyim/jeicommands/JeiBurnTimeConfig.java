package com.xioyim.jeicommands;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 服务端权威的自定义燃烧时间（T5）：读取 {@code config/jei_command/jei_burn_times.toml} 的
 * {@code [burn_times]} 段。服务端 furnace 判定用它（{@link CustomBurnTimeHandler}）；客户端收到
 * {@link PacketFuelSync} 的权威快照后以快照为准显示（tooltip / JEI 燃料页）。
 *
 * <p>Phase 4 拆分：旧 {@code jei_fuel.toml} 一个文件三段（burn_times 权威 + 显示过滤）拆成
 * {@code jei_burn_times.toml}（本类）与 {@code jei_fuel_hide.toml}（{@link JeiFuelHideConfig}），
 * 迁移在 {@link JeiCommandsMod} 构造器里做一次（旧文件改名 {@code jei_fuel_legacy.toml} 留档）。
 * 新增的 {@link #setBurnTimes} 是服务端权威写入口（Phase 4 配置 UI 保存用）。
 */
public class JeiBurnTimeConfig {

    public static final Path CONFIG_FOLDER = JeiCommandsMod.CONFIG_DIR;
    public static final Path CONFIG_PATH   = JeiCommandsMod.CONFIG_DIR.resolve("jei_burn_times.toml");

    /**
     * Local burn-time overrides from this side's config file. Replaced wholesale on load,
     * never mutated in place: in singleplayer this field is shared by both logical sides,
     * and a client-side /jeireload would otherwise clear() it while the server furnace tick
     * is reading it — the furnace would see null and drop to vanilla for a moment.
     * Same pattern as {@link JeedEffectConfig} DISABLED.
     */
    private static volatile Map<String, Integer> localBurnTimes = Map.of();

    /**
     * Server-authoritative burn-time snapshot pushed via PacketFuelSync.
     * Null until the first sync arrives. Display-only on the client.
     */
    private static volatile Map<String, Integer> serverBurnTimes = null;

    /** Called by PacketFuelSync handler on the client thread. */
    public static void receiveFuelSync(Map<String, Integer> snapshot) {
        serverBurnTimes = Collections.unmodifiableMap(new HashMap<>(snapshot));
    }

    /** Full snapshot for S2C sync (server → clients). */
    public static Map<String, Integer> getBurnTimeSnapshot() {
        return localBurnTimes; // already immutable
    }

    public static void load() {
        try {
            if (!Files.exists(CONFIG_PATH)) writeDefault();
            stripBomIfPresent();

            Map<String, Integer> loaded = new HashMap<>();
            try (CommentedFileConfig cfg = CommentedFileConfig.builder(CONFIG_PATH, TomlFormat.instance()).sync().build()) {
                cfg.load();

                Object rawSection = cfg.get("burn_times");
                if (rawSection instanceof UnmodifiableConfig burnTimes) {
                    for (UnmodifiableConfig.Entry entry : burnTimes.entrySet()) {
                        String key = entry.getKey();
                        Object rawValue = entry.getValue();
                        if (!(rawValue instanceof Number number)) continue;
                        int burnTime = number.intValue();
                        if (burnTime < 0) continue;
                        if (!key.contains(":")) key = "minecraft:" + key;
                        loaded.put(key, burnTime);
                    }
                }
            }
            localBurnTimes = Collections.unmodifiableMap(loaded); // single volatile write

            JeiCommandsMod.LOGGER.info("[JeiBurnTime] Loaded {} burn time override(s)", localBurnTimes.size());
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiBurnTime] Failed to load config: {}", e.getMessage());
        }
    }

    /**
     * 服务端权威整表替换并落盘（Phase 4 配置 UI 保存用；客户端不调用）。
     * 0 = 禁止该物品作为燃料；负值与空 id 丢弃。
     *
     * <p><b>先写盘、成功才提交内存</b>（JEIC-BUG-0007）：旧实现先把 {@link #localBurnTimes} 换掉
     * 再 try/catch 吞掉写盘异常，保存失败也回执"已保存"，重启即丢。
     *
     * @return true = 已落盘并生效；false = 写盘失败（内存仍是旧值）
     */
    public static boolean setBurnTimes(Map<String, Integer> burnTimes) {
        Map<String, Integer> cleaned = new HashMap<>();
        for (Map.Entry<String, Integer> e : burnTimes.entrySet()) {
            if (e.getKey() == null || e.getKey().isBlank()) continue;
            if (e.getValue() == null || e.getValue() < 0) continue;
            cleaned.put(e.getKey(), e.getValue());
        }
        // .sync()：night-config 的 CommentedFileConfig.of(...) 默认**异步**写（WriteAsyncFileConfig），
        // 其 close() 会等异步写完（while(currentlyWriting) wait()）——实测在这里永久挂死、冻结单机世界
        // （开发日志 e45）。一律用同步 builder；WriteSyncFileConfig.close() 只置标志位，不等待。
        try (CommentedFileConfig cfg = CommentedFileConfig.builder(CONFIG_PATH, TomlFormat.instance()).sync().build()) {
            cfg.load();
            // [burn_times] 是子表：night-config 的写出器只把 Config 当表写，直接塞 Map（哪怕是 HashMap）
            // 会在 save() 抛 "Unsupported value type"、整个文件写不出去（开发日志 e54）。用 createSubConfig()
            // 建子配置；键按**单段路径**放，免得物品 id 里的 '.' 被当层级分隔符拆开。
            CommentedConfig section = cfg.createSubConfig();
            for (Map.Entry<String, Integer> e : cleaned.entrySet()) {
                section.set(List.of(e.getKey()), e.getValue());
            }
            cfg.set("burn_times", section);
            cfg.save();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeiBurnTime] Failed to save config: {}", e.getMessage());
            return false;
        }
        localBurnTimes = Collections.unmodifiableMap(cleaned); // single volatile write, after the file is safe
        return true;
    }

    /** This side's own config value. Use {@link #getEffectiveBurnTime} for anything gameplay- or display-facing. */
    public static Integer getBurnTime(String registryName) {
        return localBurnTimes.get(registryName);
    }

    /**
     * The burn time that actually applies on this side.
     * <ul>
     *   <li>Once a server snapshot has arrived, the snapshot is the whole truth — an item
     *       missing from it means the server did NOT override it, so vanilla applies (null).
     *       Falling back to the local file here would show a value the furnace never uses.</li>
     *   <li>Before any snapshot (dedicated server itself, or a client that has not received
     *       one yet), the local config applies.</li>
     * </ul>
     * Feeds both {@link CustomBurnTimeHandler} (so JEI's fuel page shows server values on
     * clients) and the tooltip.
     */
    public static Integer getEffectiveBurnTime(String registryName) {
        Map<String, Integer> server = serverBurnTimes;
        if (server != null) return server.get(registryName);
        return localBurnTimes.get(registryName);
    }

    /** Server snapshot value for tooltip comparison. Null when no sync yet or not overridden. */
    public static Integer getServerBurnTime(String registryName) {
        Map<String, Integer> server = serverBurnTimes;
        return server == null ? null : server.get(registryName);
    }

    public static boolean hasServerSync() {
        return serverBurnTimes != null;
    }

    /** Called on JEI runtime teardown so a stale snapshot never leaks into the next world/server. */
    public static void clearServerSync() {
        serverBurnTimes = null;
    }

    /** Item ids this side's config overrides (for JeiFuelOverrideManager). */
    public static Set<String> getLocalOverrideIds() {
        return localBurnTimes.keySet(); // view of an unmodifiable map — itself unmodifiable
    }

    /** Item ids the server snapshot overrides; empty before any snapshot. */
    public static Set<String> getServerOverrideIds() {
        Map<String, Integer> server = serverBurnTimes;
        return server == null ? Set.of() : server.keySet();
    }

    public static int getBurnTimeCount() {
        return localBurnTimes.size();
    }

    private static void stripBomIfPresent() {
        try {
            byte[] bytes = Files.readAllBytes(CONFIG_PATH);
            if (bytes.length >= 3 && bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF) {
                Files.write(CONFIG_PATH, java.util.Arrays.copyOfRange(bytes, 3, bytes.length));
                JeiCommandsMod.LOGGER.warn("[JeiBurnTime] Stripped UTF-8 BOM from config file");
            }
        } catch (IOException ignored) {}
    }

    private static void writeDefault() {
        String content = """
                # JEI Commands — Custom Burn Times / 自定义燃烧时间
                # 服务端权威（T5）：服务端以本文件为准；客户端显示服务端广播的快照。
                #
                # Format / 格式:  "modid:item_id" = burn_time_in_ticks
                # 20 ticks = 1 second. Set to 0 to prevent an item from being used as fuel.
                # 20 tick = 1 秒。设为 0 可禁止该物品作为燃料。
                # Vanilla items can omit the namespace (defaults to minecraft:).
                # 原版物品可省略命名空间。

                [burn_times]
                # "minecraft:lava_bucket" = 20000
                # "minecraft:coal_block"  = 16000
                # "minecraft:coal"        = 1600
                # "minecraft:stick"       = 100
                """;
        try {
            Files.writeString(CONFIG_PATH, content);
            JeiCommandsMod.LOGGER.info("[JeiBurnTime] Wrote default config to {}", CONFIG_PATH);
        } catch (IOException e) {
            JeiCommandsMod.LOGGER.error("[JeiBurnTime] Failed to create default config: {}", e.getMessage());
        }
    }
}