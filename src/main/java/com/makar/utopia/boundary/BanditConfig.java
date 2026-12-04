package com.makar.utopia.boundary;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlWriter;
import com.makar.utopia.Utopia;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.event.config.ModConfigEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;

public final class BanditConfig {
    private static final String NEUTRAL = "neutralChance";
    private static final String MARKET = "blackMarketChance";
    private static final String RATES_VERSION = "spawnRatesVersion";
    private static final int CURRENT_RATES_VERSION = 2;
    private static final double DEFAULT_NEUTRAL_CHANCE = 0.15;
    private static final double DEFAULT_MARKET_CHANCE = 0.50;

    public static final ForgeConfigSpec SPEC;
    static final ForgeConfigSpec.BooleanValue ENABLED;
    static final ForgeConfigSpec.DoubleValue NEUTRAL_CHANCE;
    static final ForgeConfigSpec.DoubleValue MARKET_CHANCE;
    static final ForgeConfigSpec.IntValue GLOBAL_LIMIT;

    static {
        var builder = new ForgeConfigSpec.Builder();
        ENABLED = builder.define("enabled", true);
        NEUTRAL_CHANCE = builder.comment("Chance per minute per occupied neutral 64x64 sector.")
                .defineInRange(NEUTRAL, DEFAULT_NEUTRAL_CHANCE, 0, 1);
        MARKET_CHANCE = builder.comment("Chance per minute for the occupied Black Market district.")
                .defineInRange(MARKET, DEFAULT_MARKET_CHANCE, 0, 1);
        GLOBAL_LIMIT = builder.comment("Maximum number of active bandits in Lesetsk.")
                .defineInRange("globalLimit", 8, 1, 32);
        builder.comment("Internal spawn-rate migration version.").defineInRange(RATES_VERSION, 1, 1, Integer.MAX_VALUE);
        SPEC = builder.build();
    }

    public static void migrateRates(ModConfigEvent.Loading event) {
        var config = event.getConfig();
        if (config.getSpec() != SPEC || !(config.getConfigData() instanceof CommentedFileConfig file)
                || file.getInt(RATES_VERSION) >= CURRENT_RATES_VERSION) return;

        var updated = CommentedConfig.copy(file, LinkedHashMap::new);
        boolean neutralWasDefault = Double.valueOf(0.05).equals(updated.get(NEUTRAL));
        boolean marketWasDefault = Double.valueOf(0.35).equals(updated.get(MARKET));
        if (neutralWasDefault) updated.set(NEUTRAL, DEFAULT_NEUTRAL_CHANCE);
        if (marketWasDefault) updated.set(MARKET, DEFAULT_MARKET_CHANCE);
        updated.set(RATES_VERSION, CURRENT_RATES_VERSION);

        Path destination = file.getNioPath();
        try {
            if (neutralWasDefault || marketWasDefault) {
                Path backup = Files.createTempFile(destination.getParent(), "utopia-bandits-v1-", ".toml.bak");
                Files.copy(destination, backup, StandardCopyOption.REPLACE_EXISTING);
            }
            Path temporary = Files.createTempFile(destination.getParent(), "utopia-bandits-", ".tmp");
            try {
                try (var writer = Files.newBufferedWriter(temporary)) {
                    new TomlWriter().write(updated, writer);
                }
                Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
            file.load();
            SPEC.afterReload();
        } catch (IOException | RuntimeException failure) {
            Utopia.LOGGER.error("Could not migrate bandit spawn chances in {}", destination, failure);
        }
    }

    private BanditConfig() { }
}
