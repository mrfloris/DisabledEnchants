package com.mrfloris.disabledenchants;

import io.papermc.paper.event.player.PlayerPurchaseEvent;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.VillagerAcquireTradeEvent;
import org.bukkit.event.entity.VillagerReplenishTradeEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.inventory.SmithItemEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.GrindstoneInventory;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.SmithingInventory;

/** Filters supported vanilla generation paths; operators receive the same gameplay policy. */
public final class GenerationListener implements Listener {
    private final DisabledEnchantsPlugin plugin;

    public GenerationListener(DisabledEnchantsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void prepareEnchanting(PrepareItemEnchantEvent event) {
        if (!plugin.ready() || allowsEnchanting(event.getItem())) return;
        var offers = event.getOffers();
        for (int slot = 0; slot < offers.length; slot++) {
            if (offers[slot] != null && plugin.sanitizer().isDisabled(offers[slot].getEnchantment())) {
                offers[slot] = null;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void finishEnchanting(EnchantItemEvent event) {
        if (!plugin.ready() || allowsEnchanting(event.getItem())) return;
        // The visible hint is only one enchantment. Filter the complete, authoritative map.
        event.getEnchantsToAdd().keySet().removeIf(plugin.sanitizer()::isDisabled);
        if (event.getEnchantsToAdd().isEmpty()) {
            event.setCancelled(true);
            plugin.messages().send(event.getEnchanter(), "enchanting-blocked");
            return;
        }
        ItemStack original = event.getItem();
        ItemStack cleaned = plugin.sanitizer().sanitize(original);
        if (cleaned != original) event.setItem(cleaned);
    }

    private boolean allowsEnchanting(ItemStack item) {
        boolean book = item.getType() == Material.BOOK || item.getType() == Material.ENCHANTED_BOOK;
        return book ? plugin.settings().allowEnchantingBooks() : plugin.settings().allowEnchantingItems();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void generateLoot(LootGenerateEvent event) {
        if (!plugin.ready() || plugin.settings().allowLootTableRewards()) return;
        sanitizeItems(event.getLoot());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void generateMobDrops(EntityDeathEvent event) {
        if (!plugin.ready() || plugin.settings().allowMobDrops() || event.getEntity() instanceof Player) return;
        // LootGenerateEvent explicitly does not cover entity loot.
        sanitizeItems(event.getDrops());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void catchFishingReward(PlayerFishEvent event) {
        if (!plugin.ready() || plugin.settings().allowFishingRewards()
                || event.getState() != PlayerFishEvent.State.CAUGHT_FISH
                || !(event.getCaught() instanceof Item reward)) return;
        ItemStack original = reward.getItemStack();
        ItemStack cleaned = plugin.sanitizer().sanitize(original);
        if (cleaned != original) reward.setItemStack(cleaned);
    }

    private void sanitizeItems(List<ItemStack> items) {
        var iterator = items.listIterator();
        while (iterator.hasNext()) {
            ItemStack original = iterator.next();
            ItemStack cleaned = plugin.sanitizer().sanitize(original);
            if (cleaned != original) iterator.set(cleaned);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void acquireTrade(VillagerAcquireTradeEvent event) {
        if (!plugin.ready() || plugin.settings().allowVillagerTrading()
                || !plugin.sanitizer().containsDisabled(event.getRecipe().getResult())) return;
        if (plugin.settings().villagerTradeMode() == Settings.TradeMode.REMOVE) {
            event.setCancelled(true);
        } else {
            event.setRecipe(stripRecipe(event.getRecipe()));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void replenishTrade(VillagerReplenishTradeEvent event) {
        if (!plugin.ready() || plugin.settings().allowVillagerTrading()
                || !plugin.sanitizer().containsDisabled(event.getRecipe().getResult())) return;
        if (plugin.settings().villagerTradeMode() == Settings.TradeMode.REMOVE) {
            event.setCancelled(true);
        } else {
            event.setRecipe(stripRecipe(event.getRecipe()));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void openTrading(InventoryOpenEvent event) {
        if (!plugin.ready() || plugin.settings().allowVillagerTrading()) return;
        if (event.getInventory() instanceof MerchantInventory inventory) {
            filterOffers(inventory.getMerchant());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void purchaseTrade(PlayerPurchaseEvent event) {
        // PlayerTradeEvent shares this event's HandlerList, covering villagers and custom merchants.
        if (!plugin.ready() || plugin.settings().allowVillagerTrading()
                || !plugin.sanitizer().containsDisabled(event.getTrade().getResult())) return;
        // Paper's setTrade changes prices/ingredients, not the already-carried output. Never
        // replace the offer here and let a stale forbidden result be purchased, even in STRIP mode.
        event.setCancelled(true);
        plugin.messages().send(event.getPlayer(), "trading-blocked");
        queueMerchantRefresh(event.getPlayer(), event.getMerchant());
    }

    private void filterOffers(Merchant merchant) {
        List<MerchantRecipe> original = merchant.getRecipes();
        var filtered = new ArrayList<MerchantRecipe>(original.size());
        boolean changed = false;
        for (MerchantRecipe recipe : original) {
            if (!plugin.sanitizer().containsDisabled(recipe.getResult())) {
                filtered.add(recipe);
            } else {
                changed = true;
                if (plugin.settings().villagerTradeMode() == Settings.TradeMode.STRIP) {
                    filtered.add(stripRecipe(recipe));
                }
            }
        }
        if (changed) merchant.setRecipes(filtered);
    }

    private MerchantRecipe stripRecipe(MerchantRecipe original) {
        var cleaned = new MerchantRecipe(plugin.sanitizer().sanitize(original.getResult()),
                original.getUses(), original.getMaxUses(), original.hasExperienceReward(),
                original.getVillagerExperience(), original.getPriceMultiplier(), original.getDemand(),
                original.getSpecialPrice(), original.shouldIgnoreDiscounts());
        cleaned.setIngredients(original.getIngredients().stream().map(ItemStack::clone).toList());
        return cleaned;
    }

    private void queueMerchantRefresh(Player player, Merchant merchant) {
        var expectedView = player.getOpenInventory();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!plugin.ready() || !player.isOnline() || plugin.settings().allowVillagerTrading()
                    || player.getOpenInventory() != expectedView
                    || !(player.getOpenInventory().getTopInventory() instanceof MerchantInventory inventory)
                    || inventory.getMerchant() != merchant) return;
            filterOffers(merchant);
            // Closing after the cancelled transaction safely discards stale client offer indices.
            // The next open sends the complete, corrected offers to the client.
            player.closeInventory();
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void prepareCrafting(PrepareItemCraftEvent event) {
        if (!plugin.ready() || plugin.settings().allowCrafting()) return;
        ItemStack original = event.getInventory().getResult();
        ItemStack cleaned = plugin.sanitizer().sanitize(original);
        if (cleaned != original) event.getInventory().setResult(cleaned);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void finishCrafting(CraftItemEvent event) {
        if (!plugin.ready() || plugin.settings().allowCrafting()) return;
        // Shift crafting can assemble multiple copies directly from the recipe. The cleaned
        // preview alone cannot guarantee those extra copies are cleaned, so fail closed.
        boolean unsafeRepeatedResult = event.isShiftClick()
                && plugin.sanitizer().containsDisabled(event.getRecipe().getResult());
        if (unsafeRepeatedResult || plugin.sanitizer().containsDisabled(event.getCurrentItem())) {
            blockResult(event);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void prepareSmithing(PrepareSmithingEvent event) {
        if (!plugin.ready() || plugin.settings().allowCrafting()) return;
        ItemStack original = event.getResult();
        ItemStack cleaned = plugin.sanitizer().sanitize(original);
        if (cleaned != original) event.setResult(cleaned);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void finishSmithing(SmithItemEvent event) {
        if (!plugin.ready() || plugin.settings().allowCrafting()) return;
        if (plugin.sanitizer().containsDisabled(event.getCurrentItem())) blockResult(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void prepareGrindstone(PrepareGrindstoneEvent event) {
        if (!plugin.ready() || plugin.settings().allowCrafting()) return;
        ItemStack original = event.getResult();
        ItemStack cleaned = plugin.sanitizer().sanitize(original);
        if (cleaned != original) event.setResult(cleaned);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void revalidateResultClick(InventoryClickEvent event) {
        if (!plugin.ready() || !(event.getWhoClicked() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();
        boolean collecting = event.getAction() == InventoryAction.COLLECT_TO_CURSOR;
        boolean clicksResult = event.getSlotType() == InventoryType.SlotType.RESULT
                && event.getClickedInventory() == top;
        if (top instanceof MerchantInventory merchant && (event.getRawSlot() == 2 || collecting)
                && !plugin.settings().allowVillagerTrading()) {
            MerchantRecipe selected = merchant.getSelectedRecipe();
            if (plugin.sanitizer().containsDisabled(merchant.getItem(2))
                    || (selected != null && plugin.sanitizer().containsDisabled(selected.getResult()))) {
                event.setCancelled(true);
                plugin.messages().send(player, "trading-blocked");
                queueMerchantRefresh(player, merchant.getMerchant());
            }
        } else if ((collecting || clicksResult) && !plugin.settings().allowCrafting()
                && plugin.sanitizer().containsDisabled(workstationResult(top))) {
            blockResult(event);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void revalidateResultDrag(InventoryDragEvent event) {
        if (!plugin.ready()) return;
        Inventory top = event.getView().getTopInventory();
        int resultSlot = top instanceof MerchantInventory || top instanceof GrindstoneInventory ? 2
                : top instanceof CraftingInventory ? 0 : top instanceof SmithingInventory ? 3 : -1;
        boolean enforce = top instanceof MerchantInventory
                ? !plugin.settings().allowVillagerTrading() : !plugin.settings().allowCrafting();
        if (enforce && resultSlot >= 0 && event.getRawSlots().contains(resultSlot)) {
            // These are server-owned output slots. A synthetic drag must not replace a result.
            event.setCancelled(true);
        }
    }

    private ItemStack workstationResult(Inventory inventory) {
        if (inventory instanceof CraftingInventory crafting) return crafting.getResult();
        if (inventory instanceof SmithingInventory smithing) return smithing.getResult();
        if (inventory instanceof GrindstoneInventory grindstone) return grindstone.getResult();
        return null;
    }

    private void sanitizeWorkstationResult(Inventory inventory) {
        ItemStack original = workstationResult(inventory);
        ItemStack cleaned = plugin.sanitizer().sanitize(original);
        if (cleaned == original) return;
        if (inventory instanceof CraftingInventory crafting) crafting.setResult(cleaned);
        else if (inventory instanceof SmithingInventory smithing) smithing.setResult(cleaned);
        else if (inventory instanceof GrindstoneInventory grindstone) grindstone.setResult(cleaned);
    }

    private void blockResult(InventoryClickEvent event) {
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        plugin.messages().send(player, "merge-blocked");
        var expectedView = event.getView();
        // InventoryClickEvent forbids closing/reopening menus during the transaction. Refresh
        // only the same live inventory next tick, after vanilla has unwound the cancelled click.
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!plugin.ready() || !player.isOnline() || plugin.settings().allowCrafting()
                    || player.getOpenInventory() != expectedView) return;
            sanitizeWorkstationResult(expectedView.getTopInventory());
            player.updateInventory();
        });
    }
}
