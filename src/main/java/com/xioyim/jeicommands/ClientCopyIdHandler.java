package com.xioyim.jeicommands;

import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.runtime.IClickableIngredient;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.MouseHandler;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.Optional;

// 开关由 CopyIdConfig 控制（默认关闭，/jeicopyid on 开启）。开启后按住 Alt 复制 ID 分三条独立路径：
//
// 路径一（原版物品，反编译 D:\Mods\QuickCopy 得到的思路）：监听 ItemTooltipEvent + Screen.hasAltDown()。
// 这个事件只要有 ItemStack 的 tooltip 在渲染就会触发——不管是玩家物品栏、任意容器界面，还是 JEI
// 自己的摄取物列表/收藏栏/配方查看页面里的物品格子，只要显示的是 ItemStack 的 tooltip 就一定会走
// 这个事件，天然覆盖所有场景，不需要逐个适配某个具体界面。
//
// 路径二（JEI 认识、但不是 ItemStack 的摄取物，比如 JEED 注册的药水效果）：这类摄取物走的是 JEI
// 自己的 IIngredientRenderer，不经过 ItemTooltipEvent，必须用 JEI API 单独查——按客户端 tick 检查
// （不用按键事件，这样 Alt 按住不放、鼠标移到别的摄取物上也能连续生效），依次尝试：
//   1. IIngredientListOverlay.getIngredientUnderMouse() —— 摄取物搜索列表
//   2. IBookmarkOverlay.getIngredientUnderMouse() —— 左侧收藏栏
//   3. IScreenHelper.getClickableIngredientUnderMouse(screen, mouseX, mouseY) —— 兜底，
//      覆盖 JEI 自己的配方查看页面（R/U 打开的那个界面）里的摄取物格子，也就是 JEED 药水效果页面
//      这种情况；ItemStack 类型的结果在这里跳过，交给路径一处理，避免重复判断。
//
// 路径三（准星对准世界里的方块，没有 Screen 打开时）：QuickCopy 这部分是靠注册一个 Jade
// （WAILA）方块组件 provider 实现的，依赖 Jade 才能工作。这里不引入 Jade 依赖，直接读原版自己
// 就维护的 Minecraft.hitResult（每帧自动更新，玩家准星实际指向的方块/实体/空气），类型是
// BlockHitResult 就说明准星正对着一个方块，直接从 level 里取 BlockState 拿方块 ID——效果一样，
// 但不需要 Jade 装/开着才能用。
//
// 三条路径最终都走同一个 copyAndNotify()，用"剪贴板内容是否已经等于目标ID"做去重（跟 QuickCopy
// 的写法一致）——不加这个判断的话，Alt 按住不放时 ItemTooltipEvent 每帧都会触发一次，会疯狂重复
// 复制/放音效。
@Mod.EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public class ClientCopyIdHandler {

    private static boolean prevCopyKeyDown;

    // ─── 路径一：原版物品 tooltip ─────────────────────────────────────────────

    @SubscribeEvent
    public static void onItemTooltip(ItemTooltipEvent event) {
        if (!CopyIdConfig.isEnabled()) return;
        if (!isCopyKeyDown()) return;

        ResourceLocation id = ForgeRegistries.ITEMS.getKey(event.getItemStack().getItem());
        if (id != null) copyAndNotify(id);
    }

    // ─── 路径二：JEI 摄取物（非 ItemStack，如 JEED 药水效果） / 路径三：准星对准的方块 ──────

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (!CopyIdConfig.isEnabled()) return;

        boolean down = isCopyKeyDown();
        if (down != prevCopyKeyDown) {
            prevCopyKeyDown = down;
            JeiCommandsMod.LOGGER.info("[CopyId] COPY_KEY {} -> {}", down ? "pressed" : "released", down ? "scanning" : "stopped");
        }
        if (!down) return;

        Minecraft mc = Minecraft.getInstance();
        Screen screen = mc.screen;

        ResourceLocation id = screen != null
                ? findHoveredJeiIngredientId(mc, screen)
                : findLookedAtBlockId(mc);

        if (id != null) copyAndNotify(id);
    }

    /** Reads the raw GLFW state of the key the user has bound to Copy ID (falls back to Left Alt). */
    private static boolean isCopyKeyDown() {
        com.mojang.blaze3d.platform.InputConstants.Key key = JeiCommandsKeyRegistry.COPY_ID.getKey();
        if (key.getType() != com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM) return false;
        return com.mojang.blaze3d.platform.InputConstants.isKeyDown(
                Minecraft.getInstance().getWindow().getWindow(), key.getValue());
    }

    private static ResourceLocation findHoveredJeiIngredientId(Minecraft mc, Screen screen) {
        IJeiRuntime runtime = JeiCommandsPlugin.runtime;
        if (runtime == null) return null;

        Optional<ITypedIngredient<?>> hovered = runtime.getIngredientListOverlay().getIngredientUnderMouse();
        if (hovered.isEmpty()) hovered = runtime.getBookmarkOverlay().getIngredientUnderMouse();

        if (hovered.isPresent()) {
            if (hovered.get().getIngredient() instanceof ItemStack) return null; // 路径一已经处理过
            return resolveIngredientId(runtime, hovered.get());
        }
        return resolveClickableIngredientUnderMouse(runtime, mc, screen);
    }

    private static ResourceLocation findLookedAtBlockId(Minecraft mc) {
        HitResult hit = mc.hitResult;
        if (!(hit instanceof BlockHitResult blockHit) || hit.getType() != HitResult.Type.BLOCK) return null;
        if (mc.level == null) return null;

        Block block = mc.level.getBlockState(blockHit.getBlockPos()).getBlock();
        return ForgeRegistries.BLOCKS.getKey(block);
    }

    private static ResourceLocation resolveClickableIngredientUnderMouse(IJeiRuntime runtime, Minecraft mc, Screen screen) {
        Window window = mc.getWindow();
        MouseHandler mouse = mc.mouseHandler;
        double mouseX = mouse.xpos() * (double) window.getGuiScaledWidth() / window.getScreenWidth();
        double mouseY = mouse.ypos() * (double) window.getGuiScaledHeight() / window.getScreenHeight();

        Optional<IClickableIngredient<?>> clickable = runtime.getScreenHelper()
                .getClickableIngredientUnderMouse(screen, mouseX, mouseY)
                .findFirst();

        return clickable.map(c -> resolveClickable(runtime, c)).orElse(null);
    }

    // getIngredientType()/getIngredient() 而不是已被 JEI 标记待删除的 getTypedIngredient()
    private static <T> ResourceLocation resolveClickable(IJeiRuntime runtime, IClickableIngredient<T> clickable) {
        if (clickable.getIngredient() instanceof ItemStack) return null; // 路径一已经处理过
        try {
            IIngredientHelper<T> helper = runtime.getIngredientManager().getIngredientHelper(clickable.getIngredientType());
            return helper.getResourceLocation(clickable.getIngredient());
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.debug("[CopyId] Failed to resolve clickable ingredient id: {}", e.getMessage());
            return null;
        }
    }

    private static <T> ResourceLocation resolveIngredientId(IJeiRuntime runtime, ITypedIngredient<T> typed) {
        try {
            IIngredientHelper<T> helper = runtime.getIngredientManager().getIngredientHelper(typed.getType());
            return helper.getResourceLocation(typed.getIngredient());
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.debug("[CopyId] Failed to resolve ingredient id: {}", e.getMessage());
            return null;
        }
    }

    // ─── 共用：复制 + 去重 + 反馈 ─────────────────────────────────────────────

    private static void copyAndNotify(ResourceLocation id) {
        Minecraft mc = Minecraft.getInstance();
        String text = id.toString();
        if (text.equals(mc.keyboardHandler.getClipboard())) return; // 已经是这个值，避免按住 Alt 时每帧重复触发

        mc.keyboardHandler.setClipboard(text);
        if (mc.player != null) {
            mc.player.playSound(SoundEvents.PLAYER_LEVELUP, 999.0F, 2.0F);
            mc.player.displayClientMessage(
                    Component.translatable("jei_commands.copy_id.copied", text).withStyle(ChatFormatting.GREEN),
                    true);
        }
    }
}
