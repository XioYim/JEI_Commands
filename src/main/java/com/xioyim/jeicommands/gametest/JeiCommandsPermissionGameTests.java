package com.xioyim.jeicommands.gametest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.xioyim.jeicommands.JeiBurnTimeConfig;
import com.xioyim.jeicommands.JeedEffectConfig;
import com.xioyim.jeicommands.JeiCommandsMod;
import com.xioyim.jeicommands.PacketEffectAdminAction;
import com.xioyim.jeicommands.PacketEffectDisableSync;
import com.xioyim.jeicommands.PacketSaveServerConfig;
import com.xioyim.jeicommands.PacketServerConfigResult;
import com.xioyim.jeicommands.ServerCommandHandler;
import com.xioyim.jeicommands.ServerConfigType;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.common.extensions.ICommonPacketListener;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * 权限差 GameTest：把「普通玩家 vs OP≥2」在<b>服务端</b>的差别钉死。
 *
 * <p><b>为什么这批以前做不了</b>：测试清单里 GH-03 判据⑥（非 OP 拦截）、P8-PERM（非 OP 保存被拒）、
 * GH-19 / GH-20（普通玩家 vs OP 的权限差）过去都被标成「需要第二个账号 / 跨账号项」，
 * 实机验不了就等于没验。</p>
 *
 * <p><b>现在为什么能做</b>：原版权限判定走
 * {@code Entity.hasPermissions(int) → getPermissionLevel() >= level}，
 * 而 {@code ServerPlayer.getPermissionLevel()} 是 {@code protected}——
 * 覆写它就能在<b>同一个专服进程</b>里造出「普通玩家」与「OP」两种身份。
 * 命令侧走 Brigadier 的 {@code requires}（{@code CommandNode.canUse}），
 * payload 侧走 {@code sender.hasPermissions(2)}，两条都是纯服务端逻辑，不依赖第二个客户端。</p>
 *
 * <p><b>断言的是可观测结果，不是回执文案</b>：命令能不能跑（canUse / 抛不抛未知命令）、
 * 权威数据有没有被改（{@code JeedEffectConfig.getDisabledSnapshot()}）、
 * 服务端真的发出去的包里权限字节是多少（{@code canManage}）。</p>
 */
@GameTestHolder(JeiCommandsMod.MOD_ID)
@PrefixGameTestTemplate(false)
public class JeiCommandsPermissionGameTests {

    // ─────────────────────────────────────────────────────────────────────
    // GH-03 判据⑥：非 OP 执行 /jeicrecipe list → Brigadier 报「未知或不完整的命令」
    // ─────────────────────────────────────────────────────────────────────

