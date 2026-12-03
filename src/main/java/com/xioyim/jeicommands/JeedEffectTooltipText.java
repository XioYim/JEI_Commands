package com.xioyim.jeicommands;

import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.TooltipFlag;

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
 * 文本走 {@link LangOverrideApplier#current}，所以右键编辑窗改完立即生效（原来要重新进世界 /
 * 重开 JEI 才看得到，因为 JEED 把解析结果缓存在配方对象里）。</p>
 *
 * <p>tooltip 结构固定成四段，两条路径（配方槽 / 页内空白处）输出完全一致：</p>
 * <pre>
 *   药水名（效果色，作为标题）
 *   说明正文（白色，可多行）
 *   （空行）
 *   右键以修改文案（浅灰斜体）
 * </pre>
 *
 * <p><b>解析不出来就不写正文</b>：JEED 会退到 {@code jeed.description.missing} 显示「缺少描述」，
 * 那是页面正文里的提示；塞进 tooltip 只会变成噪音。正文缺失时标题与右键提示照常输出。</p>
 */
public final class JeedEffectTooltipText {

    private JeedEffectTooltipText() {}

    /** tooltip 末行那句浅灰斜体提示；颜色和斜体都在这里定，lang 里只放纯文本。 */
    public static final Component EDIT_HINT =
            Component.translatable("jei_commands.jeed_effect_page.hint")
                    .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC);

    /** 正文颜色：纯白，压在深色 tooltip 底上最清楚。 */
    private static final ChatFormatting BODY_COLOR = ChatFormatting.WHITE;

    /** 正文与提示之间那一行空行；用单空格而不是 {@code empty()}，避免被任何下游过滤掉。 */
    public static final Component BLANK = Component.literal(" ");

    /** {@code effect.<ns>.<path>.description}；拿不到注册名时返回 null。 */
    @Nullable
    public static String key(Holder<MobEffect> effect) {
        var key = effect.unwrapKey().orElse(null);
        if (key == null) return null;
        var id = key.location();
        return "effect." + id.getNamespace() + "." + id.getPath() + ".description";
    }

    /** 已解析的说明文本（可能含 {@code \n}）；缺失或等于原始 key 时返回 null。 */
    @Nullable
    public static String resolved(Holder<MobEffect> effect) {
        String langKey = key(effect);
        if (langKey == null) return null;
        String text = LangOverrideApplier.current(langKey);
        if (text == null || text.isBlank() || text.equals(langKey)) return null;
        return text;
    }

    /** 说明文本按换行拆好的 tooltip 行（白色）；没有说明时返回空表。 */
    public static List<Component> lines(Holder<MobEffect> effect) {
        String text = resolved(effect);
        if (text == null) return List.of();
        List<Component> out = new ArrayList<>();
        for (String line : text.split("\n", -1)) {
            out.add(Component.literal(line).withStyle(BODY_COLOR));
        }
        return out;
    }

    /**
     * 标题行：效果名 + 效果色。着色算法与页内列表名一致（{@link EffectNameColor}），
     * 所以列表里看到的颜色和 tooltip 标题是同一个。
     */
    public static Component title(Holder<MobEffect> effect) {
        int rgb = EffectNameColor.of(effect.value().getColor());
        return effect.value().getDisplayName().copy()
                .withStyle(style -> style.withColor(TextColor.fromRgb(rgb)));
    }

    /**
     * 把 JEED 给的原生 tooltip 重排成「着色标题 + 白色正文」。
     *
     * <p>JEED 的首行就是效果名（白色 literal），这里换成着色版；它自己可能塞的说明行（高级提示 F3+H）
     * 会被剔掉，避免正文出现两遍。其余行（颜色值、良性/恶性、注册名、药水效果明细）原样保留在
     * 标题之后、正文之前。</p>
     *
     * <p><b>这里不加「右键以修改文案」</b>：本方法被所有 {@code MobEffectInstance} tooltip 共用
     * （左侧物品列表、书签、拖拽预览），那些地方右键并不能编辑，加了就是假提示。
     * 那句提示只由本页的两条路径补（槽位回调 / 类别 {@code getTooltip}）。</p>
     *
     * @param original JEED 的原始 tooltip，可为 null
     */
    public static List<Component> decorate(MobEffectInstance instance, @Nullable List<Component> original) {
        Holder<MobEffect> effect = instance.getEffect();
        Component name = effect.value().getDisplayName();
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
                // 说明行：正文里已经有，丢掉
                if (bodyText.contains(text)) continue;
                // 首行就是效果名：换成着色标题，只换一次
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

    /**
     * 给 JEED 的效果 tooltip 追加说明段（mixin 在 {@code getTooltip} 返回处调用）。
     *
     * <p>覆盖面：JEI 左侧物品列表、配方槽、<b>书签</b> —— 它们全部走
     * {@code IIngredientRenderer#getTooltip}，所以一处注入即可常驻。</p>
     */
    public static List<Component> append(MobEffectInstance instance, @Nullable List<Component> original,
                                         TooltipFlag flag) {
        return decorate(instance, original);
    }
}
