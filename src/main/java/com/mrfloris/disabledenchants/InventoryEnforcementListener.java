package com.mrfloris.disabledenchants;

import io.papermc.paper.event.entity.EntityEquipmentChangedEvent;
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.EntityBlockFormEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerItemMendEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitTask;

/** Main-thread inventory enforcement. Vanilla remains responsible for every anvil transaction. */
public final class InventoryEnforcementListener implements Listener {
    private static final EquipmentSlot[] PLAYER_EQUIPMENT = {EquipmentSlot.HAND, EquipmentSlot.OFF_HAND,
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private final DisabledEnchantsPlugin plugin;
    private final Set<UUID> pendingPlayers = new LinkedHashSet<>();
    private final Map<UUID, InventoryView> pendingAnvils = new LinkedHashMap<>();
    private BukkitTask scanTask;
    private long ticksUntilSweep;

    public InventoryEnforcementListener(DisabledEnchantsPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        stop();
        refreshOnlineState();
        scanTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public void stop() {
        if (scanTask != null) {
            scanTask.cancel();
            scanTask = null;
        }
        pendingPlayers.clear();
        pendingAnvils.clear();
        ticksUntilSweep = 0L;
    }

    public void refreshOnlineState() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            queuePlayerScan(player);
            queueAnvilRefresh(player, player.getOpenInventory());
        }
        ticksUntilSweep = Math.max(1L, plugin.settings().scanIntervalTicks());
    }

    /** Deduplicate scans, retaining a UUID rather than keeping disconnected players alive. */
    public void queuePlayerScan(Player player) {
        pendingPlayers.add(player.getUniqueId());
    }

