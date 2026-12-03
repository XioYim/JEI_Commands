package com.xioyim.jeicommands;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * C2S（Phase 4 配置 UI）：保存某类服务端权威配置（op 权限 2）。
 * 服务端校验 + normalize + 落盘 + 广播全服（现有快照包），成功回权威快照、失败回错误键。
 *
 * <p><b>落盘失败必须回失败</b>（JEIC-BUG-0007）：三个分支都"先写盘、成功才提交内存 / 广播"，
 * 写盘异常统一走 {@link SaveFailedException} / {@link java.io.UncheckedIOException} →
 * {@code jei_commands.config.ss.save_failed}，绝不回 {@code success} —— 否则用户看到"已保存"，
 * 重启后配置全丢。
 */
public class PacketSaveServerConfig implements CustomPacketPayload {

    public static final Type<PacketSaveServerConfig> TYPE =
            new Type<>(JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "save_server_config"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PacketSaveServerConfig> STREAM_CODEC =
            StreamCodec.of((buf, pkt) -> encode(pkt, buf), PacketSaveServerConfig::decode);

    @Override
    public Type<PacketSaveServerConfig> type() {
        return TYPE;
    }

    public static final int MAX_JSON_LENGTH = 262_144; // 提升以容纳可见性规则集

    /** 落盘失败：直接跳出 switch 体，走统一的"保存失败"回执（不广播、不回成功）。 */
    private static final class SaveFailedException extends RuntimeException {
        SaveFailedException(String detail) {
            super(detail);
        }
    }

    private final ServerConfigType type;
    private final String json;

    public PacketSaveServerConfig(ServerConfigType type, String json) {
        this.type = type;
        this.json = json;
    }

    public static void encode(PacketSaveServerConfig msg, RegistryFriendlyByteBuf buf) {
        buf.writeByte(msg.type.ordinal());
        buf.writeUtf(msg.json, MAX_JSON_LENGTH);
    }

    public static PacketSaveServerConfig decode(RegistryFriendlyByteBuf buf) {
        ServerConfigType type = ServerConfigType.byId(buf.readByte());
        if (type == null) throw new DecoderException("Unknown server config type");
        return new PacketSaveServerConfig(type, buf.readUtf(MAX_JSON_LENGTH));
    }

    public static void handle(PacketSaveServerConfig msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            ServerPlayer player = (ServerPlayer) ctx.player();
            if (!player.hasPermissions(2)) {
                TestLogConfig.log("C2S save rejected — no permission: type={}, player={}",
                        msg.type, player.getGameProfile().getName());
                Network.sendServerConfigToPlayer(player,
                        PacketServerConfigResult.failure(msg.type, "jei_commands.config.ss.no_permission"));
                return;
            }
            try {
                String authoritative;
                switch (msg.type) {
                    case FUEL_BURN_TIMES -> {
                        Map<String, Integer> map = ServerConfigPayloads.fuelFromJson(msg.json);
                        if (map == null) throw new IllegalArgumentException("bad fuel payload");
                        // 先落盘：false = 写盘失败，内存也仍是旧值 → 直接失败，不广播、不回成功。
                        if (!JeiBurnTimeConfig.setBurnTimes(map)) {
                            throw new SaveFailedException("burn times write failed");
                        }
                        Network.broadcastFuelSync(new PacketFuelSync(JeiBurnTimeConfig.getBurnTimeSnapshot()));
                        authoritative = ServerConfigPayloads.fuelToJson();
                    }
                    case JEED_DISABLED -> {
                        Set<String> set = ServerConfigPayloads.disabledFromJson(msg.json);
                        if (set == null) throw new IllegalArgumentException("bad disabled payload");
                        if (!JeedEffectConfig.setDisabledAll(set)) { // 自带清洗（blank 丢弃）
                            throw new SaveFailedException("disabled-effect set write failed");
                        }
                        Network.broadcastEffectSync(new PacketEffectDisableSync(JeedEffectConfig.getDisabledSnapshot()));
                        authoritative = ServerConfigPayloads.disabledToJson();
                    }
                    case VISIBILITY_RULES -> {
                        List<JeiVisibilityConfig.RuleView> views = ServerConfigPayloads.visibilityFromJson(msg.json);
                        if (views == null) throw new IllegalArgumentException("bad visibility payload");
                        // saveRules 自带清洗（空集删全部会抛，即拒绝）。**必须用它的返回值**来回执 / 广播：
                        // 服务端不能读 getRuleViews()——单机里客户端与服务端同 JVM，那里会拿到客户端的旧快照（e50）。
                        // 写盘 IO 失败会抛 UncheckedIOException（不是 IllegalArgumentException），由下面的
                        // 专用 catch 转成"保存失败"，不会和"配置无效"混在一起。
                        List<JeiVisibilityConfig.RuleView> saved = JeiVisibilityConfig.saveRules(views);
                        String snapshot = ServerConfigPayloads.visibilityToJson(saved);
                        Network.broadcastVisibilitySync(new PacketVisibilitySync(snapshot));
                        authoritative = snapshot;
                    }
                    default -> throw new IllegalArgumentException("unknown type");
                }
                TestLogConfig.log("C2S save applied — type={}, player={}", msg.type, player.getGameProfile().getName());
                Network.sendServerConfigToPlayer(player, PacketServerConfigResult.success(msg.type, authoritative));
            } catch (SaveFailedException | java.io.UncheckedIOException e) {
                // 磁盘写失败：什么都没提交（setter 内部先写盘后改内存），所以不广播、不回成功。
                TestLogConfig.log("C2S save FAILED (disk) — type={}, player={}, error={}",
                        msg.type, player.getGameProfile().getName(), e.getMessage());
                JeiCommandsMod.LOGGER.warn("[JeiServerConfig] Failed to persist {} requested by {}: {}",
                        msg.type, player.getGameProfile().getName(), e.getMessage());
                Network.sendServerConfigToPlayer(player,
                        PacketServerConfigResult.failure(msg.type, "jei_commands.config.ss.save_failed"));
            } catch (Exception e) {
                TestLogConfig.log("C2S save rejected — type={}, player={}, error={}",
                        msg.type, player.getGameProfile().getName(), e.getMessage());
                JeiCommandsMod.LOGGER.warn("[JeiServerConfig] Rejected config update from {}: {}",
                        player.getGameProfile().getName(), e.getMessage());
                Network.sendServerConfigToPlayer(player,
                        PacketServerConfigResult.failure(msg.type, "jei_commands.config.ss.invalid"));
            }
        });
    }

    public ServerConfigType getType() {
        return type;
    }

    public String getJson() {
        return json;
    }
}