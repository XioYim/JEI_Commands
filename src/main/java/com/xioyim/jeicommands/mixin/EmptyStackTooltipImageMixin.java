package com.xioyim.jeicommands.mixin;

import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/**
 * 让<b>空栈</b>的 {@code ItemStack#getTooltipImage()} 回到原版语义（返回 {@link Optional#empty()}），
 * 从而把 <b>Obscure Tooltips 塞进来的空图标槽</b>从根上断掉。
 *
 * <p><b>为什么需要这一层</b>（javap 核实 obscure_tooltips 4.2.5 + JEI 19.51.0.418）：</p>
 * <ol>
 *   <li>{@code dev.obscuria.tooltips.mixin.MixinItemStack} 用
 *       {@code @ModifyReturnValue}（{@code at = RETURN}，<b>priority = Integer.MAX_VALUE</b>）
 *       改 {@code ItemStack#getTooltipImage()}，把返回值包成
 *       {@code Optional.of(CompositeTooltipComponent[StackBuffer(stack), 原值])}。
 *       它只跳过 {@code HIDE_TOOLTIP} 和用户配置里 ignore 的物品，<b>不判空栈</b>。</li>
 *   <li>JEI 的 {@code JeiTooltip.draw} → {@code renderTooltip(..., ItemStack.EMPTY, ...)}，
 *       平台实现会取 {@code stack.getTooltipImage()} 并塞进 tooltip 组件列表。</li>
 *   <li>于是每个 JEI tooltip 都带一个<b>空栈的 {@code StackBuffer}</b>，它会在
 *       {@code ClientTooltipComponent#renderImage} 阶段画出一个<b>空图标槽</b>。</li>
 * </ol>
 *
 * <p><b>为什么拦 {@code perform} 不够</b>：{@code TooltipRenderer.perform} 返回 false 只能让
 * obscure <b>不接管</b>渲染（于是走 MC 原版 tooltip），但 {@code StackBuffer} 仍然在组件列表里，
 * MC 原版绘制循环照常调它的 {@code renderImage} —— 空槽依旧出现。所以必须在组件<b>生成阶段</b>掐死。</p>
 *
 * <p><b>为什么 HEAD 能压过 priority = MAX_VALUE 的 {@code @ModifyReturnValue}</b>：
 * {@code @Inject(at = HEAD)} 生成的是一进入方法就 {@code return} 的分支，方法体（含所有
 * {@code RETURN} 指令）整段被跳过；{@code @ModifyReturnValue} 的 handler 挂在 {@code RETURN} 之前，
 * 优先级只决定它和其它 handler 的先后，管不到「根本没走到 RETURN」。因此这里能稳定生效。</p>
 *
 * <p><b>安全边界</b>：空栈（AIR）在原版里本来就没有 tooltip image
 * （{@code Item#getTooltipImage} 默认返回 {@code null}），所以这里只是把 obscure 的偏离改回原版，
 * 对任何真实物品零影响；没装 obscure 时这段逻辑等价于原版行为，纯白跑一次判断。</p>
 */
@Mixin(ItemStack.class)
public abstract class EmptyStackTooltipImageMixin {

    @Inject(method = "getTooltipImage", at = @At("HEAD"), cancellable = true)
    private void jeic$emptyStackHasNoTooltipImage(CallbackInfoReturnable<Optional<TooltipComponent>> cir) {
        ItemStack self = (ItemStack) (Object) this;
        if (self.isEmpty()) {
            cir.setReturnValue(Optional.empty());
        }
    }
}
