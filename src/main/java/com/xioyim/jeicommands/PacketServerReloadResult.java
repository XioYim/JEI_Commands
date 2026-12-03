package com.xioyim.jeicommands;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** S2C: result counts of the server half of {@code /jeireload}, merged into one client chat message. */
public class PacketServerReloadResult implements CustomPacketPayload {

    public static final Type<PacketServerReloadResult> TYPE =
            new Type<>(JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "server_reload_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PacketServerReloadResult> STREAM_CODEC =
            StreamCodec.of((buf, pkt) -> encode(pkt, buf), PacketServerReloadResult::decode);

    @Override
    public Type<PacketServerReloadResult> type() {
        return TYPE;
    }

    private final int ruleCount;
    private final int disabledEffectCount;
    private final int fuelCount;

    public PacketServerReloadResult(int ruleCount, int disabledEffectCount, int fuelCount) {
        this.ruleCount = ruleCount;
        this.disabledEffectCount = disabledEffectCount;
        this.fuelCount = fuelCount;
    }

    public static void encode(PacketServerReloadResult pkt, RegistryFriendlyByteBuf buf) {
        buf.writeVarInt(pkt.ruleCount);
        buf.writeVarInt(pkt.disabledEffectCount);
        buf.writeVarInt(pkt.fuelCount);
    }

    public static PacketServerReloadResult decode(RegistryFriendlyByteBuf buf) {
        return new PacketServerReloadResult(buf.readVarInt(), buf.readVarInt(), buf.readVarInt());
    }

    public static void handle(PacketServerReloadResult pkt, IPayloadContext ctx) {
        if (FMLEnvironment.dist != Dist.CLIENT) return;
        ctx.enqueueWork(() -> ClientHandler.handle(pkt));
    }

    private static final class ClientHandler {
        private static void handle(PacketServerReloadResult pkt) {
            TestLogConfig.log("S2C reload result — rules={}, disabledEffects={}, burnTimes={}",
                    pkt.ruleCount, pkt.disabledEffectCount, pkt.fuelCount);
            JeiVisibilityCommand.onServerReloadAck(pkt.ruleCount, pkt.disabledEffectCount, pkt.fuelCount);
        }
    }
}
