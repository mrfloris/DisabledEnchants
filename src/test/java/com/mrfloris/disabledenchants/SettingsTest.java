package com.mrfloris.disabledenchants;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class SettingsTest {
    private YamlConfiguration defaults() throws Exception {
        var yaml = new YamlConfiguration();
        try (var stream = getClass().getResourceAsStream("/config.yml")) {
            yaml.loadFromString(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
        return yaml;
    }

    @Test void defaultPolicyAndNamespacedKeys() throws Exception {
        Settings settings = Settings.read(defaults());
        assertTrue(settings.disabledEnchantments().contains("minecraft:mending"));
        assertEquals(Settings.AnvilMode.STRIP, settings.anvilMode());
        assertEquals(Settings.ExistingMode.STRIP, settings.existingItems());
        assertEquals("minecraft:frost_walker", Settings.normalizeKey("Frost Walker"));
        assertEquals("custom:thing", Settings.normalizeKey("custom:thing"));
        assertEquals("custom:my-enchantment", Settings.normalizeKey("custom:my-enchantment"));
        assertThrows(UnsupportedOperationException.class, () -> settings.disabledEnchantments().clear());
    }

    @Test void validatesTypesModesAndBoundsInsteadOfSilentlyAllowing() throws Exception {
        var yaml = defaults();
        yaml.set("sources.allow-villager-trading", "false");
        var invalidBoolean = yaml;
        assertThrows(IllegalArgumentException.class, () -> Settings.read(invalidBoolean));
        yaml = defaults();
        yaml.set("anvil.mode", "typo");
        var invalidMode = yaml;
        assertThrows(IllegalArgumentException.class, () -> Settings.read(invalidMode));
        yaml = defaults();
        yaml.set("existing-items.players-per-tick", 0);
        var invalidLimit = yaml;
        assertThrows(IllegalArgumentException.class, () -> Settings.read(invalidLimit));
    }

    @Test void explicitEmptyListDisablesNothing() throws Exception {
        var yaml = defaults();
        yaml.set("disabled-enchantments", List.of());
        assertTrue(Settings.read(yaml).disabledEnchantments().isEmpty());
    }
}
