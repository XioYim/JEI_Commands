package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * S2C: server pushes its authoritative burn-time overrides to clients.
 * Clients keep them as a display-only snapshot (tooltip/export); the actual furnace
 * behaviour always runs server-side in CustomBurnTimeHandler.
 */
public class PacketFuelSync {

    private final Map<String, Integer> burnTimes;

    public PacketFuelSync(Map<String, Integer> burnTimes) {
        this.burnTimes = burnTimes;
    }

    public static void encode(PacketFuelSync pkt, FriendlyByteBuf buf) {
        buf.writeMap(pkt.burnTimes, FriendlyByteBuf::writeUtf, FriendlyByteBuf::writeInt);
    }

    public static PacketFuelSync decode(FriendlyByteBuf buf) {
        return new PacketFuelSync(buf.readMap(HashMap::new, FriendlyByteBuf::readUtf, FriendlyByteBuf::readInt));
    }

    public static void handle(PacketFuelSync pkt, Supplier<NetworkEvent.Context> ctx) {
        // S2C: never run on a server-bound receive (registration direction already blocks it).
        if (Network.discardIfNotClientBound(ctx.get(), "PacketFuelSync")) {
            ctx.get().setPacketHandled(true);
            return;
        }
        // The server-value snapshot is display-only and exists solely for client tooltips;
        // gate it client-side for consistency with the other S2C packets.
        ctx.get().enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                    TestLogConfig.log("S2C fuel sync received — entries={}", pkt.burnTimes.size());
                    JeiBurnTimeConfig.receiveFuelSync(pkt.burnTimes);
                    // JEI has usually already baked its fuel page by the time this arrives
                    // (recipe packet precedes PlayerLoggedInEvent). Rebuild the affected entries
                    // now if the runtime is up; otherwise onRuntimeAvailable will do it.
                    var rt = JeiCommandsPlugin.runtime;
                    if (rt != null) {
                        JeiFuelOverrideManager.apply(rt);
                        JeiFuelHideManager.apply(rt);
                    }
                }));
        ctx.get().setPacketHandled(true);
    }

    public Map<String, Integer> getBurnTimes() {
        return burnTimes;
    }
}
