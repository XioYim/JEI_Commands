package com.xioyim.jeicommands;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * C2S（Phase 4 配置 UI）：请求某类服务端权威配置的当前值（op 权限 2）。
 * 服务端回 {@link PacketServerConfigResult#initial} 或权限失败回执。
 */
public class PacketRequestServerConfig implements CustomPacketPayload {

    public static final Type<PacketRequestServerConfig> TYPE =
            new Type<>(JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "request_server_config"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PacketRequestServerConfig> STREAM_CODEC =
            StreamCodec.of((buf, pkt) -> encode(pkt, buf), PacketRequestServerConfig::decode);

    private final ServerConfigType type;

    @Override
    public Type<PacketRequestServerConfig> type() {
        return TYPE;
    }

    public PacketRequestServerConfig(ServerConfigType type) {
        this.type = type;
    }

    public static void encode(PacketRequestServerConfig msg, RegistryFriendlyByteBuf buf) {
        buf.writeByte(msg.type.ordinal());
    }

    public static PacketRequestServerConfig decode(RegistryFriendlyByteBuf buf) {
        ServerConfigType type = ServerConfigType.byId(buf.readByte());
        if (type == null) throw new DecoderException("Unknown server config type");
        return new PacketRequestServerConfig(type);
    }

    public static void handle(PacketRequestServerConfig msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            ServerPlayer player = (ServerPlayer) ctx.player();
            if (!player.hasPermissions(2)) {
                TestLogConfig.log("C2S config request rejected — no permission: type={}, player={}",
                        msg.type, player.getGameProfile().getName());
                // 与 /jeedeffect remove|restore 同一权限线（T5）；失败也回执，界面显示原因
                Network.sendServerConfigToPlayer(player,
                        PacketServerConfigResult.failure(msg.type, "jei_commands.config.ss.no_permission"));
                return;
            }
            TestLogConfig.log("C2S config request — type={}, player={}",
                    msg.type, player.getGameProfile().getName());
            String json = switch (msg.type) {
                case FUEL_BURN_TIMES   -> ServerConfigPayloads.fuelToJson();
                case JEED_DISABLED     -> ServerConfigPayloads.disabledToJson();
                // 服务端读盘上的规则（getDiskRuleViews），别读 getRuleViews——单机会拿到客户端的旧快照（e50）
                case VISIBILITY_RULES  -> ServerConfigPayloads.visibilityToJson(JeiVisibilityConfig.getDiskRuleViews());
            };
            Network.sendServerConfigToPlayer(player, PacketServerConfigResult.initial(msg.type, json));
        });
    }
}