    private void tick() {
        if (!plugin.ready()) {
            return;
        }
        if (--ticksUntilSweep <= 0L) {
            refreshOnlineState();
        }
        int budget = Math.max(1, plugin.settings().playersPerTick());
        while (budget-- > 0 && !pendingPlayers.isEmpty()) {
            UUID uuid = pendingPlayers.iterator().next();
            pendingPlayers.remove(uuid);
            InventoryView expectedAnvil = pendingAnvils.remove(uuid);
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                continue;
            }
            // Never edit a view from an earlier session, even if a new anvil has the same title.
            if (expectedAnvil != null && player.getOpenInventory() == expectedAnvil) {
                refreshAnvil(expectedAnvil);
            }
            if (stripExisting()) {
                sanitizePlayer(player);
            }
        }
    }

    /** Explicit cleanup, even in KEEP mode; returns the number of root stacks changed. */
    public int sanitizePlayer(Player player) {
        if (!plugin.ready() || plugin.settings().disabledEnchantments().isEmpty() || !player.isOnline()) {
            return 0;
        }
        int changed = sanitizeInventory(player.getInventory());
        changed += sanitizeInventory(player.getEnderChest());
        ItemStack cursor = player.getItemOnCursor();
        ItemStack cleanCursor = sanitize(cursor);
        if (cleanCursor != cursor) {
            player.setItemOnCursor(cleanCursor);
            changed++;
        }
        Inventory top = player.getOpenInventory().getTopInventory();
        // Anvil inputs must remain intact so BLOCK can inspect the actual ingredients.
        // Merchant inventories and workstation previews belong to their transaction handlers.
        if (plugin.settings().scanOpenContainers() && isStorageInventory(top)) {
            changed += sanitizeInventory(top);
        }
        if (changed > 0) {
            player.updateInventory();
        }
        return changed;
    }

    private int sanitizeInventory(Inventory inventory) {
        int changed = 0;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack original = inventory.getItem(slot);
            ItemStack clean = sanitize(original);
            if (clean != original) {
                inventory.setItem(slot, clean);
                changed++;
            }
        }
        return changed;
    }

    private boolean isStorageInventory(Inventory inventory) {
        // Locationless inventories can be another plugin's GUI, where editing an icon is unsafe.
        if (inventory.getLocation() == null) {
            return false;
        }
        return switch (inventory.getType()) {
            case CHEST, BARREL, SHULKER_BOX, HOPPER, DISPENSER, DROPPER,
                    FURNACE, BLAST_FURNACE, SMOKER, BREWING, ENDER_CHEST -> true;
            default -> false;
        };
    }

    private boolean stripExisting() {
        return plugin.ready() && !plugin.settings().disabledEnchantments().isEmpty()
                && plugin.settings().existingItems() == Settings.ExistingMode.STRIP;
    }

    private ItemStack sanitize(ItemStack item) {
        return item == null || item.getType().isAir() ? item : plugin.sanitizer().sanitize(item);
    }

    private boolean containsDisabled(ItemStack item) {
        return item != null && !item.getType().isAir() && plugin.sanitizer().containsDisabled(item);
    }

    private Settings.AnvilMode anvilMode(InventoryView view) {
        // This covers CMI /anvil and other locationless virtual anvils without CMI internals.
        // Bukkit exposes location, not a reliable identity for the plugin that opened a menu.
        return view.getTopInventory().getLocation() == null
                ? plugin.settings().virtualAnvilMode() : plugin.settings().anvilMode();
    }

    private boolean disabledAnvilInput(Inventory inventory) {
        return containsDisabled(inventory.getItem(0)) || containsDisabled(inventory.getItem(1));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        if (!plugin.ready()) {
            return;
        }
        Settings.AnvilMode mode = anvilMode(event.getView());
        if (mode == Settings.AnvilMode.BLOCK
                && (disabledAnvilInput(event.getInventory()) || containsDisabled(event.getResult()))) {
            event.setResult(null);
        } else if (mode == Settings.AnvilMode.STRIP) {
            ItemStack result = event.getResult();
            ItemStack clean = sanitize(result);
            if (clean != result) {
                event.setResult(clean);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!plugin.ready() || !(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        InventoryView view = event.getView();
        if (view.getType() == InventoryType.ANVIL) {
            Inventory top = view.getTopInventory();
            Settings.AnvilMode mode = anvilMode(view);
            // Covers normal, shift, number-key, offhand, drop and creative result clicks.
            // Collection can touch slots other than the one initially clicked.
            boolean touchesResult = event.getRawSlot() == 2
                    || event.getAction() == InventoryAction.COLLECT_TO_CURSOR;
            if (touchesResult && mode != Settings.AnvilMode.ALLOW) {
                boolean blocked = mode == Settings.AnvilMode.BLOCK
                        && (disabledAnvilInput(top) || containsDisabled(top.getItem(2)));
                boolean staleResult = containsDisabled(top.getItem(2));
                if (blocked || staleResult) {
                    event.setCancelled(true);
                    if (blocked) {
                        plugin.messages().send(player, "merge-blocked");
                    }
                    // The next tick rechecks the same view and current inputs. No manual
                    // ingredient removal, XP charging or result delivery takes place here.
                    queueAnvilRefresh(player, view);
                }
            }
        }
        queuePlayerScan(player);
    }

    private void queueAnvilRefresh(Player player, InventoryView view) {
        if (view.getType() == InventoryType.ANVIL) {
            pendingAnvils.put(player.getUniqueId(), view);
            queuePlayerScan(player);
        }
    }

    private void refreshAnvil(InventoryView view) {
        Inventory top = view.getTopInventory();
        Settings.AnvilMode mode = anvilMode(view);
        ItemStack result = top.getItem(2);
        if (mode == Settings.AnvilMode.BLOCK
                && (disabledAnvilInput(top) || containsDisabled(result))) {
            top.setItem(2, null);
        } else if (mode == Settings.AnvilMode.STRIP) {
            ItemStack clean = sanitize(result);
            if (clean != result) {
                top.setItem(2, clean);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (!plugin.ready() || !(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getView().getType() == InventoryType.ANVIL && event.getRawSlots().contains(2)) {
            // Result slots are server-owned; never let a synthetic drag replace the preview.
            event.setCancelled(true);
            queueAnvilRefresh(player, event.getView());
        }
        queuePlayerScan(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCreative(InventoryCreativeEvent event) {
        if (!plugin.ready()) {
            return;
        }
        // Creative supplies a new stack. Its documented override edits that incoming stack,
        // rather than InventoryClickEvent's deprecated live-cursor mutation.
        ItemStack incoming = event.getCursor();
        ItemStack clean = sanitize(incoming);
        if (clean != incoming) {
            event.setCursor(clean);
        }
        if (event.getWhoClicked() instanceof Player player) {
            queuePlayerScan(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) {
            queuePlayerScan(player);
            queueAnvilRefresh(player, event.getView());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            pendingAnvils.remove(player.getUniqueId());
            queuePlayerScan(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(PlayerJoinEvent event) {
        // Join runs outside inventory transactions and recognizes held/armor stacks immediately.
        if (stripExisting()) {
            sanitizePlayer(event.getPlayer());
        }
        queuePlayerScan(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        pendingPlayers.remove(event.getPlayer().getUniqueId());
        pendingAnvils.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        queuePlayerScan(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        queuePlayerScan(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEquipmentChange(EntityEquipmentChangedEvent event) {
        if (event.getEntity() instanceof Player player) {
            queuePlayerScan(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventorySlotChange(PlayerInventorySlotChangeEvent event) {
        // Covers command rewards and direct third-party inventory grants. The event supplies
        // snapshots, so queue a scan of authoritative slots instead of mutating its copies.
        if (stripExisting() && containsDisabled(event.getNewItemStack())) {
            queuePlayerScan(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHeld(PlayerItemHeldEvent event) {
        if (stripExisting()) {
            sanitizeSlot(event.getPlayer().getInventory(), event.getNewSlot());
        }
        queuePlayerScan(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        if (stripExisting()) {
            event.setMainHandItem(sanitize(event.getMainHandItem()));
            event.setOffHandItem(sanitize(event.getOffHandItem()));
        }
        queuePlayerScan(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (stripExisting() && event.getEntity() instanceof Player player) {
            ItemStack original = event.getItem().getItemStack();
            ItemStack clean = sanitize(original);
            if (clean != original) {
                event.getItem().setItemStack(clean);
            }
            queuePlayerScan(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (stripExisting()) {
            ItemStack original = event.getItemDrop().getItemStack();
            ItemStack clean = sanitize(original);
            if (clean != original) {
                event.getItemDrop().setItemStack(clean);
            }
        }
        queuePlayerScan(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent event) {
        if (!stripExisting() || event.getHand() == null) {
            return;
        }
        PlayerInventory inventory = event.getPlayer().getInventory();
        ItemStack original = inventory.getItem(event.getHand());
        ItemStack clean = sanitize(original);
        if (clean != original) {
            // Deny this use because the event can still refer to the pre-sanitized item.
            // Existing cancellation states are never reset to ALLOW.
            event.setUseItemInHand(Event.Result.DENY);
            inventory.setItem(event.getHand(), clean);
            queuePlayerScan(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAttack(PrePlayerAttackEntityEvent event) {
        if (stripExisting()) {
            sanitizeEquipment(event.getPlayer());
            if (event.getAttacked() instanceof Player victim) {
                sanitizeEquipment(victim);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockDamage(BlockDamageEvent event) {
        if (stripExisting()) {
            PlayerInventory inventory = event.getPlayer().getInventory();
            if (sanitizeSlot(inventory, inventory.getHeldItemSlot())) {
                // Restart mining with the authoritative cleaned tool.
                event.setCancelled(true);
                queuePlayerScan(event.getPlayer());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent event) {
        if (stripExisting() && event.getEntity() instanceof Player player
                && containsDisabled(event.getBow())) {
            event.setCancelled(true);
            sanitizeEquipment(player);
            queuePlayerScan(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMend(PlayerItemMendEvent event) {
        if (stripExisting() && plugin.sanitizer().isDisabled(Enchantment.MENDING)) {
            event.setCancelled(true);
            sanitizeEquipment(event.getPlayer());
            queuePlayerScan(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrostWalker(EntityBlockFormEvent event) {
        if (stripExisting() && event.getEntity() instanceof Player player
                && event.getNewState().getType() == Material.FROSTED_ICE
                && plugin.sanitizer().isDisabled(Enchantment.FROST_WALKER)
                && player.getInventory().getBoots() != null
                && player.getInventory().getBoots().containsEnchantment(Enchantment.FROST_WALKER)) {
            event.setCancelled(true);
            sanitizeEquipment(player);
            queuePlayerScan(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (stripExisting() && event.hasChangedBlock()) {
            sanitizeEquipment(event.getPlayer());
        }
    }

    private boolean sanitizeSlot(Inventory inventory, int slot) {
        ItemStack original = inventory.getItem(slot);
        ItemStack clean = sanitize(original);
        if (clean != original) {
            inventory.setItem(slot, clean);
            return true;
        }
        return false;
    }

    private void sanitizeEquipment(Player player) {
        PlayerInventory inventory = player.getInventory();
        for (EquipmentSlot slot : PLAYER_EQUIPMENT) {
            ItemStack original = inventory.getItem(slot);
            ItemStack clean = sanitize(original);
            if (clean != original) {
                inventory.setItem(slot, clean);
            }
        }
    }
}
