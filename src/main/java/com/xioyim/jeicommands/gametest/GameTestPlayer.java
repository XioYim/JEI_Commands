package com.xioyim.jeicommands.gametest;

import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * GameTest 用的测试玩家。
 *
 * <p><b>为什么不用 {@code GameTestHelper.makeMockServerPlayerInLevel()}</b>：那个方法的
 * mock 玩家把 {@code isCreative()} 硬编码成 true，所以它测不了「生存模式玩家的物品被强制
 * 删除」这条路径——而那正是 force_delete 功能的主路径。</p>
 *
 * <p>这里自己造一个 ServerPlayer：</p>
 * <ul>
 *   <li>{@code isCreative()} 按需要返回 true / false（豁免路径 vs 生效路径）；</li>
 *   <li><b>不进玩家列表</b>——省掉登录事件连带的一堆网络广播
 *       （GameTest 的假连接没走过 payload 握手，广播会抛
 *       {@code UnsupportedOperationException: Payload ... may not be sent to the client!}）；</li>
 *   <li>但保留一个 {@link ServerGamePacketListenerImpl}，这样
 *       {@code displayClientMessage} / {@code playNotifySound} 这些「告知玩家」的调用
 *       不会因为 connection 为 null 而 NPE。</li>
 *   <li><b>权限等级可造</b>（覆写 {@code protected getPermissionLevel()}）——原版权限判定走
 *       {@code Entity.hasPermissions(int) → getPermissionLevel() >= level}，而
 *       {@code ServerPlayer.getPermissionLevel()} 是 protected，可以在子类里覆写。
 *       这样「普通玩家」与「OP≥2」两种身份都能在同一个专服进程里造出来，
 *       <b>不需要第二个账号</b>（清单里 GH-03⑥ / P8-PERM / GH-19 / GH-20 过去都被判成
 *       「跨账号项」，实测可以在服务端侧自动化）。</li>
 * </ul>
 */
final class GameTestPlayer {

    private GameTestPlayer() {}

    /**
     * 造一个测试玩家（普通玩家权限，等级 0）。
     *
     * @param level    玩家所在世界
     * @param creative 是否为创造模式（false = 会被 force_delete 删物品）
     */
    static ServerPlayer create(ServerLevel level, boolean creative) {
        return create(level, creative, 0);
    }

    /**
     * 造一个测试玩家，并指定其 op 权限等级。
     *
     * @param permissionLevel 0 = 普通玩家；2 = OP（{@code hasPermissions(2)} 的边界）
     */
    static ServerPlayer create(ServerLevel level, boolean creative, int permissionLevel) {
        return create(level, creative, permissionLevel, false);
    }

    /**
     * 造一个<b>能截获自定义 payload</b> 的测试玩家。
     *
     * <p>普通玩家的连接发不出自定义 payload（原版 {@code checkPacket} 会抛
     * {@code UnsupportedOperationException}），所以「服务端到底发了个什么包」这类判据
     * 用普通玩家根本看不到。带记录能力之后就能直接断言包里的权限字节、回执键。</p>
     */
    static ServerPlayer createRecording(ServerLevel level, boolean creative, int permissionLevel) {
        return create(level, creative, permissionLevel, true);
    }

    private static ServerPlayer create(ServerLevel level, boolean creative, int permissionLevel,
                                       boolean recording) {
        var server = level.getServer();
        GameProfile profile = new GameProfile(UUID.randomUUID(), "gt-player");
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);

        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation()) {
            @Override
            public boolean isCreative() {
                return creative;
            }

            @Override
            public boolean isSpectator() {
                return false;
            }

            /**
             * 原版 {@code ServerPlayer.getPermissionLevel()} 读的是「服务端权限表里这个 UUID 的等级」，
             * 测试玩家不在那张表里 → 永远是 0。覆写它就能造出 OP 身份。
             */
            @Override
            protected int getPermissionLevel() {
                return permissionLevel;
            }
        };

        // 给一条能用的连接：不进玩家列表，但消息/音效这些调用要能落地。
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        // 默认用原版监听器：自定义 payload 会在这里被 checkPacket 拦下抛异常，
        // 由生产代码里的 Network.safeSend 兜住 —— 这条回归覆盖（3.0.46 修的专服 tick 崩盘）要留住。
        player.connection = recording
                ? new RecordingListener(server, connection, player, cookie)
                : new ServerGamePacketListenerImpl(server, connection, player, cookie);

        // 让玩家能拿到自己的背包数据（placeNewPlayer 里做的事，这里只做必要的部分）
        player.setServerLevel(level);
        player.getInventory().selected = 0;

        return player;
    }

    /** 该测试玩家「收到」的包（按发送顺序）。自定义 payload 也在里面。 */
    static List<Packet<?>> received(ServerPlayer player) {
        if (player.connection instanceof RecordingListener listener) {
            return listener.sent;
        }
        throw new IllegalStateException(
                "this test player was not created with createRecording() — its payloads are not observable");
    }

    /**
     * 会把发出去的包记下来的监听器。
     *
     * <p><b>为什么需要它</b>：原版 {@code ServerCommonPacketListenerImpl.send} 第一步就是
     * {@code NetworkRegistry.checkPacket} —— 连接的 payload 协商表里没有目标通道就抛
     * {@code UnsupportedOperationException}。GameTest 的假连接从没走过握手，于是所有
     * <b>自定义 payload</b>（效果同步 / 配置回执 / 鬼配方快照…）根本发不出去，
     * 服务端侧「回执是不是 no_permission」「canManage 字节是 1 还是 2」这类判据就<b>测不到</b>。
     * 这里把发送拦下来存起来，断言就能落到真正的生产对象上。</p>
     */
    static final class RecordingListener extends ServerGamePacketListenerImpl {

        final List<Packet<?>> sent = new ArrayList<>();

        RecordingListener(MinecraftServer server, Connection connection, ServerPlayer player,
                          CommonListenerCookie cookie) {
            super(server, connection, player, cookie);
        }

        @Override
        public void send(Packet<?> packet, PacketSendListener listener) {
            sent.add(packet);
        }
    }
}
