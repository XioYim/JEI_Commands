package com.xioyim.jeicommands;

import net.minecraft.locale.Language;

/**
 * Runtime lang overlay helpers for the description editor.
 *
 * <p><b>不要直接改 {@code Language.getLanguageData()}</b>：Forge 47.4.x 的
 * {@code ClientLanguage.loadFrom} 已经在构造时做了 {@code ImmutableMap.copyOf(...)}
 * （javap 47.4.16 实测），那是只读表，{@code put}/{@code remove} 一律抛
 * {@link UnsupportedOperationException}——描述会静默保存进 json、却永远不显示。
 *
 * <p>真正生效的覆盖由 {@code ClientLanguageMixin} 在 {@code getOrDefault}/{@code has}
 * 的 HEAD 处读取 {@link DescOverrideStore} 完成；本类只保留读取当前文本的能力。
 */
public final class LangOverrideApplier {

    private LangOverrideApplier() {}

    /** Current text as the client sees it (override first), or the lang key itself when missing. */
    public static String current(String key) {
        String saved = DescOverrideStore.get(key);
        if (saved != null) return saved;
        try {
            return Language.getInstance().getOrDefault(key);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.warn("[DescOverrideApplier] Could not read lang key {}: {}", key, e.toString());
            return key;
        }
    }
}
