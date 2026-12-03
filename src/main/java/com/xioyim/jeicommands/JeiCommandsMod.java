package com.xioyim.jeicommands;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.nio.file.Path;

@Mod(JeiCommandsMod.MOD_ID)
public class JeiCommandsMod {

    public static final String MOD_ID = "jei_commands";
    public static final Logger LOGGER = LogUtils.getLogger();
    public static final Path CONFIG_DIR = FMLPaths.CONFIGDIR.get().resolve("jei_command");

    // ResourceLocation.fromNamespaceAndPath / parse 是 Forge 47.2+ 才有的，NeoForge 1.20.1（47.1.x）没有，
    // 调了就 NoSuchMethodError 拒载。两边都有的只剩构造器（Forge 47.4 标了 forRemoval），统一从这里建。
    @SuppressWarnings("removal")
    public static ResourceLocation rl(String namespace, String path) {
        return new ResourceLocation(namespace, path);
    }

    /** 同 {@code ResourceLocation.parse}：非法 id 抛 {@code ResourceLocationException}。 */
    @SuppressWarnings("removal")
    public static ResourceLocation rl(String id) {
        return new ResourceLocation(id);
    }

    public JeiCommandsMod() {
        // Forge 1.20.1 instantiates the mod with a no-arg constructor (FMLModContainer calls
        // getDeclaredConstructor()), so the mod event bus must be obtained from the context.
        // Hidden per-school "example scroll ability" spells for the Arcane Anvil ring page;
        // guarded so our class is never loaded when Iron's Spells is absent.
        if (ModList.get().isLoaded("irons_spellbooks")) {
            ArcaneExampleSpells.register(FMLJavaModLoadingContext.get().getModEventBus());
        }
        // Phase 4：2.7.0 之前的 jei_fuel.toml 一个文件三段 → 拆成 jei_burn_times.toml（服务端权威）
        // + jei_fuel_hide.toml（客户端显示过滤），旧文件改名留档。双端都跑（服务端也读 burn 文件）。
        FuelConfigMigration.migrate();
        // Register the server→client network channel for JEI open-GUI packets.
        Network.register();
        // Load every config through the registry (single source of truth; same set as the old
        // hand-written list here). info_page must be loaded before JeiCommandsPlugin reads it —
        // the plugin registers later during client setup, so this ordering still holds.
        Configs.loadAll();
    }
}
