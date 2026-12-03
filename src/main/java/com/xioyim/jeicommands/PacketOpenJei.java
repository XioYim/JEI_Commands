package com.xioyim.jeicommands;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;

public class PacketOpenJei implements CustomPacketPayload {

    public static final Type<PacketOpenJei> TYPE =
            new Type<>(JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "open_jei"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PacketOpenJei> STREAM_CODEC =
            StreamCodec.of(PacketOpenJei::encode, PacketOpenJei::decode);

    @Override
    public Type<PacketOpenJei> type() {
        return TYPE;
    }

    public enum Action { RECIPE, USAGE, EFFECT }

    public enum TabMode {
        DEFAULT,
        CATEGORY
    }

    public final Action action;
    public final ResourceLocation id;
    public final TabMode tabMode;
    @Nullable
    public final ResourceLocation tabTarget;

    public PacketOpenJei(Action action, ResourceLocation id) {
        this.action = action;
        this.id = id;
        this.tabMode = TabMode.DEFAULT;
        this.tabTarget = null;
    }

    public PacketOpenJei(Action action, ResourceLocation id, ResourceLocation categoryId) {
        this.action = action;
        this.id = id;
        this.tabMode = TabMode.CATEGORY;
        this.tabTarget = categoryId;
    }

    public static void encode(RegistryFriendlyByteBuf buf, PacketOpenJei pkt) {
        buf.writeEnum(pkt.action);
        buf.writeResourceLocation(pkt.id);
        buf.writeEnum(pkt.tabMode);
        if (pkt.tabMode == TabMode.CATEGORY) {
            buf.writeResourceLocation(pkt.tabTarget);
        }
    }

    public static PacketOpenJei decode(RegistryFriendlyByteBuf buf) {
        Action action = buf.readEnum(Action.class);
        ResourceLocation id = buf.readResourceLocation();
        TabMode tabMode = buf.readEnum(TabMode.class);
        if (tabMode == TabMode.CATEGORY) {
            return new PacketOpenJei(action, id, buf.readResourceLocation());
        }
        return new PacketOpenJei(action, id);
    }

    public static void handle(PacketOpenJei pkt, IPayloadContext ctx) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ctx.enqueueWork(() -> ClientHandler.execute(pkt));
        }
    }

    private static final class ClientHandler {
        private static void execute(PacketOpenJei pkt) {
            ClientCommandHelper.execute(pkt.action, pkt.id, pkt.tabMode, pkt.tabTarget);
        }
    }
}
