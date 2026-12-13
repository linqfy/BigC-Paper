package dev.linqfy.bigCasares.modules.auctionhouse;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.modules.tideframe.NativeMenus;
import dev.linqfy.bigCasares.modules.tideframe.Panel;
import dev.linqfy.bigCasares.modules.tideframe.PixelFont;
import dev.linqfy.bigCasares.modules.tideframe.PixelImage;
import dev.linqfy.bigCasares.modules.tideframe.ScreenArt;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.FireworkEffectMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.inventory.meta.PotionMeta;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The player market (the auction-house module: fixed prices, no bidding) as full-screen panels for Java players with
 * BigCasares' pack: browse with order and search, buy one listing, my listings (withdraw, publish what is in hand)
 * and claims. Every action goes through
 * {@link AuctionHouseController}, exactly as the chest menus do.
 */
final class AuctionPanels {
    static final String GROUP = "auctions";
    private static final int TAB_BROWSE = 0, TAB_MINE = 1, TAB_CLAIMS = 2;
    private static final String MINE = "Mis publicaciones";
    /** A disabled button is sunken in the colours of the item plates, which the shader already draws. */
    private static final int DISABLED_TEXT = 0xFF555555;
    private static final PixelFont FONT = PixelFont.get();

    /** What the browse grid shows: kept while buying so "Volver" lands on the same page. */
    record Browse(AuctionPanelPage.Sort sort, String query, int page) {
        static final Browse START = new Browse(AuctionPanelPage.Sort.NEWEST, "", 0);
    }

    private final BigCasares plugin;
    private final NativeMenus menus;
    private final AuctionHouseController controller;
    private final AuctionBank bank;
    private final Clock clock;
    /** Shared by every player: a listing's names are normalized once, not on every page of every search. */
    private final AuctionPanelPage.SearchKeys<ItemStack> searchKeys = new AuctionPanelPage.SearchKeys<>(AuctionPanels::name);
    private boolean active = true;

    AuctionPanels(BigCasares plugin, NativeMenus menus, AuctionHouseController controller, AuctionBank bank, Clock clock) {
        this.plugin = plugin;
        this.menus = menus;
        this.controller = controller;
        this.bank = bank;
        this.clock = clock;
    }

    boolean openBrowse(Player player) {
        return active && menus.available(player) && showBrowse(player, Browse.START);
    }

    boolean openMine(Player player) {
        return active && menus.available(player) && showMine(player, 0);
    }

    void close() {
        active = false;
        menus.closeGroup(GROUP);
    }

    private AuctionHouseService<ItemStack> service() {
        return controller.service();
    }

    private boolean current(Player player, Panel panel) {
        return active && player.isOnline() && !player.isDead() && menus.current(player, panel);
    }

    /** Shows the next screen from a click on {@code source}; when the panel can no longer be shown, the chest menu. */
    private void go(Player player, Panel source, boolean shown, Runnable classic) {
        if (!shown && current(player, source)) {
            menus.close(player);
            classic.run();
        }
    }

    // ---------------------------------------------------------------- browse

