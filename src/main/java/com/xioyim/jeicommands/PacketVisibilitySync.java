package com.xioyim.jeicommands;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.List;

/**
 * S2C: 服务端把自己权威的可见性规则集（json）推给客户端。
 * 客户端存为只读快照（JEI 显示按它藏/显），玩法权威（force_delete / 条件判定）仍在服务端。
 * 用途：保存后广播全服 + 玩家登录时发一份。
 */
public class PacketVisibilitySync implements CustomPacketPayload {

    public static final Type<PacketVisibilitySync> TYPE =
            new Type<>(JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "visibility_sync"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PacketVisibilitySync> STREAM_CODEC =
            StreamCodec.of((buf, pkt) -> encode(pkt, buf), PacketVisibilitySync::decode);

    @Override
    public Type<PacketVisibilitySync> type() {
        return TYPE;
    }

    /** 与 {@link PacketSaveServerConfig#MAX_JSON_LENGTH} 一致的规则集 json 上限。 */
    public static final int MAX_JSON_LENGTH = 262_144;

    private final String json;

    public PacketVisibilitySync(String json) {
        this.json = json;
    }

    public static void encode(PacketVisibilitySync pkt, RegistryFriendlyByteBuf buf) {
        buf.writeUtf(pkt.json, MAX_JSON_LENGTH);
    }

    public static PacketVisibilitySync decode(RegistryFriendlyByteBuf buf) {
        return new PacketVisibilitySync(buf.readUtf(MAX_JSON_LENGTH));
    }

    public static void handle(PacketVisibilitySync pkt, IPayloadContext ctx) {
        if (FMLEnvironment.dist != Dist.CLIENT) return;
        ctx.enqueueWork(() -> ClientHandler.handle(pkt));
    }

    private static final class ClientHandler {
        private static void handle(PacketVisibilitySync pkt) {
            List<JeiVisibilityConfig.RuleView> views = ServerConfigPayloads.visibilityFromJson(pkt.json);
            if (views == null) {
                TestLogConfig.log("S2C visibility sync rejected — bad json, {} chars", pkt.json.length());
                return;
            }
            TestLogConfig.log("S2C visibility sync received — rules={}, {} chars",
                    views.size(), pkt.json.length());
            JeiVisibilityConfig.receiveVisibilitySync(views);
            // A sync packet may arrive before JEI's runtime is available; its callback refreshes later.
            if (JeiCommandsPlugin.runtime != null) {
                JeiVisibilityManager.reload();
            }
        }
    }

    public String getJson() {
        return json;
    }
}
