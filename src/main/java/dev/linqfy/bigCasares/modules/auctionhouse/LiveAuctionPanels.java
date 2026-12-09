package dev.linqfy.bigCasares.modules.auctionhouse;

import dev.linqfy.bigCasares.modules.tideframe.NativeMenus;
import dev.linqfy.bigCasares.modules.tideframe.Panel;
import dev.linqfy.bigCasares.modules.tideframe.PixelFont;
import dev.linqfy.bigCasares.modules.tideframe.PixelImage;
import dev.linqfy.bigCasares.modules.tideframe.ScreenArt;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * The live auction as a full-screen panel, in the look of the market: the lot on the block with its bids, the clock and
 * the bid buttons, a hidden "?" slot for the next lot, and tabs to the claim box and the market. Every open screen is
 * redrawn each second and on every bid.
 */
final class LiveAuctionPanels {
    static final String GROUP = "live";
    private static final PixelFont FONT = PixelFont.get();
    private static final int TAB_LIVE = 0, TAB_CLAIMS = 1;

    private final NativeMenus menus;
    private final LiveAuctionController controller;
    private final AuctionBank bank;
    private final Clock clock;
    private final ZoneId zone;
    private boolean active = true;

    LiveAuctionPanels(NativeMenus menus, LiveAuctionController controller, AuctionBank bank, Clock clock, ZoneId zone) {
        this.menus = menus;
        this.controller = controller;
        this.bank = bank;
        this.clock = clock;
        this.zone = zone;
    }

    boolean open(Player player) {
        return active && menus.available(player) && menus.show(player, draw(player));
    }

    void refreshAll() {
        if (!active) return;
        for (Player player : List.copyOf(org.bukkit.Bukkit.getOnlinePlayers())) {
            refresh(player);
        }
    }

    void refresh(Player player) {
        if (active && menus.isOpen(player, GROUP)) menus.show(player, draw(player));
    }

    void close() {
        active = false;
        menus.closeGroup(GROUP);
    }

    private LiveAuctionService<ItemStack> service() {
        return controller.service();
    }

    // ---------------------------------------------------------------- drawing

    private Panel draw(Player player) {
        LiveAuctionService.View<ItemStack> view = service().view();
        Panel panel = new Panel(Panel.Kind.LIVE, TAB_LIVE, Panel.LIVE_TABS, false);
        Instant now = clock.instant();
        String title = switch (view.state()) {
            case BIDDING, PAUSE -> "Lote " + view.number() + " de " + view.total();
            default -> "Subasta";
        };
        int titleWidth = FONT.width(title) + 2;
        panel.image(ScreenArt.header(title, ScreenArt.WHITE, titleWidth), 21, 41);
        long left = Math.max(0, Duration.between(now, view.endsAt()).toSeconds()
            + (Duration.between(now, view.endsAt()).toMillisPart() > 0 ? 1 : 0));
        String timer = switch (view.state()) {
            case COUNTDOWN -> "empieza en " + clock(left);
            case BIDDING -> clock(left);
            case PAUSE -> (view.number() >= view.total() ? "termina en " : "sigue en ") + clock(left);
            default -> "";
        };
        int timerColour = view.state() == LiveAuctionService.State.BIDDING
            ? left <= service().settings().extendTo().toSeconds() ? ScreenArt.RED : ScreenArt.YELLOW : ScreenArt.GRAY;
        if (!timer.isEmpty()) panel.text(timer, 27 + titleWidth, 43, timerColour);
        String money = FONT.fit("$ " + ScreenArt.amount(bank.balance(player.getUniqueId())), 36);
        panel.text(money, 223 - FONT.width(money), 43, ScreenArt.GOLD);
        tabs(panel, player);

        switch (view.state()) {
            case IDLE -> idle(panel, player);
            case COUNTDOWN -> countdown(panel, view, left);
            case BIDDING -> bidding(panel, player, view);
            case PAUSE -> pause(panel, view, left);
        }
        return panel;
    }

