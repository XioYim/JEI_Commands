package com.xioyim.jeicommands;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Server-side tick handler (runs on both integrated and dedicated server).
 * Pushes each player's entity tags + rule-relevant scoreboard scores to their client
 * once per second via PacketTagSync, so JeiVisibilityManager can evaluate 'tag' and
 * 'scoreboard' conditions in multiplayer without touching the server scoreboard
 * from the client thread.
 */
@EventBusSubscriber(modid = JeiCommandsMod.MOD_ID)
public class ServerTickHandler {

    private static int counter = 0;

    /** 上次下发给该玩家的「能否管效果」判定；op 等级变了要补发一次，否则不重登看不到按钮。 */
    private static final Map<UUID, Boolean> LAST_CAN_MANAGE = new HashMap<>();

    /**
     * F14: 读「已移除配方」存储并在开机时重写 KubeJS 脚本。
     * <p>store 是权威：手改过或写了一半的脚本会在开机被纠正，不会和界面显示悄悄分叉。</p>
     * <p><b>但损坏的 store 不算权威</b>：{@code load} 返回 {@code CORRUPT} 时 GHOSTS 为空，此时
     * 重写会走进 {@code RecipeRemovalManager.writeScript} 的"空存储 → 删脚本"分支，把玩家配的
     * 两百多条移除记录一次删光（JEIC-BUG-0008）。所以只在 OK / MISSING 时重写。</p>
     */
    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        var server = event.getServer();
        RecipeGhostStore.LoadResult load = RecipeGhostStore.load(server);
        // The undo cache is per session and per boot: a body remembered before a restart would
        // describe a datapack that no longer exists.
        RecipeRemovalManager.clearRestoreCache();
        switch (load) {
            case OK, MISSING -> RecipeRemovalManager.writeScript(server);
            case CORRUPT -> {
                TestLogConfig.log("ghost recipe store CORRUPT — KubeJS script rewrite skipped, keeping {}",
                        RecipeRemovalManager.scriptPath(server));
                JeiCommandsMod.LOGGER.warn("[GhostRecipe] 存储损坏，本次跳过脚本重写（{} 保持不动）；"
                        + "修复或删除 config/jei_command/removed_recipes.json 后重启即可恢复自动重写",
                        RecipeRemovalManager.scriptPath(server));
            }
        }
        TestLogConfig.log("ghost recipe store loaded — {} removed recipe(s), load={}",
                RecipeGhostStore.size(), load);
    }

    /**
     * F14: 登录时把「已移除配方」全量快照发给该玩家（canManage 因人而异）。
     * <p><b>LOWEST 不是随便加的</b>：1.20.1 主线把这段和效果/燃料/可见性/tag 快照写在同一个
     * {@code onPlayerLoggedIn} 里，顺序由代码行决定（ghost 在可见性之后）。支线这边拆成了两个
     * 监听器（四样在 {@link ServerCommandHandler}，ghost 在这里），事件总线不保证跨类顺序。
     * 若 ghost 先到，客户端会拿空规则把配方全注入一遍，等 PacketVisibilitySync 落地再靠 tick
     * 撤回——画面会闪一下。压到 LOWEST 让它在四样之后发，结果和主线同序。</p>
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Network.sendGhostSyncToPlayer(player,
                PacketGhostSync.of(RecipeGhostStore.all(), RecipeRemovalManager.canManage(player)));
        LAST_CAN_MANAGE.put(player.getUUID(), RecipeRemovalManager.canManage(player));
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (++counter < 20) return;
        counter = 0;

        var server = event.getServer();

        Set<String> scoreObjectives = collectScoreObjectives();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Network.sendTagSyncToPlayer(player,
                    new PacketTagSync(player.getTags(), collectScores(player, scoreObjectives)));
            pushCanManageIfChanged(player);
        }
    }

    /**
     * op 等级变化（{@code /op}、{@code /deop}）后补发一次全量快照 —— 登录快照里的判定已经过期。
     * 首次见到玩家只记账，不发：登录事件已经发过一份。
     */
    private static void pushCanManageIfChanged(ServerPlayer player) {
        boolean canManage = player.hasPermissions(2);
        Boolean previous = LAST_CAN_MANAGE.put(player.getUUID(), canManage);
        if (previous == null || previous == canManage) return;
        Network.sendEffectSyncToPlayer(player,
                new PacketEffectDisableSync(JeedEffectConfig.getDisabledSnapshot(), canManage));
        // F14 的按钮权限走同一个 canManage（服务端下发 + 客户端 creative），变化时同样补发，
        // 否则 /op 之后要重登才看得到每配方右侧那颗按钮。
        Network.sendGhostSyncToPlayer(player,
                PacketGhostSync.of(RecipeGhostStore.all(), RecipeRemovalManager.canManage(player)));
        TestLogConfig.log("permission changed — player={}, canManage={}",
                player.getGameProfile().getName(), canManage);
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        LAST_CAN_MANAGE.remove(event.getEntity().getUUID());
    }

    /** Objective names referenced by any loaded scoreboard rule (deduplicated). */
    static Set<String> collectScoreObjectives() {
        Set<String> out = new LinkedHashSet<>();
        // 服务端决定要给客户端同步哪些 objective —— 读盘上的权威规则（铁律 T13）。
        for (JeiVisibilityConfig.Rule rule : JeiVisibilityConfig.getDiskRules()) {
            if ("scoreboard".equals(rule.condition().type())) {
                out.add(rule.condition().value());
            }
        }
        return out;
    }

    /** Read this player's score for each objective. Missing objective counts as 0. */
    static Map<String, Integer> collectScores(ServerPlayer player, Set<String> objectives) {
        if (objectives.isEmpty()) return Map.of();
        Map<String, Integer> out = new HashMap<>();
        var scoreboard = player.getScoreboard();
        for (String name : objectives) {
            var objective = scoreboard.getObjective(name);
            out.put(name, objective == null
                    ? 0
                    : scoreboard.getOrCreatePlayerScore(player, objective).get());
        }
        return out;
    }
}
