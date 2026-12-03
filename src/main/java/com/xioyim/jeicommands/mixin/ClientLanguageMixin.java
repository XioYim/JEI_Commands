package com.xioyim.jeicommands.mixin;

import com.xioyim.jeicommands.DescOverrideStore;
import net.minecraft.client.resources.language.ClientLanguage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 描述编辑器的运行时语言覆盖层（纯客户端）。
 *
 * <p>不能改 {@code ClientLanguage} 的语言表：Forge 47.4.x 的 {@code loadFrom} 用
 * {@code ImmutableMap.copyOf(...)} 冻结了 storage（javap 实测），旧实现往
 * {@code Language.getLanguageData()} 里 put 会抛 {@link UnsupportedOperationException}，
 * 于是附魔 / 药水描述保存后永远不显示。
 *
 * <p>改为在查询入口读取 {@link DescOverrideStore}：{@code has} 让覆盖键"存在"（
 * {@code I18n.exists} 才认新的 {@code .desc} 键），{@code getOrDefault} 直接返回覆盖文本。
 * 覆盖表是不可变快照，读路径无锁；语言重载换掉 ClientLanguage 实例也不会丢覆盖。
 */
@Mixin(ClientLanguage.class)
public abstract class ClientLanguageMixin {

    @Inject(method = "getOrDefault(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
            at = @At("HEAD"), cancellable = true)
    private void jeic$applyDescriptionOverride(String key, String fallback,
                                               CallbackInfoReturnable<String> cir) {
        String override = DescOverrideStore.get(key);
        if (override != null) cir.setReturnValue(override);
    }

    @Inject(method = "has(Ljava/lang/String;)Z", at = @At("HEAD"), cancellable = true)
    private void jeic$overrideCountsAsExisting(String key, CallbackInfoReturnable<Boolean> cir) {
        if (DescOverrideStore.get(key) != null) cir.setReturnValue(true);
    }
}
