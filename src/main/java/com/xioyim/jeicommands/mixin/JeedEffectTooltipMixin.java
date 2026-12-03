package com.xioyim.jeicommands.mixin;

import com.xioyim.jeicommands.JeedEffectTooltipText;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.TooltipFlag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * 把效果说明文本常驻进药水效果的 tooltip。
 *
 * <p><b>为什么必须打在这里：</b>JEI 里所有 {@code MobEffectInstance} 的 tooltip —— 左侧物品列表、
 * 配方槽、<b>书签</b>、拖拽预览 —— 全部经过 {@code IIngredientRenderer#getTooltip}，
 * 而 JEED 给这个摄取物类型注册的渲染器就是本类的目标类。在别处（比如配方槽的
 * {@code addRichTooltipCallback}）只能盖住自己那一页，收藏到书签就没有了。</p>
 *
 * <p>JEED 自己只在「高级提示」（F3+H）时才往 tooltip 里塞说明；这里补的是默认可见的那一份，
 * {@link JeedEffectTooltipText#append} 会先查重，不会因为开了高级提示变成两条。</p>
 *
 * <p>目标是别的模组的类，所以 {@code remap = false} + {@code require = 0}：JEED 不在（类根本不会加载）
 * 或换版本改了方法签名时，这条注入静默失效，不影响启动。</p>
 */
@Mixin(targets = "net.mehvahdjukaar.jeed.plugin.jei.ingredient.EffectInstanceRenderer", remap = false)
public abstract class JeedEffectTooltipMixin {

    @Inject(
            method = "getTooltip(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/item/TooltipFlag;)Ljava/util/List;",
            at = @At("RETURN"),
            cancellable = true,
            require = 0,
            remap = false
    )
    private void jeic$appendEffectDescription(MobEffectInstance effect, TooltipFlag flag,
                                              CallbackInfoReturnable<List<Component>> cir) {
        cir.setReturnValue(JeedEffectTooltipText.append(effect, cir.getReturnValue(), flag));
    }
}
