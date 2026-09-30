package com.mrfloris.disabledenchants;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PolicyStoreTest {
    @TempDir Path directory;

    private PolicyStore store() throws Exception {
        try (var config = getClass().getResourceAsStream("/config.yml");
                var messages = getClass().getResourceAsStream("/messages.yml")) {
            return new PolicyStore(directory, new String(config.readAllBytes(), StandardCharsets.UTF_8),
                    new String(messages.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test void savesAtomicallyAndSurvivesRestart() throws Exception {
        var store = store();
        var original = store.load();
        store.update(original, Set.of("minecraft:looting"));
        assertEquals(Set.of("minecraft:looting"), store().load().settings().disabledEnchantments());
        try (var paths = Files.list(directory)) {
            assertEquals(2, paths.count(), "Temporary files must be cleaned");
        }
    }

    @Test void refusesToOverwriteExternalEdits() throws Exception {
        var store = store();
        var original = store.load();
        Files.writeString(directory.resolve("config.yml"), original.configText() + "\n# external edit\n");
        assertThrows(java.io.IOException.class, () -> store.update(original, Set.of()));
        assertTrue(Files.readString(directory.resolve("config.yml")).endsWith("# external edit\n"));
    }

    @Test void malformedReloadLeavesFileIntact() throws Exception {
        var store = store();
        store.load();
        String invalid = "disabled-enchantments: [broken";
        Files.writeString(directory.resolve("config.yml"), invalid);
        assertThrows(Exception.class, store::load);
        assertEquals(invalid, Files.readString(directory.resolve("config.yml")));
    }
}
