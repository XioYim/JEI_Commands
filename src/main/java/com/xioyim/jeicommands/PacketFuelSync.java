package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.HashMap;
import java.util.Map;

/**
 * S2C: server pushes its authoritative burn-time overrides to clients.
 * Clients keep them as a display-only snapshot (tooltip/export); the actual furnace
 * behaviour always runs server-side in CustomBurnTimeHandler.
 */
public class PacketFuelSync implements CustomPacketPayload {

    public static final Type<PacketFuelSync> TYPE =
            new Type<>(JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "fuel_sync"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PacketFuelSync> STREAM_CODEC =
            StreamCodec.of((buf, pkt) -> encode(pkt, buf), PacketFuelSync::decode);

    @Override
    public Type<PacketFuelSync> type() {
        return TYPE;
    }

    private final Map<String, Integer> burnTimes;

    public PacketFuelSync(Map<String, Integer> burnTimes) {
        this.burnTimes = burnTimes;
    }

    public static void encode(PacketFuelSync pkt, RegistryFriendlyByteBuf buf) {
        buf.writeMap(pkt.burnTimes, FriendlyByteBuf::writeUtf, FriendlyByteBuf::writeInt);
    }

    public static PacketFuelSync decode(RegistryFriendlyByteBuf buf) {
        return new PacketFuelSync(buf.readMap(HashMap::new, FriendlyByteBuf::readUtf, FriendlyByteBuf::readInt));
    }

    public static void handle(PacketFuelSync pkt, IPayloadContext ctx) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ctx.enqueueWork(() -> ClientHandler.apply(pkt));
        }
    }

    private static final class ClientHandler {
        private static void apply(PacketFuelSync pkt) {
            TestLogConfig.log("S2C fuel sync received — entries={}", pkt.burnTimes.size());
            JeiBurnTimeConfig.receiveFuelSync(pkt.burnTimes);
            // JEI may have baked its fuel page before this packet arrives. The runtime
            // callback will rebuild it later if no runtime is available yet.
            var rt = JeiCommandsPlugin.runtime;
            if (rt != null) {
                JeiFuelOverrideManager.apply(rt);
                JeiFuelHideManager.apply(rt);
            }
        }
    }

    public Map<String, Integer> getBurnTimes() {
        return burnTimes;
    }
}
