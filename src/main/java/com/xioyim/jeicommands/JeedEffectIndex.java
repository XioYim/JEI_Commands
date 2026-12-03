package com.xioyim.jeicommands;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nullable;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * JEED 的数据入口，全部走反射 —— 本模组不硬依赖 JEED。
 *
 * <p>只取两样东西：</p>
 * <ul>
 *   <li>效果列表：与 JEED 注册进 JEI 的完全一致（{@code jeed:hidden} tag + JEED 自己
 *       {@code jeed-client.toml} 的 {@code hidden_effects} 都要排除），排序也照抄 JEED 的
 *       命名空间优先顺序，这样翻页时看到的先后顺序跟原页一致。</li>
 *   <li>产出某效果的物品：直接借 JEED 的 {@code computeItemProviders}，连食物 / 迷之炖菜 /
 *       信标 / 数据包 {@code jeed:effect_provider} 都在里面算好，自己重写只会跟 JEED 漂移。</li>
 * </ul>
 *
 * <p><b>1.20.1 适配</b>（javap 核实 JEED 2.2.5）：{@code Jeed.getEffectList()} 返回
 * {@code List<MobEffect>}（1.21.1 是 {@code List<Reference<MobEffect>>}）；物品算法在
 * {@code net.mehvahdjukaar.jeed.common.EffectWindowEntry#computeItemProviders(MobEffect)}，
 * 不是 2.3.x 的 {@code EffectInfo}。这里按注册表遍历 + 反射借算法，不依赖列表方法的返回类型。</p>
 */
final class JeedEffectIndex {

    private static final String JEED_MAIN_CLASS = "net.mehvahdjukaar.jeed.Jeed";
    /** JEED 2.2.5 的物品算法类；2.3.x 已改名 EffectInfo，回灌时已按 2.2.5 取证。 */
    private static final String JEED_EFFECT_INFO_CLASS = "net.mehvahdjukaar.jeed.common.EffectWindowEntry";

    private static final TagKey<MobEffect> JEED_HIDDEN =
            TagKey.create(Registries.MOB_EFFECT, JeiCommandsMod.rl("jeed", "hidden"));

    /** minecraft 命名空间优先，其余按 namespace → path 排序（同 JEED 的 NAMESPACE_COMPARATOR）。 */
    private static final Comparator<ResourceLocation> ID_ORDER = (a, b) -> {
        boolean aMc = "minecraft".equals(a.getNamespace());
        boolean bMc = "minecraft".equals(b.getNamespace());
        if (aMc != bMc) return aMc ? -1 : 1;
        int ns = a.getNamespace().compareTo(b.getNamespace());
        return ns != 0 ? ns : a.getPath().compareTo(b.getPath());
    };

    private static boolean probed;
    @Nullable
    private static Method getHiddenEffects;
    @Nullable
    private static Method computeItemProviders;

    private JeedEffectIndex() {}

    static boolean isAvailable() {
        return ModList.get().isLoaded("jeed");
    }

    /**
     * JEED 会注册进 JEI 的全部效果，顺序与它的原页一致。反射失败时退回「只按 tag 过滤」。
     *
     * <p>1.20.1 的注册表遍历拿的是 {@code MobEffect} 本体（无 Holder），所以这里直接收
     * {@code List<MobEffect>}；调用方据此造 {@code MobEffectInstance}。</p>
     */
    static List<MobEffect> allEffects() {
        probe();
        Set<String> hiddenIds = hiddenIds();

        List<MobEffect> effects = new ArrayList<>();
        var jeedTag = ForgeRegistries.MOB_EFFECTS.tags().getTag(JEED_HIDDEN);
        for (MobEffect effect : ForgeRegistries.MOB_EFFECTS) {
            ResourceLocation id = ForgeRegistries.MOB_EFFECTS.getKey(effect);
            if (id == null) continue;
            if (jeedTag.contains(effect)) continue;
            // JEED 自己的 hidden_effects 照旧排除，但我们隐藏/禁用的要放行 ——
            // PacketEffectDisableSync 会把 disabled 的 id 镜像写进 jeed-client.toml，
            // 若在这里就剔掉，红色（禁用）条目永远进不了页面，三态按钮也就成了两态。
            if (hiddenIds.contains(id.toString()) && !JeedEffectConfig.isHidden(id.toString())) continue;
            effects.add(effect);
        }
        effects.sort((a, b) -> ID_ORDER.compare(
                ForgeRegistries.MOB_EFFECTS.getKey(a), ForgeRegistries.MOB_EFFECTS.getKey(b)));
        return List.copyOf(effects);
    }

    /**
     * 会给出这个效果的物品（药水 / 食物 / 迷之炖菜 / 信标 / 数据包配方）。
     * 用于给列表页补「对物品按 U 查效果」的索引；JEED 缺失或算出异常时返回空表。
     */
    static List<ItemStack> providers(MobEffect effect) {
        probe();
        if (computeItemProviders == null) return List.of();
        try {
            Object result = computeItemProviders.invoke(null, effect);
            if (!(result instanceof List<?> raw) || raw.isEmpty()) return List.of();
            List<ItemStack> out = new ArrayList<>(raw.size());
            for (Object o : raw) {
                if (o instanceof ItemStack stack && !stack.isEmpty()) out.add(stack);
            }
            return out;
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.debug("[JeedPage] computeItemProviders failed for {}: {}",
                    ForgeRegistries.MOB_EFFECTS.getKey(effect), e.toString());
            return List.of();
        }
    }

    private static Set<String> hiddenIds() {
        probe();
        if (getHiddenEffects == null) return Set.of();
        try {
            Object result = getHiddenEffects.invoke(null);
            if (!(result instanceof Collection<?> raw) || raw.isEmpty()) return Set.of();
            Set<String> ids = new HashSet<>(raw.size());
            for (Object o : raw) {
                if (o != null) ids.add(o.toString());
            }
            return ids;
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.debug("[JeedPage] getHiddenEffects failed: {}", e.toString());
            return Set.of();
        }
    }

    /** 反射一次，结果缓存；JEED 不在时两个方法都留空，调用方各自退化为「什么都不加」。 */
    private static synchronized void probe() {
        if (probed) return;
        probed = true;
        try {
            Class<?> main = Class.forName(JEED_MAIN_CLASS);
            getHiddenEffects = main.getMethod("getHiddenEffects");
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.debug("[JeedPage] JEED main class not usable: {}", e.toString());
        }
        try {
            Class<?> info = Class.forName(JEED_EFFECT_INFO_CLASS);
            computeItemProviders = info.getMethod("computeItemProviders", MobEffect.class);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.debug("[JeedPage] JEED effect info class not usable: {}", e.toString());
        }
    }
}
