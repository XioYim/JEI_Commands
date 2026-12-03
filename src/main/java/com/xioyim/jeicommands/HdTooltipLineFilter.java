package com.xioyim.jeicommands;

import net.minecraft.network.chat.Component;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.Method;

/**
 * 判断某行 tooltip 是不是 HD（Healthy_Diets）加的 —— {@code /jeic} 黑名单页列举物品 tooltip 行时
 * 把 HD 行过滤掉（那些行由 HD 自己的编辑器管，不该出现在我们的黑名单里）。
 *
 * <p>机制：HD 的 {@code client.HdTooltipLines.own()} 对每一行做 <b>Identity 登记</b>
 * （标记每次 {@code ItemTooltipEvent} 开头重置），{@code isOwned(Component)} 按实例比对。
 * 所以必须在使用方（{@link TooltipInspector#peek}）返回后当场判断——我们的用法正好如此。
 * HD 未装 / 反射失败一律返回 false（不过滤）。反射风格照 {@link AnvilEnchantLookupHandler} 里
 * 既有的 HD 联动（每次现查；调用频率 = 列举一次每个可见行，低）。
 */
final class HdTooltipLineFilter {

    private HdTooltipLineFilter() {}

    /** 只认 Identity（{@code isOwned}）——文本匹配（{@code isOwnedText}）在行文本撞车时会误伤，不用。 */
    static boolean isHdLine(Component line) {
        if (!ModList.get().isLoaded("healthy_diet")) return false;
        try {
            Class<?> cls = Class.forName("com.xioyim.healthy_diet.client.HdTooltipLines");
            Method isOwned = cls.getMethod("isOwned", Component.class);
            return Boolean.TRUE.equals(isOwned.invoke(null, line));
        } catch (Throwable t) {
            return false;
        }
    }
}
