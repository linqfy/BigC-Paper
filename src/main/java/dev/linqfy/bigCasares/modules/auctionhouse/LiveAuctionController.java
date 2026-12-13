package dev.linqfy.bigCasares.modules.auctionhouse;

import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Glue of {@code /subastas}: who joined the event (they hear about every bid and result, even with the screen closed),
 * opening the full-screen panel or the chest menu, placing bids from either with clear feedback, and the timer.
 */
final class LiveAuctionController {
    static final String USE_PERMISSION = "bigcasares.subastas.use";
    static final String ADMIN_PERMISSION = "bigcasares.subastas.admin";

    private final Server server;
    private final LiveAuctionService<ItemStack> service;
    private final LiveAuctionMenus menus;
    private final AuctionHouseController market;
    private final Clock clock;
    private final ZoneId zone;
    private final Set<UUID> joined = new HashSet<>();
    private final NamespacedKey depositKey;
    /** {@code Player::sendActionBar}; a parameter so the controller can be checked where Paper's audience is missing. */
    private final BiConsumer<Player, Component> actionBar;
    private LiveAuctionPanels panels;
    /** The last scheduled start that fired, as date and time, so a time opens the event once per day. */
    private LocalDateTime lastScheduled;

    LiveAuctionController(Server server, LiveAuctionService<ItemStack> service, LiveAuctionMenus menus,
                          AuctionHouseController market, Clock clock, ZoneId zone, NamespacedKey depositKey,
                          BiConsumer<Player, Component> actionBar) {
        this.server = server;
        this.depositKey = depositKey;
        this.actionBar = actionBar;
        this.service = service;
        this.menus = menus;
        this.market = market;
        this.clock = clock;
        this.zone = zone;
        service.listener(this::onEvent);
        // A time that already passed when the module starts (a reload in the minute after it) does not open again.
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), zone);
        for (LocalTime time : service.settings().schedule()) {
            LocalDateTime due = LocalDateTime.of(now.toLocalDate(), time);
            if (!due.isAfter(now) && (lastScheduled == null || due.isAfter(lastScheduled))) lastScheduled = due;
        }
    }

    LiveAuctionMenus menus() {
        return menus;
    }

    /**
     * {@code /subastas lote agregar}: the lot is saved as a deposit, the item leaves the hand and the receipt goes into
     * the admin's player data with that change; only then is the lot queued. Returns the queued lot, or null.
     */
    LiveLot<ItemStack> deposit(Player admin, long base) {
        ItemStack hand = admin.getInventory().getItemInMainHand();
        if (hand.isEmpty()) {
            admin.sendMessage("§cTené en la mano el ítem que querés subastar.");
            return null;
        }
        // One receipt per admin in the player data: a second deposit would overwrite the first one's.
        if (service.deposits().stream().anyMatch(pending -> pending.lot().addedBy().equals(admin.getUniqueId()))) {
            admin.sendMessage("§eTenés un lote pendiente de confirmar: salí y volvé a entrar al servidor para confirmarlo.");
            return null;
        }
        dev.linqfy.bigCasares.modules.auctionhouse.LiveAuctionStore.Deposit<ItemStack> deposit;
        try {
            // Saved first: if the write fails the item never leaves the admin's hand.
            deposit = service.prepareDeposit(admin.getUniqueId(), admin.getName(), hand.clone(), base);
        } catch (RuntimeException failure) {
            admin.sendMessage("§cNo se pudo guardar el lote; el ítem sigue en tu mano.");
            return null;
        }
        admin.getInventory().setItemInMainHand(null);
        try {
            PlayerDataCheckpoint.save(admin, depositKey, deposit.receipt());
        } catch (java.io.IOException | RuntimeException failure) {
            server.getLogger().log(java.util.logging.Level.SEVERE, "[Subastas] Deposit of lot " + deposit.lot().id()
                + " by " + admin.getUniqueId() + " waits for the player data check", failure);
            admin.sendMessage("§eEl lote quedó pendiente: se confirma solo cuando vuelvas a entrar al servidor.");
            return null;
        }
        service.confirmDeposit(deposit.lot().id());
        return deposit.lot();
    }

    /**
     * On join, when the inventory was just read from the player file: pending deposits of this admin are queued
     * (receipt in the file: the item's removal was saved with it) or dropped (no receipt: the file still has the item).
     * Never while the player stays online (a module reload), where memory may differ from the file.
     */
    void recoverDeposits(Player admin) {
        for (var deposit : service.deposits()) {
            if (!deposit.lot().addedBy().equals(admin.getUniqueId())) continue;
            try {
                boolean left = PlayerDataCheckpoint.contains(admin, depositKey, deposit.receipt());
                if (left) PlayerDataCheckpoint.confirm(admin, depositKey, deposit.receipt());
                service.recoverDeposit(deposit.lot().id(), left);
                admin.sendMessage(left ? "§aSe confirmó tu lote #" + deposit.lot().id() + " en la cola de subastas."
                    : "§7Tu lote #" + deposit.lot().id() + " no llegó a guardarse; el ítem sigue siendo tuyo.");
            } catch (java.io.IOException | RuntimeException failure) {
                server.getLogger().log(java.util.logging.Level.SEVERE, "[Subastas] Could not check the deposit of lot "
                    + deposit.lot().id() + " for " + admin.getUniqueId(), failure);
            }
        }
    }

    LiveAuctionService<ItemStack> service() {
        return service;
    }

    AuctionHouseController market() {
        return market;
    }

    void panels(LiveAuctionPanels panels) {
        if (this.panels != null && this.panels != panels) this.panels.close();
        this.panels = panels;
    }

    boolean joined(Player player) {
        return joined.contains(player.getUniqueId());
    }

    /** {@code /subastas}: joins the event and opens the screen (the chest menu without the pack or on Bedrock). */
    void open(Player player) {
        if (service.state() != LiveAuctionService.State.IDLE) joined.add(player.getUniqueId());
        if (panels == null || !panels.open(player)) menus.open(player);
    }

    void leave(Player player) {
        joined.remove(player.getUniqueId());
    }

    void quit(Player player) {
        joined.remove(player.getUniqueId());
    }

    /**
     * Places a bid and tells the player how it went. {@code seen} is the leading amount shown when the button was drawn
     * (-1 for a typed amount). Returns true when the bid stands.
     */
    boolean bid(Player player, long amount, long seen) {
        return bid(player, amount, seen, -1);
    }

    /** A bid from a button or dialog drawn for the lot {@code lotId}: it never lands on the next lot. */
    boolean bid(Player player, long amount, long seen, long lotId) {
        if (!player.hasPermission(USE_PERMISSION)) {
            actionBar.accept(player, Component.text("No tenés permiso para pujar.", NamedTextColor.RED));
            return false;
        }
        LiveAuctionService.BidResult result = service.bid(player.getUniqueId(), player.getName(), amount, seen, lotId);
        joined.add(player.getUniqueId());
        Component message = switch (result.status()) {
            case OK -> Component.text("Pujaste " + AuctionFormat.money(amount) + ". Se cobra solo si ganás.", NamedTextColor.GREEN);
            case NOT_BIDDING -> Component.text("No hay ningún lote en puja ahora.", NamedTextColor.GRAY);
            case BLOCKED -> Component.text("No pagaste un lote ganado: no podés pujar en esta subasta.", NamedTextColor.RED);
            case ALREADY_WINNING -> Component.text("Ya vas ganando este lote.", NamedTextColor.YELLOW);
            case STALE -> Component.text(lotId >= 0 && service.view().lot() != null && service.view().lot().id() != lotId
                ? "Ese lote ya terminó; mirá el que está en puja." : "La puja cambió: ahora el mínimo es "
                + AuctionFormat.money(result.minimum()) + ".", NamedTextColor.YELLOW);
            case TOO_LOW -> Component.text("La puja mínima es " + AuctionFormat.money(result.minimum()) + ".", NamedTextColor.RED);
            case TOO_HIGH -> Component.text("La puja máxima es " + AuctionFormat.money(service.settings().maxBid()) + ".",
                NamedTextColor.RED);
        };
        actionBar.accept(player, message);
        // An accepted bid refreshes every screen through its event; a refused one redraws the bidder's own.
        if (result.status() != LiveAuctionService.BidStatus.OK) {
            if (panels != null) panels.refresh(player);
            menus.refresh(player);
        }
        return result.status() == LiveAuctionService.BidStatus.OK;
    }

    /** Every second: the event clock, the scheduled starts and the live screens. */
    void tick() {
        service.tick();
        scheduled();
        // Without an event nothing on the screen moves: redraw only while one runs (events redraw on their own).
        if (service.state() != LiveAuctionService.State.IDLE) refresh();
    }

    void refresh() {
        if (panels != null) panels.refreshAll();
        menus.refreshAll();
    }

    /** The next scheduled start, if the config has any. */
    LocalDateTime nextScheduled() {
        List<LocalTime> times = service.settings().schedule();
        if (times.isEmpty()) return null;
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), zone);
        LocalDateTime next = null;
        for (LocalTime time : times) {
            LocalDateTime candidate = LocalDateTime.of(now.toLocalDate(), time);
            if (!candidate.isAfter(now)) candidate = candidate.plusDays(1);
            if (next == null || candidate.isBefore(next)) next = candidate;
        }
        return next;
    }

    private void scheduled() {
        List<LocalTime> times = service.settings().schedule();
        if (times.isEmpty()) return;
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), zone);
        for (LocalTime time : times) {
            LocalDateTime due = LocalDateTime.of(now.toLocalDate(), time);
            // Within the first minute after the time, once: a server that was off at that time does not open it later.
            if (now.isBefore(due) || now.isAfter(due.plusMinutes(1)) || due.equals(lastScheduled)) continue;
            lastScheduled = due;
            if (service.state() == LiveAuctionService.State.IDLE && !service.queue().isEmpty()) service.open();
        }
    }

    static String when(LocalDateTime time, LocalDate today) {
        String clock = String.format("%02d:%02d", time.getHour(), time.getMinute());
        return time.toLocalDate().equals(today) ? "hoy " + clock : "mañana " + clock;
    }

    // ---------------------------------------------------------------- what players hear

    private void onEvent(LiveAuctionService.Event<ItemStack> event) {
        String item = event.lot() == null ? "" : AuctionFormat.itemName(event.lot().item())
            + (event.lot().item().getAmount() > 1 ? " x" + event.lot().item().getAmount() : "");
        switch (event.kind()) {
            case OPENED -> {
                Component invite = Component.text("[Subasta] ", NamedTextColor.GOLD)
                    .append(Component.text("¡Empezó la subasta! " + event.total() + " lotes, de a uno y sin saber cuál viene. ",
                        NamedTextColor.WHITE))
                    .append(Component.text("Hacé clic o escribí /subastas para unirte.", NamedTextColor.YELLOW))
                    .clickEvent(ClickEvent.runCommand("/subastas"))
                    .hoverEvent(HoverEvent.showText(Component.text("Abrir la subasta")));
                for (Player player : server.getOnlinePlayers()) {
                    if (player.hasPermission(USE_PERMISSION)) player.sendMessage(invite);
                }
            }
            case LOT_STARTED -> toJoined(Component.text("[Subasta] ", NamedTextColor.GOLD)
                .append(Component.text("Lote " + event.number() + " de " + event.total() + ": ", NamedTextColor.WHITE))
                .append(Component.text(item, NamedTextColor.YELLOW))
                .append(Component.text(" (base " + AuctionFormat.money(event.amount()) + ")", NamedTextColor.GRAY)));
            case BID -> {
                Component bid = Component.text(event.name() + " pujó " + AuctionFormat.money(event.amount()) + " por " + item,
                    NamedTextColor.GOLD);
                for (Player player : joinedPlayers()) {
                    if (!player.getName().equals(event.name())) actionBar.accept(player, bid);
                }
            }
            case SOLD -> {
                toJoined(Component.text("[Subasta] ", NamedTextColor.GOLD)
                    .append(Component.text("Vendido: " + item + " a " + event.name() + " por "
                        + AuctionFormat.money(event.amount()) + ".", NamedTextColor.GREEN)));
                Player winner = server.getPlayerExact(event.name());
                if (winner != null) {
                    winner.sendMessage(Component.text("[Subasta] ", NamedTextColor.GOLD)
                        .append(Component.text("¡Ganaste " + item + "! Reclamalo con /subastas reclamar.", NamedTextColor.GREEN))
                        .clickEvent(ClickEvent.runCommand("/subastas reclamar")));
                }
            }
            case NON_PAYER -> {
                toJoined(Component.text("[Subasta] ", NamedTextColor.GOLD)
                    .append(Component.text(event.name() + " no tenía " + AuctionFormat.money(event.amount())
                        + " para pagar: el lote pasa al siguiente.", NamedTextColor.RED)));
                Player loser = server.getPlayerExact(event.name());
                if (loser != null && service.settings().blockNonPayers()) {
                    loser.sendMessage(Component.text("[Subasta] No te alcanzó para pagar tu puja: no podés pujar en lo que "
                        + "queda de esta subasta.", NamedTextColor.RED));
                }
            }
            case UNSOLD -> toJoined(Component.text("[Subasta] ", NamedTextColor.GOLD)
                .append(Component.text("Sin vender: " + item + " vuelve a la cola para la próxima subasta.", NamedTextColor.GRAY)));
            case REVIEW, STORAGE_ERROR -> {
                Component alert = Component.text("[Subasta] " + (event.kind() == LiveAuctionService.EventKind.REVIEW
                    ? (item.isEmpty() ? "Un lote" : "La venta de " + item) + " quedó en revisión: mirá /subastas lotes."
                    : "No se pudo guardar la subasta; revisá la consola."), NamedTextColor.RED);
                for (Player player : server.getOnlinePlayers()) {
                    if (player.hasPermission(ADMIN_PERMISSION)) player.sendMessage(alert);
                }
                // Only the lot on the block is ever named to players (a lot taken out of the queue is not).
                if (event.kind() == LiveAuctionService.EventKind.REVIEW && event.lot() != null) {
                    toJoined(Component.text("[Subasta] La venta de " + item + " quedó en revisión de un admin.", NamedTextColor.YELLOW));
                }
            }
            case ENDED, CLOSED -> {
                toJoined(Component.text("[Subasta] ", NamedTextColor.GOLD).append(Component.text(
                    event.kind() == LiveAuctionService.EventKind.ENDED ? "Terminó la subasta. ¡Gracias por participar!"
                        : "Un admin cerró la subasta.", NamedTextColor.WHITE)));
                joined.clear();
            }
            case EXTENDED -> { }
        }
        refresh();
    }

    private void toJoined(Component message) {
        for (Player player : joinedPlayers()) player.sendMessage(message);
    }

    private List<Player> joinedPlayers() {
        return joined.stream().map(server::getPlayer).filter(player -> player != null && player.isOnline()).toList();
    }
}
