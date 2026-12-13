package dev.linqfy.bigCasares.modules.auctionhouse;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The live auction as a small chest menu, for Bedrock players and anyone without the pack: the lot with its bids in
 * the lore, two bid buttons and a hidden next lot. Open menus are refreshed every second.
 */
final class LiveAuctionMenus {
    static final int SLOT_LOT = 13, SLOT_NEXT = 15, SLOT_BID = 11, SLOT_RAISE = 20, SLOT_TYPED = 24, SLOT_INFO = 4;

    /** The menu's state: the amounts its buttons bid and the leading amount they were drawn with. */
    static final class Holder implements InventoryHolder {
        private Inventory inventory;
        long minimum = -1, raised = -1, seen = -1, lot = -1;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final LiveAuctionService<ItemStack> service;
    private final AuctionBank bank;
    private final Clock clock;

    LiveAuctionMenus(LiveAuctionService<ItemStack> service, AuctionBank bank, Clock clock) {
        this.service = service;
        this.bank = bank;
        this.clock = clock;
    }

    void open(Player player) {
        Holder holder = new Holder();
        Inventory inventory = Bukkit.createInventory(holder, 27, "Subasta");
        holder.inventory = inventory;
        fill(player, holder);
        player.openInventory(inventory);
    }

    /** The module stops: no auction chest may stay open without its listener (its items are real copies). */
    void closeAll() {
        for (Player player : List.copyOf(Bukkit.getOnlinePlayers())) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof Holder) player.closeInventory();
        }
    }

    void refreshAll() {
        for (Player player : List.copyOf(Bukkit.getOnlinePlayers())) {
            refresh(player);
        }
    }

    void refresh(Player player) {
        if (player.getOpenInventory().getTopInventory().getHolder() instanceof Holder holder) fill(player, holder);
    }

    void fill(Player player, Holder holder) {
        Inventory inventory = holder.inventory;
        inventory.clear();
        LiveAuctionService.View<ItemStack> view = service.view();
        long left = Math.max(0, (Duration.between(clock.instant(), view.endsAt()).toMillis() + 999) / 1000);
        holder.minimum = holder.raised = holder.seen = holder.lot = -1;
        ItemStack filler = AuctionMenus.button(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int slot = 0; slot < inventory.getSize(); slot++) inventory.setItem(slot, filler);
        switch (view.state()) {
            case IDLE -> inventory.setItem(SLOT_LOT, AuctionMenus.button(Material.CLOCK, "§fNo hay subasta en curso",
                "§7Cuando empiece, avisamos en el chat."));
            case COUNTDOWN -> {
                inventory.setItem(SLOT_LOT, AuctionMenus.button(Material.CLOCK, "§6La subasta empieza en " + LiveAuctionPanels.clock(left),
                    "§7" + view.total() + " lotes, de a uno.", "§7El siguiente no se ve hasta que se vende el actual."));
            }
            case BIDDING -> bidding(player, holder, view, left);
            case PAUSE -> {
                LiveAuctionService.Outcome<ItemStack> outcome = view.outcome();
                if (outcome != null) {
                    ItemStack shown = outcome.lot().item().clone();
                    lore(shown, List.of(outcome.sold()
                        ? "§aVendido a " + outcome.winnerName() + " por " + AuctionFormat.money(outcome.amount())
                        : outcome.review() ? "§eEn revisión de un admin" : "§7Sin vender: vuelve a la cola",
                        "§7" + (view.number() >= view.total() ? "Era el último lote." : "El próximo sale en " + LiveAuctionPanels.clock(left))));
                    inventory.setItem(SLOT_LOT, shown);
                }
            }
        }
        if (view.state() != LiveAuctionService.State.IDLE && view.number() < view.total()) {
            inventory.setItem(SLOT_NEXT, AuctionMenus.button(Material.PAPER, "§6? Próximo lote",
                "§7Se revela cuando se venda el actual."));
        }
        inventory.setItem(SLOT_INFO, AuctionMenus.button(Material.GOLD_INGOT, "§6Subasta",
            "§7Saldo: §a" + AuctionFormat.money(bank.balance(player.getUniqueId())),
            "§7Se cobra solo al ganador, al terminar el lote.", "§7Ítems ganados: §f/subastas reclamar"));
    }

    private void bidding(Player player, Holder holder, LiveAuctionService.View<ItemStack> view, long left) {
        LiveBid leader = view.leader();
        List<String> lines = new ArrayList<>();
        lines.add("§7Lote " + view.number() + " de " + view.total() + " - termina en §e" + LiveAuctionPanels.clock(left));
        lines.add(leader == null ? "§7Base: §6" + AuctionFormat.money(view.lot().base())
            : "§7Puja actual: §6" + AuctionFormat.money(leader.amount()) + " §7(" + leader.name() + ")");
        boolean leading = leader != null && leader.bidder().equals(player.getUniqueId());
        boolean blocked = service.isBlocked(player.getUniqueId());
        if (leading) lines.add("§aVas ganando");
        else if (blocked) lines.add("§cNo pagaste un lote ganado: no podés pujar");
        ItemStack shown = view.lot().item().clone();
        lore(shown, lines);
        holder.inventory.setItem(SLOT_LOT, shown);
        if (leading || blocked) return;
        holder.seen = leader == null ? 0 : leader.amount();
        holder.lot = view.lot().id();
        holder.minimum = view.minimum();
        holder.raised = service.minimumAfter(4);
        holder.inventory.setItem(SLOT_BID, AuctionMenus.button(Material.LIME_DYE, "§aPujar " + AuctionFormat.money(holder.minimum),
            "§7La puja mínima ahora."));
        holder.inventory.setItem(SLOT_RAISE, AuctionMenus.button(Material.GOLD_NUGGET, "§ePujar " + AuctionFormat.money(holder.raised),
            "§7Cinco incrementos por encima."));
        holder.inventory.setItem(SLOT_TYPED, AuctionMenus.button(Material.OAK_SIGN, "§fOtro monto",
            "§7Escribí §f/subastas pujar <monto>"));
    }

    /** Adds lines to the end of an item's own lore, keeping what it had. */
    private static void lore(ItemStack item, List<String> extra) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return;
        List<String> lore = new ArrayList<>(meta.hasLore() && meta.getLore() != null ? meta.getLore() : List.of());
        lore.add("");
        lore.addAll(extra);
        meta.setLore(lore);
        item.setItemMeta(meta);
    }
}
