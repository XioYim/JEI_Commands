package com.xioyim.jeicommands;

import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.concurrent.CompletableFuture;

@Mod.EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class ClientEventHandler {

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        var dispatcher = event.getDispatcher();

        // /jeiitemr <item> [category <categoryId>]
        dispatcher.register(Commands.literal("jeiitemr")
                .requires(src -> src.hasPermission(0))
                .then(Commands.argument("item", ResourceLocationArgument.id())
                        .suggests((ctx, builder) -> suggestItems(builder))
                        .executes(CommandHelper::executeItemRecipe)
                        .then(Commands.literal("category")
                                .then(Commands.argument("category", ResourceLocationArgument.id())
                                        .executes(CommandHelper::executeItemRecipeAtCategory)))));

        // /jeiitemu <item> [category <categoryId>]
        dispatcher.register(Commands.literal("jeiitemu")
                .requires(src -> src.hasPermission(0))
                .then(Commands.argument("item", ResourceLocationArgument.id())
                        .suggests((ctx, builder) -> suggestItems(builder))
                        .executes(CommandHelper::executeItemUsage)
                        .then(Commands.literal("category")
                                .then(Commands.argument("category", ResourceLocationArgument.id())
                                        .executes(CommandHelper::executeItemUsageAtCategory)))));

        // /jeiiteme <effect>
        dispatcher.register(Commands.literal("jeiiteme")
                .requires(src -> src.hasPermission(0))
                .then(Commands.argument("effect", ResourceLocationArgument.id())
                        .suggests((ctx, builder) -> suggestEffects(builder))
                        .executes(CommandHelper::executeEffect)));
    }

    private static CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestItems(
            SuggestionsBuilder builder) {
        String remaining = builder.getRemaining().toLowerCase();
        ForgeRegistries.ITEMS.getKeys().stream()
                .map(net.minecraft.resources.ResourceLocation::toString)
                .filter(s -> s.contains(remaining))
                .sorted()
                .limit(100)
                .forEach(builder::suggest);
        return builder.buildFuture();
    }

    private static CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestEffects(
            SuggestionsBuilder builder) {
        String remaining = builder.getRemaining().toLowerCase();
        ForgeRegistries.MOB_EFFECTS.getKeys().stream()
                .map(net.minecraft.resources.ResourceLocation::toString)
                .filter(s -> s.contains(remaining))
                .sorted()
                .limit(100)
                .forEach(builder::suggest);
        return builder.buildFuture();
    }
}
