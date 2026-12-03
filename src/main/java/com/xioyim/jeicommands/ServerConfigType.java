package com.xioyim.jeicommands;

/**
 * 服务端权威配置的类型（Phase 4 配置 UI）：新增成员 = wire 变化，必须同步升
 * {@link Network#PROTOCOL}（G2 文档「新增自定义配置菜单方法」）。
 */
public enum ServerConfigType {
    /** 自定义燃烧时间（jei_burn_times.toml [burn_times] 段，服务端权威）。 */
    FUEL_BURN_TIMES,
    /** 彻底禁用的药水效果（jeed_effect_disable.json，服务端权威）。 */
    JEED_DISABLED,
    /** 可见性规则集（jei_visibility/*.toml，服务端权威；整集同步，另走 PacketVisibilitySync 广播）。 */
    VISIBILITY_RULES;

    public static ServerConfigType byId(int id) {
        return id >= 0 && id < values().length ? values()[id] : null;
    }
}