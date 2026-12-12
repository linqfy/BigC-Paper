package dev.linqfy.bigCasares.modules.casino;

import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.modules.casino.bar.DrinkType;
import dev.linqfy.bigCasares.modules.casino.decor.ManagementSign;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

final class CasinoCommand implements TabExecutor {

    static final String ADMIN = "bigcasares.casino.admin";
    private static final List<String> PLAYER_ACTIONS = List.of("deuda", "jackpot");
    private static final List<String> ADMIN_ACTIONS = List.of(
        "construir", "colocar", "quitar", "lista", "trago", "revisarprestamo", "revisarempeno"
    );

    private final CasinoRuntime runtime;

    CasinoCommand(CasinoRuntime runtime) {
        this.runtime = runtime;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String action = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "deuda" -> debt(sender);
            case "jackpot" -> sender.sendMessage("§6[Casino] §fJackpot acumulado: §e"
                + runtime.context().chips(runtime.jackpot().value()));
            case "construir" -> {
                if (admin(sender) && sender instanceof Player player) {
                    build(player, args);
                }
            }
            case "colocar" -> {
                if (admin(sender) && sender instanceof Player player) {
                    place(player, label, args);
                }
            }
            case "quitar" -> {
                if (admin(sender) && sender instanceof Player player) {
                    double radius = args.length > 1 ? parseDouble(args[1], 4) : 4;
                    Optional<Installation> removed = runtime.removeNearest(player.getLocation(), radius);
                    sender.sendMessage(removed.map(installation -> "§aQuitado: " + CasinoRuntime.describe(installation))
                        .orElse("§cNo hay nada del casino a menos de " + radius + " bloques."));
                }
            }
            case "lista" -> {
                if (admin(sender)) {
                    List<Installation> installations = runtime.installations();
                    sender.sendMessage("§6[Casino] §f" + installations.size() + " instalaciones:");
                    installations.forEach(installation -> sender.sendMessage(" §8- §f" + CasinoRuntime.describe(installation)));
                }
            }
            case "trago" -> {
                if (admin(sender)) {
                    giveDrink(sender, label, args);
                }
            }
            case "revisarprestamo" -> reviewLoan(sender, label, args);
            case "revisarempeno" -> reviewPawn(sender, label, args);
            default -> help(sender, label);
        }
        return true;
    }

    private void build(Player player, String[] args) {
        if (runtime.building()) {
            player.sendMessage("§cYa se está construyendo un casino.");
            return;
        }
        if (args.length < 2 || !args[1].equalsIgnoreCase("confirmar")) {
            player.sendMessage("§6[Casino] §fEsto construye §eEl Gran Casares§f (" + (CasinoBlueprint.HALF_WIDTH * 2 + 3)
                + "x" + (CasinoBlueprint.DEPTH + 3) + ", " + (CasinoBlueprint.HEIGHT + 2) + " de alto) delante tuyo,");
            player.sendMessage("§fmirando hacia donde mirás, y §creemplaza todos los bloques§f de esa zona.");
            player.sendMessage("§7Parate en la futura puerta y usá §e/casino construir confirmar§7.");
            return;
        }
        int blocks = runtime.build(player.getLocation());
        player.sendMessage("§6[Casino] §aConstruyendo " + blocks + " bloques... las mesas abren al terminar.");
    }

    private void place(Player player, String label, String[] args) {
        if (args.length < 2) {
            player.sendMessage("§eUso: /" + label + " colocar <" + String.join("|",
                Arrays.stream(AttractionType.values()).map(AttractionType::id).toList()) + "> [variante]");
            return;
        }
        Optional<AttractionType> type = AttractionType.byId(args[1]);
        if (type.isEmpty()) {
            player.sendMessage("§cTipo desconocido: " + args[1]);
            return;
        }
        String variant = args.length > 2 ? String.join(" ", Arrays.copyOfRange(args, 2, args.length)) : "";
        Location at = player.getLocation();
        if (type.get() == AttractionType.SIGN) {
            at = player.getEyeLocation();
        }
        Installation installation = runtime.place(type.get(), at, variant);
        player.sendMessage("§aColocado: " + CasinoRuntime.describe(installation)
            + " §7(mira hacia donde mirabas; /casino quitar para sacarlo)");
    }

    private void giveDrink(CommandSender sender, String label, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§eUso: /" + label + " trago <" + String.join("|",
                Arrays.stream(DrinkType.values()).map(DrinkType::id).toList()) + "> [jugador]");
            return;
        }
        Optional<DrinkType> type = DrinkType.byId(args[1]);
        Player target = args.length > 2 ? Bukkit.getPlayerExact(args[2]) : sender instanceof Player self ? self : null;
        if (type.isEmpty() || target == null) {
            sender.sendMessage("§cTrago o jugador inválido.");
            return;
        }
        InventoryCore.addItem(target, runtime.drinks().create(type.get()));
        sender.sendMessage("§aLe diste " + type.get().displayName() + " §aa " + target.getName() + ".");
    }

    private void reviewLoan(CommandSender sender, String label, String[] args) {
        if (!sender.hasPermission(ADMIN)) {
            sender.sendMessage("§cNo tenés permiso.");
            return;
        }
        if (args.length != 4 || !args[3].equalsIgnoreCase("confirmar")
            || !args[2].equalsIgnoreCase("acreditado") && !args[2].equalsIgnoreCase("no-acreditado")) {
            sender.sendMessage("§e/" + label + " revisarprestamo <uuid> <acreditado|no-acreditado> confirmar");
            sender.sendMessage("§7Comprobá el estado en el proveedor de economía antes de resolver.");
            return;
        }
        try {
            UUID debtor = UUID.fromString(args[1]);
            boolean paid = args[2].equalsIgnoreCase("acreditado");
            if (runtime.loans().resolvePayout(debtor, paid)) {
                sender.getServer().getLogger().info("[Casino] " + sender.getName() + " resolved loan payout for "
                    + debtor + " as " + (paid ? "paid" : "unpaid"));
                sender.sendMessage("§aResultado del préstamo registrado.");
            } else {
                sender.sendMessage("§cEse jugador no tiene un préstamo pendiente de revisión.");
            }
        } catch (IllegalArgumentException invalid) {
            sender.sendMessage("§cUUID inválido.");
        } catch (IllegalStateException failure) {
            sender.getServer().getLogger().log(java.util.logging.Level.SEVERE, "[Casino] Loan review failed", failure);
            sender.sendMessage("§cNo se pudo guardar la revisión del préstamo.");
        }
    }

    private void reviewPawn(CommandSender sender, String label, String[] args) {
        if (!sender.hasPermission(ADMIN)) {
            sender.sendMessage("§cNo tenés permiso.");
            return;
        }
        if (args.length == 1 || (args.length == 2 && args[1].equalsIgnoreCase("lista"))) {
            var pending = runtime.pawn().pendingTransactions();
            if (pending.isEmpty()) {
                sender.sendMessage("§6[Casino] §fNo hay empeños pendientes de revisión.");
                return;
            }
            sender.sendMessage("§6[Casino] §f" + pending.size() + " operación(es) de empeño pendiente(s):");
            for (var tx : pending) {
                sender.sendMessage(" §8- §f" + tx.playerId() + " §7(" + tx.kind() + "/" + tx.phase()
                    + " · " + tx.itemName() + " · " + runtime.context().chips(tx.amount()) + ")");
            }
            sender.sendMessage("§7Uso: §e/" + label + " revisarempeno <uuid> <confirmado|revertir> confirmar");
            return;
        }
        Boolean outcome = parsePawnOutcome(args.length > 2 ? args[2] : "");
        if (args.length != 4 || !args[3].equalsIgnoreCase("confirmar") || outcome == null) {
            sender.sendMessage("§e/" + label + " revisarempeno <lista>");
            sender.sendMessage("§e/" + label + " revisarempeno <uuid> <confirmado|revertir> confirmar");
            sender.sendMessage("§7Comprobá el inventario o proveedor de economía antes de resolver.");
            return;
        }
        try {
            UUID playerId = UUID.fromString(args[1]);
            if (runtime.pawn().resolveTransaction(playerId, outcome)) {
                sender.getServer().getLogger().info("[Casino] " + sender.getName() + " resolved pawn transaction for "
                    + playerId + " as " + (outcome ? "confirmed" : "reverted"));
                sender.sendMessage("§aOperación de empeño resuelta.");
                Player online = Bukkit.getPlayer(playerId);
                if (online != null) {
                    runtime.recover(online);
                }
            } else {
                sender.sendMessage("§cEse jugador no tiene una operación de empeño pendiente.");
            }
        } catch (IllegalArgumentException invalid) {
            sender.sendMessage("§cUUID inválido.");
        } catch (IllegalStateException failure) {
            sender.getServer().getLogger().log(java.util.logging.Level.SEVERE, "[Casino] Pawn review failed", failure);
            sender.sendMessage("§cNo se pudo guardar la resolución del empeño.");
        }
    }

    private static Boolean parsePawnOutcome(String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "confirmado", "aplicado", "acreditado", "cobrado", "entregado" -> Boolean.TRUE;
            case "revertir", "no-aplicado", "no-acreditado", "no-cobrado", "no-entregado" -> Boolean.FALSE;
            default -> null;
        };
    }

    private void debt(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("§cSolo jugadores.");
            return;
        }
        var loans = runtime.loans();
        if (loans.payoutPending(player.getUniqueId())) {
            player.sendMessage("§5[Don Casares] §7Tu préstamo quedó pendiente de revisión.");
            return;
        }
        if (loans.loan(player.getUniqueId()).isEmpty()) {
            player.sendMessage("§5[Don Casares] §7No me debés nada. Por ahora.");
            return;
        }
        long left = loans.loan(player.getUniqueId()).get().dueAtMillis() - System.currentTimeMillis();
        player.sendMessage("§5[Don Casares] §fDebés §c" + runtime.context().chips(loans.balance(player.getUniqueId()))
            + (left > 0 ? " §7· vence en §f" + CasinoFormat.duration(left) : " §4§l· VENCIDA"));
    }

    private void help(CommandSender sender, String label) {
        sender.sendMessage("§6§l[Gran Casares] §fBlackjack, póker, ruleta, tragamonedas, riñas, bar y empeños.");
        sender.sendMessage("§e/" + label + " deuda §7· cuánto le debés a Don Casares");
        sender.sendMessage("§e/" + label + " jackpot §7· jackpot acumulado de las tragamonedas");
        if (sender.hasPermission(ADMIN)) {
            sender.sendMessage("§e/" + label + " construir [confirmar] §7· arma el casino entero delante tuyo");
            sender.sendMessage("§e/" + label + " colocar <tipo> [variante] §7· pone una atracción donde estás");
            sender.sendMessage("§e/" + label + " quitar [radio] §7· saca la atracción más cercana");
            sender.sendMessage("§e/" + label + " lista §7· /" + label + " trago <tipo> [jugador]");
            sender.sendMessage("§e/" + label + " revisarempeno [lista|<uuid> <confirmado|revertir> confirmar]");
            sender.sendMessage("§7Carteles: variante 0-" + (ManagementSign.TEXTS.size() - 1) + " o texto con & y \\n");
        }
    }

    private static boolean admin(CommandSender sender) {
        if (!sender.hasPermission(ADMIN)) {
            sender.sendMessage("§cNo tenés permiso.");
            return false;
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage("§cTenés que estar en el juego.");
        }
        return true;
    }

    private static double parseDouble(String raw, double fallback) {
        try {
            return Double.parseDouble(raw);
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        List<String> options = new ArrayList<>();
        if (args.length == 1) {
            options.addAll(PLAYER_ACTIONS);
            if (sender.hasPermission(ADMIN)) {
                options.addAll(ADMIN_ACTIONS);
            }
        } else if (args.length == 2 && sender.hasPermission(ADMIN)) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "colocar" -> Arrays.stream(AttractionType.values()).map(AttractionType::id).forEach(options::add);
                case "trago" -> Arrays.stream(DrinkType.values()).map(DrinkType::id).forEach(options::add);
                case "construir" -> options.add("confirmar");
                case "revisarempeno" -> {
                    options.add("lista");
                    runtime.pawn().pendingTransactions().forEach(tx -> options.add(tx.playerId().toString()));
                }
                default -> {
                }
            }
        } else if (args.length == 3 && sender.hasPermission(ADMIN)) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "trago" -> Bukkit.getOnlinePlayers().forEach(player -> options.add(player.getName()));
                case "revisarempeno" -> {
                    if (!args[1].equalsIgnoreCase("lista")) {
                        options.addAll(List.of("confirmado", "revertir"));
                    }
                }
                default -> {
                }
            }
        } else if (args.length == 4 && args[0].equalsIgnoreCase("revisarempeno") && sender.hasPermission(ADMIN)) {
            options.add("confirmar");
        }
        String prefix = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
