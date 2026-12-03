package com.xioyim.jeicommands;

import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Server-side tick handler (runs on both integrated and dedicated server).
 * Pushes each player's entity tags + rule-relevant scoreboard scores to their client
 * once per second via PacketTagSync, so JeiVisibilityManager can evaluate 'tag' and
 * 'scoreboard' conditions in multiplayer without touching the server scoreboard
 * from the client thread.
 */
@Mod.EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class ServerTickHandler {

    private static int counter = 0;

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (++counter < 20) return;
        counter = 0;

        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;

        Set<String> scoreObjectives = collectScoreObjectives();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Network.sendTagSyncToPlayer(player,
                    new PacketTagSync(player.getTags(), collectScores(player, scoreObjectives)));
        }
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
                    : scoreboard.getOrCreatePlayerScore(player.getScoreboardName(), objective).getScore());
        }
        return out;
    }
}
