package com.xioyim.jeicommands;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RecipesUpdatedEvent;

import java.util.Set;

/**
 * Drives JeiVisibilityManager once per second on the client.
 * Registered automatically via @EventBusSubscriber.
 */
@EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, value = Dist.CLIENT)
public class ClientTickHandler {

    /** Check conditions once per second (20 ticks). */
    private static final int INTERVAL = 20;
    private static int counter = 0;

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        JeiVisibilityCommand.tickPendingReloadAck();
        // Initial visibility hide is deferred past the JEI plugin callback loop so that the
        // "is this mine?" decision runs after KubeJS finished removing its entries.
        JeiVisibilityManager.tickPendingInitialHide();
        // F14: cheap while idle; only counts down right after a recipe-table change.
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
     * F14: the client recipe table was replaced (KubeJS reload / datapack change). Re-inject the
     * ghost recipes a moment later, once JEI has finished rebuilding its own library from it.
     */
    @SubscribeEvent
    public static void onRecipesUpdated(RecipesUpdatedEvent event) {
        ClientGhostRecipes.markStale();
    }

    /**
     * F14: leaving the world/server. The ghost snapshot is server-authoritative, so it must not
     * survive into the next world — a different server would otherwise show the previous server's
     * removed recipes for as long as it takes its own sync to arrive.
     *
     * <p>Deliberately not tied to {@code onRuntimeUnavailable}: a resource reload tears down the
     * JEI runtime in the middle of a session, and dropping the snapshot there is what broke
     * {@code /reload}.</p>
     */
    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientGhostRecipes.reset();

        // 可见性规则集同样是服务端权威（R04）：只清快照不重算的话，上一台服的规则会一直挂在
        // JEI 上，直到下次登录的快照到达 —— 这段空窗期切服、开单机都会套旧规则。
        // 顺序：先 receiveVisibilitySync(null) 回落到盘上规则，再走客户端现有重载入口重新应用
        // （reload() 内部还会自己 load() 一次盘上配置，无害）。
        JeiVisibilityConfig.receiveVisibilitySync(null);
        try {
            JeiVisibilityManager.reload();
        } catch (RuntimeException e) {
            // 退服瞬间 runtime 可能正在释放：reload() 自己已判空，这里只兜 JEI 侧抛出的异常，
            // 绝不能让退服流程崩掉。
            JeiCommandsMod.LOGGER.warn("[JeiVisibility] 退服重算可见性失败（运行时可能已释放）：{}", e.toString());
        }
        JeiCommandsMod.LOGGER.info("[JeiVisibility] visibility snapshot cleared + reapplied on logout");

        // 药水效果的禁用集同样是服务端权威：退服后必须丢掉远端快照，否则先连 A 服禁掉的
        // 效果会在单机里继续被隐藏/禁用（跨服污染单机，0003）。
        // 批量化：逐条 refresh 会各自重建整页列表，N 个禁用 id = N 次整页重建，退服瞬间会卡；
        // 这里只保留「逐条增删 JEI 摄取物」，页在最后统一重建一次。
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
