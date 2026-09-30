package com.mrfloris.disabledenchants;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.bukkit.configuration.file.YamlConfiguration;

/** Used only on the single persistence worker, never on the server thread. */
public final class PolicyStore {
    public record Snapshot(String configText, Settings settings, Map<String, String> messages) { }
    private final Path directory;
    private final String defaultConfig;
    private final String defaultMessages;

    public PolicyStore(Path directory, String defaultConfig, String defaultMessages) {
        this.directory = directory;
        this.defaultConfig = defaultConfig;
        this.defaultMessages = defaultMessages;
    }

    public Snapshot load() throws Exception {
        Files.createDirectories(directory);
        createDefault("config.yml", defaultConfig);
        createDefault("messages.yml", defaultMessages);
        return parse(Files.readString(directory.resolve("config.yml")),
                Files.readString(directory.resolve("messages.yml")));
    }

    public Snapshot update(Snapshot expected, Set<String> disabled) throws Exception {
        Path target = directory.resolve("config.yml");
        if (!Files.readString(target).equals(expected.configText())) {
            throw new IOException("config.yml was edited externally; reload it before changing enchantments");
        }
        var config = yaml(expected.configText());
        config.set("disabled-enchantments", disabled.stream().sorted().toList());
        String text = config.saveToString();
        // Parse and validate before the atomic replacement. Never publish a partial write.
        Snapshot next = new Snapshot(text, Settings.read(withDefaults(config, defaultConfig)), expected.messages());
        atomicWrite(target, text);
        return next;
    }

    private Snapshot parse(String configText, String messageText) throws Exception {
        Settings settings = Settings.read(withDefaults(yaml(configText), defaultConfig));
        var messages = withDefaults(yaml(messageText), defaultMessages);
        var values = new LinkedHashMap<String, String>();
        for (String key : messages.getKeys(false)) {
            Object value = messages.get(key);
            if (!(value instanceof String string)) throw new IllegalArgumentException("messages.yml: " + key + " must be text");
            values.put(key, string);
        }
        return new Snapshot(configText, settings, Map.copyOf(values));
    }

    private void createDefault(String filename, String content) throws IOException {
        Path path = directory.resolve(filename);
        if (!Files.exists(path)) atomicWrite(path, content);
    }

    private static YamlConfiguration withDefaults(YamlConfiguration config, String defaults) throws Exception {
        config.setDefaults(yaml(defaults));
        config.options().copyDefaults(true);
        return config;
    }

    private static YamlConfiguration yaml(String text) throws Exception {
        var config = new YamlConfiguration();
        config.loadFromString(text);
        return config;
    }

    static void atomicWrite(Path target, String text) throws IOException {
        Path temporary = Files.createTempFile(target.getParent(), ".disabled-enchants-", ".tmp");
        try {
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                var buffer = StandardCharsets.UTF_8.encode(text);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            // Do not fall back to a non-atomic write. Keep the old policy on unsupported filesystems.
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
