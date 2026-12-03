package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import javax.annotation.Nullable;
import java.util.function.Supplier;

public class PacketOpenJei {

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

    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(action);
        buf.writeResourceLocation(id);
        buf.writeEnum(tabMode);
        if (tabMode == TabMode.CATEGORY) {
            buf.writeResourceLocation(tabTarget);
        }
    }

    public static PacketOpenJei decode(FriendlyByteBuf buf) {
        Action action = buf.readEnum(Action.class);
        ResourceLocation id = buf.readResourceLocation();
        TabMode tabMode = buf.readEnum(TabMode.class);
        if (tabMode == TabMode.CATEGORY) {
            return new PacketOpenJei(action, id, buf.readResourceLocation());
        }
        return new PacketOpenJei(action, id);
    }

    public void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        // S2C: never run on a server-bound receive (registration direction already blocks it).
        if (Network.discardIfNotClientBound(ctx, "PacketOpenJei")) {
            ctx.setPacketHandled(true);
            return;
        }
        ctx.enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> ClientCommandHelper.execute(action, id, tabMode, tabTarget)));
        ctx.setPacketHandled(true);
    }
}
