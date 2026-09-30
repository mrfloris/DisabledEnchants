package com.mrfloris.disabledenchants;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.lang.reflect.Proxy;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.ShulkerBox;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Player;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.entity.VillagerAcquireTradeEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.loot.LootContext;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** Test-only plugin packaged by scripts/smoke-test.sh, never included in the public plugin. */
public final class RuntimeProbe extends JavaPlugin {
    private int assertions;
    private DisabledEnchantsPlugin target;

    @Override
    public void onEnable() {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try {
                runChecks();
                commandChecks();
            } catch (Throwable failure) {
                getLogger().log(Level.SEVERE, "DISABLED_ENCHANTS_RUNTIME_FAIL", failure);
            }
        }, 40L);
    }

    private void runChecks() {
        var plugin = Bukkit.getPluginManager().getPlugin("DisabledEnchants");
        check(plugin instanceof DisabledEnchantsPlugin && plugin.isEnabled(), "production plugin enabled");
        target = (DisabledEnchantsPlugin) plugin;
        check(target.ready(), "production policy ready");
        Settings settings = Settings.read(YamlConfiguration.loadConfiguration(
                new java.io.File(plugin.getDataFolder(), "config.yml")));
        var sanitizer = new ItemSanitizer(() -> settings);
        check(sanitizer.isDisabled(Enchantment.MENDING), "default mending policy");
        check(sanitizer.isDisabled(Enchantment.FROST_WALKER), "default frost walker policy");

        var pdcKey = new NamespacedKey("another_plugin", "transaction");
        ItemStack sword = ItemStack.of(Material.DIAMOND_SWORD, 1);
        sword.editMeta(meta -> {
            meta.addEnchant(Enchantment.MENDING, 1, true);
            meta.addEnchant(Enchantment.LOOTING, 3, true);
            meta.displayName(Component.text("Third-party sword"));
            meta.lore(List.of(Component.text("Third-party lore")));
            meta.getPersistentDataContainer().set(pdcKey, PersistentDataType.STRING, "original-uuid");
        });
        sword.setData(DataComponentTypes.ITEM_MODEL, Key.key("another_plugin:unique_blade"));
        sword.setData(DataComponentTypes.MAX_DAMAGE, 4321);
        sword.setData(DataComponentTypes.GLIDER);
        check(sanitizer.containsDisabled(sword), "applied enchant detected");
        ItemStack cleanSword = sanitizer.sanitize(sword);
        check(cleanSword != sword, "sanitizer copies changed item");
        check(sword.containsEnchantment(Enchantment.MENDING), "original item retained");
        check(!cleanSword.containsEnchantment(Enchantment.MENDING), "applied mending removed");
        check(cleanSword.getEnchantmentLevel(Enchantment.LOOTING) == 3, "allowed looting retained");
        check("original-uuid".equals(cleanSword.getItemMeta().getPersistentDataContainer().get(pdcKey, PersistentDataType.STRING)), "unknown PDC retained");
        check(sword.getItemMeta().displayName().equals(cleanSword.getItemMeta().displayName()), "display name retained");
        check(sword.getItemMeta().lore().equals(cleanSword.getItemMeta().lore()), "lore retained");
        check(Key.key("another_plugin:unique_blade").equals(cleanSword.getData(DataComponentTypes.ITEM_MODEL)), "custom model component retained");
        check(Integer.valueOf(4321).equals(cleanSword.getData(DataComponentTypes.MAX_DAMAGE)), "max damage component retained");
        check(cleanSword.hasData(DataComponentTypes.GLIDER), "non-valued component retained");
        check(sanitizer.sanitize(cleanSword) == cleanSword, "clean item stable");

        ItemStack book = enchantedBook();
        ItemStack cleanBook = sanitizer.sanitize(book);
        var bookMeta = (EnchantmentStorageMeta) cleanBook.getItemMeta();
        check(!bookMeta.hasStoredEnchant(Enchantment.MENDING), "stored mending removed");
        check(!bookMeta.hasStoredEnchant(Enchantment.FROST_WALKER), "stored frost walker removed");
        check(bookMeta.getStoredEnchantLevel(Enchantment.SHARPNESS) == 4, "allowed stored enchant retained");
        check(((EnchantmentStorageMeta) book.getItemMeta()).hasStoredEnchant(Enchantment.MENDING), "original book retained");

        ItemStack bundle = ItemStack.of(Material.BUNDLE);
        bundle.editMeta(BundleMeta.class, meta -> {
            meta.setItems(List.of(book, sword));
            meta.getPersistentDataContainer().set(pdcKey, PersistentDataType.STRING, "bundle-transaction");
            meta.displayName(Component.text("Third-party bundle"));
        });
        bundle.setData(DataComponentTypes.ITEM_MODEL, Key.key("another_plugin:bundle"));
        check(sanitizer.containsDisabled(bundle), "bundle contents detected");
        ItemStack cleanBundle = sanitizer.sanitize(bundle);
        check(!sanitizer.containsDisabled(cleanBundle), "bundle contents sanitized");
        check(((BundleMeta) cleanBundle.getItemMeta()).getItems().size() == 2, "bundle contents preserved");
        check("bundle-transaction".equals(cleanBundle.getItemMeta().getPersistentDataContainer().get(pdcKey, PersistentDataType.STRING)), "bundle outer PDC retained");
        check(Key.key("another_plugin:bundle").equals(cleanBundle.getData(DataComponentTypes.ITEM_MODEL)), "bundle outer model retained");
        check(bundle.getItemMeta().displayName().equals(cleanBundle.getItemMeta().displayName()), "bundle outer name retained");

        ItemStack shulker = ItemStack.of(Material.SHULKER_BOX);
        var shulkerMeta = (BlockStateMeta) shulker.getItemMeta();
        var box = (ShulkerBox) shulkerMeta.getBlockState();
        box.getInventory().setItem(0, book);
        box.getInventory().setItem(7, bundle);
        box.getInventory().setItem(26, ItemStack.of(Material.DIAMOND, 17));
        shulkerMeta.setBlockState(box);
        shulker.setItemMeta(shulkerMeta);
        shulker.editMeta(meta -> {
            meta.addEnchant(Enchantment.MENDING, 1, true);
            meta.addEnchant(Enchantment.SHARPNESS, 5, true);
            meta.getPersistentDataContainer().set(pdcKey, PersistentDataType.STRING, "shulker-transaction");
            meta.displayName(Component.text("Third-party shulker"));
            meta.lore(List.of(Component.text("Third-party container lore")));
        });
        shulker.setData(DataComponentTypes.ITEM_MODEL, Key.key("another_plugin:shulker"));
        shulker.setData(DataComponentTypes.GLIDER);
        check(sanitizer.containsDisabled(shulker), "shulker contents detected");
        ItemStack cleanShulker = sanitizer.sanitize(shulker);
        check(!sanitizer.containsDisabled(cleanShulker), "nested shulker and bundle sanitized");
        var cleanBox = (ShulkerBox) ((BlockStateMeta) cleanShulker.getItemMeta()).getBlockState();
        check(cleanBox.getInventory().getItem(26).getAmount() == 17, "container slots and amounts preserved");
        check(!cleanShulker.containsEnchantment(Enchantment.MENDING), "outer shulker disabled applied enchant removed after block-state edit");
        check(cleanShulker.getEnchantmentLevel(Enchantment.SHARPNESS) == 5, "outer shulker allowed enchant retained");
        check("shulker-transaction".equals(cleanShulker.getItemMeta().getPersistentDataContainer().get(pdcKey, PersistentDataType.STRING)), "outer shulker PDC retained");
        check(shulker.getItemMeta().displayName().equals(cleanShulker.getItemMeta().displayName()), "outer shulker name retained");
        check(shulker.getItemMeta().lore().equals(cleanShulker.getItemMeta().lore()), "outer shulker lore retained");
        check(Key.key("another_plugin:shulker").equals(cleanShulker.getData(DataComponentTypes.ITEM_MODEL)), "outer shulker model retained");
        check(cleanShulker.hasData(DataComponentTypes.GLIDER), "outer shulker non-valued component retained");

        // Constructed events are test fixtures only, not production API dependencies.
        var world = Bukkit.getWorlds().getFirst();
        var lootTable = Bukkit.getLootTable(NamespacedKey.minecraft("chests/simple_dungeon"));
        var loot = new LootGenerateEvent(world, null, null, lootTable,
                new LootContext.Builder(world.getSpawnLocation()).build(),
                new ArrayList<>(List.of(book, sword)), false);
        Bukkit.getPluginManager().callEvent(loot);
        check(loot.getLoot().size() == 2, "loot count preserved");
        check(loot.getLoot().stream().noneMatch(sanitizer::containsDisabled), "loot event filtered");

        var villager = world.spawn(world.getSpawnLocation(), Villager.class);
        try {
            var recipe = new MerchantRecipe(book, 10);
            recipe.addIngredient(ItemStack.of(Material.EMERALD, 12));
            var trade = new VillagerAcquireTradeEvent(villager, recipe);
            Bukkit.getPluginManager().callEvent(trade);
            check(trade.isCancelled(), "contaminated villager offer rejected");
        } finally {
            villager.remove();
        }

        var messages = new ArrayList<String>();
        var player = proxy(Player.class, false, messages, Map.of());
        var toAdd = new HashMap<Enchantment, Integer>();
        toAdd.put(Enchantment.MENDING, 1);
        toAdd.put(Enchantment.SHARPNESS, 4);
        var enchant = new EnchantItemEvent(player, null, world.getBlockAt(world.getSpawnLocation()),
                ItemStack.of(Material.BOOK), 30, toAdd, Enchantment.SHARPNESS, 4, 2);
        Bukkit.getPluginManager().callEvent(enchant);
        check(!enchant.isCancelled(), "mixed enchanting result permitted");
        check(!enchant.getEnchantsToAdd().containsKey(Enchantment.MENDING), "hidden disabled enchant filtered");
        check(enchant.getEnchantsToAdd().get(Enchantment.SHARPNESS) == 4, "allowed table enchant retained");
        var forbiddenOnly = new EnchantItemEvent(player, null, world.getBlockAt(world.getSpawnLocation()),
                ItemStack.of(Material.BOOK), 30, new HashMap<>(Map.of(Enchantment.MENDING, 1)), Enchantment.MENDING, 1, 2);
        Bukkit.getPluginManager().callEvent(forbiddenOnly);
        check(forbiddenOnly.isCancelled(), "forbidden-only enchanting cancelled");
        check(messages.stream().anyMatch(message -> message.contains("Nothing was consumed")), "enchanting rejection explained");
        anvilCheck(false);
        anvilExtractionChecks(false);
    }

    private void anvilCheck(boolean blocked) {
        var messages = new ArrayList<String>();
        var player = proxy(Player.class, false, messages, Map.of());
        ItemStack sword = ItemStack.of(Material.DIAMOND_SWORD);
        sword.addUnsafeEnchantment(Enchantment.MENDING, 1);
        sword.addUnsafeEnchantment(Enchantment.LOOTING, 3);
        var contents = new ItemStack[] {sword, enchantedBook(), sword.clone()};
        AnvilInventory inventory = (AnvilInventory) Proxy.newProxyInstance(getClassLoader(),
                new Class<?>[] {AnvilInventory.class}, (instance, method, arguments) -> switch (method.getName()) {
                    case "getItem" -> contents[(int) arguments[0]];
                    case "setItem" -> { contents[(int) arguments[0]] = (ItemStack) arguments[1]; yield null; }
                    case "getContents", "getStorageContents" -> contents.clone();
                    case "getFirstItem" -> contents[0];
                    case "getSecondItem" -> contents[1];
                    case "getResult" -> contents[2];
                    case "getLocation" -> null;
                    case "getSize" -> 3;
                    default -> defaultValue(method.getReturnType());
                });
        AnvilView view = proxy(AnvilView.class, false, messages, Map.of(
                "getTopInventory", inventory, "getPlayer", player, "getRepairCost", 4,
                "getMaximumRepairCost", 40));
        var prepare = new PrepareAnvilEvent(view, sword.clone());
        Bukkit.getPluginManager().callEvent(prepare);
        if (blocked) check(prepare.getResult() == null, "virtual anvil BLOCK rejects input");
        else {
            check(prepare.getResult() != null, "virtual anvil STRIP retains result");
            check(!prepare.getResult().containsEnchantment(Enchantment.MENDING), "virtual anvil STRIP removes disabled result enchant");
            check(prepare.getResult().getEnchantmentLevel(Enchantment.LOOTING) == 3, "virtual anvil STRIP retains allowed enchant");
        }
    }

    private void anvilExtractionChecks(boolean blockMode) {
        var messages = new ArrayList<String>();
        var player = proxy(Player.class, false, messages, Map.of());
        ItemStack input = ItemStack.of(Material.DIAMOND_SWORD);
        input.addUnsafeEnchantment(Enchantment.MENDING, 1);
        ItemStack book = enchantedBook();
        ItemStack result = input.clone();
        var contents = new ItemStack[] {input, book, result};
        AnvilInventory inventory = (AnvilInventory) Proxy.newProxyInstance(getClassLoader(),
                new Class<?>[] {AnvilInventory.class}, (instance, method, arguments) -> switch (method.getName()) {
                    case "getItem" -> contents[(int) arguments[0]];
                    case "setItem" -> { contents[(int) arguments[0]] = (ItemStack) arguments[1]; yield null; }
                    case "getContents", "getStorageContents" -> contents.clone();
                    case "getLocation" -> null;
                    case "getSize" -> 3;
                    default -> defaultValue(method.getReturnType());
                });
        AnvilView view = proxy(AnvilView.class, false, messages, Map.of(
                "getTopInventory", inventory, "getInventory", inventory,
                "getPlayer", player, "getType", InventoryType.ANVIL));
        ClickType[] clicks = {ClickType.LEFT, ClickType.RIGHT, ClickType.SHIFT_LEFT,
                ClickType.NUMBER_KEY, ClickType.SWAP_OFFHAND, ClickType.DROP,
                ClickType.CONTROL_DROP, ClickType.DOUBLE_CLICK};
        InventoryAction[] actions = {InventoryAction.PICKUP_ALL, InventoryAction.PICKUP_HALF,
                InventoryAction.MOVE_TO_OTHER_INVENTORY, InventoryAction.HOTBAR_SWAP,
                InventoryAction.HOTBAR_SWAP, InventoryAction.DROP_ONE_SLOT,
                InventoryAction.DROP_ALL_SLOT, InventoryAction.COLLECT_TO_CURSOR};
        for (int index = 0; index < clicks.length; index++) {
            var click = new InventoryClickEvent(view, InventoryType.SlotType.RESULT,
                    index == clicks.length - 1 ? 8 : 2, clicks[index], actions[index], 1);
            Bukkit.getPluginManager().callEvent(click);
            check(click.isCancelled(), "stale anvil result rejected for " + clicks[index]);
            check(contents[0] == input && contents[1] == book && contents[2] == result,
                    "cancelled anvil transaction does not consume or deliver for " + clicks[index]);
        }
        var creativeExtraction = new InventoryCreativeEvent(view, InventoryType.SlotType.RESULT, 2, result.clone());
        Bukkit.getPluginManager().callEvent(creativeExtraction);
        check(creativeExtraction.isCancelled(), "creative cannot extract stale anvil result");
        var drag = new InventoryDragEvent(view, ItemStack.of(Material.DIRT), ItemStack.of(Material.DIRT, 2),
                false, Map.of(2, ItemStack.of(Material.DIRT)));
        Bukkit.getPluginManager().callEvent(drag);
        check(drag.isCancelled(), "synthetic drag cannot replace anvil result");
        check(contents[0] == input && contents[1] == book && contents[2] == result,
                "synthetic drag leaves transaction resources intact");
        contents[2] = target.sanitizer().sanitize(result);
        var cleanPreview = new InventoryClickEvent(view, InventoryType.SlotType.RESULT, 2,
                ClickType.LEFT, InventoryAction.PICKUP_ALL);
        Bukkit.getPluginManager().callEvent(cleanPreview);
        check(cleanPreview.isCancelled() == blockMode,
                blockMode ? "BLOCK rechecks forbidden input even with clean preview" : "STRIP permits clean vanilla preview");
    }

    private void commandChecks() {
        var ordinaryMessages = new ArrayList<String>();
        CommandSender ordinary = proxy(CommandSender.class, false, ordinaryMessages, Map.of());
        var command = target.getCommand("disabledenchants");
        command.execute(ordinary, "disabledenchants", new String[0]);
        check(ordinaryMessages.stream().anyMatch(message -> message.contains("certain enchants are disabled on this server") && message.contains("mending")), "player command disclosure");
        check(command.tabComplete(ordinary, "disabledenchants", new String[] {""}).isEmpty(), "player command suggestions hidden");
        ordinaryMessages.clear();
        command.execute(ordinary, "disabledenchants", new String[] {"enable", "mending"});
        check(target.settings().disabledEnchantments().contains("minecraft:mending"), "non-admin change rejected");

        var adminMessages = new ArrayList<String>();
        CommandSender admin = proxy(CommandSender.class, true, adminMessages, Map.of());
        command.execute(admin, "disabledenchants", new String[0]);
        check(adminMessages.stream().anyMatch(message -> message.contains("Disabled enchantments") && message.contains("mending")), "admin status visible");
        check(adminMessages.stream().anyMatch(message -> message.contains("[disabled]") || message.contains("[enabled]")), "admin clickable choices visible");
        adminMessages.clear();
        command.execute(admin, "disabledenchants", new String[] {"enable", "mending"});
        await(() -> !target.settings().disabledEnchantments().contains("minecraft:mending"), () -> {
            check(adminMessages.stream().anyMatch(message -> message.contains("saved")), "admin enable saved acknowledgement");
            adminMessages.clear();
            command.execute(admin, "disabledenchants", new String[] {"disable", "mending"});
            await(() -> target.settings().disabledEnchantments().contains("minecraft:mending"), () -> {
                check(adminMessages.stream().anyMatch(message -> message.contains("saved")), "admin disable saved acknowledgement");
                updateFixtureConfig(false, "BLOCK", admin, () -> {
                    ordinaryMessages.clear();
                    command.execute(ordinary, "disabledenchants", new String[0]);
                    check(ordinaryMessages.stream().anyMatch(message -> message.contains("certain enchants are disabled on this server")), "hidden disclosure still informs player");
                    check(ordinaryMessages.stream().noneMatch(message -> message.contains("mending") || message.contains("frost_walker")), "hidden disclosure excludes enchant names");
                    anvilCheck(true);
                    anvilExtractionChecks(true);
                    updateFixtureConfig(false, "ALLOW", admin, () -> {
                        allowedAnvilCheck();
                        updateFixtureConfig(true, "STRIP", admin, () -> {
                            anvilCheck(false);
                            anvilExtractionChecks(false);
                            getLogger().info("DISABLED_ENCHANTS_RUNTIME_PASS assertions=" + assertions);
                        });
                    });
                });
            });
        });
    }

    private void allowedAnvilCheck() {
        ItemStack result = ItemStack.of(Material.DIAMOND_SWORD);
        result.addUnsafeEnchantment(Enchantment.MENDING, 1);
        AnvilInventory inventory = (AnvilInventory) Proxy.newProxyInstance(getClassLoader(),
                new Class<?>[] {AnvilInventory.class}, (instance, method, arguments) -> switch (method.getName()) {
                    case "getItem" -> result;
                    case "getLocation" -> null;
                    default -> defaultValue(method.getReturnType());
                });
        var player = proxy(Player.class, false, new ArrayList<>(), Map.of());
        AnvilView view = proxy(AnvilView.class, false, new ArrayList<>(), Map.of(
                "getTopInventory", inventory, "getPlayer", player, "getType", InventoryType.ANVIL));
        var prepare = new PrepareAnvilEvent(view, result);
        Bukkit.getPluginManager().callEvent(prepare);
        check(prepare.getResult().containsEnchantment(Enchantment.MENDING), "ALLOW retains forbidden anvil preview");
        var click = new InventoryClickEvent(view, InventoryType.SlotType.RESULT, 2, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        Bukkit.getPluginManager().callEvent(click);
        check(!click.isCancelled(), "ALLOW permits vanilla anvil transaction");
    }

    private void updateFixtureConfig(boolean disclose, String virtualMode, CommandSender admin, Runnable next) {
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try {
                var file = new java.io.File(target.getDataFolder(), "config.yml");
                var yaml = YamlConfiguration.loadConfiguration(file);
                yaml.set("disclose-to-players", disclose);
                yaml.set("anvil.virtual-mode", virtualMode);
                yaml.save(file);
                Bukkit.getScheduler().runTask(this, () -> {
                    target.reloadPolicy(admin);
                    await(() -> target.settings().discloseToPlayers() == disclose
                            && target.settings().virtualAnvilMode().name().equals(virtualMode), next);
                });
            } catch (Exception failure) {
                getLogger().log(Level.SEVERE, "DISABLED_ENCHANTS_RUNTIME_FAIL", failure);
            }
        });
    }

    private void await(BooleanSupplier condition, Runnable next) {
        final int[] remaining = {200};
        new org.bukkit.scheduler.BukkitRunnable() {
            @Override public void run() {
                try {
                    if (condition.getAsBoolean()) { cancel(); next.run(); }
                    else if (--remaining[0] <= 0) throw new AssertionError("async policy completion timed out");
                } catch (Throwable failure) {
                    cancel();
                    getLogger().log(Level.SEVERE, "DISABLED_ENCHANTS_RUNTIME_FAIL", failure);
                }
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(Class<T> type, boolean admin, List<String> messages, Map<String, Object> values) {
        return (T) Proxy.newProxyInstance(getClassLoader(), new Class<?>[] {type}, (instance, method, arguments) -> {
            if (values.containsKey(method.getName())) return values.get(method.getName());
            if (method.getName().startsWith("send") && arguments != null) {
                for (Object argument : arguments) {
                    if (argument instanceof Component component) messages.add(PlainTextComponentSerializer.plainText().serialize(component));
                    else if (argument instanceof String message) messages.add(message);
                }
                return null;
            }
            return switch (method.getName()) {
                case "hasPermission", "isPermissionSet", "isOp" -> admin;
                case "getName" -> "RuntimeProbeUser";
                case "getServer" -> Bukkit.getServer();
                case "getUniqueId" -> UUID.fromString("12345678-1234-1234-1234-123456789012");
                case "equals" -> instance == arguments[0];
                case "hashCode" -> System.identityHashCode(instance);
                case "toString" -> "RuntimeProbe(" + type.getSimpleName() + ")";
                default -> defaultValue(method.getReturnType());
            };
        });
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0F;
        if (type == double.class) return 0D;
        if (type == char.class) return '\0';
        return null;
    }

    private ItemStack enchantedBook() {
        ItemStack book = ItemStack.of(Material.ENCHANTED_BOOK);
        book.editMeta(EnchantmentStorageMeta.class, meta -> {
            meta.addStoredEnchant(Enchantment.MENDING, 1, true);
            meta.addStoredEnchant(Enchantment.FROST_WALKER, 2, true);
            meta.addStoredEnchant(Enchantment.SHARPNESS, 4, true);
        });
        return book;
    }

    private void check(boolean passed, String description) {
        if (!passed) throw new AssertionError(description);
        assertions++;
    }
}
