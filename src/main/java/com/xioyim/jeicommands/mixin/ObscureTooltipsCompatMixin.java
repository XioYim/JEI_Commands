package com.xioyim.jeicommands.mixin;

import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Method;
import java.util.List;

/**
 * 与 <b>Obscure Tooltips</b> 的兼容补丁：别让它接管「不是物品」的 tooltip。
 *
 * <p><b>现象</b>：装了 Obscure Tooltips 之后，JEI 里悬停药水效果图标，tooltip 的图标位置是空的
 * （或画成一块错位的底），说明文字也跟着换成了它的样式。</p>
 *
 * <p><b>成因</b>（javap 核实，obscure_tooltips 4.2.5）：</p>
 * <ol>
 *   <li>{@code MixinItemStack} 用 {@code @ModifyReturnValue} 改 {@code ItemStack#getTooltipImage()}，
 *       把返回值包成 {@code CompositeTooltipComponent[StackBuffer(stack), 原值]}；
 *       它只跳过 {@code HIDE_TOOLTIP} 与用户配置里 ignore 的物品，<b>不判空栈</b>。</li>
 *   <li>JEI 的 {@code JeiTooltip.renderTooltip} 固定传 {@code ItemStack.EMPTY}
 *       （字节码 {@code getstatic ItemStack.EMPTY}），NeoForge 的
 *       {@code ClientHooks.gatherTooltipComponentsFromElements} 又会把
 *       {@code stack.getTooltipImage()} 加进组件列表 —— 于是每个 JEI tooltip 都带了一个
 *       <b>空栈的 {@code StackBuffer}</b>。</li>
 *   <li>{@code TooltipRenderer.perform(List)} 只要找到任意 {@code StackBuffer} 就返回 {@code true}
 *       并接管渲染，然后用那个空栈去画图标槽 —— 图标自然画不出来。</li>
 * </ol>
 *
 * <p><b>处理（第二道防线）</b>：在 {@code perform} 的 HEAD 检查列表里的 {@code StackBuffer}，
 * <b>全是空栈就返回 false</b>，让 MC 走原版 tooltip 渲染。真实物品 tooltip（栈非空）完全不受影响，
 * 也不会影响它的其它逻辑（我们不改任何状态，提前返回只是跳过它自己的布局计算）。</p>
 *
 * <p>注意：光靠这一层<b>不够</b> —— 它只让 obscure 不接管渲染，{@code StackBuffer} 仍留在组件列表里，
 * MC 原版绘制循环会把它画成一个<b>空图标槽</b>。真正的根因由
 * {@link EmptyStackTooltipImageMixin} 在 {@code ItemStack#getTooltipImage()} 的 HEAD 断掉。
 * 这一条保留下去，用来兜住 obscure 将来若改走别的路径接管的情况。</p>
 *
 * <p>{@code @Pseudo} + {@code require = 0} + {@code remap = false}：没装 obscure 时静默跳过，
 * obscure 改版本换了方法名也静默跳过，绝不拖累启动。</p>
 */
@Pseudo
@Mixin(targets = "dev.obscuria.tooltips.client.TooltipRenderer", remap = false)
public abstract class ObscureTooltipsCompatMixin {

    /** obscure 用来标记「这个 tooltip 属于某个物品」的组件。 */
    private static final String jeic$STACK_BUFFER = "dev.obscuria.tooltips.client.component.StackBuffer";

    /** {@code StackBuffer#stack()} 的缓存；反射一次即可。 */
    private static Method jeic$stackAccessor;

    @Inject(method = "perform", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private static void jeic$skipTooltipWithoutItem(List<ClientTooltipComponent> components,
                                                    CallbackInfoReturnable<Boolean> cir) {
        if (components == null) return;
        boolean sawBuffer = false;
        for (ClientTooltipComponent component : components) {
            if (component == null || !jeic$STACK_BUFFER.equals(component.getClass().getName())) continue;
            sawBuffer = true;
            ItemStack stack = stackOf(component);
            // 拿不到或栈非空：是真正的物品 tooltip，交给 obscure 自己处理。
            if (stack == null || !stack.isEmpty()) return;
        }
        if (sawBuffer) cir.setReturnValue(false);
    }

    private static ItemStack stackOf(Object buffer) {
        try {
            Method method = jeic$stackAccessor;
            if (method == null) {
                method = buffer.getClass().getMethod("stack");
                jeic$stackAccessor = method;
            }
            Object value = method.invoke(buffer);
            return value instanceof ItemStack stack ? stack : null;
        } catch (Exception ignored) {
            return null;
        }
    }
}