    /**
     * 命令权限门控：非 OP 看不到也用不了 OP 命令，OP 正常。
     *
     * <p>覆盖清单里四处 {@code .requires(src -> src.hasPermission(2))}：
     * {@code /jeicrecipe}、{@code /jeedeffect remove}、{@code /jeedeffect restore}、
     * {@code /jeireload server}。</p>
     */
    @GameTest(template = "empty", batch = "gtPermCmdGate")
    public static void nonOpCannotUseOpCommands(GameTestHelper helper) {
        try {
            var dispatcher = helper.getLevel().getServer().getCommands().getDispatcher();

            var recipeNode = dispatcher.getRoot().getChild("jeicrecipe");
            var removeNode = dispatcher.getRoot().getChild("jeedeffect").getChild("remove");
            var restoreNode = dispatcher.getRoot().getChild("jeedeffect").getChild("restore");
            var reloadNode = dispatcher.getRoot().getChild("jeireload").getChild("server");

            helper.assertTrue(recipeNode != null, "the /jeicrecipe command was not registered");
            helper.assertTrue(removeNode != null, "the /jeedeffect remove command was not registered");
            helper.assertTrue(reloadNode != null, "the /jeireload server command was not registered");

            ServerPlayer normal = GameTestPlayer.createRecording(helper.getLevel(), true, 0);
            ServerPlayer op = GameTestPlayer.createRecording(helper.getLevel(), true, 2);

            helper.assertTrue(!normal.hasPermissions(2),
                    "setup: a level-0 test player must not hold permission 2");
            helper.assertTrue(op.hasPermissions(2),
                    "setup: a level-2 test player must hold permission 2");

            var normalSrc = normal.createCommandSourceStack();
            var opSrc = op.createCommandSourceStack();

            helper.assertTrue(!recipeNode.canUse(normalSrc),
                    "/jeicrecipe accepted a non-OP command source");
            helper.assertTrue(!removeNode.canUse(normalSrc),
                    "/jeedeffect remove accepted a non-OP command source");
            helper.assertTrue(!restoreNode.canUse(normalSrc),
                    "/jeedeffect restore accepted a non-OP command source");
            helper.assertTrue(!reloadNode.canUse(normalSrc),
                    "/jeireload server accepted a non-OP command source");

            helper.assertTrue(recipeNode.canUse(opSrc),
                    "/jeicrecipe refused an OP command source");
            helper.assertTrue(removeNode.canUse(opSrc),
                    "/jeedeffect remove refused an OP command source");
            helper.assertTrue(reloadNode.canUse(opSrc),
                    "/jeireload server refused an OP command source");

            // 非 OP 真跑一次：必须被 Brigadier 挡在解析阶段，抛「未知或不完整的命令」。
            boolean blocked = false;
            try {
                dispatcher.execute("jeicrecipe list", normalSrc);
            } catch (CommandSyntaxException ex) {
                blocked = true;
                helper.assertTrue(
                        ex.getType() == CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand(),
                        "expected the 'unknown or incomplete command' error, got: " + ex.getMessage());
            }
            helper.assertTrue(blocked, "a non-OP player could execute /jeicrecipe list");

            // 对照组：OP 跑同一条命令必须能进到执行体（不被门控挡下）。
            dispatcher.execute("jeicrecipe list", opSrc);

            helper.succeed();
        } catch (GameTestAssertException e) {
            throw e;
        } catch (RuntimeException e) {
            helper.fail("command permission gate scenario failed: " + e);
        } catch (CommandSyntaxException e) {
            helper.fail("command permission gate scenario failed: " + e);
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // GH-19 / GH-20 服务端侧：非 OP 的管理动作必须被服务端拒绝
    // ─────────────────────────────────────────────────────────────────────

    /**
     * 「药水效果」页三态按钮的服务端复核：非 OP 改了不动权威集，OP 改了才生效。
     *
     * <p>GH-19 / GH-20 的<b>客户端渲染</b>部分（代理页能不能看到 X、按钮是不是灰的）仍然要实机，
     * 但「服务端是不是认权限」这半边是可以自动化钉死的——
     * {@code PacketEffectAdminAction} 的第一道闸就是 {@code sender.hasPermissions(2)}。</p>
     */
    @GameTest(template = "empty", batch = "gtPermAdminAction")
    public static void adminActionIsRejectedForNonOp(GameTestHelper helper) {
        try {
            GameTestCleanup.snapshotAuthoritativeConfigs();
            Set<String> before = Set.copyOf(JeedEffectConfig.getDisabledSnapshot());

            ServerPlayer normal = GameTestPlayer.createRecording(helper.getLevel(), true, 0);
            PacketEffectAdminAction.handle(
                    new PacketEffectAdminAction("minecraft:speed", true),
                    new TestPayloadContext(normal));

            helper.assertTrue(!JeedEffectConfig.getDisabledSnapshot().contains("minecraft:speed"),
                    "a non-OP player's admin action disabled the effect anyway");
            helper.assertTrue(JeedEffectConfig.getDisabledSnapshot().equals(before),
                    "the authoritative disabled set changed even though the action was rejected");

            ServerPlayer op = GameTestPlayer.createRecording(helper.getLevel(), true, 2);
            PacketEffectAdminAction.handle(
                    new PacketEffectAdminAction("minecraft:speed", true),
                    new TestPayloadContext(op));

            helper.assertTrue(JeedEffectConfig.getDisabledSnapshot().contains("minecraft:speed"),
                    "an OP's admin action did not disable the effect");

            // 恢复方向（GH-20 判据⑤的落盘半边）：OP 点「恢复」必须把 id 从权威集里拿掉。
            PacketEffectAdminAction.handle(
                    new PacketEffectAdminAction("minecraft:speed", false),
                    new TestPayloadContext(op));

            helper.assertTrue(!JeedEffectConfig.getDisabledSnapshot().contains("minecraft:speed"),
                    "an OP's restore action left the effect in the authoritative disabled set");

            helper.succeed();
        } catch (GameTestAssertException e) {
            throw e;
        } catch (RuntimeException e) {
            helper.fail("admin action permission scenario failed: " + e);
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // P8-PERM：非 OP 保存服务端权威配置必须被拒（权限 2 边界）
    // ─────────────────────────────────────────────────────────────────────

    /**
     * 配置保存的权限 2 边界：非 OP 回 {@code no_permission} 且<b>不落盘</b>，OP 回成功并落盘。
     *
     * <p>判据就是清单 P8-PERM 写的两条：非 OP 保存 → {@code no_permission} 回执；
     * OP 恢复后保存 → SUCCESS。断言落在<b>服务端权威集</b>与<b>真正发出去的回执包</b>上。</p>
     *
     * <p>两类都测：{@code FUEL_BURN_TIMES}（清单原文的「保存燃料」）与
     * {@code JEED_DISABLED}（药水效果禁用集）。权限闸门在类型分支之前，
     * 但两类都走一遍才敢说过滤器没问题。</p>
     */
    @GameTest(template = "empty", batch = "gtPermSaveConfig")
    public static void saveServerConfigIsRejectedForNonOp(GameTestHelper helper) {
        try {
            GameTestCleanup.snapshotAuthoritativeConfigs();

            // ── 燃料：清单 P8-PERM 原文的操作 ────────────────────────────
            ServerPlayer normal = GameTestPlayer.createRecording(helper.getLevel(), true, 0);
            Map<String, Integer> fuelBefore = Map.copyOf(JeiBurnTimeConfig.getBurnTimeSnapshot());

            PacketSaveServerConfig.handle(
                    new PacketSaveServerConfig(ServerConfigType.FUEL_BURN_TIMES,
                            "{\"minecraft:stick\": 200}"),
                    new TestPayloadContext(normal));

            helper.assertTrue(JeiBurnTimeConfig.getBurnTimeSnapshot().equals(fuelBefore),
                    "a non-OP player's fuel save was persisted anyway");

            var denied = lastConfigResult(normal);
            helper.assertTrue(denied != null, "the non-OP player got no config result receipt");
            helper.assertTrue(denied.result() == PacketServerConfigResult.Result.FAILURE,
                    "the non-OP player got " + denied.result() + " instead of FAILURE");
            helper.assertTrue("jei_commands.config.ss.no_permission".equals(denied.messageKey()),
                    "the non-OP player got the message key " + denied.messageKey());

            // ── 药水效果禁用集：同一道闸，换一种类型 ────────────────────
            PacketSaveServerConfig.handle(
                    new PacketSaveServerConfig(ServerConfigType.JEED_DISABLED, "[\"minecraft:speed\"]"),
                    new TestPayloadContext(normal));

            helper.assertTrue(!JeedEffectConfig.getDisabledSnapshot().contains("minecraft:speed"),
                    "a non-OP player's disabled-effect save was persisted anyway");

            // ── OP：放行，且真的落盘 ────────────────────────────────────
            ServerPlayer op = GameTestPlayer.createRecording(helper.getLevel(), true, 2);
            PacketSaveServerConfig.handle(
                    new PacketSaveServerConfig(ServerConfigType.FUEL_BURN_TIMES,
                            "{\"minecraft:stick\": 200}"),
                    new TestPayloadContext(op));

            helper.assertTrue(Integer.valueOf(200)
                            .equals(JeiBurnTimeConfig.getBurnTimeSnapshot().get("minecraft:stick")),
                    "an OP's fuel save was not persisted");

            var ok = lastConfigResult(op);
            helper.assertTrue(ok != null, "the OP player got no config result receipt");
            helper.assertTrue(ok.result() == PacketServerConfigResult.Result.SUCCESS,
                    "the OP player got " + ok.result() + " instead of SUCCESS");

            helper.succeed();
        } catch (GameTestAssertException e) {
            throw e;
        } catch (RuntimeException e) {
            helper.fail("config save permission scenario failed: " + e);
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // GH-19 / GH-20 服务端侧：登录快照里的 canManage 字节必须跟着权限走
    // ─────────────────────────────────────────────────────────────────────

    /**
     * 登录快照的 {@code canManage} 字节：普通玩家 = 1（明确不能管），OP = 2（明确能管）。
     *
     * <p>这一字节是客户端「代理页门控」的唯一依据（客户端算不出自己的 op 等级，
     * 原版从不同步 op 等级）——服务端发错，客户端就会把该藏的效果画出来 / 把不该点的按钮点亮。</p>
     */
    @GameTest(template = "empty", batch = "gtPermLoginSnapshot")
    public static void loginSnapshotCarriesManagePermission(GameTestHelper helper) {
        try {
            ServerPlayer normal = GameTestPlayer.createRecording(helper.getLevel(), true, 0);
            ServerPlayer op = GameTestPlayer.createRecording(helper.getLevel(), true, 2);

            ServerCommandHandler.onPlayerLoggedIn(new PlayerEvent.PlayerLoggedInEvent(normal));
            ServerCommandHandler.onPlayerLoggedIn(new PlayerEvent.PlayerLoggedInEvent(op));

            Byte normalManage = lastCanManage(normal);
            Byte opManage = lastCanManage(op);

            helper.assertTrue(normalManage != null,
                    "the non-OP player got no effect-disable snapshot on login");
            helper.assertTrue(opManage != null,
                    "the OP player got no effect-disable snapshot on login");
            helper.assertTrue(normalManage == 1,
                    "the non-OP player's canManage byte was " + normalManage + ", expected 1");
            helper.assertTrue(opManage == 2,
                    "the OP's canManage byte was " + opManage + ", expected 2");

            helper.succeed();
        } catch (GameTestAssertException e) {
            throw e;
        } catch (RuntimeException e) {
            helper.fail("login snapshot permission scenario failed: " + e);
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // 辅助
    // ─────────────────────────────────────────────────────────────────────

    /** 配置保存回执（result + messageKey 都是私有字段，反射取）。 */
    private record ConfigReceipt(PacketServerConfigResult.Result result, String messageKey) {}

    /** 该玩家收到的最后一条 {@code PacketServerConfigResult}。 */
    private static ConfigReceipt lastConfigResult(ServerPlayer player) {
        PacketServerConfigResult last = null;
        for (Packet<?> packet : GameTestPlayer.received(player)) {
            if (packet instanceof ClientboundCustomPayloadPacket wrapper
                    && wrapper.payload() instanceof PacketServerConfigResult result) {
                last = result;
            }
        }
        if (last == null) return null;
        return new ConfigReceipt(
                (PacketServerConfigResult.Result) readField(last, "result"),
                (String) readField(last, "messageKey"));
    }

    /** 该玩家收到的最后一条 {@code PacketEffectDisableSync} 的 canManage 字节。 */
    private static Byte lastCanManage(ServerPlayer player) {
        PacketEffectDisableSync last = null;
        for (Packet<?> packet : GameTestPlayer.received(player)) {
            if (packet instanceof ClientboundCustomPayloadPacket wrapper
                    && wrapper.payload() instanceof PacketEffectDisableSync sync) {
                last = sync;
            }
        }
        if (last == null) return null;
        return readField(last, "canManage");
    }

    /** 读私有字段（生产代码不为测试开洞；私有成员一律反射）。 */
    @SuppressWarnings("unchecked")
    private static <T> T readField(Object target, String name) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(
                    "could not read " + target.getClass().getSimpleName() + "." + name + ": " + e, e);
        }
    }

    /**
     * 最小可用的 payload 上下文：只提供「是谁发的」与「立刻在当前线程跑」。
     *
     * <p>{@code enqueueWork} 在真实环境里是把任务切回主线程；GameTest 本来就在主线程上，
     * 直接执行才是同一条路径（断言立刻可查）。</p>
     */
    private static final class TestPayloadContext implements IPayloadContext {

        private final ServerPlayer player;

        TestPayloadContext(ServerPlayer player) {
            this.player = player;
        }

        @Override
        public ICommonPacketListener listener() {
            return player.connection;
        }

        @Override
        public Player player() {
            return player;
        }

        @Override
        public CompletableFuture<Void> enqueueWork(Runnable task) {
            task.run();
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public <T> CompletableFuture<T> enqueueWork(Supplier<T> task) {
            return CompletableFuture.completedFuture(task.get());
        }

        @Override
        public PacketFlow flow() {
            return PacketFlow.SERVERBOUND;
        }

        @Override
        public void handle(CustomPacketPayload payload) {
            // 测试不需要真正的二次派发
        }

        @Override
        public void finishCurrentTask(ConfigurationTask.Type type) {
            // 同上
        }
    }

    @AfterBatch(batch = "gtPermAdminAction")
    public static void cleanup_gtPermAdminAction(ServerLevel level) {
        GameTestCleanup.restoreAuthoritativeConfigs();
    }

    @AfterBatch(batch = "gtPermSaveConfig")
    public static void cleanup_gtPermSaveConfig(ServerLevel level) {
        GameTestCleanup.restoreAuthoritativeConfigs();
    }
}
