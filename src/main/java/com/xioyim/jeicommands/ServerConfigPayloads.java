package com.xioyim.jeicommands;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 服务端权威配置的 json 序列化 / 反序列化（三包共用；Gson 在两端都是 MC 自带）。
 * 燃料 = Map&lt;物品ID, 燃烧tick&gt;；效果禁用 = Set&lt;效果ID&gt;。
 */
final class ServerConfigPayloads {

    static final Gson GSON = new GsonBuilder().create();

    private ServerConfigPayloads() {}

    static String fuelToJson() {
        return GSON.toJson(JeiBurnTimeConfig.getBurnTimeSnapshot());
    }

    static String disabledToJson() {
        return GSON.toJson(JeedEffectConfig.getDisabledSnapshot());
    }

    /** 解析失败 / 形状不对 → null（调用方发 failure 回执）。 */
    static Map<String, Integer> fuelFromJson(String json) {
        try {
            Map<String, Integer> map = GSON.fromJson(json, new com.google.gson.reflect.TypeToken<LinkedHashMap<String, Integer>>() {}.getType());
            return map;
        } catch (Exception e) {
            return null;
        }
    }

    /** 解析失败 → null。 */
    static Set<String> disabledFromJson(String json) {
        try {
            return GSON.fromJson(json, new com.google.gson.reflect.TypeToken<LinkedHashSet<String>>() {}.getType());
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 可见性规则集

    /** json DTO（public 字段，Gson 反射；避免 record 反射的兼容风险）。 */
    static class VisibilityDto {
        String file;
        CondDto condition;
        List<String> items;
        List<String> recipeIds;
        List<String> hideCategories;
        boolean forceDelete;
        List<String> info;
    }

    static class CondDto {
        String type;
        String value;
        String operator;
        int score;
    }

    static String visibilityToJson(List<JeiVisibilityConfig.RuleView> views) {
        List<VisibilityDto> list = new ArrayList<>(views.size());
        for (JeiVisibilityConfig.RuleView v : views) {
            JeiVisibilityConfig.Rule r = v.rule();
            VisibilityDto d = new VisibilityDto();
            d.file = v.name();
            CondDto c = new CondDto();
            c.type     = r.condition().type();
            c.value    = r.condition().value();
            c.operator = r.condition().operator();
            c.score    = r.condition().score();
            d.condition      = c;
            d.items          = r.items();
            d.recipeIds      = r.recipeIds();
            d.hideCategories = r.hideCategories();
            d.forceDelete    = r.forceDelete();
            d.info           = r.info();
            list.add(d);
        }
        return GSON.toJson(list);
    }

    /** 解析失败 / 形状不对 → null（调用方发 failure 回执）。 */
    static List<JeiVisibilityConfig.RuleView> visibilityFromJson(String json) {
        try {
            List<VisibilityDto> list = GSON.fromJson(json,
                    new com.google.gson.reflect.TypeToken<List<VisibilityDto>>() {}.getType());
            if (list == null) return null;
            List<JeiVisibilityConfig.RuleView> out = new ArrayList<>(list.size());
            for (VisibilityDto d : list) {
                if (d == null || d.condition == null) return null;
                out.add(new JeiVisibilityConfig.RuleView(
                        d.file,
                        new JeiVisibilityConfig.Rule(
                                new JeiVisibilityConfig.Condition(
                                        nz(d.condition.type), nz(d.condition.value),
                                        nz(d.condition.operator), d.condition.score),
                                nl(d.items), nl(d.recipeIds), nl(d.hideCategories),
                                d.forceDelete, nl(d.info))));
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static List<String> nl(List<String> in) { return in == null ? List.of() : in; }
}