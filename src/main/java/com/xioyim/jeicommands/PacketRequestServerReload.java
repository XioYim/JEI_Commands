package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * C2S, empty: the client asks the server to run its half of {@code /jeireload}.
 * Players below permission level 2 are silently ignored (no reply, no log); the client falls back
 * to its local-only message after a timeout.
 */
public class PacketRequestServerReload {

    public PacketRequestServerReload() {}

    public static void encode(PacketRequestServerReload pkt, FriendlyByteBuf buf) {}

    public static PacketRequestServerReload decode(FriendlyByteBuf buf) {
        return new PacketRequestServerReload();
    }

    public static void handle(PacketRequestServerReload pkt, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            var sender = ctx.get().getSender();
            if (sender == null || !sender.hasPermissions(2)) {
                TestLogConfig.log("C2S reload request rejected — no permission: player={}",
                        sender == null ? "null" : sender.getGameProfile().getName());
                return;
            }
            TestLogConfig.log("C2S reload request — player={}", sender.getGameProfile().getName());
            var server = sender.getServer();
            var result = ServerCommandHandler.performServerReload(server);
            Network.sendReloadResultToPlayer(sender, new PacketServerReloadResult(
                    result.ruleCount(), result.disabledEffectCount(), result.fuelCount()));
        });
        ctx.get().setPacketHandled(true);
    }
}
