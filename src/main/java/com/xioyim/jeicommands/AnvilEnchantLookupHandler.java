package com.xioyim.jeicommands;

import com.mojang.blaze3d.platform.InputConstants;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import org.lwjgl.glfw.GLFW;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Mod.EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public class AnvilEnchantLookupHandler {

    static final KeyMapping KEY_LOOKUP = new KeyMapping(
            "key.jei_commands.anvil_enchant_lookup",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_RIGHT_CONTROL,
            "key.categories.jei_commands"
    );

    private static boolean prevDown;

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        long w = Minecraft.getInstance().getWindow().getWindow();
        boolean nowDown = InputConstants.isKeyDown(w, GLFW.GLFW_KEY_RIGHT_CONTROL);

        boolean triggered;
        if (nowDown && !prevDown) {
            // rising edge (key just pressed)
            JeiCommandsMod.LOGGER.info("[AnvilLookup] RIGHT_CTRL rising edge — raw input triggered");
            triggered = true;
        } else if (KEY_LOOKUP.consumeClick()) {
            JeiCommandsMod.LOGGER.info("[AnvilLookup] RIGHT_CTRL consumeClick triggered");
            triggered = true;
        } else {
            triggered = false;
        }
        prevDown = nowDown;
        if (!triggered) return;

        long window = Minecraft.getInstance().getWindow().getWindow();
        JeiCommandsMod.LOGGER.info("[AnvilLookup] trigger — isKeyDown(L_CTRL)={} isKeyDown(R_CTRL)={} hasControlDown()={}",
                InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_CONTROL),
                InputConstants.isKeyDown(window, GLFW.GLFW_KEY_RIGHT_CONTROL),
                Screen.hasControlDown());

        IJeiRuntime runtime = JeiCommandsPlugin.runtime;
        if (runtime == null) {
            JeiCommandsMod.LOGGER.info("[AnvilLookup] runtime is null");
            return;
        }

        JeiCommandsMod.LOGGER.info("[AnvilLookup] calling getTargetItem...");
        ItemStack target = getTargetItem(runtime);
        if (target.isEmpty()) {
            JeiCommandsMod.LOGGER.info("[AnvilLookup] target item is empty");
            return;
        }
        JeiCommandsMod.LOGGER.info("[AnvilLookup] target={}", target);

        Map<Enchantment, Integer> enchants = EnchantmentHelper.getEnchantments(target);
        JeiCommandsMod.LOGGER.info("[AnvilLookup] enchants.size={}", enchants.size());
        if (tryShowProxyEffectPage(runtime, target)) return;
        List<IFocus<?>> effectFocuses = buildJeedEffectFocuses(runtime, target);
        JeiCommandsMod.LOGGER.info("[AnvilLookup] effectFocuses={}", effectFocuses.size());

        List<JeiAnvilInfoCategory.Entry> enchantEntries = JeiAnvilInfoCategory.getCachedEnchantEntries();
        JeiCommandsMod.LOGGER.info("[AnvilLookup] total entries={}", enchantEntries.size());
        List<JeiAnvilInfoCategory.Entry> filtered = enchantEntries.stream()
                .filter(e -> e.enchantment() != null && enchants.containsKey(e.enchantment()))
                .toList();
        JeiCommandsMod.LOGGER.info("[AnvilLookup] filtered={}", filtered.size());

        if (filtered.isEmpty() && effectFocuses.isEmpty()) {
            if (tryShowRepairEntries(runtime, target)) return;
            if (enchants.isEmpty()) {
                sendChat(Component.translatable("jei_commands.anvil_lookup.no_enchantments"));
                return;
            }
            sendChat(Component.translatable("jei_commands.anvil_lookup.no_match"));
            return;
        }

        if (!filtered.isEmpty() && !effectFocuses.isEmpty()) {
            List<IFocus<?>> focuses = new ArrayList<>();
            focuses.addAll(buildEnchantedBookFocuses(runtime, enchants, filtered));
            focuses.addAll(effectFocuses);
            runtime.getRecipesGui().show(focuses);
            JeiCommandsMod.LOGGER.info("[AnvilLookup] show combined anvil+JEED focuses={}", focuses.size());
            return;
        }

        if (!effectFocuses.isEmpty()) {
            runtime.getRecipesGui().show(effectFocuses);
            JeiCommandsMod.LOGGER.info("[AnvilLookup] show JEED effect focuses={}", effectFocuses.size());
            return;
        }

        Optional<IRecipeCategory<JeiAnvilInfoCategory.Entry>> catOpt = getAnvilCategory(runtime);
        JeiCommandsMod.LOGGER.info("[AnvilLookup] category found={}", catOpt.isPresent());
        if (catOpt.isEmpty()) return;

        IFocus<ItemStack> focus = runtime.getJeiHelpers().getFocusFactory()
                .createFocus(RecipeIngredientRole.OUTPUT, VanillaTypes.ITEM_STACK, target);
        runtime.getRecipesGui().showRecipes(catOpt.get(), filtered, List.of(focus));
        JeiCommandsMod.LOGGER.info("[AnvilLookup] showRecipes called");
    }

    /**
     * Fallback for items with no enchantment and no potion effect: if the hovered item appears in
     * the merged anvil page as a repairable item or a repair material, open those entries instead
     * of only reporting "no enchantments". Covers both vanilla materials and modded repair data
     * (e.g. Iron's Spells armor/weapons), because the repair entries are built structurally.
     */
    private static boolean tryShowRepairEntries(IJeiRuntime runtime, ItemStack target) {
        List<JeiAnvilInfoCategory.Entry> repairEntries =
                JeiAnvilInfoCategory.findRepairEntriesFor(target.getItem());
        if (repairEntries.isEmpty()) return false;

        Optional<IRecipeCategory<JeiAnvilInfoCategory.Entry>> catOpt = getAnvilCategory(runtime);
        if (catOpt.isEmpty()) return false;

        boolean materialSide = JeiAnvilInfoCategory.isMaterialSide(repairEntries, target.getItem());
        IFocus<ItemStack> focus = runtime.getJeiHelpers().getFocusFactory().createFocus(
                materialSide ? RecipeIngredientRole.INPUT : RecipeIngredientRole.OUTPUT,
                VanillaTypes.ITEM_STACK,
                new ItemStack(target.getItem()));
        runtime.getRecipesGui().showRecipes(catOpt.get(), repairEntries, List.of(focus));
        JeiCommandsMod.LOGGER.info("[AnvilLookup] show repair entries={} materialSide={}",
                repairEntries.size(), materialSide);
        return true;
    }

    private static List<IFocus<?>> buildEnchantedBookFocuses(IJeiRuntime runtime,
            Map<Enchantment, Integer> enchants, List<JeiAnvilInfoCategory.Entry> filtered) {
        List<IFocus<?>> focuses = new ArrayList<>();
        for (JeiAnvilInfoCategory.Entry entry : filtered) {
            Enchantment enchantment = entry.enchantment();
            if (enchantment == null) continue;
            Integer level = enchants.get(enchantment);
            if (level == null) continue;
            ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
            EnchantmentHelper.setEnchantments(Map.of(enchantment, level), book);
            focuses.add(runtime.getJeiHelpers().getFocusFactory()
                    .createFocus(RecipeIngredientRole.INPUT, VanillaTypes.ITEM_STACK, book));
        }
        return focuses;
    }

    /**
     * 代理页开着时，RightCtrl 显式打开我们自己的药水效果列表页。
     *
     * <p>老逻辑用 INPUT focus 让 JEI 自动匹配，但代理页把效果挂在 OUTPUT 槽、实例又是无时长的
     * {@code new MobEffectInstance(effect)}，扫描出的带时长实例按 role + 实例都匹配不上——
     * 日志会打 {@code show JEED effect focuses=N}，实际页面却不开。这里按效果 ID 找到代理页的
     * {@code Page}，直接 {@code showRecipes} 指定类别与页，绕开自动匹配。</p>
     *
     * @return true = 本次 RightCtrl 已被药水页消费，不再走铁砧分支
     */
    private static boolean tryShowProxyEffectPage(IJeiRuntime runtime, ItemStack target) {
        if (!JeedPageConfig.isProxy()) return false;
        List<MobEffectInstance> effects = collectEffectInstances(target);
        if (effects.isEmpty()) return false;
        Set<String> ids = new LinkedHashSet<>();
        for (MobEffectInstance instance : effects) {
            ResourceLocation id = BuiltInRegistries.MOB_EFFECT.getKey(instance.getEffect());
            if (id != null) ids.add(id.toString());
        }
        List<JeiJeedEffectListCategory.Page> pages = ClientJeedPage.pagesFor(ids);
        if (pages.isEmpty()) return false;
        var category = runtime.getRecipeManager()
                .getRecipeCategory(JeiJeedEffectListCategory.RECIPE_TYPE);
        if (category == null) return false;
        runtime.getRecipesGui().showRecipes(category, pages, List.of());
        JeiCommandsMod.LOGGER.info("[AnvilLookup] show proxy pages={}", pages.size());
        return true;
    }

    private static List<IFocus<?>> buildJeedEffectFocuses(IJeiRuntime runtime, ItemStack target) {
        Optional<IIngredientType<MobEffectInstance>> typeOpt = runtime.getIngredientManager()
                .getIngredientTypeChecked(MobEffectInstance.class);
        if (typeOpt.isEmpty()) return List.of();

        List<MobEffectInstance> effects = collectEffectInstances(target);
        if (effects.isEmpty()) return List.of();

        List<IFocus<?>> focuses = new ArrayList<>();
        for (MobEffectInstance effect : effects) {
            ResourceLocation id = BuiltInRegistries.MOB_EFFECT.getKey(effect.getEffect());
            // 诊断：该效果在 JEI 侧是否可见（被 JEED hidden/jei_commands hide 后 visible=false，
            // JEED 就不会注册对应 recipe，focus 匹配不到 → JEI 打开但没有 JEED 页面）
            try {
                Optional<?> typedOpt = runtime.getIngredientManager()
                        .createTypedIngredient(typeOpt.get(), effect);
                boolean visible = typedOpt.isPresent()
                        && runtime.getIngredientVisibility().isIngredientVisible(
                                (mezz.jei.api.ingredients.ITypedIngredient<?>) typedOpt.get());
                JeiCommandsMod.LOGGER.info("[AnvilLookup] jeed focus effect={} visible={}", id, visible);
            } catch (Throwable t) {
                JeiCommandsMod.LOGGER.info("[AnvilLookup] jeed focus effect={} visible-check failed: {}",
                        id, t.toString());
            }
            focuses.add(runtime.getJeiHelpers().getFocusFactory()
                    .createFocus(RecipeIngredientRole.INPUT, typeOpt.get(), effect));
        }
        return focuses;
    }

    /**
     * 右 Ctrl 聚焦用的效果列表。装了 Healthy Diet 就借用它那份统一扫描
     * （{@code FoodEffectScanUtil.scanInstances(stack, true, true)}：原生食物 / 药水 NBT / LSO 饮水反射 /
     * HD 配置效果 / tooltip 文本兜底），再按 HD 的「清除效果」列表过滤（2026-09-29 用户要求，
     * 与 HD 的 D 模式所见一致）；全程反射，HD 未装 / 失败时回落本类自己的实现。
     */
    private static List<MobEffectInstance> collectEffectInstances(ItemStack stack) {
        List<MobEffectInstance> scanned = collectFromHealthyDiet(stack);
        if (scanned == null) scanned = collectOwnEffectInstances(stack);
        return filterSuppressedEffects(stack, scanned);
    }

    /** HD 的 FoodEffectScanUtil.scanInstances(stack, true, true)；不可用返回 null（回落自实现）。 */
    private static List<MobEffectInstance> collectFromHealthyDiet(ItemStack stack) {
        if (!ModList.get().isLoaded("healthy_diet")) return null;
        try {
            Class<?> util = Class.forName("com.xioyim.healthy_diet.client.FoodEffectScanUtil");
            Method scan = util.getMethod("scanInstances", ItemStack.class, boolean.class, boolean.class);
            Object result = scan.invoke(null, stack, true, true);
            if (result instanceof List<?> list) {
                List<MobEffectInstance> out = new ArrayList<>(list.size());
                for (Object entry : list) {
                    if (entry instanceof MobEffectInstance instance) out.add(instance);
                }
                return out;
            }
        } catch (Throwable t) {
            JeiCommandsMod.LOGGER.warn("[AnvilLookup] Healthy Diet effect scan unavailable, using built-in scan", t);
        }
        return null;
    }

    /** 去掉 HD「清除效果」列表里的效果；HD 未装 / 读取失败返回原表。 */
    private static List<MobEffectInstance> filterSuppressedEffects(ItemStack stack, List<MobEffectInstance> in) {
        Set<String> suppressed = healthyDietSuppressedIds(stack);
        if (suppressed.isEmpty()) return in;
        List<MobEffectInstance> out = new ArrayList<>(in.size());
        for (MobEffectInstance instance : in) {
            ResourceLocation id = BuiltInRegistries.MOB_EFFECT.getKey(instance.getEffect());
            if (id == null || !suppressed.contains(id.toString())) out.add(instance);
        }
        return out;
    }

    /** HD 的 suppressedEffectIds（配置列表 + 列表非空时这份食物的固有效果）；不可用返回空集。 */
    private static Set<String> healthyDietSuppressedIds(ItemStack stack) {
        if (!ModList.get().isLoaded("healthy_diet")) return Set.of();
        try {
            Class<?> configManager = Class.forName("com.xioyim.healthy_diet.common.config.ConfigManager");
            Object rule = configManager.getMethod("effectiveItemRule", ItemStack.class).invoke(null, stack);
            if (rule == null) return Set.of();
            Class<?> clientEvents = Class.forName("com.xioyim.healthy_diet.client.HealthyDietClientEvents");
            Object ids = clientEvents.getMethod("suppressedEffectIds", ItemStack.class, rule.getClass())
                    .invoke(null, stack, rule);
            if (ids instanceof Set<?> set) {
                Set<String> out = new LinkedHashSet<>();
                for (Object id : set) {
                    if (id != null) out.add(id.toString());
                }
                return out;
            }
        } catch (Throwable t) {
            JeiCommandsMod.LOGGER.warn("[AnvilLookup] Failed to read Healthy Diet suppressed effects", t);
        }
        return Set.of();
    }

    /** 本类自己的效果扫描（HD 未装或反射失败时兜底）：原生食物 + 药水 NBT + HD 配置 + tooltip 文本。 */
    private static List<MobEffectInstance> collectOwnEffectInstances(ItemStack stack) {
        List<MobEffectInstance> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        Minecraft mc = Minecraft.getInstance();

        if (stack.isEdible() && mc.player != null) {
            FoodProperties food = stack.getFoodProperties(mc.player);
            if (food != null) {
                for (var pair : food.getEffects()) addEffect(out, seen, pair.getFirst());
            }
        }

        for (MobEffectInstance instance : PotionUtils.getMobEffects(stack)) addEffect(out, seen, instance);
        addHealthyDietConfiguredEffects(out, seen, stack);
        addTooltipNamedEffects(out, seen, stack);
        return out;
    }

    private static void addEffect(List<MobEffectInstance> out, Set<String> seen, MobEffectInstance instance) {
        ResourceLocation id = BuiltInRegistries.MOB_EFFECT.getKey(instance.getEffect());
        if (id != null && seen.add(id.toString())) out.add(instance);
    }

    private static void addHealthyDietConfiguredEffects(List<MobEffectInstance> out, Set<String> seen, ItemStack stack) {
        if (!ModList.get().isLoaded("healthy_diet")) return;
        ResourceLocation itemId = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (itemId == null) return;
        try {
            Class<?> manager = Class.forName("com.xioyim.healthy_diet.common.config.ConfigManager");
            Method getItemConfig = manager.getMethod("getItemConfig", String.class);
            Object config = getItemConfig.invoke(null, itemId.toString());
            if (config == null) return;
            Object effectsObj = config.getClass().getField("effects").get(config);
            if (!(effectsObj instanceof List<?> effects)) return;
            for (Object entry : effects) {
                String effectId = String.valueOf(entry.getClass().getField("effect").get(entry));
                MobEffect effect = ForgeRegistries.MOB_EFFECTS.getValue(ResourceLocation.tryParse(effectId));
                if (effect == null) continue;
                int duration = entry.getClass().getField("duration").getInt(entry);
                int level = entry.getClass().getField("level").getInt(entry);
                addEffect(out, seen, new MobEffectInstance(effect, Math.max(1, duration), Math.max(0, level)));
            }
        } catch (Throwable t) {
            JeiCommandsMod.LOGGER.warn("[AnvilLookup] Failed to read Healthy Diet configured effects", t);
        }
    }

    private static void addTooltipNamedEffects(List<MobEffectInstance> out, Set<String> seen, ItemStack stack) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        scanTooltipLines(out, seen, stack);
        // 再扫一遍干净原型栈（与 HD 自动扫描的 new ItemStack(item) 输入一致）：
        // 真实栈的 tooltip 可能因 NBT/按键等上下文缺少效果名行，干净栈能补上相同结果
        ItemStack clean = new ItemStack(stack.getItem());
        if (!ItemStack.matches(clean, stack)) {
            scanTooltipLines(out, seen, clean);
        }
    }

    private static void scanTooltipLines(List<MobEffectInstance> out, Set<String> seen, ItemStack stack) {
        Minecraft mc = Minecraft.getInstance();
        List<Component> tooltip;
        try {
            tooltip = stack.getTooltipLines(mc.player, TooltipFlag.Default.NORMAL);
        } catch (Throwable t) {
            return;
        }
        for (Component line : tooltip) {
            String text = line.getString().trim();
            if (text.isEmpty()) continue;
            for (MobEffect effect : ForgeRegistries.MOB_EFFECTS.getValues()) {
                ResourceLocation id = ForgeRegistries.MOB_EFFECTS.getKey(effect);
                if (id == null || seen.contains(id.toString())) continue;
                String name = effect.getDisplayName().getString().trim();
                // 效果行格式为 "Name（mm:ss）"，非效果描述句不会带"（"；
                // 仅当文本中出现 "Name（" 或整行等于 Name 时才判定，避免"曳光追踪…会发光"误判"发光"
                if (name.length() >= 2 && isEffectLine(text, name)) {
                    addEffect(out, seen, new MobEffectInstance(effect));
                }
            }
        }
    }

    private static boolean isEffectLine(String text, String name) {
        if (text.equals(name)) return true;
        return text.contains(name + "（") || text.contains(name + " (") || text.contains(name + "(");
    }

    private static ItemStack getTargetItem(IJeiRuntime runtime) {
        ItemStack stack;
        int step = 0;

        stack = runtime.getIngredientListOverlay().getIngredientUnderMouse(VanillaTypes.ITEM_STACK);
        step = 1;
        if (stack != null && !stack.isEmpty()) {
            JeiCommandsMod.LOGGER.info("[AnvilLookup] target from ingredientListOverlay step={}", step);
            return stack;
        }

        try {
            stack = runtime.getBookmarkOverlay().getIngredientUnderMouse(VanillaTypes.ITEM_STACK);
            step = 2;
            if (stack != null && !stack.isEmpty()) {
                JeiCommandsMod.LOGGER.info("[AnvilLookup] target from bookmarkOverlay step={}", step);
                return stack;
            }
        } catch (Exception ignored) {}

        stack = runtime.getRecipesGui().getIngredientUnderMouse(VanillaTypes.ITEM_STACK).orElse(ItemStack.EMPTY);
        step = 3;
        if (!stack.isEmpty()) {
            JeiCommandsMod.LOGGER.info("[AnvilLookup] target from recipesGui step={}", step);
            return stack;
        }

        Screen screen = Minecraft.getInstance().screen;
        JeiCommandsMod.LOGGER.info("[AnvilLookup] screen={}", screen != null ? screen.getClass().getSimpleName() : "null");
        if (screen instanceof AbstractContainerScreen<?> cs) {
            try {
                Slot slot = findHoveredSlot(cs);
                step = 4;
                if (slot != null && slot.hasItem()) {
                    JeiCommandsMod.LOGGER.info("[AnvilLookup] target from containerSlot step={} item={}", step, slot.getItem());
                    return slot.getItem();
                }
                JeiCommandsMod.LOGGER.info("[AnvilLookup] containerSlot is null or empty");
            } catch (Exception e) {
                JeiCommandsMod.LOGGER.info("[AnvilLookup] hoveredSlot reflect failed: {}", e.getMessage());
            }
        }

        if (Minecraft.getInstance().hitResult instanceof EntityHitResult ehr) {
            Entity entity = ehr.getEntity();
            step = 5;
            if (entity instanceof ItemEntity ie) {
                JeiCommandsMod.LOGGER.info("[AnvilLookup] target from ItemEntity step={}", step);
                return ie.getItem();
            }
            stack = entity.getPickResult();
            if (!stack.isEmpty()) {
                JeiCommandsMod.LOGGER.info("[AnvilLookup] target from Entity.getPickResult step={}", step);
                return stack;
            }
        }

        JeiCommandsMod.LOGGER.info("[AnvilLookup] no target found after step={}", step);
        return ItemStack.EMPTY;
    }

    /**
     * Robust lookup of the hovered container slot across mappings: {@code hoveredSlot} has
     * different names in official (dev) vs SRG (production) mappings, so search every declared
     * field of {@link AbstractContainerScreen} for one whose type is {@link Slot} and whose value
     * is currently non-null.
     */
    private static Slot findHoveredSlot(AbstractContainerScreen<?> screen) {
        for (Field f : AbstractContainerScreen.class.getDeclaredFields()) {
            if (f.getType() != Slot.class) continue;
            try {
                f.setAccessible(true);
                Object v = f.get(screen);
                if (v instanceof Slot slot) return slot;
            } catch (IllegalAccessException ignored) {}
        }
        return null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Optional<IRecipeCategory<JeiAnvilInfoCategory.Entry>> getAnvilCategory(IJeiRuntime runtime) {
        return (Optional) runtime.getRecipeManager()
                .createRecipeCategoryLookup()
                .limitTypes(List.of(JeiAnvilInfoCategory.RECIPE_TYPE))
                .get()
                .findFirst();
    }

    private static void sendChat(Component msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(
                    Component.translatable("jei_commands.chat.prefix").withStyle(ChatFormatting.GRAY)
                            .append(msg.copy().withStyle(ChatFormatting.YELLOW)),
                    true);
        }
    }
}