    private void tabs(Panel panel, Player player) {
        AuctionPanels.tab(panel, ScreenArt.tabX(TAB_LIVE), "goat_horn", "Subasta", () -> open(player));
        AuctionPanels.tab(panel, ScreenArt.tabX(TAB_CLAIMS), "bundle", "Para reclamar", () -> {
            AuctionPanels market = controller.market().panels();
            // The market's claims screen has the market's tabs: without its permission, deliver the claims directly.
            if (!player.hasPermission(AuctionHouseCommand.USE_PERMISSION) || market == null || !market.openClaims(player)) {
                menus.close(player);
                controller.market().claim(player);
            }
        });
        AuctionPanels.tab(panel, ScreenArt.NAV_X, "gold_ingot", "Mercado", () -> {
            if (!player.hasPermission(AuctionHouseCommand.USE_PERMISSION)) {
                player.sendActionBar(Component.text("No tenés permiso para usar el mercado.", NamedTextColor.RED));
                return;
            }
            AuctionPanels market = controller.market().panels();
            if (market == null || !market.openBrowse(player)) {
                menus.close(player);
                controller.market().openBrowse(player);
            }
        });
    }

    private void idle(Panel panel, Player player) {
        List<String> lines = new ArrayList<>(List.of("No hay subasta en curso"));
        List<Integer> colours = new ArrayList<>(List.of(ScreenArt.WHITE));
        LocalDateTime next = controller.nextScheduled();
        if (next != null) {
            lines.add("Próxima: " + LiveAuctionController.when(next, LocalDate.ofInstant(clock.instant(), zone)));
            colours.add(ScreenArt.YELLOW);
        }
        if (player.hasPermission(LiveAuctionController.ADMIN_PERMISSION)) {
            int queued = service().queue().size();
            lines.add("Lotes en cola: " + queued + (queued > 0 ? " - /subastas abrir" : " - /subastas lote agregar"));
            colours.add(ScreenArt.GRAY);
        }
        PixelImage note = ScreenArt.tooltip(lines, colours);
        panel.image(note, 128 - note.width() / 2, 78 - note.height() / 2);
    }

    private void countdown(Panel panel, LiveAuctionService.View<ItemStack> view, long left) {
        hidden(panel, 24, 52, "Primer lote", "Se revela cuando empiece la subasta");
        // The clock is in the heading; short lines, each one fact, all within the window (x 48 to 234).
        LiveAuctionSettings settings = service().settings();
        panel.text(FONT.fit(view.total() + (view.total() == 1 ? " lote" : " lotes") + ", de a uno", 186), 48, 54, ScreenArt.WHITE);
        panel.text(FONT.fit("Cada uno se revela en su turno", 186), 48, 65, ScreenArt.GRAY);
        panel.text(FONT.fit("Cada lote dura " + settings.lotDuration().toSeconds() + " s.", 186), 48, 81, ScreenArt.GRAY);
        panel.text(FONT.fit("Pujar al final lo lleva a " + settings.extendTo().toSeconds() + " s.", 186), 48, 92, ScreenArt.GRAY);
        panel.text(FONT.fit("Pagás solo si ganás.", 186), 48, 103, ScreenArt.GRAY);
    }

