package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.List;
import java.util.function.Supplier;

/**
 * S2C: 服务端把自己权威的可见性规则集（json）推给客户端。
 * 客户端存为只读快照（JEI 显示按它藏/显），玩法权威（force_delete / 条件判定）仍在服务端。
 * 用途：保存后广播全服 + 玩家登录时发一份。
 */
public class PacketVisibilitySync {

    /** 与 {@link PacketSaveServerConfig#MAX_JSON_LENGTH} 一致的规则集 json 上限。 */
    public static final int MAX_JSON_LENGTH = 262_144;

    private final String json;

    public PacketVisibilitySync(String json) {
        this.json = json;
    }

    public static void encode(PacketVisibilitySync pkt, FriendlyByteBuf buf) {
        buf.writeUtf(pkt.json, MAX_JSON_LENGTH);
    }

    public static PacketVisibilitySync decode(FriendlyByteBuf buf) {
        return new PacketVisibilitySync(buf.readUtf(MAX_JSON_LENGTH));
    }

    public static void handle(PacketVisibilitySync pkt, Supplier<NetworkEvent.Context> ctx) {
        // 服务端权威数据的只读快照，仅客户端使用（铁律 T4：S2C 的 handle 必须 gate 在 CLIENT）。
        // 逻辑接收方向复核：反向包直接丢弃，写不进客户端快照（注册期方向另有一层拦截）。
        if (Network.discardIfNotClientBound(ctx.get(), "PacketVisibilitySync")) {
            ctx.get().setPacketHandled(true);
            return;
        }
        ctx.get().enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                    List<JeiVisibilityConfig.RuleView> views = ServerConfigPayloads.visibilityFromJson(pkt.json);
                    if (views == null) {
                        TestLogConfig.log("S2C visibility sync rejected — bad json, {} chars", pkt.json.length());
                        return;
                    }
                    TestLogConfig.log("S2C visibility sync received — rules={}, {} chars",
                            views.size(), pkt.json.length());
                    JeiVisibilityConfig.receiveVisibilitySync(views);
                    // JEI runtime 可能尚未就绪（配方包早于登录包）；就绪才重刷，否则 onRuntimeAvailable 会做。
                    if (JeiCommandsPlugin.runtime != null) {
                        JeiVisibilityManager.reload();
                    }
                }));
        ctx.get().setPacketHandled(true);
    }

    public String getJson() {
        return json;
    }
}
