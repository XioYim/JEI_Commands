package com.xioyim.jeicommands;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.function.Supplier;

public final class Network {

    private Network() {}

    /**
     * 安全发送：单个玩家发不出去，不能把整个服务端拖下水。
     *
     * <p>NeoForge 的 {@code NetworkRegistry.checkPacket} 在连接的 payload 协商列表里找不到
     * 目标 payload 时会抛 {@link UnsupportedOperationException}（"Payload X may not be sent to
     * the client!"）。这个异常如果从广播路径冒泡到 {@code ServerTickEvent}，<b>整个专服 tick
     * 循环会崩</b>——不是掉一个玩家的连接，是全服挂掉。</p>
     *
     * <p>什么时候会发生：① 客户端连上来时没带本 mod（协商列表为空）；② 玩家正在断线、
     * 连接已关闭但人还在玩家列表里；③ GameTest 的 mock 玩家（假连接，从没走过握手）。
     * 三种都不是「这个 mod 崩了」，但都不该让整台服务器陪葬。</p>
     *
     * <p>所以这里统一兜住：发送失败只记一条 warn，不往上抛。</p>
     */
    private static void safeSend(ServerPlayer player, Supplier<Runnable> send, String what) {
        try {
            send.get().run();
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.warn("[Network] could not send {} to {} — {}",
                    what, player.getGameProfile().getName(), e.toString());
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        // "1" → "2": F14 backport — added PacketGhostSync (S2C removed-recipe snapshot),
        // PacketGhostAction (C2S remove/restore) and PacketGhostReload (C2S datapack reload).
        PayloadRegistrar registrar = event.registrar("2");
        registrar.playToClient(PacketOpenJei.TYPE, PacketOpenJei.STREAM_CODEC, PacketOpenJei::handle);
        registrar.playToClient(PacketTagSync.TYPE, PacketTagSync.STREAM_CODEC, PacketTagSync::handle);
        registrar.playToClient(PacketEffectDisableSync.TYPE, PacketEffectDisableSync.STREAM_CODEC, PacketEffectDisableSync::handle);
        registrar.playToClient(PacketFuelSync.TYPE, PacketFuelSync.STREAM_CODEC, PacketFuelSync::handle);
        registrar.playToServer(PacketRequestServerReload.TYPE, PacketRequestServerReload.STREAM_CODEC, PacketRequestServerReload::handle);
        registrar.playToClient(PacketServerReloadResult.TYPE, PacketServerReloadResult.STREAM_CODEC, PacketServerReloadResult::handle);
        registrar.playToServer(PacketRequestServerConfig.TYPE, PacketRequestServerConfig.STREAM_CODEC, PacketRequestServerConfig::handle);
        registrar.playToServer(PacketSaveServerConfig.TYPE, PacketSaveServerConfig.STREAM_CODEC, PacketSaveServerConfig::handle);
        registrar.playToClient(PacketServerConfigResult.TYPE, PacketServerConfigResult.STREAM_CODEC, PacketServerConfigResult::handle);
        registrar.playToClient(PacketVisibilitySync.TYPE, PacketVisibilitySync.STREAM_CODEC, PacketVisibilitySync::handle);
        registrar.playToServer(PacketEffectAdminAction.TYPE, PacketEffectAdminAction.STREAM_CODEC, PacketEffectAdminAction::handle);
        registrar.playToClient(PacketGhostSync.TYPE, PacketGhostSync.STREAM_CODEC, PacketGhostSync::handle);
        registrar.playToServer(PacketGhostAction.TYPE, PacketGhostAction.STREAM_CODEC, PacketGhostAction::handle);
        registrar.playToServer(PacketGhostReload.TYPE, PacketGhostReload.STREAM_CODEC, PacketGhostReload::handle);
        TestLogConfig.log("network registered — protocol=2, payloads=14");
    }

    public static void sendReloadRequestToServer() {
        PacketDistributor.sendToServer(new PacketRequestServerReload());
    }

    public static void sendReloadResultToPlayer(ServerPlayer player, PacketServerReloadResult pkt) {
        safeSend(player, () -> () -> PacketDistributor.sendToPlayer(player, pkt), "reload result");
    }

    public static void sendToPlayer(ServerPlayer player, PacketOpenJei pkt) {
        safeSend(player, () -> () -> PacketDistributor.sendToPlayer(player, pkt), "open jei");
    }

    public static void sendTagSyncToPlayer(ServerPlayer player, PacketTagSync pkt) {
        safeSend(player, () -> () -> PacketDistributor.sendToPlayer(player, pkt), "tag sync");
    }

    public static void sendEffectSyncToPlayer(ServerPlayer player, PacketEffectDisableSync pkt) {
        safeSend(player, () -> () -> PacketDistributor.sendToPlayer(player, pkt), "effect sync");
    }

    /** F14: 把「已移除配方」全量快照推给某个客户端（每人的 canManage 不同，所以逐个发）。 */
    public static void sendGhostSyncToPlayer(ServerPlayer player, PacketGhostSync pkt) {
        safeSend(player, () -> () -> PacketDistributor.sendToPlayer(player, pkt), "ghost sync");
    }

    /** F14: 客户端请求移除 / 恢复一条配方（服务端复查权限并读实时 RecipeManager）。 */
    public static void sendGhostActionToServer(PacketGhostAction pkt) {
        PacketDistributor.sendToServer(pkt);
    }

    /** F14: 客户端请求整包 reload，真正让 KubeJS 的 event.remove 跑起来。 */
    public static void sendGhostReloadToServer() {
        PacketDistributor.sendToServer(new PacketGhostReload());
    }

    public static void broadcastEffectSync(PacketEffectDisableSync pkt) {
        for (ServerPlayer player : allPlayers()) {
            safeSend(player, () -> () -> PacketDistributor.sendToPlayer(player, pkt), "effect sync broadcast");
        }
    }

    /** 「药水效果」页三态按钮 → 服务端：置禁用 / 恢复（服务端复查权限）。 */
    public static void sendEffectAdminAction(String effectId, boolean disabled) {
        PacketDistributor.sendToServer(new PacketEffectAdminAction(effectId, disabled));
    }

    public static void sendFuelSyncToPlayer(ServerPlayer player, PacketFuelSync pkt) {
        safeSend(player, () -> () -> PacketDistributor.sendToPlayer(player, pkt), "fuel sync");
    }

    public static void broadcastFuelSync(PacketFuelSync pkt) {
        for (ServerPlayer player : allPlayers()) {
            safeSend(player, () -> () -> PacketDistributor.sendToPlayer(player, pkt), "fuel sync broadcast");
        }
    }

    public static void sendServerConfigToPlayer(ServerPlayer player, PacketServerConfigResult pkt) {
        safeSend(player, () -> () -> PacketDistributor.sendToPlayer(player, pkt), "server config");
    }

    public static void sendVisibilitySyncToPlayer(ServerPlayer player, PacketVisibilitySync pkt) {
        safeSend(player, () -> () -> PacketDistributor.sendToPlayer(player, pkt), "visibility sync");
    }

    public static void broadcastVisibilitySync(PacketVisibilitySync pkt) {
        for (ServerPlayer player : allPlayers()) {
            safeSend(player, () -> () -> PacketDistributor.sendToPlayer(player, pkt), "visibility sync broadcast");
        }
    }

    /** 当前在线玩家（广播的发送目标）。包一层 try 是为了防止玩家列表在遍历时被并发改动。 */
    private static java.util.List<ServerPlayer> allPlayers() {
        var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null) return java.util.List.of();
        try {
            return new java.util.ArrayList<>(server.getPlayerList().getPlayers());
        } catch (Exception e) {
            return java.util.List.of();
        }
    }
}
