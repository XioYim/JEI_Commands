package com.xioyim.jeicommands;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.TooltipFlag;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 效果说明文本的解析与 tooltip 拼装 —— 说明从「JEED 页内的一整块文字」改成「效果 tooltip 的一段」后，
 * 这是唯一的文本来源。
 *
 * <p>取词规则与 JEED 一致：{@code effect.<namespace>.<path>.description}。
 * 文本走 {@link LangOverrideApplier#current}，所以右键编辑窗改完立即生效。</p>
 *
 * <p>tooltip 结构固定成四段，两条路径输出完全一致：</p>
 * <pre>
 *   药水名（效果色，作为标题）
 *   说明正文（白色，可多行）
 *   （空行）
 *   右键以修改文案（浅灰斜体）
 * </pre>
 *
 * <p><b>1.20.1 适配</b>：{@code MobEffectInstance#getEffect()} 在 1.20.1 返回 {@code MobEffect}
 * 本体（1.21.1 返回 {@code Holder<MobEffect>}），所以这里所有入参从 Holder 退化为 MobEffect；
 * 注册名改走 {@code ForgeRegistries.MOB_EFFECTS.getKey(...)}。</p>
 */
public final class JeedEffectTooltipText {

    private JeedEffectTooltipText() {}

    /** tooltip 末行那句浅灰斜体提示；颜色和斜体都在这里定，lang 里只放纯文本。 */
    public static final Component EDIT_HINT =
            Component.translatable("jei_commands.jeed_effect_page.hint")
                    .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC);

    private static final ChatFormatting BODY_COLOR = ChatFormatting.WHITE;

    /** 正文与提示之间那一行空行；用单空格而不是 {@code empty()}，避免被任何下游过滤掉。 */
    public static final Component BLANK = Component.literal(" ");

    /** {@code effect.<ns>.<path>.description}；拿不到注册名时返回 null。 */
    @Nullable
    public static String key(MobEffect effect) {
        ResourceLocation id = ForgeRegistries.MOB_EFFECTS.getKey(effect);
        if (id == null) return null;
        return "effect." + id.getNamespace() + "." + id.getPath() + ".description";
    }

    /** 已解析的说明文本（可能含 {@code \n}）；缺失或等于原始 key 时返回 null。 */
    @Nullable
    public static String resolved(MobEffect effect) {
        String langKey = key(effect);
        if (langKey == null) return null;
        String text = LangOverrideApplier.current(langKey);
        if (text == null || text.isBlank() || text.equals(langKey)) return null;
        return text;
    }

    /** 说明文本按换行拆好的 tooltip 行（白色）；没有说明时返回空表。 */
    public static List<Component> lines(MobEffect effect) {
        String text = resolved(effect);
        if (text == null) return List.of();
        List<Component> out = new ArrayList<>();
        for (String line : text.split("\n", -1)) {
            out.add(Component.literal(line).withStyle(BODY_COLOR));
        }
        return out;
    }

    /** 标题行：效果名 + 效果色。着色算法与页内列表名一致（{@link EffectNameColor}）。 */
    public static Component title(MobEffect effect) {
        int rgb = EffectNameColor.of(effect.getColor());
        return effect.getDisplayName().copy()
                .withStyle(style -> style.withColor(TextColor.fromRgb(rgb)));
    }

    /**
     * 把 JEED 给的原生 tooltip 重排成「着色标题 + 白色正文」。
     *
     * <p>首行效果名换成着色版；JEED 高级提示塞的说明行被剔掉避免正文两遍；其余行原样保留。
     * 这里不加「右键以修改文案」——本方法被所有 {@code MobEffectInstance} tooltip 共用，
     * 只有本页两条路径才补那句提示。</p>
     */
    public static List<Component> decorate(MobEffectInstance instance, @Nullable List<Component> original) {
        MobEffect effect = instance.getEffect();
        Component name = effect.getDisplayName();
        Component title = title(effect);
        List<Component> body = lines(effect);

        String nameText = name.getString();
        Set<String> bodyText = new HashSet<>();
        for (Component line : body) bodyText.add(line.getString());

        List<Component> out = new ArrayList<>();
        if (original != null && !original.isEmpty()) {
            boolean titlePlaced = false;
            for (Component line : original) {
                if (line == null) continue;
                String text = line.getString();
                if (bodyText.contains(text)) continue;
                if (!titlePlaced && text.equals(nameText)) {
                    out.add(title);
                    titlePlaced = true;
                    continue;
                }
                out.add(line);
            }
            if (!titlePlaced) out.add(0, title);
        } else {
            out.add(title);
        }

        out.addAll(body);
        return out;
    }

    /** 给 JEED 的效果 tooltip 追加说明段（mixin 在 {@code getTooltip} 返回处调用）。 */
    public static List<Component> append(MobEffectInstance instance, @Nullable List<Component> original,
                                         TooltipFlag flag) {
        return decorate(instance, original);
    }
}
