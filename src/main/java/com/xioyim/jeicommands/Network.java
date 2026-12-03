package com.xioyim.jeicommands;

import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;
import java.util.Set;

/**
 * Registers the server→client network channel used to forward JEI open-GUI
 * requests to the executing player's client.
 *
 * Commands are registered server-side (so tellraw / execute at @a run work),
 * but JEI lives on the client. This channel bridges the gap: the server handler
 * sends a {@link PacketOpenJei} to the target player; the client receives it and
 * calls the JEI API.
 */
public class Network {

    // Bump whenever a packet's wire format changes. Both accept-predicates below are a strict
    // equals, so a mismatched version is refused at handshake with a clear message — far better
    // than letting an old client connect and then fail inside decode().
    //   "1" → "2": PacketTagSync gained the scoreboard score map.
    //   "2" → "3": PacketEffectDisableSync gained the optional changedId/changedTo delta.
    //   "3" → "4": added PacketRequestServerReload (C2S) + PacketServerReloadResult (S2C) for the merged /jeireload.
    //   "4" → "5": added PacketRequestServerConfig / PacketSaveServerConfig / PacketServerConfigResult
    //              (Phase 4 server-authoritative config UI; new ServerConfigType member is also a wire change).
    //   "5" → "6": added ServerConfigType.VISIBILITY_RULES + PacketVisibilitySync; raised the
    //              server-config json cap 32 KB → 256 KB for the visibility rule set.
    //   "6" → "7": added PacketGhostSync (S2C removed-recipe snapshot for the recipe-removal button).
    //   "7" → "8": PacketGhostSync entries gained the serializer id (the recipe type is not enough:
    //              minecraft:crafting is served by both crafting_shaped and crafting_shapeless).
    //   "8" → "9": PacketGhostSync gained the per-player manage flag; added PacketGhostAction (C2S
    //              remove/restore) for the per-recipe button.
    //   "9" → "10": added PacketGhostReload (C2S) — the per-recipe button's right click applies
    //               the removal queue with a datapack reload.
    //   "10" → "11": added PacketEffectAdminAction (C2S) — the potion-effect page's three-state
    //               button requests server-authoritative disable/restore.
    //   "11" → "12": PacketEffectDisableSync gained the per-player canManage byte (0 = unchanged,
    //               1 = false, 2 = true) so the effect page knows it may draw the button even
    //               when the client cannot derive its own op level.
    private static final String PROTOCOL = "12";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "main"),
            () -> PROTOCOL,
            PROTOCOL::equals,
            PROTOCOL::equals);

    /**
     * Call once during mod init to register all packet types.
     *
     * <p>Every payload carries an explicit {@link NetworkDirection} (the 6-arg
     * {@code registerMessage} overload). Forge stores it per handler and
     * {@code IndexedMessageCodec#consume} calls {@code NetworkHooks.validatePacketDirection}
     * <b>before</b> decoding — a payload arriving from the wrong side makes Forge
     * {@code Connection#disconnect("Illegal packet received, terminating connection")} and throw,
     * so a reversed packet never reaches {@code handle()}. That direction is registration metadata,
     * not wire data: ids and order are unchanged and {@link #PROTOCOL} stays as it is.
     *
     * <p>Direction was decided from the sender of each payload, not from its name:
     * <ul>
     *   <li>S2C (only ever produced by server code / {@code Network.send*ToPlayer} / broadcast;
     *       {@code handle} writes a client-side snapshot): 0 OpenJei, 1 TagSync,
     *       2 EffectDisableSync, 3 FuelSync, 5 ServerReloadResult, 8 ServerConfigResult,
     *       9 VisibilitySync, 10 GhostSync.</li>
     *   <li>C2S (only ever sent from {@code CHANNEL.sendToServer}; {@code handle} reads the static
     *       server state / {@code ctx.getSender()}): 4 RequestServerReload,
     *       6 RequestServerConfig, 7 SaveServerConfig, 11 GhostAction, 12 GhostReload,
     *       13 EffectAdminAction.</li>
     * </ul>
     */
    public static void register() {
        CHANNEL.registerMessage(
                0,
                PacketOpenJei.class,
                PacketOpenJei::encode,
                PacketOpenJei::decode,
                PacketOpenJei::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(
                1,
                PacketTagSync.class,
                PacketTagSync::encode,
                PacketTagSync::decode,
                PacketTagSync::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(
                2,
                PacketEffectDisableSync.class,
                PacketEffectDisableSync::encode,
                PacketEffectDisableSync::decode,
                PacketEffectDisableSync::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(
                3,
                PacketFuelSync.class,
                PacketFuelSync::encode,
                PacketFuelSync::decode,
                PacketFuelSync::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(
                4,
                PacketRequestServerReload.class,
                PacketRequestServerReload::encode,
                PacketRequestServerReload::decode,
                PacketRequestServerReload::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(
                5,
                PacketServerReloadResult.class,
                PacketServerReloadResult::encode,
                PacketServerReloadResult::decode,
                PacketServerReloadResult::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(
                6,
                PacketRequestServerConfig.class,
                PacketRequestServerConfig::encode,
                PacketRequestServerConfig::decode,
                PacketRequestServerConfig::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(
                7,
                PacketSaveServerConfig.class,
                PacketSaveServerConfig::encode,
                PacketSaveServerConfig::decode,
                PacketSaveServerConfig::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(
                8,
                PacketServerConfigResult.class,
                PacketServerConfigResult::encode,
                PacketServerConfigResult::decode,
                PacketServerConfigResult::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(
                9,
                PacketVisibilitySync.class,
                PacketVisibilitySync::encode,
                PacketVisibilitySync::decode,
                PacketVisibilitySync::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(
                10,
                PacketGhostSync.class,
                PacketGhostSync::encode,
                PacketGhostSync::decode,
                PacketGhostSync::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(
                11,
                PacketGhostAction.class,
                PacketGhostAction::encode,
                PacketGhostAction::decode,
                PacketGhostAction::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(
                12,
                PacketGhostReload.class,
                PacketGhostReload::encode,
                PacketGhostReload::decode,
                PacketGhostReload::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(
                13,
                PacketEffectAdminAction.class,
                PacketEffectAdminAction::encode,
                PacketEffectAdminAction::decode,
                PacketEffectAdminAction::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        TestLogConfig.log("network registered — protocol=" + PROTOCOL + ", payloads=14, directions bound");
    }

    /**
     * Second line of defence for S2C handlers: reject a payload whose <em>logical</em> receive
     * direction is not client-bound. The registration direction above already makes Forge
     * disconnect the sender before decode; this check exists so the handler stays safe on its own
     * terms (and stays meaningful if a future payload is registered without a direction).
     *
     * <p>Returns {@code true} when the packet was discarded — the caller must then
     * {@code setPacketHandled(true)} and return, without touching any static state.
     */
    public static boolean discardIfNotClientBound(NetworkEvent.Context ctx, String packetName) {
        if (ctx.getDirection() == NetworkDirection.PLAY_TO_CLIENT) return false;
        TestLogConfig.log("S2C packet {} discarded — unexpected receive direction {}",
                packetName, ctx.getDirection());
        return true;
    }

    /** Client → server: the potion-effect page's button requests disable/restore of one effect. */
    public static void sendEffectAdminAction(String effectId, boolean disabled) {
        CHANNEL.sendToServer(new PacketEffectAdminAction(effectId, disabled));
    }

    /** Client → server: ask the server to run its half of /jeireload. */
    public static void sendReloadRequestToServer() {
        CHANNEL.sendToServer(new PacketRequestServerReload());
    }

    /** Send the server-reload result counts to a single player's client. */
    public static void sendReloadResultToPlayer(ServerPlayer player, PacketServerReloadResult pkt) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), pkt);
    }

    /** Send a JEI-open packet to a single player's client. */
    public static void sendToPlayer(ServerPlayer player, PacketOpenJei pkt) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), pkt);
    }

    /** Send a tag-sync packet to a single player's client. */
    public static void sendTagSyncToPlayer(ServerPlayer player, PacketTagSync pkt) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), pkt);
    }

    /** Send an effect-disable snapshot to a single player's client. */
    public static void sendEffectSyncToPlayer(ServerPlayer player, PacketEffectDisableSync pkt) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), pkt);
    }

    /**
     * 把药水效果全量快照推给单个玩家，并带上「这个人能不能管」的判定。
     *
     * <p>权限只能在这里算：客户端拿不到自己的 op 等级（Forge 1.20.1 仅开 LAN 时才写入
     * LocalPlayer）。广播不能带这个值 —— 同一份包发给所有人，每人的答案不同（见
     * {@link PacketEffectDisableSync}）。判定口径与 {@link PacketEffectAdminAction} 服务端
     * 的复核一致：{@code hasPermissions(2)}。
     */
    public static void sendEffectSyncToPlayer(ServerPlayer player, Set<String> disabled) {
        sendEffectSyncToPlayer(player, new PacketEffectDisableSync(disabled, player.hasPermissions(2)));
    }

    /** Broadcast an effect-disable snapshot to all connected players. */
    public static void broadcastEffectSync(PacketEffectDisableSync pkt) {
        CHANNEL.send(PacketDistributor.ALL.noArg(), pkt);
    }

    /** Send a fuel-value snapshot to a single player's client. */
    public static void sendFuelSyncToPlayer(ServerPlayer player, PacketFuelSync pkt) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), pkt);
    }

    /** Broadcast a fuel-value snapshot to all connected players. */
    public static void broadcastFuelSync(PacketFuelSync pkt) {
        CHANNEL.send(PacketDistributor.ALL.noArg(), pkt);
    }

    /** Send a server-config result (initial/success/failure) to a single player's client. */
    public static void sendServerConfigToPlayer(ServerPlayer player, PacketServerConfigResult pkt) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), pkt);
    }

    /** Send the visibility rule-set snapshot to a single player's client (login sync). */
    public static void sendVisibilitySyncToPlayer(ServerPlayer player, PacketVisibilitySync pkt) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), pkt);
    }

    /** Send the removed-recipe snapshot to a single player's client (login sync). */
    public static void sendGhostSyncToPlayer(ServerPlayer player, PacketGhostSync pkt) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), pkt);
    }

    /** Client → server: per-recipe button clicked (remove or restore). */
    public static void sendGhostActionToServer(PacketGhostAction pkt) {
        CHANNEL.sendToServer(pkt);
    }

    /** Client → server: right click on the per-recipe button — apply the queue by reloading. */
    public static void sendGhostReloadToServer() {
        CHANNEL.sendToServer(new PacketGhostReload());
    }

    /** Broadcast the visibility rule-set snapshot to all connected players. */
    public static void broadcastVisibilitySync(PacketVisibilitySync pkt) {
        CHANNEL.send(PacketDistributor.ALL.noArg(), pkt);
    }
}