    private boolean showBrowse(Player player, Browse view) {
        var page = AuctionPanelPage.browse(service().active(), view.sort(), view.query(), view.page(), searchKeys);
        boolean searching = !view.query().isBlank();
        Panel panel = frame(player, TAB_BROWSE, false, searching ? "Búsqueda" : "Mercado", 46, true);

        PixelImage sort = new PixelImage(54, 11).button(0, 0, 54, 11);
        panel.image(ScreenArt.fitted(sort, view.sort().label, ScreenArt.WHITE), 68, 41);
        panel.hover(68, 41, 54, 11, ScreenArt.fitted(hoverFace(54), view.sort().label, ScreenArt.WHITE), 68, 41);
        PixelImage sortTip = ScreenArt.tooltip(List.of("Orden: " + view.sort().label, "Clic: cambiar"),
            List.of(ScreenArt.WHITE, ScreenArt.YELLOW));
        panel.hover(68, 41, 54, 11, sortTip, Math.min(68, 242 - sortTip.width()), 54);
        panel.button(68, 41, 54, 11, right -> {
            if (!right && current(player, panel)) navigateBrowse(player, panel, new Browse(view.sort().next(), view.query(), 0));
        });

        int fieldWidth = page.count() > 1 ? 34 : 60;
        PixelImage field = new PixelImage(fieldWidth, 11).fill(0, 0, fieldWidth, 11, PixelImage.rgb(0))
            .outline(0, 0, fieldWidth, 11, PixelImage.rgb(0x7d7d79));
        FONT.draw(field, FONT.fit(searching ? view.query() : "Buscar...", fieldWidth - 6), 3, 3,
            searching ? ScreenArt.WHITE : 0xFF808080, false);
        panel.image(field, 126, 41);
        panel.hover(126, 41, fieldWidth, 11, new PixelImage(fieldWidth, 11).outline(0, 0, fieldWidth, 11, ScreenArt.WHITE), 126, 41);
        panel.button(126, 41, fieldWidth, 11, right -> { if (!right && current(player, panel)) search(player, panel, view); });
        pages(panel, page, 162, target -> navigateBrowse(player, panel, new Browse(view.sort(), view.query(), target)));

        for (int i = 0; i < page.rows().size(); i++) {
            AuctionListing<ItemStack> listing = page.rows().get(i);
            boolean own = listing.seller().equals(player.getUniqueId());
            List<String> lines = new ArrayList<>(describe(listing.item()));
            List<Integer> colours = new ArrayList<>(colours(lines.size()));
            add(lines, colours, "Precio: " + AuctionFormat.money(listing.price()), ScreenArt.GOLD);
            add(lines, colours, "Vendedor: " + listing.sellerName(), ScreenArt.GRAY);
            add(lines, colours, "Vence en: " + remaining(listing), ScreenArt.GRAY);
            add(lines, colours, own ? "Es tuya (Mis publicaciones)" : "Clic: ver y comprar", own ? ScreenArt.GRAY : ScreenArt.YELLOW);
            slot(panel, i, listing.item(), listing.price(), own ? ScreenArt.GRAY : ScreenArt.GOLD, lines, colours, right -> {
                if (right || !current(player, panel)) return;
                if (own) {
                    player.sendActionBar(Component.text("Es tu publicación: retirala en Mis publicaciones.", NamedTextColor.GRAY));
                    return;
                }
                if (AuctionPanelPage.resolve(service(), listing).isEmpty()) {
                    player.sendActionBar(Component.text("Esa publicación ya no está disponible.", NamedTextColor.RED));
                    navigateBrowse(player, panel, view);
                    return;
                }
                go(player, panel, showDetail(player, listing, view), () -> controller.menus().openConfirm(player, listing));
            });
        }
        if (page.rows().isEmpty()) empty(panel, searching ? "Sin resultados" : "No hay nada publicado");
        return menus.show(player, panel);
    }

    private void navigateBrowse(Player player, Panel source, Browse view) {
        if (!current(player, source)) return;
        go(player, source, showBrowse(player, view), () -> controller.menus().openBrowse(player, view.page()));
    }

