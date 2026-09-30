package com.mrfloris.disabledenchants;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

public final class DisabledEnchantsCommand implements CommandExecutor, TabCompleter {
    private static final int PAGE_SIZE = 12;
    private final DisabledEnchantsPlugin plugin;

    public DisabledEnchantsCommand(DisabledEnchantsPlugin plugin) { this.plugin = plugin; }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("disabledenchants.admin")) {
            plugin.messages().send(sender, plugin.settings().discloseToPlayers() ? "player-disabled" : "player-disabled-hidden",
                    Map.of("disabled", plugin.disabledList()));
            return true;
        }
        // Let the console repair a rejected startup policy without restarting the server.
        if (!plugin.ready() && !(args.length == 1 && args[0].equalsIgnoreCase("reload"))) {
            plugin.messages().send(sender, "loading"); return true;
        }
        if (args.length == 0) { status(sender); list(sender, true, 1); help(sender); return true; }
        String action = args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "enable", "disable" -> {
                if (args.length != 2) { help(sender); return true; }
                String key;
                try { key = Settings.normalizeKey(args[1]); }
                catch (IllegalArgumentException failure) { unknown(sender, args[1]); return true; }
                if (plugin.enchantments().get(NamespacedKey.fromString(key)) == null) {
                    unknown(sender, args[1]); return true;
                }
                plugin.change(sender, key, action.equals("disable"));
            }
            case "reload" -> { if (args.length == 1) plugin.reloadPolicy(sender); else help(sender); }
            case "status" -> { if (args.length == 1) status(sender); else help(sender); }
            case "list" -> {
                boolean all = args.length > 1 && args[1].equalsIgnoreCase("all");
                int index = all ? 2 : 1;
                if (args.length > index + 1) { help(sender); return true; }
                try { list(sender, all, args.length > index ? Integer.parseInt(args[index]) : 1); }
                catch (IllegalArgumentException failure) { help(sender); }
            }
            case "clean" -> {
                if (args.length > 2) { help(sender); return true; }
                Player player = args.length == 2 ? exactPlayer(args[1]) : sender instanceof Player p ? p : null;
                if (player == null) {
                    if (args.length == 2) plugin.messages().send(sender, "player-not-found", Map.of("player", args[1]));
                    else plugin.messages().send(sender, "player-only");
                    return true;
                }
                int count = plugin.sanitizePlayer(player);
                plugin.messages().send(sender, "cleaned", Map.of("player", player.getName(), "count", Integer.toString(count)));
            }
            default -> help(sender);
        }
        return true;
    }

    private static Player exactPlayer(String name) {
        return Bukkit.getOnlinePlayers().stream().filter(player -> player.getName().equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    private void status(CommandSender sender) {
        plugin.messages().send(sender, "status", Map.of("disabled", plugin.disabledList()));
        var settings = plugin.settings();
        plugin.messages().send(sender, "policy", Map.of("anvil", settings.anvilMode().name(),
                "virtual", settings.virtualAnvilMode().name(), "existing", settings.existingItems().name()));
    }

    private void list(CommandSender sender, boolean all, int requestedPage) {
        List<String> keys = all ? plugin.enchantments().stream().map(enchantment -> enchantment.getKey().toString()).sorted().toList()
                : plugin.settings().disabledEnchantments().stream().sorted().toList();
        int pages = Math.max(1, (keys.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (requestedPage < 1 || requestedPage > pages) throw new IllegalArgumentException("Invalid page");
        plugin.messages().send(sender, "page", Map.of("page", Integer.toString(requestedPage), "pages", Integer.toString(pages)));
        int start = (requestedPage - 1) * PAGE_SIZE;
        for (String key : keys.subList(start, Math.min(start + PAGE_SIZE, keys.size()))) {
            boolean disabled = plugin.settings().disabledEnchantments().contains(key);
            String action = disabled ? "enable" : "disable";
            sender.sendMessage(plugin.messages().render(sender, disabled ? "row-disabled" : "row-enabled",
                            Map.of("enchant", DisabledEnchantsPlugin.displayKey(key)))
                    .clickEvent(ClickEvent.runCommand("/disabledenchants " + action + " " + key))
                    .hoverEvent(HoverEvent.showText(plugin.messages().render(sender, "row-hover", Map.of("action", action, "enchant", key)))));
        }
        if (requestedPage < pages) sender.sendMessage(plugin.messages().render(sender, "next-page", Map.of())
                .clickEvent(ClickEvent.runCommand("/disabledenchants list " + (all ? "all " : "") + (requestedPage + 1))));
    }

    private void help(CommandSender sender) { plugin.messages().send(sender, "help"); }
    private void unknown(CommandSender sender, String input) {
        plugin.messages().send(sender, "unknown-enchant", Map.of("enchant", input));
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("disabledenchants.admin") || !plugin.ready()) return List.of();
        List<String> choices = List.of();
        if (args.length == 1) choices = List.of("list", "enable", "disable", "reload", "status", "clean");
        else if (args.length == 2) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "enable" -> choices = plugin.settings().disabledEnchantments().stream().map(DisabledEnchantsPlugin::displayKey).sorted().toList();
                case "disable" -> choices = plugin.enchantments().stream().map(enchantment -> enchantment.getKey().toString())
                        .filter(key -> !plugin.settings().disabledEnchantments().contains(key)).map(DisabledEnchantsPlugin::displayKey).sorted().toList();
                case "list" -> choices = List.of("all", "1");
                case "clean" -> choices = Bukkit.getOnlinePlayers().stream().map(Player::getName).sorted().toList();
                default -> { }
            }
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return choices.stream().filter(choice -> choice.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
