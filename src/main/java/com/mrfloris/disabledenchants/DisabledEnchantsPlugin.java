package com.mrfloris.disabledenchants;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class DisabledEnchantsPlugin extends JavaPlugin {
    private Settings settings;
    private Map<String, String> messageTemplates = Map.of();
    private PolicyStore.Snapshot snapshot;
    private PolicyStore store;
    private ExecutorService persistence;
    private ItemSanitizer sanitizer;
    private Messages messages;
    private InventoryEnforcementListener inventories;
    private boolean ready;
    private boolean busy;
    private volatile boolean stopping;

    @Override public void onEnable() {
        String defaultConfig = resource("config.yml");
        String defaultMessages = resource("messages.yml");
        try {
            var config = new org.bukkit.configuration.file.YamlConfiguration();
            config.loadFromString(defaultConfig);
            settings = Settings.read(config);
            var locale = new org.bukkit.configuration.file.YamlConfiguration();
            locale.loadFromString(defaultMessages);
            var entries = new java.util.HashMap<String, String>();
            for (String key : locale.getKeys(false)) entries.put(key, locale.getString(key, key));
            messageTemplates = Map.copyOf(entries);
        } catch (Exception failure) {
            throw new IllegalStateException("Invalid bundled defaults", failure);
        }
        sanitizer = new ItemSanitizer(this::settings);
        messages = new Messages(this::settings, () -> messageTemplates);
        store = new PolicyStore(getDataFolder().toPath(), defaultConfig, defaultMessages);
        persistence = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "DisabledEnchants-persistence");
            thread.setDaemon(true);
            return thread;
        });
        inventories = new InventoryEnforcementListener(this);
        getServer().getPluginManager().registerEvents(inventories, this);
        getServer().getPluginManager().registerEvents(new GenerationListener(this), this);
        getServer().getPluginManager().registerEvents(new Listener() {
            @EventHandler(priority = EventPriority.HIGHEST)
            public void loadingLogin(PlayerLoginEvent event) {
                if (!ready) event.disallow(PlayerLoginEvent.Result.KICK_OTHER,
                        net.kyori.adventure.text.Component.text("DisabledEnchants policy is not ready. Please retry shortly."));
            }
        }, this);
        var command = new DisabledEnchantsCommand(this);
        var registered = Objects.requireNonNull(getCommand("disabledenchants"));
        registered.setExecutor(command);
        registered.setTabCompleter(command);
        inventories.start();
        load(null, true);
    }

    @Override public void onDisable() {
        stopping = true;
        ready = false;
        if (inventories != null) inventories.stop();
        if (persistence != null) persistence.shutdown();
        // Accepted worker writes complete atomically. No Bukkit state is touched by the worker.
    }

    public Settings settings() { return settings; }
    public ItemSanitizer sanitizer() { return sanitizer; }
    public Messages messages() { return messages; }
    public boolean ready() { return ready; }
    public Registry<Enchantment> enchantments() {
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT);
    }
    public String disabledList() {
        return settings.disabledEnchantments().isEmpty() ? messages.text("none")
                : String.join(", ", settings.disabledEnchantments().stream().sorted().map(DisabledEnchantsPlugin::displayKey).toList());
    }
    public static String displayKey(String key) { return key.startsWith("minecraft:") ? key.substring(10) : key; }
    public void queuePlayerScan(Player player) { inventories.queuePlayerScan(player); }
    public int sanitizePlayer(Player player) { return inventories.sanitizePlayer(player); }

    public void reloadPolicy(CommandSender sender) { load(sender, false); }

    private void load(CommandSender sender, boolean initial) {
        if (busy) { if (sender != null) messages.send(sender, "busy"); return; }
        busy = true;
        execute(store::load, loaded -> {
            validateRegistry(loaded.settings());
            apply(loaded);
            if (sender != null) messages.send(sender, "reload-success", Map.of("disabled", disabledList()));
            getLogger().info("Policy ready. Disabled enchantments: " + disabledList());
        }, failure -> {
            if (sender != null) messages.send(sender, "reload-failed", Map.of("error", error(failure)));
            getLogger().severe((initial ? "Initial policy failed; player logins remain blocked: " : "Reload rejected: ") + error(failure));
        });
    }

    public void change(CommandSender sender, String key, boolean disable) {
        if (!ready) { messages.send(sender, "loading"); return; }
        if (busy) { messages.send(sender, "busy"); return; }
        String state = disable ? "disabled" : "enabled";
        if (settings.disabledEnchantments().contains(key) == disable) {
            messages.send(sender, "unchanged", Map.of("enchant", displayKey(key), "state", state));
            return;
        }
        var next = new LinkedHashSet<>(settings.disabledEnchantments());
        if (disable) next.add(key); else next.remove(key);
        busy = true;
        PolicyStore.Snapshot expected = snapshot;
        execute(() -> store.update(expected, next), saved -> {
            apply(saved);
            messages.send(sender, "saved", Map.of("enchant", displayKey(key), "state", state));
        }, failure -> {
            messages.send(sender, "save-failed", Map.of("error", error(failure)));
            getLogger().severe("Policy save failed: " + error(failure));
        });
    }

    private void validateRegistry(Settings candidate) {
        for (String key : candidate.disabledEnchantments()) {
            if (enchantments().get(Objects.requireNonNull(NamespacedKey.fromString(key))) == null) {
                throw new IllegalArgumentException("Unknown registered enchantment: " + key);
            }
        }
    }

    private void apply(PolicyStore.Snapshot next) {
        snapshot = next;
        settings = next.settings();
        messageTemplates = next.messages();
        ready = true;
        for (Player player : Bukkit.getOnlinePlayers()) {
            // Existing previews can outlive a policy change. Close vanilla transaction views.
            switch (player.getOpenInventory().getTopInventory().getType()) {
                case ANVIL, MERCHANT, ENCHANTING, SMITHING, GRINDSTONE -> player.closeInventory();
                default -> { }
            }
            queuePlayerScan(player);
        }
    }

    @FunctionalInterface private interface Work<T> { T run() throws Exception; }
    private <T> void execute(Work<T> work, Consumer<T> success, Consumer<Throwable> failure) {
        persistence.execute(() -> {
            T result = null;
            Throwable problem = null;
            try { result = work.run(); } catch (Exception exception) { problem = exception; }
            if (stopping) return;
            T completed = result;
            Throwable failed = problem;
            try {
                Bukkit.getScheduler().runTask(this, () -> {
                    busy = false;
                    if (failed != null) { failure.accept(failed); return; }
                    try { success.accept(completed); } catch (Exception exception) { failure.accept(exception); }
                });
            } catch (org.bukkit.plugin.IllegalPluginAccessException ignored) {
                // Plugin was disabled between the stopping check and scheduler submission.
            }
        });
    }

    private static String error(Throwable failure) {
        return failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
    }

    private String resource(String name) {
        try (InputStream stream = Objects.requireNonNull(getResource(name))) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception failure) { throw new IllegalStateException("Cannot read bundled " + name, failure); }
    }
}