    private void bidding(Panel panel, Player player, LiveAuctionService.View<ItemStack> view) {
        ItemStack item = view.lot().item();
        lot(panel, item);
        if (view.number() < view.total()) hidden(panel, 214, 52, "Próximo lote", "Se revela cuando se venda este");
        else nextNote(panel, "Es el último lote de la subasta");

        LiveBid leader = view.leader();
        if (leader == null) {
            AuctionPanels.pair(panel, "Base: ", AuctionFormat.money(view.lot().base()), 48, 77, 98, ScreenArt.GOLD);
            AuctionPanels.pair(panel, "Líder: ", "nadie", 150, 77, 86, ScreenArt.GRAY);
        } else {
            AuctionPanels.pair(panel, "Puja actual: ", AuctionFormat.money(leader.amount()), 48, 77, 98, ScreenArt.GOLD);
            AuctionPanels.pair(panel, "Líder: ", leader.name(), 150, 77, 86, ScreenArt.WHITE);
        }
        boolean leading = leader != null && leader.bidder().equals(player.getUniqueId());
        boolean blocked = service().isBlocked(player.getUniqueId());
        long mine = service().bestOf(player.getUniqueId());
        // The left column ends where "Pujas" starts (x 150): short states, the buttons' tooltips explain the rest.
        if (blocked) panel.text("No podés pujar", 48, 88, ScreenArt.RED);
        else if (leading) panel.text("Vas ganando", 48, 88, ScreenArt.GREEN);
        else if (mine > 0) panel.text(FONT.fit("Te superaron: " + AuctionFormat.money(mine), 98), 48, 88, ScreenArt.RED);
        else panel.text(FONT.fit("Mínimo: " + AuctionFormat.money(view.minimum()), 98), 48, 88, ScreenArt.GRAY);
        history(panel, view);

        long seen = leader == null ? 0 : leader.amount();
        long lotId = view.lot().id();
        boolean enabled = !blocked && !leading;
        String reason = blocked ? "No pagaste un lote ganado" : leading ? "Ya vas ganando" : null;
        long minimum = view.minimum();
        long raised = service().minimumAfter(4);
        // Three equal buttons across the window, 4 px apart (x 48 to 236).
        bidButton(panel, 48, minimum, enabled, reason, () -> controller.bid(player, minimum, seen, lotId));
        bidButton(panel, 112, raised, enabled && raised > minimum, reason, () -> controller.bid(player, raised, seen, lotId));
        AuctionPanels.button(panel, 176, 99, 60, "Otro monto", enabled, reason, () -> typed(player, minimum, lotId));
    }

    private void pause(Panel panel, LiveAuctionService.View<ItemStack> view, long left) {
        LiveAuctionService.Outcome<ItemStack> outcome = view.outcome();
        if (outcome == null) return;
        lot(panel, outcome.lot().item());
        if (view.number() < view.total()) hidden(panel, 214, 52, "Próximo lote", "Se revela en " + clock(left));
        String result = outcome.review() && !outcome.sold() ? "En revisión de un admin"
            : outcome.sold() ? "Vendido a " + outcome.winnerName() + " por " + AuctionFormat.money(outcome.amount())
            : "Sin vender: vuelve a la cola";
        int colour = outcome.sold() ? ScreenArt.GREEN : outcome.review() ? ScreenArt.YELLOW : ScreenArt.GRAY;
        panel.text(FONT.fit(result, 186), 48, 81, colour);
        panel.text(FONT.fit(view.number() >= view.total() ? "Era el último lote." : "El próximo sale en " + clock(left) + ".", 186),
            48, 92, ScreenArt.GRAY);
    }

    /**
     * A 60 px bid button whose label always shows the amount, shortened as far as needed ("Pujar $1,050", "$1,050",
     * "$12k"); its tooltip gives the exact amount.
     */
    private static void bidButton(Panel panel, int x, long amount, boolean enabled, String reason, Runnable action) {
        String exact = AuctionFormat.money(amount);
        String label = "$" + ScreenArt.amount(amount);
        for (String candidate : List.of("Pujar " + exact, "Pujar $" + amount, exact, "$" + amount)) {
            if (FONT.width(candidate) <= 56) { label = candidate; break; }
        }
        AuctionPanels.button(panel, x, 99, 60, label, enabled, reason, action);
        if (!enabled) return;
        PixelImage tip = ScreenArt.tooltip(List.of("Pujar " + exact, "Se cobra solo si ganás"),
            List.of(ScreenArt.GOLD, ScreenArt.GRAY));
        panel.hover(x, 99, 60, 11, tip, Math.clamp(x + 30 - tip.width() / 2, 14, 242 - tip.width()), 98 - tip.height());
    }

    /** The lot's slot with its icon, count and full tooltip, and its name and details beside it. */
    private static void lot(Panel panel, ItemStack item) {
        panel.image(new PixelImage(18, 18).slot(0, 0), 24, 52);
        panel.item(AuctionPanels.icon(item), AuctionPanels.tint(item), 25, 53);
        if (item.getAmount() > 1) AuctionPanels.count(panel, item.getAmount(), 24, 52);
        List<String> full = AuctionPanels.describeFull(item);
        PixelImage tip = ScreenArt.tooltip(full, AuctionPanels.colours(full.size()));
        panel.highlight(24, 52, 18, 18, ScreenArt.slotHover(), 24, 52);
        panel.hover(24, 52, 18, 18, tip, Math.min(44, 242 - tip.width()), Math.clamp(53, 1, 143 - tip.height()));
        panel.text(FONT.fit(AuctionPanels.name(item) + (item.getAmount() > 1 ? " x" + item.getAmount() : ""), 160),
            48, 54, ScreenArt.WHITE);
        List<String> traits = new ArrayList<>(AuctionPanels.enchantments(item));
        traits.addAll(AuctionPanels.details(item));
        if (!traits.isEmpty()) panel.text(FONT.fit(String.join(", ", traits), 160), 48, 65, ScreenArt.GRAY);
    }

