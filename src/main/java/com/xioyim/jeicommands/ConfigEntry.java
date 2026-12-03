package com.xioyim.jeicommands;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 配置项描述 —— 给配置界面（{@code /jeic}）看的"一个可编辑项"。
 * 只声明：唯一 id、控件类型、怎么读、怎么改；读写本身仍由各配置类实现（读写函数直接指向它们的方法）。
 *
 * <p>{@link #set} 的语义 = <b>写内存 + 落盘 + 立即生效</b>（各配置类自己的实现；例如
 * {@link CopyIdConfig#setEnabled} 会立即存盘，{@link JeedEffectConfig#setHiddenAll} 会顺带刷 JEI）。
 *
 * <p>id 同时是 lang 键片段：界面标签取 {@code jei_commands.config.<id>}。
 * 新控件类型随第一个消费者加，不做预留。
 *
 * <p>注意：record 组件叫 getter / setter（不叫 get / set），否则自动生成的访问器会把下面两个
 * 方法挡掉——界面取的是"值"，不是读写函数本身。
 */
public record ConfigEntry<T>(
        String id,
        Kind kind,
        Supplier<T> getter,
        Consumer<T> setter
) {
    public enum Kind {
        BOOL,
        STRING_MAP,
        /** 条目列表（信息页；条目 = 物品[] + 多行文本，保存整表写回）。 */
        ENTRY_LIST
    }

    /** 读当前值。 */
    public T get() {
        return getter.get();
    }

    /** 写值（写内存 + 落盘 + 立即生效，由各配置类自己的实现决定）。 */
    public void set(T value) {
        setter.accept(value);
    }

    public static ConfigEntry<Boolean> bool(String id, Supplier<Boolean> getter, Consumer<Boolean> setter) {
        return new ConfigEntry<>(id, Kind.BOOL, getter, setter);
    }

    /** 条目列表（信息页）：条目 = 物品[] + 多行说明文本。 */
    public static ConfigEntry<List<JeiCustomInfoConfig.InfoEntry>> entryList(String id,
            Supplier<List<JeiCustomInfoConfig.InfoEntry>> getter,
            Consumer<List<JeiCustomInfoConfig.InfoEntry>> setter) {
        return new ConfigEntry<>(id, Kind.ENTRY_LIST, getter, setter);
    }

    /** 两级映射（物品 ID → 文本行集合，如 tooltip 黑名单）；界面用两栏编辑器。 */
    public static ConfigEntry<Map<String, Set<String>>> stringMap(String id,
            Supplier<Map<String, Set<String>>> getter,
            Consumer<Map<String, Set<String>>> setter) {
        return new ConfigEntry<>(id, Kind.STRING_MAP, getter, setter);
    }
}
