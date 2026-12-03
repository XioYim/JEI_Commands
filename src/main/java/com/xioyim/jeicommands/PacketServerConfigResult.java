package com.xioyim.jeicommands;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * S2C（Phase 4 配置 UI）：
 * <ul>
 *   <li>INITIAL —— 请求的权威配置当前值（json），客户端填工作副本；</li>
 *   <li>SUCCESS —— 保存成功 + 权威快照（json），客户端提示并刷新副本；</li>
 *   <li>FAILURE —— 权限不足 / 保存被拒（messageKey 走 lang）。</li>
 * </ul>
 * 客户端交给当前打开的 {@link ConfigScreen}（open 时若已关屏则静默丢弃——配置变化
 * 会经广播路径来到，界面只是入口）。
 */
public class PacketServerConfigResult implements CustomPacketPayload {

    public static final Type<PacketServerConfigResult> TYPE =
            new Type<>(JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "server_config_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PacketServerConfigResult> STREAM_CODEC =
            StreamCodec.of((buf, pkt) -> encode(pkt, buf), PacketServerConfigResult::decode);

    @Override
    public Type<PacketServerConfigResult> type() {
        return TYPE;
    }

    public enum Result { INITIAL, SUCCESS, FAILURE }

    private final ServerConfigType type;
    private final Result result;
    private final String json;
    private final String messageKey;

    private PacketServerConfigResult(ServerConfigType type, Result result, String json, String messageKey) {
        this.type = type;
        this.result = result;
        this.json = json;
        this.messageKey = messageKey;
    }

    public static PacketServerConfigResult initial(ServerConfigType type, String json) {
        return new PacketServerConfigResult(type, Result.INITIAL, json, "");
    }

    public static PacketServerConfigResult success(ServerConfigType type, String json) {
        return new PacketServerConfigResult(type, Result.SUCCESS, json, "jei_commands.config.ss.saved");
    }

    public static PacketServerConfigResult failure(ServerConfigType type, String messageKey) {
        return new PacketServerConfigResult(type, Result.FAILURE, "", messageKey);
    }

    public static void encode(PacketServerConfigResult msg, RegistryFriendlyByteBuf buf) {
        buf.writeByte(msg.type.ordinal());
        buf.writeByte(msg.result.ordinal());
        buf.writeUtf(msg.json, PacketSaveServerConfig.MAX_JSON_LENGTH);
        buf.writeUtf(msg.messageKey);
    }

    public static PacketServerConfigResult decode(RegistryFriendlyByteBuf buf) {
        ServerConfigType type = ServerConfigType.byId(buf.readByte());
        if (type == null) type = ServerConfigType.FUEL_BURN_TIMES; // 兜底（失败回执也要求带 type）
        int resultId = buf.readUnsignedByte();
        if (resultId >= Result.values().length) throw new DecoderException("Unknown config result");
        Result result = Result.values()[resultId];
        String json = buf.readUtf(PacketSaveServerConfig.MAX_JSON_LENGTH);
        String messageKey = buf.readUtf();
        return new PacketServerConfigResult(type, result, json, messageKey);
    }

    public static void handle(PacketServerConfigResult pkt, IPayloadContext ctx) {
        if (FMLEnvironment.dist != Dist.CLIENT) return;
        ctx.enqueueWork(() -> ClientHandler.handle(pkt));
    }

    private static final class ClientHandler {
        private static void handle(PacketServerConfigResult pkt) {
            TestLogConfig.log("S2C config result — type={}, result={}", pkt.type, pkt.result);
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc.screen instanceof ConfigScreen screen) {
                switch (pkt.result) {
                    case INITIAL -> screen.onServerConfigInitial(pkt.type, pkt.json);
                    case SUCCESS -> screen.onServerConfigSaved(pkt.type, pkt.json);
                    case FAILURE -> screen.onServerConfigFailed(pkt.type,
                            net.minecraft.network.chat.Component.translatable(pkt.messageKey));
                }
            }
        }
    }

    public ServerConfigType getType() {
        return type;
    }
}