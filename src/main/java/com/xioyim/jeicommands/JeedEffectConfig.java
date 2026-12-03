package com.xioyim.jeicommands;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffect;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.registries.ForgeRegistries;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Two independent, persisted effect-ID sets for the /jeedeffect command family, plus helpers
 * for reading/writing JEED's own {@code config/jeed-client.toml} ({@code hidden_effects}) — see
 * 技术细节与更新记录.MD 「六」for the full design rationale.
 *
 * <ul>
 *   <li><b>hidden</b> ({@code config/jeed_effect_hide.json}) — JEI-side only, live/reversible,
 *       no restart needed. Removed from JEI's ingredient list at runtime; doesn't touch gameplay
 *       or JEED's own registration at all.</li>
 *   <li><b>disabled</b> ({@code config/jeed_effect_disable.json}) — actually blocks the effect
 *       from ever being applied to any entity (potions, food, /effect, everything), live, via
 *       {@link MobEffectApplicableHandler}. Implies {@code hidden} too.</li>
 * </ul>
 *
 * {@code /jeedeffect remove} (server command, see ServerCommandHandler) additionally used to
 * append the effect ID to JEED's own {@code hidden_effects} list; since the 2026-09-08 desync
 * fix the server command only manages DISABLED + S2C sync, and the JEED-toml side stays a
 * client-local concern.
 *
 * <p><b>disabled 拆成两份</b>：{@link #LOCAL_DISABLED}（磁盘文件，服务端 / 单机服务端的唯一权威）与
 * {@link #REMOTE_DISABLED}（客户端收到的服务端快照，不落盘，null = 未连服）。显示口径读生效集
 * （{@link #isDisabled}），玩法判定只读本地权威集（{@link #isDisabledAuthority}）——否则跨服规则
 * 会污染单机、客户端 {@code /jeireload silent} 会顶掉远端快照。
 */
public class JeedEffectConfig {

    private static final Path HIDDEN_PATH = JeiCommandsMod.CONFIG_DIR.resolve("jeed_effect_hide.json");
    private static final Path DISABLED_PATH = JeiCommandsMod.CONFIG_DIR.resolve("jeed_effect_disable.json");
    /** 注入足迹（本进程写进 JEED hidden_effects 的 id），见 {@link #JEED_INJECTED}。 */
    private static final Path JEED_INJECTED_PATH = JeiCommandsMod.CONFIG_DIR.resolve("jeed-injected.json");
    private static final Path JEED_CONFIG_PATH = FMLPaths.CONFIGDIR.get().resolve("jeed-client.toml");

    /** JEI-side only, touched from the client thread alone — plain mutable set is fine. */
    private static final Set<String> HIDDEN = new LinkedHashSet<>();

    /**
     * 本地权威禁用集 —— 磁盘上 {@code jeed_effect_disable.json} 的内存镜像，是这个文件唯一的读方。
     * 只由 {@link #load()} 与 {@link #setDisabled}/{@link #setDisabledAll} 写；它是服务端（含单机的
     * 内置服务端）判断"效果是否被彻底禁用"的唯一依据，见 {@link #isDisabledAuthority}。
     *
     * <p>整体替换（volatile + 不可变值），不做 clear()+addAll()：读者要么看旧集要么看新集，
     * 不会撞见"空集中间态"而让某个已禁用效果漏过一帧。
     */
    private static volatile Set<String> LOCAL_DISABLED = Set.of();

    /**
     * 远端（服务端）快照 —— 客户端收到 S2C 时由 {@link #applyServerSync} 写入，退服时由
     * {@link #clearServerSync} 置回 null。<b>null 表示"当前没有远端快照"</b>，此时生效集回落到
     * {@link #LOCAL_DISABLED}（单机 / 未连服）。绝不落盘：这个集合只用于客户端显示与 JEI 隐藏，
     * 不参与任何玩法判定。
     */
    private static volatile Set<String> REMOTE_DISABLED = null;

    /**
     * 本进程通过 S2C 同步写进 JEED 自己的 {@code hidden_effects} 列表的效果 id。
     * 用于在切换到另一台服务器时只撤销"我们自己注入的"条目，见 {@link #syncJeedHiddenEffects}。
     * 只在客户端线程读写。
     *
     * <p>落盘在 {@code config/jei_command/jeed-injected.json}（与 hidden/disabled 同目录）。
     * 该文件是<b>辅助</b>数据：读失败（不存在 / 解析不了）一律当空集 + warn，绝不影响主配置加载；
     * 写失败只 warn 一次。【已知下限】足迹文件被删或损坏时，退化成"重启即丢"：重启前注入的条目
     * 无法被识别/撤销，只能由用户自己从 jeed-client.toml 的 hidden_effects 里删掉。
     */
    private static final Set<String> JEED_INJECTED = new LinkedHashSet<>();

    public static void load() {
        HIDDEN.clear();
        HIDDEN.addAll(readJsonList(HIDDEN_PATH));
        // 只重置本地权威集；REMOTE_DISABLED 一动不动 —— 客户端 /jeireload silent 走的就是
        // Configs.loadAll() → load()，绝不能拿本地文件顶掉刚收到的服务端快照（0005）。
        LOCAL_DISABLED = immutableCopy(readJsonList(DISABLED_PATH));
        // 注入足迹跨进程保留：否则重启前注入 JEED 的条目永远撤不掉（只能靠玩家手改 toml）。
        JEED_INJECTED.clear();
        JEED_INJECTED.addAll(readJsonList(JEED_INJECTED_PATH, true));
        JeiCommandsMod.LOGGER.info("[JeedEffect] Loaded — {} hidden, {} disabled (local), remote snapshot: {}, {} injected (footprint)",
                HIDDEN.size(), LOCAL_DISABLED.size(),
                REMOTE_DISABLED == null ? "none" : REMOTE_DISABLED.size(), JEED_INJECTED.size());
    }

    /**
     * Insertion-ordered immutable snapshot — the only shape {@link #LOCAL_DISABLED} and
     * {@link #REMOTE_DISABLED} are ever assigned.
     */
    private static Set<String> immutableCopy(Collection<String> values) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }

    /** 当前生效的禁用集：有远端快照用远端，没有就用本地权威集（单机 / 未连服）。 */
    private static Set<String> effectiveDisabled() {
        Set<String> remote = REMOTE_DISABLED;
        return remote != null ? remote : LOCAL_DISABLED;
    }

    // ─── JEI 侧隐藏（live） ─────────────────────────────────────────────────

    public static boolean isHidden(String effectId) {
        return HIDDEN.contains(effectId) || effectiveDisabled().contains(effectId); // disabled 隐含 hidden
    }

    /**
     * 写入隐藏集；**先落盘再改内存**（JEIC-BUG-0007）：写盘失败时 {@link #HIDDEN} 保持旧值，
     * 调用方据此决定是否回执"保存失败"。
     * @return true = 已落盘；false = 写盘失败（内存未改）
     */
    public static boolean setHidden(String effectId, boolean hidden) {
        Set<String> next = new LinkedHashSet<>(HIDDEN);
        if (hidden) next.add(effectId);
        else next.remove(effectId);
        if (!writeJsonList(HIDDEN_PATH, next)) return false;
        HIDDEN.clear();
        HIDDEN.addAll(next);
        return true;
    }

    public static Set<String> getHidden() {
        return Collections.unmodifiableSet(HIDDEN);
    }

    /**
     * 整体替换隐藏集合（配置界面 {@code /jeic} 用）：一次落盘，不逐条写；随后对旧 ∪ 新涉及的所有
     * id 刷 JEI（与 {@code /jeedeffect hide} 的"set 完 refresh"同一口径，刷新幂等）。
     * 只在客户端调用（界面回调）——服务端没有执行路径，引用 {@link JeedEffectManager} 不违反 T4。
     */
    public static boolean setHiddenAll(Collection<String> effectIds) {
        Set<String> next = new LinkedHashSet<>(effectIds);
        Set<String> touched = new LinkedHashSet<>(HIDDEN);
        touched.addAll(next);

        // 先写盘：失败就整条放弃，不提交内存、不刷 JEI —— 否则界面会显示成"已生效"，
        // 而盘上还是旧集合，重启后配置默默回滚（JEIC-BUG-0007）。
        if (!writeJsonList(HIDDEN_PATH, next)) {
            JeiCommandsMod.LOGGER.warn("[JeedEffect] hidden set not saved — memory left unchanged ({} entries)",
                    HIDDEN.size());
            return false;
        }

        HIDDEN.clear();
        HIDDEN.addAll(next);

        for (String id : touched) JeedEffectManager.refresh(id);
        return true;
    }

    public static Path getHiddenPath() { return HIDDEN_PATH; }
    public static Path getDisabledPath() { return DISABLED_PATH; }

    // ─── 彻底禁用（live，拦 MobEffectEvent.Applicable） ───────────────────────

    /**
     * 显示口径：这颗效果对"我"来说是否处于禁用态（本地 / 远端生效集）。给 JEI 刷新、
     * 三态按钮、客户端 {@code /jeedeffect list} 用。<b>不要</b>拿它做服务端玩法判定。
     */
    public static boolean isDisabled(String effectId) {
        return effectiveDisabled().contains(effectId);
    }

    /**
     * 玩法判定口径：只读 {@link #LOCAL_DISABLED}。
     * <p>供 {@link MobEffectApplicableHandler} 这类"效果到底能不能施加"的服务端判定使用。
     * 单机里客户端与服务端同 JVM，{@link #REMOTE_DISABLED} 会被 S2C 填上（内容其实等于本地集），
     * 专用服务器上则永远为 null；两种情况下服务端读的都必须只是本地权威集，
     * 否则服务端玩法就变成了"在读客户端的镜像"。
     */
    public static boolean isDisabledAuthority(String effectId) {
        return LOCAL_DISABLED.contains(effectId);
    }

    /**
     * 单条禁用/恢复。**先落盘、成功才提交** {@link #LOCAL_DISABLED}（JEIC-BUG-0007）：写盘失败时
     * 权威集保持旧值并返回 false，服务端据此回执失败，而不是先改了内存再静默丢盘。
     * @return true = 已落盘并生效；false = 写盘失败（内存未改）
     */
    public static boolean setDisabled(String effectId, boolean disabled) {
        Set<String> next = new LinkedHashSet<>(LOCAL_DISABLED);
        if (disabled) next.add(effectId);
        else next.remove(effectId);
        if (!writeJsonList(DISABLED_PATH, next)) return false;
        LOCAL_DISABLED = Collections.unmodifiableSet(next);
        return true;
    }

    /**
     * 服务端权威整表替换并落盘（Phase 4 配置 UI 保存用；客户端不调用）。
     * 同样是"先写盘、成功才提交内存"。
     * @return true = 已落盘并生效；false = 写盘失败（{@link #LOCAL_DISABLED} 未改）
     */
    public static boolean setDisabledAll(Collection<String> effectIds) {
        Set<String> next = new LinkedHashSet<>();
        for (String s : effectIds) {
            if (s != null && !s.isBlank()) next.add(s);
        }
        if (!writeJsonList(DISABLED_PATH, next)) return false;
        LOCAL_DISABLED = Collections.unmodifiableSet(next);
        return true;
    }

    /** 生效禁用集（客户端显示用：列表页 / JEI 刷新）。 */
    public static Set<String> getDisabled() {
        return effectiveDisabled(); // already immutable
    }

    /**
     * 服务端权威快照，<b>只给服务端发 S2C 时用</b>（登录快照 / 广播 / reload / 配置回执 / 登录统计）。
     * 返回 {@link #LOCAL_DISABLED}：远端快照只存在于客户端，服务端永远不该把"客户端镜像"当成
     * 自己的权威值发出去（单机里两者同 JVM，走 getDisabled() 就会读到客户端的生效集）。
     */
    public static Set<String> getDisabledSnapshot() {
        return LOCAL_DISABLED; // already immutable
    }

    /**
     * Client-side only: record the server's authoritative snapshot as the current remote snapshot.
     * Does NOT write the local json file, and does NOT touch {@link #LOCAL_DISABLED} — the file on
     * the client stays the local (singleplayer) authority, so a server's rules can never leak into
     * the local config.
     * Returns the union of old-effective + new ids so the caller can refresh JEI entries.
     *
     * <p>Single volatile write, so a concurrent reader sees either the old or the new snapshot —
     * never an empty intermediate.
     */
    public static Set<String> applyServerSync(Set<String> serverDisabled) {
        Set<String> union = new LinkedHashSet<>(effectiveDisabled());
        union.addAll(serverDisabled);
        REMOTE_DISABLED = immutableCopy(serverDisabled);
        return union;
    }

    /**
     * Client-side only: drop the remote snapshot (called on disconnect, ClientTickHandler#onLoggingOut),
     * so display falls back to {@link #LOCAL_DISABLED} instead of the previous server's rules.
     * Returns the snapshot that was just discarded (empty set when there was none) so the caller can
     * refresh those ids — exactly the ids whose visible state may have just reverted.
     */
    public static Set<String> clearServerSync() {
        Set<String> old = REMOTE_DISABLED;
        REMOTE_DISABLED = null;
        return old != null ? old : Set.of();
    }

    // ─── JEED 自己的 config/jeed-client.toml → hidden_effects（需要重启才生效） ──

    /** 追加到 JEED 的 hidden_effects 列表（幂等，已存在则不重复加），并记进本进程的注入足迹。 */
    public static void addToJeedHiddenEffects(String effectId) {
        modifyJeedHiddenEffects(list -> { if (!list.contains(effectId)) list.add(effectId); });
        JEED_INJECTED.add(effectId);
        persistInjectedFootprint();
    }

    /** 批量追加（幂等），一次读写 —— 登录时对全量快照用，避免 N 次文件 IO。 */
    public static void addAllToJeedHiddenEffects(Collection<String> effectIds) {
        if (effectIds.isEmpty()) return;
        modifyJeedHiddenEffects(list -> {
            for (String id : effectIds) if (!list.contains(id)) list.add(id);
        });
        JEED_INJECTED.addAll(effectIds);
        persistInjectedFootprint();
    }

    /** 从 JEED 的 hidden_effects 列表移除，并从注入足迹里划掉。 */
    public static void removeFromJeedHiddenEffects(String effectId) {
        modifyJeedHiddenEffects(list -> list.remove(effectId));
        JEED_INJECTED.remove(effectId);
        persistInjectedFootprint();
    }

    /**
     * 退服兜底：把本客户端注入 JEED {@code hidden_effects} 的条目<b>全部撤销</b>，并清空注入足迹。
     *
     * <p>这是 0006 之外的第二道闸，也是<b>不依赖"下一台服会不会下发全量快照"</b>的那道：
     * {@link #syncJeedHiddenEffects} 只在收到 {@code PacketEffectDisableSync} 全量快照时才跑，
     * 退服后若连的是不带本 mod 的服 / 老版本服，或者直接重启客户端，那份 stale 撤销永远等不到，
     * 上一台服注入的 id 会一直留在 {@code jeed-client.toml} 里，JEED 启动时照旧隐藏它们。
     * 在退服那一刻无条件撤干净，就不存在这个空窗。
     *
     * <p>边界与 {@link #syncJeedHiddenEffects} 一致：<b>只动 {@link #JEED_INJECTED} 记录过的 id</b>，
     * 用户手工写进 {@code hidden_effects} 且从未被本 mod 注入过的条目一律不碰。足迹文件被删或损坏
     * 时这里拿不到旧 id，退化情形见 {@link #JEED_INJECTED} 的【已知下限】。
     *
     * <p>批量：一次读改写，不逐条 {@link #removeFromJeedHiddenEffects}（N 条 = N 次文件 IO）。
     *
     * @return 被撤销的 id（空集表示本来就干净），调用方可用来决定是否刷 JEI
     */
    public static Set<String> revokeAllInjectedJeedHiddenEffects() {
        if (JEED_INJECTED.isEmpty()) return Set.of();
        Set<String> stale = new LinkedHashSet<>(JEED_INJECTED);
        modifyJeedHiddenEffects(list -> list.removeAll(stale));
        JEED_INJECTED.clear();
        persistInjectedFootprint();
        return stale;
    }

    /**
     * 注入足迹落盘。失败只 warn：这个小文件坏掉不该影响主配置与当前会话，
     * 后果仅限于"重启后无法识别旧注入"（见 {@link #JEED_INJECTED} 的已知下限）。
     */
    private static void persistInjectedFootprint() {
        if (!writeJsonList(JEED_INJECTED_PATH, JEED_INJECTED)) {
            JeiCommandsMod.LOGGER.warn("[JeedEffect] could not persist injection footprint {} — "
                    + "重启后将无法识别/撤销本进程注入的条目（请检查磁盘或删掉该文件重试）", JEED_INJECTED_PATH);
        }
    }

    /**
     * 把 JEED 的 {@code hidden_effects} 列表对齐到服务端的当前快照（S2C 全量快照路径用）。
     *
     * <p>顺序：① {@code stale = JEED_INJECTED - snapshot}（上次由我们注入、这次快照里没有的 id）
     * 逐个 {@link #removeFromJeedHiddenEffects 撤销}；② 再把整个 snapshot 幂等追加；
     * ③ 注入足迹替换为 snapshot 的内容。
     *
     * <p><b>边界</b>：只撤销本进程注入过的 id —— 用户手工写进 {@code jeed-client.toml} 且
     * 从未出现在任何服务端快照里的条目一律不动。足迹现在跨进程保留在本地的
     * {@code jeed-injected.json} 里，所以重启前注入的条目也能被识别/撤销；<b>已知下限</b>：
     * 该文件被删或损坏时退化回"重启即丢"（读失败按空集处理）。另外，某条目一旦在快照里
     * 出现过就会被当作"我们注入的"（无从区分它是不是用户也手工写过），下一份不含它的
     * 快照会把它删掉。写文件失败时 {@code modifyJeedHiddenEffects} 内部已 catch，
     * 不会中断后续步骤。
     */
    public static void syncJeedHiddenEffects(Collection<String> snapshot) {
        Set<String> target = new LinkedHashSet<>(snapshot);
        Set<String> stale = new LinkedHashSet<>(JEED_INJECTED);
        stale.removeAll(target);
        for (String id : stale) removeFromJeedHiddenEffects(id);
        addAllToJeedHiddenEffects(target);
        JEED_INJECTED.clear();
        JEED_INJECTED.addAll(target);
        persistInjectedFootprint();
    }

    private static final TagKey<MobEffect> JEED_HIDDEN_TAG =
            TagKey.create(Registries.MOB_EFFECT, JeiCommandsMod.rl("jeed", "hidden"));

    /** True if JEED itself wouldn't register this effect into JEI (tag, its own config, or ours). */
    public static boolean isExcludedFromJeed(MobEffect effect) {
        if (ForgeRegistries.MOB_EFFECTS.tags().getTag(JEED_HIDDEN_TAG).contains(effect)) return true;
        ResourceLocation id = ForgeRegistries.MOB_EFFECTS.getKey(effect);
        if (id == null) return false;
        String idStr = id.toString();
        return getJeedHiddenEffects().contains(idStr) || isDisabled(idStr);
    }

    /**
     * Replicates {@code EffectWindowEntry.getDescription()} from JEED — {@code effect.<ns>.<path>.description},
     * falling back to JEED's own {@code jeed.description.missing} key when unresolved. Shared by
     * {@code /jeiexport effects} and the rich effect-name components in {@code /jeedeffect}'s feedback.
     */
    public static String getEffectDescription(ResourceLocation id) {
        String descKey = "effect." + id.getNamespace() + "." + id.getPath() + ".description";
        String description = Component.translatable(descKey).getString();
        if (description.equals(descKey)) {
            description = Component.translatable("jeed.description.missing").getString();
        }
        return description;
    }

    public static List<String> getJeedHiddenEffects() {
        if (!Files.exists(JEED_CONFIG_PATH)) return List.of();
        try (CommentedFileConfig cfg = CommentedFileConfig.builder(JEED_CONFIG_PATH, TomlFormat.instance()).sync().build()) {
            cfg.load();
            return readJeedHiddenEffects(cfg);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeedEffect] Failed to read {}: {}", JEED_CONFIG_PATH, e.getMessage());
            return List.of();
        }
    }

    private interface ListMutator {
        void apply(List<String> list);
    }

    private static void modifyJeedHiddenEffects(ListMutator mutator) {
        if (!Files.exists(JEED_CONFIG_PATH)) {
            JeiCommandsMod.LOGGER.warn("[JeedEffect] {} not found — is JEED installed?", JEED_CONFIG_PATH);
            return;
        }
        try (CommentedFileConfig cfg = CommentedFileConfig.builder(JEED_CONFIG_PATH, TomlFormat.instance()).sync().build()) {
            cfg.load();
            List<String> list = readJeedHiddenEffects(cfg);
            mutator.apply(list);
            cfg.set("hidden_effects", list.isEmpty() ? List.of("") : list);
            cfg.save();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeedEffect] Failed to update {}: {}", JEED_CONFIG_PATH, e.getMessage());
        }
    }

    private static List<String> readJeedHiddenEffects(CommentedFileConfig cfg) {
        List<String> result = new ArrayList<>();
        List<?> raw = cfg.get("hidden_effects");
        if (raw != null) {
            for (Object o : raw) {
                String s = String.valueOf(o).trim();
                if (!s.isEmpty()) result.add(s);
            }
        }
        return result;
    }

    // ─── JSON 读写（hidden / disabled 各自独立小文件） ────────────────────────

    private static List<String> readJsonList(Path path) {
        return readJsonList(path, false);
    }

    /**
     * @param lenient true = 读失败只 warn 并返回空集（辅助文件用，例如注入足迹）；
     *                false = 记 error（hidden / disabled 这类真正影响行为的文件）。
     */
    private static List<String> readJsonList(Path path, boolean lenient) {
        if (!Files.exists(path)) return List.of();
        try {
            String raw = Files.readString(path, StandardCharsets.UTF_8);
            JsonArray arr = JsonParser.parseString(raw).getAsJsonArray();
            List<String> list = new ArrayList<>();
            arr.forEach(e -> list.add(e.getAsString()));
            return list;
        } catch (Exception e) {
            if (lenient) {
                JeiCommandsMod.LOGGER.warn("[JeedEffect] ignoring unreadable {} (treated as empty): {}",
                        path, e.getMessage());
            } else {
                JeiCommandsMod.LOGGER.error("[JeedEffect] Failed to read {}: {}", path, e.getMessage());
            }
            return List.of();
        }
    }

    /**
     * 原子写小 json 列表（内容先拼进内存，再一次性写文件）。
     * @return true = 写盘成功；false = 失败（已记 error 日志）。调用方可忽略返回值。
     */
    private static boolean writeJsonList(Path path, Collection<String> values) {
        try {
            Files.createDirectories(path.getParent());
            JsonArray arr = new JsonArray();
            values.forEach(arr::add);
            Gson gson = new GsonBuilder().setPrettyPrinting().create();
            Files.writeString(path, gson.toJson(arr), StandardCharsets.UTF_8);
            return true;
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[JeedEffect] Failed to save {}: {}", path, e.getMessage());
            return false;
        }
    }
}
