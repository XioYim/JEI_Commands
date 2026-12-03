package com.xioyim.jeicommands;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 兼容闸门的运行期回执。
 *
 * <p>Mixin 插件在游戏极早期加载，此时没有玩家、没有聊天栏，只能落日志。这里只保存被禁用的
 * 功能名与原因，等客户端进入世界后由 {@code ClientTickHandler} 播报一次，避免玩家只看到
 * “功能没了”却不知道原因。</p>
 *
 * <p>本类刻意不引用任何 Minecraft 类型：插件阶段加载它时不能把客户端类拖进来。</p>
 *
 * <p><b>必须留在 mixin 包外。</b>一旦声明了 {@code package} 的 mixin 配置，Mixin 会把这个包
 * 登记为“只允许经变换器加载”，普通代码直接引用其中的类会抛
 * {@code IllegalClassLoadError: ... is in a defined mixin package}。本类既被 mixin 插件写，
 * 又被 {@code ClientTickHandler} 读，只能放在受保护包之外。</p>
 */
public final class MixinGateReport {

    private static final List<String> DISABLED = new CopyOnWriteArrayList<>();

    private MixinGateReport() {
    }

    public static void disabled(String feature, String reason) {
        DISABLED.add(feature + "：" + reason);
    }

    /** 已禁用项的“功能名：原因”快照，按注入顺序排列。 */
    public static List<String> disabledFeatures() {
        return List.copyOf(DISABLED);
    }
}
