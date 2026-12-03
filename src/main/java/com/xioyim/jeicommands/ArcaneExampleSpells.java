package com.xioyim.jeicommands;

import io.redspace.ironsspellbooks.api.config.DefaultConfig;
import io.redspace.ironsspellbooks.api.magic.MagicData;
import io.redspace.ironsspellbooks.api.registry.SchoolRegistry;
import io.redspace.ironsspellbooks.api.registry.SpellRegistry;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import io.redspace.ironsspellbooks.api.spells.CastSource;
import io.redspace.ironsspellbooks.api.spells.CastType;
import io.redspace.ironsspellbooks.api.spells.SpellRarity;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.Map;

/**
 * Registers one hidden, disabled {@code "example scroll ability"} per school. They are wired into
 * the affinity-ring example stacks so the ring renderer shows each school's own ring model, without
 * binding a real spell (bonus 0, no castable effect). Registered only when Iron's Spells is loaded.
 *
 * <p>The spells are marked deprecated/disabled in their {@link DefaultConfig}, so Iron's
 * {@code getEnabledSpells()} never emits scroll or anvil recipes for them and they stay out of
 * normal spell lists.</p>
 */
public final class ArcaneExampleSpells {

    public static final String[] SCHOOLS = {
            "fire", "ice", "lightning", "holy", "ender", "blood", "evocation", "nature", "eldritch"
    };

    private static final Map<String, ResourceLocation> SCHOOL_RESOURCES = Map.of(
            "fire", SchoolRegistry.FIRE_RESOURCE,
            "ice", SchoolRegistry.ICE_RESOURCE,
            "lightning", SchoolRegistry.LIGHTNING_RESOURCE,
            "holy", SchoolRegistry.HOLY_RESOURCE,
            "ender", SchoolRegistry.ENDER_RESOURCE,
            "blood", SchoolRegistry.BLOOD_RESOURCE,
            "evocation", SchoolRegistry.EVOCATION_RESOURCE,
            "nature", SchoolRegistry.NATURE_RESOURCE,
            "eldritch", SchoolRegistry.ELDRITCH_RESOURCE
    );

    private static final DeferredRegister<AbstractSpell> SPELLS =
            DeferredRegister.create(SpellRegistry.SPELL_REGISTRY_KEY, JeiCommandsMod.MOD_ID);

    private ArcaneExampleSpells() {}

    /** Must run from the mod constructor, before registry events. */
    public static void register(IEventBus modEventBus) {
        for (String school : SCHOOLS) {
            SPELLS.register("example_scroll_ability_" + school,
                    () -> new ExampleSpell(school, SCHOOL_RESOURCES.get(school)));
        }
        SPELLS.register(modEventBus);
        JeiCommandsMod.LOGGER.info("[ArcaneExample] registered {} example scroll abilities", SCHOOLS.length);
    }

    public static String spellId(String school) {
        return JeiCommandsMod.MOD_ID + ":example_scroll_ability_" + school;
    }

    public static final class ExampleSpell extends AbstractSpell {

        private final ResourceLocation spellId;
        private final DefaultConfig defaultConfig;

        private ExampleSpell(String school, ResourceLocation schoolResource) {
            this.spellId = JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "example_scroll_ability_" + school);
            this.defaultConfig = new DefaultConfig()
                    .setMinRarity(SpellRarity.COMMON)
                    .setSchoolResource(schoolResource)
                    .setMaxLevel(1)
                    .setCooldownSeconds(0)
                    .setDeprecated(true)
                    .build();
            this.baseManaCost = 0;
            this.manaCostPerLevel = 0;
            this.baseSpellPower = 0;
            this.spellPowerPerLevel = 0;
            this.castTime = 0;
        }

        @Override
        public ResourceLocation getSpellResource() {
            return this.spellId;
        }

        @Override
        public DefaultConfig getDefaultConfig() {
            return this.defaultConfig;
        }

        @Override
        public CastType getCastType() {
            return CastType.INSTANT;
        }

        @Override
        public MutableComponent getDisplayName(Player player) {
            return Component.translatable("jei_commands.spell.example_scroll_ability");
        }

        @Override
        public void onCast(Level world, int spellLevel, LivingEntity entity,
                           CastSource castSource, MagicData playerMagicData) {
            // Intentionally inert: visual marker only.
        }
    }
}
