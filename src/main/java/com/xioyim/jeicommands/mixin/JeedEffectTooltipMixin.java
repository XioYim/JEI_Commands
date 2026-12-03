package com.xioyim.jeicommands.mixin;

import com.xioyim.jeicommands.JeedEffectTooltipText;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.TooltipFlag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * 把效果说明文本常驻进药水效果的 tooltip。
 *
 * <p>JEI 里所有 {@code MobEffectInstance} 的 tooltip —— 左侧物品列表、配方槽、书签、拖拽预览 ——
 * 全部经过 {@code IIngredientRenderer#getTooltip}，JEED 给这个摄取物类型注册的渲染器就是目标类。
 * 在别处只能盖住自己那一页，收藏到书签就没有了。</p>
 *
 * <p>目标是别的模组的类，{@code remap = false} + {@code require = 0}：JEED 不在（类不加载）
 * 或换版本改了方法签名时静默失效，不影响启动。目标方法描述符已按 JEED 2.2.5 javap 核实
 * （{@code getTooltip(MobEffectInstance, TooltipFlag): List}）。</p>
 */
@Pseudo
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