    /** A slot with a "?" for a lot nobody may see yet. */
    private static void hidden(Panel panel, int x, int y, String title, String line) {
        PixelImage slot = new PixelImage(18, 18).slot(0, 0);
        FONT.centre(slot, "?", 9, 6, ScreenArt.GOLD);
        panel.image(slot, x, y);
        PixelImage tip = ScreenArt.tooltip(List.of(title, line), List.of(ScreenArt.WHITE, ScreenArt.GRAY));
        panel.highlight(x, y, 18, 18, ScreenArt.slotHover(), x, y);
        panel.hover(x, y, 18, 18, tip, Math.clamp(x + 9 - tip.width() / 2, 14, 242 - tip.width()), y + 19);
    }

    private static void nextNote(Panel panel, String line) {
        PixelImage slot = new PixelImage(18, 18).slot(0, 0);
        panel.image(slot, 214, 52);
        PixelImage tip = ScreenArt.tooltip(List.of(line), List.of(ScreenArt.GRAY));
        panel.hover(214, 52, 18, 18, tip, Math.clamp(223 - tip.width() / 2, 14, 242 - tip.width()), 71);
    }

    /** "Pujas: N", with the newest four bids in its tooltip. */
    private static void history(Panel panel, LiveAuctionService.View<ItemStack> view) {
        String label = "Pujas: " + view.bidCount();
        panel.text(label, 150, 88, ScreenArt.GRAY);
        if (view.recent().isEmpty()) return;
        List<String> lines = new ArrayList<>(List.of("Últimas pujas"));
        List<Integer> colours = new ArrayList<>(List.of(ScreenArt.WHITE));
        for (LiveBid bid : view.recent()) {
            lines.add(FONT.fit(bid.name() + ": " + AuctionFormat.money(bid.amount()), 180));
            colours.add(lines.size() == 2 ? ScreenArt.GOLD : ScreenArt.GRAY);
        }
        PixelImage tip = ScreenArt.tooltip(lines, colours);
        int width = FONT.width(label) + 1;
        panel.hover(150, 86, width, 10, tip, Math.clamp(150 + width / 2 - tip.width() / 2, 14, 242 - tip.width()),
            Math.max(1, 85 - tip.height()));
    }

    /** "Otro monto": a Paper dialog for any amount; the panel stays behind it. */
    private void typed(Player player, long minimum, long lotId) {
        var options = ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(2)).build();
        var submit = DialogAction.customClick((response, audience) -> {
            if (audience != player || !player.isOnline()) return;
            String raw = response.getText("amount");
            long amount;
            try {
                amount = AuctionFormat.parsePrice(raw == null ? "" : raw);
            } catch (NumberFormatException | ArithmeticException invalid) {
                player.sendActionBar(Component.text("Monto inválido: " + raw, NamedTextColor.RED));
                return;
            }
            // Bound to the lot it was opened for: confirmed after that lot ended, it bids on nothing.
            controller.bid(player, amount, -1, lotId);
        }, options);
        player.showDialog(Dialog.create(factory -> factory.empty()
            .base(DialogBase.builder(Component.text("Pujar otro monto")).canCloseWithEscape(true).pause(false)
                .inputs(List.of(DialogInput.text("amount", Component.text("Monto (mínimo " + AuctionFormat.money(minimum)
                    + ", por ejemplo 1500 o 2k)")).maxLength(16).build())).build())
            .type(DialogType.confirmation(ActionButton.create(Component.text("Pujar"), null, 100, submit),
                ActionButton.create(Component.text("Cancelar"), null, 100, null)))));
    }

    static String clock(long seconds) {
        return seconds / 60 + ":" + String.format("%02d", seconds % 60);
    }
}
