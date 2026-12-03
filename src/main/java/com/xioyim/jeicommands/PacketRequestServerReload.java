package com.xioyim.jeicommands;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * C2S, empty: the client asks the server to run its half of {@code /jeireload}.
 * Players below permission level 2 are silently ignored (no reply, no log); the client falls back
 * to its local-only message after a timeout.
 */
public class PacketRequestServerReload implements CustomPacketPayload {

    public static final Type<PacketRequestServerReload> TYPE =
            new Type<>(JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "request_server_reload"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PacketRequestServerReload> STREAM_CODEC =
            StreamCodec.of((buf, pkt) -> encode(pkt, buf), PacketRequestServerReload::decode);

    @Override
    public Type<PacketRequestServerReload> type() {
        return TYPE;
    }

    public PacketRequestServerReload() {}

    public static void encode(PacketRequestServerReload pkt, RegistryFriendlyByteBuf buf) {}

    public static PacketRequestServerReload decode(RegistryFriendlyByteBuf buf) {
        return new PacketRequestServerReload();
    }

    public static void handle(PacketRequestServerReload pkt, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            ServerPlayer sender = (ServerPlayer) ctx.player();
            if (!sender.hasPermissions(2)) {
                TestLogConfig.log("C2S reload request rejected — no permission: player={}",
                        sender.getGameProfile().getName());
                return;
            }
            TestLogConfig.log("C2S reload request — player={}", sender.getGameProfile().getName());
            var server = sender.getServer();
            var result = ServerCommandHandler.performServerReload(server);
            Network.sendReloadResultToPlayer(sender, new PacketServerReloadResult(
                    result.ruleCount(), result.disabledEffectCount(), result.fuelCount()));
        });
    }
}
