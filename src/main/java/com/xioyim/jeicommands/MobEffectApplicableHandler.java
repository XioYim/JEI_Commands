package com.xioyim.jeicommands;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.event.entity.living.MobEffectEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

// 不限 Dist——效果实际生效判定在服务端跑（单人模式就是内置服务器），只在客户端注册的话
// 单人模式照样能拦到（同一个 JVM），但如果这个包哪天上了专用服务器，服务端也需要装这份逻辑。
//
// MobEffectEvent.Applicable 带 @HasResult，是 Forge 专门给"这个效果能不能施加到这个实体"这个
// 判断用的事件——不管来源是 /effect 指令、喝药水、吃自带效果的食物、信标、潮涌核心，只要走的是
// LivingEntity.addEffect(...)，最终都会触发这个事件。设成 DENY 之后，这些来源全部会施加失败，
// 效果本身还留在注册表里（没有真的从游戏里删除注册项，避免引用它的物品/配方出问题），只是
// "永远生效不了"，等同于玩家体验上这个效果不存在。
@Mod.EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class MobEffectApplicableHandler {

    @SubscribeEvent
    public static void onApplicable(MobEffectEvent.Applicable event) {
        ResourceLocation id = ForgeRegistries.MOB_EFFECTS.getKey(event.getEffectInstance().getEffect());
        if (id != null && JeedEffectConfig.isDisabledAuthority(id.toString())) {
            event.setResult(Event.Result.DENY);
        }
    }
}
