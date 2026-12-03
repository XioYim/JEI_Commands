package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** S2C: result counts of the server half of {@code /jeireload}, merged into one client chat message. */
public class PacketServerReloadResult {

    private final int ruleCount;
    private final int disabledEffectCount;
    private final int fuelCount;

    public PacketServerReloadResult(int ruleCount, int disabledEffectCount, int fuelCount) {
        this.ruleCount = ruleCount;
        this.disabledEffectCount = disabledEffectCount;
        this.fuelCount = fuelCount;
    }

    public static void encode(PacketServerReloadResult pkt, FriendlyByteBuf buf) {
        buf.writeVarInt(pkt.ruleCount);
        buf.writeVarInt(pkt.disabledEffectCount);
        buf.writeVarInt(pkt.fuelCount);
    }

    public static PacketServerReloadResult decode(FriendlyByteBuf buf) {
        return new PacketServerReloadResult(buf.readVarInt(), buf.readVarInt(), buf.readVarInt());
    }

    public static void handle(PacketServerReloadResult pkt, Supplier<NetworkEvent.Context> ctx) {
        // S2C: never run on a server-bound receive (registration direction already blocks it).
        if (Network.discardIfNotClientBound(ctx.get(), "PacketServerReloadResult")) {
            ctx.get().setPacketHandled(true);
            return;
        }
        ctx.get().enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                    TestLogConfig.log("S2C reload result — rules={}, disabledEffects={}, burnTimes={}",
                            pkt.ruleCount, pkt.disabledEffectCount, pkt.fuelCount);
                    JeiVisibilityCommand.onServerReloadAck(pkt.ruleCount, pkt.disabledEffectCount, pkt.fuelCount);
                }));
        ctx.get().setPacketHandled(true);
    }
}
