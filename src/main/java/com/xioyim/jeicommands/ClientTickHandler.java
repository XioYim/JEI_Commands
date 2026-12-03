package com.xioyim.jeicommands;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Set;

/**
 * Drives JeiVisibilityManager once per second on the client.
 * Registered automatically via @EventBusSubscriber.
 */
@Mod.EventBusSubscriber(
        modid = JeiCommandsMod.MOD_ID,
        bus   = Mod.EventBusSubscriber.Bus.FORGE,
        value = Dist.CLIENT)
public class ClientTickHandler {

    /** Check conditions once per second (20 ticks). */
    private static final int INTERVAL = 20;
    private static int counter = 0;
    private static boolean mixinGateNotified;

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        notifyMixinGate();
        JeiVisibilityCommand.tickPendingReloadAck();
        // Cheap while idle; only counts down right after a recipe-table change.
        var ghostRuntime = JeiCommandsPlugin.runtime;
        if (ghostRuntime != null) ClientGhostRecipes.tick(ghostRuntime);
        if (++counter < INTERVAL) return;
        counter = 0;

        var rt = JeiCommandsPlugin.runtime;
        if (rt == null) return;

        var player = Minecraft.getInstance().player;
        if (player == null) return;

        JeiVisibilityManager.tick(player, rt);
    }

    /**
     * 兼容闸门只落日志，玩家看不到。这里在进入世界后播报一次被禁用的功能，避免“功能突然没了”
     * 被当成新缺陷查半天。未禁用时什么都不发。
     */
    private static void notifyMixinGate() {
        if (mixinGateNotified) return;
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        mixinGateNotified = true;

        var disabled = MixinGateReport.disabledFeatures();
        if (disabled.isEmpty()) return;

        player.displayClientMessage(Component.literal(
                        "[JEI Commands] JEI 结构不匹配，已禁用 " + disabled.size() + " 项注入。")
                .withStyle(ChatFormatting.YELLOW), false);
        player.displayClientMessage(Component.literal(
                        String.join("；", disabled) + "。详见 logs/latest.log 的 [MixinGate]。")
                .withStyle(ChatFormatting.GRAY), false);
    }

    /**
     * The client recipe table was replaced (KubeJS reload / datapack change). Re-inject the ghost
     * recipes a moment later, once JEI has finished rebuilding its own library from it.
     */
    @SubscribeEvent
    public static void onRecipesUpdated(net.minecraftforge.client.event.RecipesUpdatedEvent event) {
        ClientGhostRecipes.markStale();
    }

    /**
     * Leaving the world/server. The ghost snapshot is server-authoritative, so it must not survive
     * into the next world — a different server would otherwise show the previous server's removed
     * recipes for as long as it takes its own sync to arrive.
     *
     * <p>Deliberately not tied to {@code onRuntimeUnavailable}: a resource reload tears down the JEI
     * runtime in the middle of a session, and dropping the snapshot there is what broke {@code /reload}.
     */
    @SubscribeEvent
    public static void onLoggingOut(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        ClientGhostRecipes.reset();
        // 可见性规则集同样是服务端权威：退服后必须清掉快照，否则换服/回单机会继续套上一台
        // 服的规则，直到下一份登录快照到达。顺序很关键 —— 先清快照（getRules() 立刻回落到
        // 盘上规则），再整轮 reapply；反过来的话 reapply 用的还是刚被清掉之前的那份快照。
        JeiVisibilityConfig.receiveVisibilitySync(null);
        if (JeiCommandsPlugin.runtime != null) {
            // 客户端唯一的重新应用入口：内部会 JeiVisibilityConfig.load() 后 hideAllRules()。
            // runtime 已释放时整段跳过（退服瞬间 JEI 可能正在拆），绝不在这里碰 runtime。
            try {
                JeiVisibilityManager.reload();
            } catch (RuntimeException e) {
                // JEI 侧在 runtime 释放过程中抛异常时不能把退服流程带崩。
                JeiCommandsMod.LOGGER.warn("[JeiVisibility] 退服重算可见性失败（运行时可能已释放）：{}", e.toString());
            }
        }
        JeiCommandsMod.LOGGER.info("[JeiVisibility] visibility snapshot cleared + reapplied — rules={} (disk fallback)",
                JeiVisibilityConfig.getRules().size());
        // 药水效果的禁用集同样是服务端权威：退服后必须丢掉远端快照，否则先连 A 服禁掉的
        // 效果会在单机里继续被隐藏/禁用（跨服污染单机，0003）。先拿旧快照，再统一刷一次
        // JEI（逐条换 ingredient + 只重建一次列表页，避免 N 条禁用 = N 次整页重建）。
        Set<String> cleared = JeedEffectConfig.clearServerSync();
        if (!cleared.isEmpty()) JeedEffectManager.refreshAll(cleared);
        // 退服兜底：把本客户端注入 JEED hidden_effects 的条目全部撤销（0006 的第二道闸）。
        // 0006 的 stale 撤销只在收到下一台服的全量快照时跑 —— 退服后连无本 mod 的服、老版本服，
        // 或直接重启客户端，那份快照永远不来，上一台服的注入就会留在 jeed-client.toml 里。
        // 这里在退服那一刻无条件撤干净，不依赖任何后续网络事件；只动我们注入过的 id，
        // 玩家手工条目不受影响。
        Set<String> revokedFromJeed = JeedEffectConfig.revokeAllInjectedJeedHiddenEffects();
        if (!revokedFromJeed.isEmpty()) {
            JeiCommandsMod.LOGGER.info("[JeedEffect] revoke on logout — removed {} injected id(s) from jeed-client.toml: {}",
                    revokedFromJeed.size(), revokedFromJeed);
        }
    }
}
