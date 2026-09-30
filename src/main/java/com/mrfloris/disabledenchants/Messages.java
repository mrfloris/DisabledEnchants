package com.mrfloris.disabledenchants;

import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;

public final class Messages {
    private static final Pattern HEX = Pattern.compile("\\{#([0-9a-fA-F]{6})}");
    private final Supplier<Settings> settings;
    private final Supplier<Map<String, String>> templates;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    public Messages(Supplier<Settings> settings, Supplier<Map<String, String>> templates) {
        this.settings = settings;
        this.templates = templates;
    }

    public void send(CommandSender sender, String key) { send(sender, key, Map.of()); }

    public void send(CommandSender sender, String key, Map<String, String> replacements) {
        sender.sendMessage(render(sender, key, replacements));
    }

    public Component render(CommandSender sender, String key, Map<String, String> replacements) {
        var values = new java.util.HashMap<>(replacements);
        if (!sender.hasPermission("disabledenchants.admin") && !settings.get().discloseToPlayers()) {
            values.put("disabled", text("hidden"));
        }
        var resolvers = TagResolver.builder();
        String template = text("prefix") + text(key);
        template = HEX.matcher(template).replaceAll("<#$1>");
        for (var entry : values.entrySet()) {
            String name = "de_" + entry.getKey();
            template = template.replace("{" + entry.getKey() + "}", "<" + name + ">");
            resolvers.resolver(Placeholder.unparsed(name, entry.getValue()));
        }
        return miniMessage.deserialize(template, resolvers.build());
    }

    public String text(String key) { return templates.get().getOrDefault(key, key); }
}