    private void search(Player player, Panel panel, Browse view) {
        var options = ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(5)).build();
        var submit = DialogAction.customClick((response, audience) -> {
            if (audience != player || !current(player, panel)) return;
            String query = response.getText("query");
            if (query != null && query.length() <= 32) navigateBrowse(player, panel, new Browse(view.sort(), query, 0));
        }, options);
        player.showDialog(Dialog.create(factory -> factory.empty()
            .base(DialogBase.builder(Component.text("Buscar en el mercado")).canCloseWithEscape(true).pause(false)
                .inputs(List.of(DialogInput.text("query", Component.text("Ítem o vendedor")).initial(view.query())
                    .maxLength(32).build())).build())
            .type(DialogType.confirmation(ActionButton.create(Component.text("Buscar"), null, 100, submit),
                ActionButton.create(Component.text("Cancelar"), null, 100, null)))));
    }

    // ---------------------------------------------------------------- buy one listing

    private boolean showDetail(Player player, AuctionListing<ItemStack> listing, Browse back) {
        Panel panel = frame(player, TAB_BROWSE, true, "Comprar", 100, true);
        ItemStack item = listing.item();
        panel.image(new PixelImage(18, 18).slot(0, 0), 24, 52);
        panel.item(icon(item), tint(item), 25, 53);
        if (item.getAmount() > 1) count(panel, item.getAmount(), 24, 52);
        List<String> full = new ArrayList<>(describeFull(item));
        PixelImage tip = ScreenArt.tooltip(full, colours(full.size()));
        panel.highlight(24, 52, 18, 18, ScreenArt.slotHover(), 24, 52);
        panel.hover(24, 52, 18, 18, tip, 44, Math.clamp(53, 1, 143 - tip.height()));

        panel.text(FONT.fit(name(item) + (item.getAmount() > 1 ? " x" + item.getAmount() : ""), 186), 48, 54, ScreenArt.WHITE);
        List<String> traits = new ArrayList<>(enchantments(item));
        traits.addAll(details(item));
        if (!traits.isEmpty()) panel.text(FONT.fit(String.join(", ", traits), 186), 48, 65, ScreenArt.GRAY);
        long balance = bank.balance(player.getUniqueId());
        long after = balance - listing.price();
        pair(panel, "Vendedor: ", listing.sellerName(), 48, 77, 96, ScreenArt.WHITE);
        pair(panel, "Vence en: ", remaining(listing), 148, 77, 88, ScreenArt.WHITE);
        pair(panel, "Precio: ", AuctionFormat.money(listing.price()), 48, 88, 96, ScreenArt.GOLD);
        if (after >= 0) pair(panel, "Te queda: ", AuctionFormat.money(after), 148, 88, 88, ScreenArt.GREEN);
        else pair(panel, "Te faltan: ", AuctionFormat.money(-after), 148, 88, 88, ScreenArt.RED);

        boolean affordable = after >= 0;
        button(panel, 48, 99, 86, "Comprar " + AuctionFormat.money(listing.price()), affordable,
            affordable ? null : "No te alcanza el saldo", () -> confirmBuy(player, panel, listing, back));
        button(panel, 148, 99, 50, "Volver", true, null, () -> navigateBrowse(player, panel, back));
        return menus.show(player, panel);
    }

    /**
     * The last step before paying shows the real item in a dialog: hovering it gives the game's own tooltip, with
     * everything the panel cannot draw (potion effects, durability, custom data), as the chest menu did.
     */
    private void confirmBuy(Player player, Panel panel, AuctionListing<ItemStack> listing, Browse back) {
        if (!current(player, panel)) return;
        var options = ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(5)).build();
        var accept = DialogAction.customClick((response, audience) -> {
            if (audience == player) buy(player, panel, listing, back);
        }, options);
        String price = AuctionFormat.money(listing.price());
        String text = "Precio: " + price + " - Vendedor: " + listing.sellerName()
            + ". Pasá el cursor sobre el ítem para ver todos sus datos antes de comprar.";
        player.showDialog(Dialog.create(factory -> factory.empty()
            .base(DialogBase.builder(Component.text("Confirmar compra")).canCloseWithEscape(true).pause(false)
                .body(List.of(DialogBody.item(listing.item().clone()).build(), DialogBody.plainMessage(Component.text(text))))
                .build())
            .type(DialogType.confirmation(ActionButton.create(Component.text("Comprar " + price), null, 150, accept),
                ActionButton.create(Component.text("Cancelar"), null, 100, null)))));
    }

    private void buy(Player player, Panel panel, AuctionListing<ItemStack> listing, Browse back) {
        if (!current(player, panel)) return;
        if (AuctionPanelPage.resolve(service(), listing).isEmpty()) {
            player.sendActionBar(Component.text("Esa publicación ya no está disponible.", NamedTextColor.RED));
            navigateBrowse(player, panel, back);
            return;
        }
        AuctionHouseService.BuyStatus status = controller.buy(player, listing.id());
        navigateBrowse(player, panel, back);
        player.sendActionBar(switch (status) {
            case BLOCKED -> Component.text("No se puede realizar esta compra ahora.", NamedTextColor.RED);
            case BOUGHT -> Component.text("Compraste " + name(listing.item()) + ".", NamedTextColor.GREEN);
            case INSUFFICIENT_FUNDS -> Component.text("No te alcanza el saldo.", NamedTextColor.RED);
            case NOT_FOUND -> Component.text("Esa publicación ya no está disponible.", NamedTextColor.RED);
            case OWN_LISTING -> Component.text("No podés comprar tu propia publicación.", NamedTextColor.RED);
            case PAYMENT_PENDING -> Component.text("El pago quedó en revisión; avisale a un administrador.", NamedTextColor.RED);
            case PAYMENT_FAILED -> Component.text("No se pudo completar el pago.", NamedTextColor.RED);
        });
    }

    // ---------------------------------------------------------------- my listings

    private boolean showMine(Player player, int requested) {
        var rows = service().listingsOf(player.getUniqueId());
        var page = AuctionPanelPage.of(rows, requested);
        // Without the balance here: the heading, the count, the publish button and the page arrows share the row.
        Panel panel = frame(player, TAB_MINE, false, MINE, FONT.width(MINE) + 2, false);
        boolean full = rows.size() >= service().settings().maxListingsPerPlayer();
        String used = rows.size() + "/" + service().settings().maxListingsPerPlayer();
        int countX = 26 + FONT.width(MINE);
        panel.text(used, countX, 43, full ? ScreenArt.RED : ScreenArt.GRAY);
        int buttonX = countX + FONT.width(used) + 6;
        button(panel, buttonX, 41, 48, "Publicar", !full, full ? "Llegaste al máximo: retirá alguna" : null,
            () -> { if (current(player, panel)) publish(player, panel); });
        if (!full) {
            PixelImage publishTip = ScreenArt.tooltip(List.of("Publicá el ítem de tu mano"), List.of(ScreenArt.WHITE));
            panel.hover(buttonX, 41, 48, 11, publishTip, Math.min(buttonX, 242 - publishTip.width()), 54);
        }
        pages(panel, page, buttonX + 54, target -> navigateMine(player, panel, target));

        var now = clock.instant();
        for (int i = 0; i < page.rows().size(); i++) {
            AuctionListing<ItemStack> listing = page.rows().get(i);
            boolean expired = listing.expired(now);
            List<String> lines = new ArrayList<>(describe(listing.item()));
            List<Integer> colours = new ArrayList<>(colours(lines.size()));
            add(lines, colours, "Precio: " + AuctionFormat.money(listing.price()), ScreenArt.GOLD);
            add(lines, colours, expired ? "Vencida: pasa a Reclamar" : "Vence en: " + remaining(listing), ScreenArt.GRAY);
            add(lines, colours, "Clic: retirar", ScreenArt.YELLOW);
            slot(panel, i, listing.item(), listing.price(), expired ? ScreenArt.GRAY : ScreenArt.GOLD, lines, colours, right -> {
                if (right || !current(player, panel)) return;
                controller.cancel(player, listing.id());
                navigateMine(player, panel, page.number());
            });
        }
        if (page.rows().isEmpty()) empty(panel, "No tenés nada publicado");
        return menus.show(player, panel);
    }

    private void navigateMine(Player player, Panel source, int page) {
        if (!current(player, source)) return;
        go(player, source, showMine(player, page), () -> controller.menus().openMine(player));
    }

    /** Asks the price for the item in hand; the item must still be the same one when the player confirms. */
    private void publish(Player player, Panel panel) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand.isEmpty()) {
            player.sendActionBar(Component.text("Tené en la mano el ítem que querés publicar.", NamedTextColor.RED));
            return;
        }
        ItemStack shown = hand.clone();
        AuctionHouseSettings settings = service().settings();
        var options = ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(5)).build();
        var submit = DialogAction.customClick((response, audience) -> {
            if (audience != player || !current(player, panel)) return;
            if (!player.getInventory().getItemInMainHand().equals(shown)) {
                player.sendActionBar(Component.text("Cambió el ítem de tu mano; volvé a intentarlo.", NamedTextColor.RED));
                return;
            }
            String raw = response.getText("price");
            long price;
            try {
                price = AuctionFormat.parsePrice(raw == null ? "" : raw);
            } catch (NumberFormatException | ArithmeticException invalid) {
                player.sendActionBar(Component.text("Precio inválido: " + raw, NamedTextColor.RED));
                return;
            }
            controller.sell(player, price);
            navigateMine(player, panel, 0);
        }, options);
        String limits = "Precio entre " + AuctionFormat.money(settings.minPrice()) + " y " + AuctionFormat.money(settings.maxPrice())
            + ". Impuesto al vender: " + settings.taxPercent() + "%.";
        player.showDialog(Dialog.create(factory -> factory.empty()
            .base(DialogBase.builder(Component.text("Publicar en el mercado")).canCloseWithEscape(true).pause(false)
                .body(List.of(DialogBody.item(shown).build(), DialogBody.plainMessage(Component.text(limits))))
                .inputs(List.of(DialogInput.text("price", Component.text("Precio (por ejemplo 1500 o 2k)"))
                    .maxLength(16).build())).build())
            .type(DialogType.confirmation(ActionButton.create(Component.text("Publicar"), null, 100, submit),
                ActionButton.create(Component.text("Cancelar"), null, 100, null)))));
    }

    // ---------------------------------------------------------------- claims

    private boolean showClaims(Player player, int requested) {
        List<ItemStack> items = service().claims(player.getUniqueId());
        boolean reviewing = service().hasPendingClaim(player.getUniqueId());
        var page = AuctionPanelPage.of(items, requested);
        Panel panel = frame(player, TAB_CLAIMS, false, "Para reclamar", 90, false);
        int buttonX = 27 + FONT.width("Para reclamar");
        if (!items.isEmpty()) {
            String count = Integer.toString(items.size());
            panel.text(count, buttonX - 1, 43, ScreenArt.GRAY);
            buttonX += FONT.width(count) + 5;
        }
        int claimX = buttonX;
        button(panel, claimX, 41, 74, "Reclamar todo", !items.isEmpty() && !reviewing,
            reviewing ? "Tu entrega está en revisión" : items.isEmpty() ? "No hay nada para reclamar" : null, () -> {
                if (!current(player, panel)) return;
                controller.claim(player);
                navigateClaims(player, panel, 0);
            });
        pages(panel, page, claimX + 80, target -> navigateClaims(player, panel, target));
        for (int i = 0; i < page.rows().size(); i++) {
            ItemStack item = page.rows().get(i);
            List<String> lines = new ArrayList<>(describe(item));
            List<Integer> colours = new ArrayList<>(colours(lines.size()));
            add(lines, colours, "Se entrega con Reclamar todo", ScreenArt.GRAY);
            slot(panel, i, item, -1, ScreenArt.GRAY, lines, colours, right -> { });
        }
        if (page.rows().isEmpty()) empty(panel, reviewing ? "Tu entrega está en revisión" : "No tenés ítems para reclamar");
        return menus.show(player, panel);
    }

    private void navigateClaims(Player player, Panel source, int page) {
        if (!current(player, source)) return;
        go(player, source, showClaims(player, page), () -> controller.menus().openBrowse(player, 0));
    }

    // ---------------------------------------------------------------- shared drawing

    /** The window with the heading, the balance and the tabs (browse, mine, claims, and the shop shortcut). */
    private Panel frame(Player player, int tab, boolean detail, String title, int titleWidth, boolean balance) {
        Panel panel = new Panel(Panel.Kind.AUCTIONS, tab, Panel.AUCTION_TABS, detail);
        panel.image(ScreenArt.header(title, ScreenArt.WHITE, titleWidth), 21, 41);
        if (balance) {
            String money = FONT.fit("$ " + ScreenArt.amount(bank.balance(player.getUniqueId())), 36);
            panel.text(money, 223 - FONT.width(money), 43, ScreenArt.GOLD);
        }
        tab(panel, ScreenArt.tabX(TAB_BROWSE), "gold_ingot", "Explorar", () -> navigateBrowse(player, panel, Browse.START));
        tab(panel, ScreenArt.tabX(TAB_MINE), "name_tag", MINE, () -> navigateMine(player, panel, 0));
        tab(panel, ScreenArt.tabX(TAB_CLAIMS), "bundle", "Para reclamar", () -> navigateClaims(player, panel, 0));
        tab(panel, ScreenArt.NAV_X, "emerald", "Tienda", () -> {
            if (!current(player, panel)) return;
            if (!player.hasPermission("bigcasares.shop.open")) {
                player.sendActionBar(Component.text("No tenés permiso para abrir la tienda.", NamedTextColor.RED));
                return;
            }
            var shop = plugin.getShopModule();
            if (shop != null && shop.isEnabled()) shop.openMainMenu(player);
            else player.sendActionBar(Component.text("La tienda no está disponible.", NamedTextColor.GRAY));
        });
        return panel;
    }

    private static void tab(Panel panel, int x, String icon, String name, Runnable action) {
        panel.item(icon, x + 4, ScreenArt.TAB_Y + 1);
        panel.highlight(x, ScreenArt.TAB_Y, ScreenArt.TAB_W, ScreenArt.TAB_H, ScreenArt.tabHover(), x, ScreenArt.TAB_Y);
        PixelImage tip = ScreenArt.tooltip(List.of(name), List.of(ScreenArt.WHITE));
        int tx = Math.clamp(x + ScreenArt.TAB_W / 2 - tip.width() / 2, 14, 242 - tip.width());
        panel.hover(x, ScreenArt.TAB_Y, ScreenArt.TAB_W, ScreenArt.TAB_H, tip, tx, ScreenArt.TAB_Y - tip.height() - 1);
        panel.button(x, ScreenArt.TAB_Y, ScreenArt.TAB_W, ScreenArt.TAB_H, right -> { if (!right) action.run(); });
    }

    /** One grid slot: icon, count, price under it (none when {@code price < 0}), hover wash, tooltip and click. */
    private static void slot(Panel panel, int index, ItemStack item, long price, int priceColour, List<String> lines,
                             List<Integer> colours, java.util.function.Consumer<Boolean> click) {
        int x = 24 + 27 * (index % 8), y = 52 + 30 * (index / 8);
        panel.item(icon(item), tint(item), x + 1, y + 1);
        if (item.getAmount() > 1) count(panel, item.getAmount(), x, y);
        if (price >= 0) {
            String amount = ScreenArt.amount(price);
            String label = FONT.width("$" + amount) <= 25 ? "$" + amount : FONT.fit(amount, 25);
            panel.text(label, x + 9 - (FONT.width(label) + 1) / 2, y + 20, priceColour);
        }
        PixelImage tip = ScreenArt.tooltip(fitted(lines), colours);
        int tx = index % 8 < 4 ? x + 20 : x - 2 - tip.width(), ty = y + 1;
        if (tx < 14 || tx + tip.width() > 242) {
            tx = Math.clamp(x + 9 - tip.width() / 2, 14, 242 - tip.width());
            ty = index < 8 ? y + 19 : y - tip.height() - 1;
        }
        ty = Math.clamp(ty, 1, 143 - tip.height());
        panel.highlight(x, y, 18, 18, ScreenArt.slotHover(), x, y);
        panel.hover(x, y, 18, 18, tip, tx, ty);
        panel.button(x, y, 18, 18, click);
    }

    private static void count(Panel panel, int amount, int x, int y) {
        String quantity = FONT.fit(Integer.toString(amount), 16);
        panel.text(quantity, x + 17 - FONT.width(quantity), y + 9, ScreenArt.WHITE);
    }

    /** The previous and next page arrows from {@code left} (kept clear of the close button). */
    private static void pages(Panel panel, AuctionPanelPage<?> page, int left, java.util.function.IntConsumer navigate) {
        if (page.count() <= 1) return;
        for (boolean previous : new boolean[]{true, false}) {
            int x = Math.min(left, 201) + (previous ? 0 : 13);
            int target = page.number() + (previous ? -1 : 1);
            boolean enabled = target >= 0 && target < page.count();
            PixelImage face = new PixelImage(11, 11).button(0, 0, 11, 11);
            ScreenArt.arrow(face, previous ? 3 : 4, 2, previous, enabled ? ScreenArt.WHITE : 0xFF555555);
            panel.image(face, x, 41);
            if (!enabled) continue;
            panel.hover(x, 41, 11, 11, new PixelImage(11, 11).outline(0, 0, 11, 11, ScreenArt.WHITE), x, 41);
            panel.button(x, 41, 11, 11, right -> { if (!right) navigate.accept(target); });
        }
    }

    private static void button(Panel panel, int x, int y, int w, String label, boolean enabled, String reason, Runnable action) {
        PixelImage face = enabled ? new PixelImage(w, 11).button(0, 0, w, 11) : disabledFace(w);
        panel.image(ScreenArt.fitted(face, label, enabled ? ScreenArt.WHITE : DISABLED_TEXT), x, y);
        if (enabled) {
            panel.hover(x, y, w, 11, ScreenArt.fitted(hoverFace(w), label, ScreenArt.WHITE), x, y);
            panel.button(x, y, w, 11, right -> { if (!right) action.run(); });
        } else if (reason != null) {
            PixelImage tip = ScreenArt.tooltip(List.of(reason), List.of(ScreenArt.GRAY));
            panel.hover(x, y, w, 11, tip, Math.clamp(x, 14, 242 - tip.width()), y + 13 + tip.height() > 143 ? y - tip.height() - 1 : y + 13);
        }
    }

    /**
     * A button that cannot be pressed, sunk into the window. Its lit rim runs just under the label: a grey as light as
     * the label's made the rim read as an underline ("_Pujar_$110_"), so it is kept well darker.
     */
    private static PixelImage disabledFace(int w) {
        return new PixelImage(w, 11).button(0, 0, w, 11, 0x1b1b19, 0x0c0c0b, 0x2f2f2d);
    }

    private static PixelImage hoverFace(int w) {
        return new PixelImage(w, 11).button(0, 0, w, 11, 0x77777a, 0xa0a09c, 0x3a3a38);
    }

    private static void pair(Panel panel, String label, String value, int x, int y, int width, int colour) {
        String fittedLabel = FONT.fit(label, width);
        int labelWidth = FONT.width(fittedLabel);
        panel.text(fittedLabel, x, y, ScreenArt.GRAY);
        if (labelWidth < width) panel.text(FONT.fit(value, width - labelWidth), x + labelWidth, y, colour);
    }

    private static void empty(Panel panel, String message) {
        PixelImage note = ScreenArt.tooltip(List.of(message), List.of(ScreenArt.GRAY));
        panel.image(note, 128 - note.width() / 2, 73);
    }

    private static void add(List<String> lines, List<Integer> colours, String line, int colour) {
        lines.add(line);
        colours.add(colour);
    }

    /** The first line of an item's tooltip is white (its name), the rest gray, as the game draws enchantments. */
    private static List<Integer> colours(int lines) {
        List<Integer> colours = new ArrayList<>();
        for (int i = 0; i < lines; i++) colours.add(i == 0 ? ScreenArt.WHITE : ScreenArt.GRAY);
        return colours;
    }

    private static List<String> fitted(List<String> lines) {
        return lines.stream().map(line -> FONT.fit(line, 195)).toList();
    }

    private String remaining(AuctionListing<ItemStack> listing) {
        return AuctionFormat.remaining(Duration.between(clock.instant(), listing.expiresAt()));
    }

    // ---------------------------------------------------------------- item text

    static String icon(ItemStack item) {
        return item.getType().getKey().getKey();
    }

    /**
     * The colour the game takes from the item itself for its icon: the dye of leather, the potion's colour, a map's
     * markings, a firework star's colours; {@code -1} leaves the icon's default (or no tint at all).
     */
    static int tint(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof PotionMeta potion) {
            Color colour = potion.computeEffectiveColor();
            return colour == null ? -1 : colour.asRGB();
        }
        if (meta instanceof LeatherArmorMeta leather) return leather.getColor().asRGB();
        if (meta instanceof MapMeta map) return map.hasColor() && map.getColor() != null ? map.getColor().asRGB() : -1;
        if (meta instanceof FireworkEffectMeta star && star.hasEffect() && star.getEffect() != null) {
            List<Color> colours = star.getEffect().getColors();
            if (colours.isEmpty()) return -1;
            // As the game draws a star: the average of its colours.
            int red = 0, green = 0, blue = 0;
            for (Color colour : colours) {
                red += colour.getRed();
                green += colour.getGreen();
                blue += colour.getBlue();
            }
            int n = colours.size();
            return (red / n) << 16 | (green / n) << 8 | blue / n;
        }
        return -1;
    }

    /** The item's own name when it has one, otherwise its id made readable ("Diamond sword"). */
    static String name(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            String plain = ChatColor.stripColor(meta.getDisplayName());
            if (plain != null && !plain.isBlank()) return plain.strip();
        }
        String id = item.getType().getKey().getKey().replace('_', ' ');
        return id.isEmpty() ? id : Character.toUpperCase(id.charAt(0)) + id.substring(1);
    }

    /** Name with the count, then one line with the enchantments (if any): the short tooltip of a grid slot. */
    static List<String> describe(ItemStack item) {
        List<String> lines = new ArrayList<>();
        lines.add(name(item) + (item.getAmount() > 1 ? " x" + item.getAmount() : ""));
        List<String> enchantments = enchantments(item);
        if (!enchantments.isEmpty()) {
            lines.add(enchantments.size() <= 2 ? String.join(", ", enchantments)
                : enchantments.get(0) + ", " + enchantments.get(1) + " y " + (enchantments.size() - 2) + " más");
        }
        lines.addAll(details(item).stream().limit(2).toList());
        return lines;
    }

    /** What sets apart two items of the same kind: the potion and its effects, and the durability left. */
    static List<String> details(ItemStack item) {
        List<String> lines = new ArrayList<>();
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof PotionMeta potion) {
            if (potion.getBasePotionType() != null) lines.add("Poción: " + readable(potion.getBasePotionType().getKey().getKey()));
            potion.getCustomEffects().forEach(effect -> lines.add(readable(effect.getType().getKey().getKey()) + " "
                + AuctionFormat.roman(effect.getAmplifier() + 1)));
        }
        int max = meta instanceof Damageable damage && damage.hasMaxDamage() ? damage.getMaxDamage() : item.getType().getMaxDurability();
        if (max > 0 && meta instanceof Damageable worn) {
            lines.add("Durabilidad: " + Math.max(0, max - worn.getDamage()) + "/" + max);
        }
        return lines;
    }

    private static String readable(String id) {
        String spaced = id.replace('_', ' ');
        return spaced.isEmpty() ? spaced : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    /** Name, every enchantment, the potion and durability, and up to three lines of lore. */
    static List<String> describeFull(ItemStack item) {
        List<String> lines = new ArrayList<>();
        lines.add(name(item) + (item.getAmount() > 1 ? " x" + item.getAmount() : ""));
        lines.addAll(enchantments(item));
        lines.addAll(details(item));
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasLore() && meta.getLore() != null) {
            meta.getLore().stream().map(ChatColor::stripColor).filter(line -> line != null && !line.isBlank())
                .limit(3).forEach(lines::add);
        }
        if (lines.size() > ScreenArt.TOOLTIP_LINES) {
            int hidden = lines.size() - ScreenArt.TOOLTIP_LINES + 1;
            lines = new ArrayList<>(lines.subList(0, ScreenArt.TOOLTIP_LINES - 1));
            lines.add("y " + hidden + " más");
        }
        return lines.stream().map(line -> FONT.fit(line, 195)).toList();
    }

    /** "Sharpness V", "Unbreaking III": the enchantment id made readable and the level in Roman numerals. */
    static List<String> enchantments(ItemStack item) {
        Map<Enchantment, Integer> all = new LinkedHashMap<>(item.getEnchantments());
        if (item.getItemMeta() instanceof EnchantmentStorageMeta stored) all.putAll(stored.getStoredEnchants());
        List<String> names = new ArrayList<>();
        all.forEach((enchantment, level) -> {
            String id = enchantment.getKey().getKey().replace('_', ' ');
            String readable = id.isEmpty() ? id : Character.toUpperCase(id.charAt(0)) + id.substring(1);
            names.add(enchantment.getMaxLevel() == 1 && level == 1 ? readable : readable + " " + AuctionFormat.roman(level));
        });
        return names;
    }

}
