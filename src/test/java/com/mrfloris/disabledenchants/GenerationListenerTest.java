package com.mrfloris.disabledenchants;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.papermc.paper.event.player.PlayerPurchaseEvent;
import java.util.List;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Merchant transaction invariants that do not require a live player connection. */
class GenerationListenerTest {
    private DisabledEnchantsPlugin plugin;
    private Settings settings;
    private ItemSanitizer sanitizer;
    private Messages messages;
    private BukkitScheduler scheduler;
    private Player player;
    private Merchant merchant;
    private MerchantRecipe recipe;
    private InventoryView view;
    private PlayerPurchaseEvent event;
    private GenerationListener listener;

    @BeforeEach void setUp() {
        plugin = mock(DisabledEnchantsPlugin.class);
        settings = mock(Settings.class);
        sanitizer = mock(ItemSanitizer.class);
        messages = mock(Messages.class);
        Server server = mock(Server.class);
        scheduler = mock(BukkitScheduler.class);
        player = mock(Player.class);
        merchant = mock(Merchant.class);
        recipe = mock(MerchantRecipe.class);
        ItemStack bannedOutput = mock(ItemStack.class);
        view = mock(InventoryView.class);
        MerchantInventory inventory = mock(MerchantInventory.class);
        event = mock(PlayerPurchaseEvent.class);
        when(plugin.ready()).thenReturn(true);
        when(plugin.settings()).thenReturn(settings);
        when(plugin.sanitizer()).thenReturn(sanitizer);
        when(plugin.messages()).thenReturn(messages);
        when(plugin.getServer()).thenReturn(server);
        when(server.getScheduler()).thenReturn(scheduler);
        when(player.isOnline()).thenReturn(true);
        when(player.getOpenInventory()).thenReturn(view);
        when(view.getTopInventory()).thenReturn(inventory);
        when(inventory.getMerchant()).thenReturn(merchant);
        when(merchant.getRecipes()).thenReturn(List.of(recipe));
        when(recipe.getResult()).thenReturn(bannedOutput);
        when(sanitizer.containsDisabled(bannedOutput)).thenReturn(true);
        when(event.getPlayer()).thenReturn(player);
        when(event.getMerchant()).thenReturn(merchant);
        when(event.getTrade()).thenReturn(recipe);
        listener = new GenerationListener(plugin);
    }

    @Test void staleStripPurchaseCancelsWithoutReplacingAlreadyCarriedOutput() {
        when(settings.villagerTradeMode()).thenReturn(Settings.TradeMode.STRIP);
        listener.purchaseTrade(event);
        verify(event).setCancelled(true);
        verify(event, never()).setTrade(any());
        verify(messages).send(player, "trading-blocked");
        verify(scheduler).runTask(eq(plugin), any(Runnable.class));
        verify(player, never()).closeInventory();
    }

    @Test void explicitTradingAllowanceSkipsSourceRestrictions() {
        when(settings.allowVillagerTrading()).thenReturn(true);
        listener.purchaseTrade(event);
        verify(event, never()).setCancelled(true);
        verify(sanitizer, never()).containsDisabled(any());
        verify(scheduler, never()).runTask(eq(plugin), any(Runnable.class));
    }

    @Test void deferredRefreshRemovesBannedOfferAndClosesOriginalSession() {
        when(settings.villagerTradeMode()).thenReturn(Settings.TradeMode.REMOVE);
        listener.purchaseTrade(event);
        scheduledRefresh().run();
        verify(merchant).setRecipes(List.of());
        verify(player).closeInventory();
    }

    @Test void deferredRefreshCannotCloseReopenedSessionAtSameMerchant() {
        listener.purchaseTrade(event);
        Runnable refresh = scheduledRefresh();
        InventoryView reopened = mock(InventoryView.class);
        var sameMerchantInventory = view.getTopInventory();
        when(reopened.getTopInventory()).thenReturn(sameMerchantInventory);
        when(player.getOpenInventory()).thenReturn(reopened);
        refresh.run();
        verify(merchant, never()).setRecipes(any());
        verify(player, never()).closeInventory();
    }

    @Test void deferredRefreshRechecksCurrentSourceAllowance() {
        listener.purchaseTrade(event);
        Runnable refresh = scheduledRefresh();
        when(settings.allowVillagerTrading()).thenReturn(true);
        refresh.run();
        verify(merchant, never()).setRecipes(any());
        verify(player, never()).closeInventory();
    }

    private Runnable scheduledRefresh() {
        var capture = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runTask(eq(plugin), capture.capture());
        return capture.getValue();
    }
}
