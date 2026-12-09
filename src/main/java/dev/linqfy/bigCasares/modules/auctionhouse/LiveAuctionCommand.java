package dev.linqfy.bigCasares.modules.auctionhouse;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Locale;

/**
 * {@code /subastas}: players join and bid; admins queue lots from their hand, open and close the event, and decide
 * sales under review.
 */
final class LiveAuctionCommand implements CommandExecutor, TabCompleter {

    private final LiveAuctionController controller;

    LiveAuctionCommand(LiveAuctionController controller) {
        this.controller = controller;
    }

    private LiveAuctionService<ItemStack> service() {
        return controller.service();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        boolean admin = sender.hasPermission(LiveAuctionController.ADMIN_PERMISSION);
        switch (sub) {
            case "abrir" -> { if (admin(sender, admin)) open(sender); return true; }
            case "cerrar" -> {
                if (admin(sender, admin)) sender.sendMessage(service().close() ? "§aCerraste la subasta." : "§7No hay subasta en curso.");
                return true;
            }
            case "lotes" -> { if (admin(sender, admin)) list(sender); return true; }
            case "lote" -> { if (admin(sender, admin)) lot(sender, label, args); return true; }
            case "revisar" -> { if (admin(sender, admin)) resolve(sender, label, args); return true; }
            default -> { }
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage("§cSolo jugadores pueden pujar.");
            return true;
        }
        if (!player.hasPermission(LiveAuctionController.USE_PERMISSION)) {
            player.sendMessage("§cNo tenés permiso para usar las subastas.");
            return true;
        }
        switch (sub) {
            case "" -> controller.open(player);
            case "pujar" -> {
                if (args.length < 2) {
                    player.sendMessage("§eUso: §f/" + label + " pujar <monto>");
                    return true;
                }
                try {
                    controller.bid(player, AuctionFormat.parsePrice(args[1]), -1);
                } catch (NumberFormatException | ArithmeticException invalid) {
                    player.sendMessage("§cMonto inválido: " + args[1]);
                }
            }
            case "salir" -> {
                controller.leave(player);
                player.sendMessage("§7Ya no vas a recibir avisos de esta subasta.");
            }
            case "reclamar" -> controller.market().claim(player);
            default -> help(player, label, admin);
        }
        return true;
    }

    private static boolean admin(CommandSender sender, boolean admin) {
        if (!admin) sender.sendMessage("§cNo tenés permiso para administrar las subastas.");
        return admin;
    }

    private void open(CommandSender sender) {
        switch (service().open()) {
            case OPENED -> sender.sendMessage("§aAbriste la subasta con " + service().queue().size() + " lotes.");
            case ALREADY_OPEN -> sender.sendMessage("§7La subasta ya está abierta.");
            case EMPTY_QUEUE -> sender.sendMessage("§cNo hay lotes en la cola: §f/subastas lote agregar <base>");
        }
    }

    private void list(CommandSender sender) {
        List<LiveLot<ItemStack>> queue = service().queue();
        sender.sendMessage("§6Lotes en cola (" + queue.size() + "):" + (queue.isEmpty() ? " §7ninguno" : ""));
        int position = 1;
        for (LiveLot<ItemStack> lot : queue) {
            sender.sendMessage("§f" + position++ + ". §7#" + lot.id() + " §e" + AuctionPanels.name(lot.item())
                + (lot.item().getAmount() > 1 ? " x" + lot.item().getAmount() : "") + " §7base §6" + AuctionFormat.money(lot.base())
                + " §8(" + lot.addedByName() + ")");
        }
        for (var deposit : service().deposits()) {
            sender.sendMessage("§ePendiente: §7#" + deposit.lot().id() + " §e" + AuctionPanels.name(deposit.lot().item())
                + " §7(se confirma cuando " + deposit.lot().addedByName() + " vuelva a entrar)");
        }
        for (LiveReview<ItemStack> review : service().reviews()) {
            String question = review.phase() == LiveReview.Phase.CHARGING
                ? "¿se le cobró " + AuctionFormat.money(review.amount()) + "?" : "¿le llegó el ítem a su caja de reclamos?";
            sender.sendMessage("§cEn revisión: §7#" + review.lot().id() + " §e" + AuctionPanels.name(review.lot().item())
                + " §7a " + review.bidderName() + " - " + question);
            sender.sendMessage("§7  /subastas revisar " + review.lot().id() + " " + review.receipt() + " <si|no>");
        }
    }

