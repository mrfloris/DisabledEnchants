package com.mrfloris.disabledenchants;

import java.util.ArrayList;
import java.util.function.Supplier;
import org.bukkit.block.Container;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;

/** Copies the original item and its meta, changing only forbidden enchantments/contained items. */
public final class ItemSanitizer {
    private final Supplier<Settings> settings;

    public ItemSanitizer(Supplier<Settings> settings) { this.settings = settings; }

    public boolean isDisabled(Enchantment enchantment) {
        return settings.get().disabledEnchantments().contains(enchantment.getKey().toString());
    }

    public boolean containsDisabled(ItemStack item) { return containsDisabled(item, 0); }

    private boolean containsDisabled(ItemStack item, int depth) {
        if (empty(item) || settings.get().disabledEnchantments().isEmpty()) return false;
        var meta = item.getItemMeta();
        if (meta == null) return false;
        if (meta.getEnchants().keySet().stream().anyMatch(this::isDisabled)) return true;
        if (meta instanceof EnchantmentStorageMeta book
                && book.getStoredEnchants().keySet().stream().anyMatch(this::isDisabled)) return true;
        if (depth >= settings.get().maxNestedDepth()) return false;
        if (meta instanceof BundleMeta bundle) {
            for (ItemStack child : bundle.getItems()) if (containsDisabled(child, depth + 1)) return true;
        }
        if (meta instanceof BlockStateMeta block && block.hasBlockState()
                && block.getBlockState() instanceof Container container) {
            for (ItemStack child : container.getInventory().getContents()) {
                if (containsDisabled(child, depth + 1)) return true;
            }
        }
        return false;
    }

    public ItemStack sanitize(ItemStack item) { return sanitize(item, 0); }

    private ItemStack sanitize(ItemStack item, int depth) {
        if (empty(item) || settings.get().disabledEnchantments().isEmpty()) return item;
        var meta = item.getItemMeta();
        if (meta == null) return item;
        boolean changed = false;
        if (depth < settings.get().maxNestedDepth()) {
            if (meta instanceof BundleMeta bundle) {
                var original = bundle.getItems();
                var cleaned = new ArrayList<ItemStack>(original.size());
                boolean childrenChanged = false;
                for (ItemStack child : original) {
                    ItemStack clean = sanitize(child, depth + 1);
                    cleaned.add(clean);
                    childrenChanged |= clean != child;
                }
                if (childrenChanged) { bundle.setItems(cleaned); changed = true; }
            }
            if (meta instanceof BlockStateMeta block && block.hasBlockState()
                    && block.getBlockState() instanceof Container container) {
                boolean childrenChanged = false;
                var inventory = container.getInventory();
                for (int slot = 0; slot < inventory.getSize(); slot++) {
                    ItemStack child = inventory.getItem(slot);
                    ItemStack clean = sanitize(child, depth + 1);
                    if (clean != child) { inventory.setItem(slot, clean); childrenChanged = true; }
                }
                if (childrenChanged) { block.setBlockState(container); changed = true; }
            }
        }
        // BlockStateMeta.setBlockState restores the state's item component snapshot.
        // Apply root enchantment edits afterwards so that snapshot cannot restore them.
        for (var enchantment : meta.getEnchants().keySet()) {
            if (isDisabled(enchantment)) changed |= meta.removeEnchant(enchantment);
        }
        if (meta instanceof EnchantmentStorageMeta book) {
            for (var enchantment : book.getStoredEnchants().keySet()) {
                if (isDisabled(enchantment)) changed |= book.removeStoredEnchant(enchantment);
            }
        }
        if (!changed) return item;
        ItemStack result = item.clone();
        result.setItemMeta(meta);
        return result;
    }

    private static boolean empty(ItemStack item) {
        return item == null || item.getType().isAir() || item.getAmount() <= 0;
    }
}
