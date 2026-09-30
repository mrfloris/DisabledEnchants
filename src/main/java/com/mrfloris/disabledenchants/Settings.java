package com.mrfloris.disabledenchants;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;

/** Validated, immutable policy. Registry validation happens on the server thread. */
public record Settings(
        Set<String> disabledEnchantments, boolean discloseToPlayers,
        AnvilMode anvilMode, AnvilMode virtualAnvilMode, ExistingMode existingItems,
        boolean allowVillagerTrading, TradeMode villagerTradeMode,
        boolean allowLootTableRewards, boolean allowEnchantingBooks, boolean allowEnchantingItems,
        boolean allowFishingRewards, boolean allowMobDrops, boolean allowCrafting,
        boolean scanOpenContainers, int scanIntervalTicks, int playersPerTick, int maxNestedDepth) {
    public enum AnvilMode { STRIP, BLOCK, ALLOW }
    public enum ExistingMode { STRIP, KEEP }
    public enum TradeMode { REMOVE, STRIP }

    public Settings {
        disabledEnchantments = Collections.unmodifiableSet(new LinkedHashSet<>(disabledEnchantments));
    }

    public static Settings read(YamlConfiguration config) {
        var disabled = new LinkedHashSet<String>();
        Object entries = config.get("disabled-enchantments");
        if (!(entries instanceof java.util.List<?> list)) {
            throw new IllegalArgumentException("disabled-enchantments must be a YAML list");
        }
        for (Object entry : list) {
            if (!(entry instanceof String name)) {
                throw new IllegalArgumentException("disabled-enchantments entries must be strings");
            }
            disabled.add(normalizeKey(name));
        }
        return new Settings(disabled, bool(config, "disclose-to-players"),
                mode(config, "anvil.mode", AnvilMode.class),
                mode(config, "anvil.virtual-mode", AnvilMode.class),
                mode(config, "existing-items.mode", ExistingMode.class),
                bool(config, "sources.allow-villager-trading"),
                mode(config, "sources.villager-trade-mode", TradeMode.class),
                bool(config, "sources.allow-loot-table-rewards"),
                bool(config, "sources.allow-enchanting-books"),
                bool(config, "sources.allow-enchanting-items"),
                bool(config, "sources.allow-fishing-rewards"),
                bool(config, "sources.allow-mob-drops"),
                bool(config, "sources.allow-crafting"),
                bool(config, "existing-items.scan-open-containers"),
                integer(config, "existing-items.scan-interval-ticks", 1, 72000),
                integer(config, "existing-items.players-per-tick", 1, 1000),
                integer(config, "existing-items.max-nested-depth", 1, 32));
    }

    public static String normalizeKey(String input) {
        String normalized = input.trim().toLowerCase(Locale.ROOT);
        if (!normalized.contains(":")) normalized = normalized.replace(' ', '_').replace('-', '_');
        NamespacedKey key = NamespacedKey.fromString(normalized);
        if (key == null) throw new IllegalArgumentException("Invalid enchantment key: " + input);
        return key.toString();
    }

    private static boolean bool(YamlConfiguration config, String path) {
        if (!(config.get(path) instanceof Boolean value)) {
            throw new IllegalArgumentException(path + " must be true or false");
        }
        return value;
    }

    private static int integer(YamlConfiguration config, String path, int minimum, int maximum) {
        Object value = config.get(path);
        if (!(value instanceof Number number) || number.doubleValue() != number.intValue()
                || number.intValue() < minimum || number.intValue() > maximum) {
            throw new IllegalArgumentException(path + " must be an integer from " + minimum + " to " + maximum);
        }
        return number.intValue();
    }

    private static <E extends Enum<E>> E mode(YamlConfiguration config, String path, Class<E> type) {
        String value = config.getString(path);
        try {
            return Enum.valueOf(type, value == null ? "" : value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException(path + " must be one of " + java.util.Arrays.toString(type.getEnumConstants()));
        }
    }
}