    private void lot(CommandSender sender, String label, String[] args) {
        String action = args.length < 2 ? "" : args[1].toLowerCase(Locale.ROOT);
        if (action.equals("agregar") && args.length == 3 && sender instanceof Player player) {
            long base;
            try {
                base = AuctionFormat.parsePrice(args[2]);
            } catch (NumberFormatException | ArithmeticException invalid) {
                player.sendMessage("§cPrecio base inválido: " + args[2]);
                return;
            }
            if (base > service().settings().maxBid()) {
                player.sendMessage("§cEl precio base máximo es " + AuctionFormat.money(service().settings().maxBid()) + ".");
                return;
            }
            LiveLot<ItemStack> lot = controller.deposit(player, base);
            if (lot == null) return;
            player.sendMessage("§aLote #" + lot.id() + " en cola: " + AuctionPanels.name(lot.item()) + " con base "
                + AuctionFormat.money(base) + ". Hay " + service().queue().size() + " lotes.");
            return;
        }
        if (action.equals("quitar") && args.length == 3) {
            try {
                long id = Long.parseLong(args[2].replace("#", ""));
                var removed = service().removeLot(id);
                sender.sendMessage(removed.isPresent()
                    ? "§aQuitaste el lote #" + id + "; quedó para reclamar de " + removed.get().addedByName() + "."
                    : "§cNo hay un lote #" + id + " en espera (el que está en puja no se puede quitar).");
                if (removed.isPresent() && service().reviews().stream().anyMatch(review -> review.lot().id() == id)) {
                    sender.sendMessage("§eNo se pudo dejar en su caja de reclamos; quedó en revisión: §f/subastas lotes");
                }
            } catch (NumberFormatException invalid) {
                sender.sendMessage("§cId inválido: " + args[2]);
            } catch (RuntimeException failure) {
                sender.sendMessage("§cNo se pudo quitar el lote; sigue en la cola.");
            }
            return;
        }
        sender.sendMessage("§eUso: §f/" + label + " lote agregar <precio base> §7(con el ítem en la mano)");
        sender.sendMessage("§e     §f/" + label + " lote quitar <id>");
    }

    private void resolve(CommandSender sender, String label, String[] args) {
        if (args.length != 4 || !List.of("si", "sí", "no").contains(args[3].toLowerCase(Locale.ROOT))) {
            sender.sendMessage("§eUso: §f/" + label + " revisar <lote> <recibo> <si|no> §7(mirá /" + label + " lotes)");
            return;
        }
        try {
            boolean yes = !args[3].equalsIgnoreCase("no");
            switch (service().resolve(Long.parseLong(args[1]), args[2], yes)) {
                case RESOLVED -> {
                    sender.getServer().getLogger().info("[Subastas] " + sender.getName() + " resolved lot " + args[1]
                        + " receipt " + args[2] + " as " + (yes ? "yes" : "no"));
                    sender.sendMessage("§aRevisión registrada.");
                }
                case NOT_FOUND -> sender.sendMessage("§cNo hay una venta en revisión con ese lote y recibo.");
                case FAILED -> sender.sendMessage("§cNo se pudo entregar el ítem; la venta sigue en revisión.");
            }
        } catch (NumberFormatException invalid) {
            sender.sendMessage("§cLote inválido: " + args[1]);
        }
    }

    private static void help(Player player, String label, boolean admin) {
        player.sendMessage("§6Subastas");
        player.sendMessage("§f/" + label + " §7- unirte y ver el lote en puja");
        player.sendMessage("§f/" + label + " pujar <monto> §7- pujar (se cobra solo si ganás)");
        player.sendMessage("§f/" + label + " reclamar §7- recibir lo que ganaste");
        player.sendMessage("§f/" + label + " salir §7- dejar de recibir avisos");
        if (admin) {
            player.sendMessage("§f/" + label + " lote agregar <base> §7| §flote quitar <id> §7| §flotes §7| §fabrir §7| §fcerrar");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        boolean admin = sender.hasPermission(LiveAuctionController.ADMIN_PERMISSION);
        if (args.length == 1) {
            List<String> options = admin
                ? List.of("pujar", "reclamar", "salir", "abrir", "cerrar", "lotes", "lote", "revisar")
                : List.of("pujar", "reclamar", "salir");
            return options.stream().filter(option -> option.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        }
        if (args.length == 2 && admin && args[0].equalsIgnoreCase("lote")) {
            return List.of("agregar", "quitar").stream().filter(option -> option.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        }
        return List.of();
    }
}
