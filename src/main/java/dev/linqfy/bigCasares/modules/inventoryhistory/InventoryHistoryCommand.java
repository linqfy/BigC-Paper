package dev.linqfy.bigCasares.modules.inventoryhistory;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.logging.Level;

public final class InventoryHistoryCommand implements CommandExecutor, TabCompleter {
    public static final String PERMISSION = "bigcasares.inventoryhistory.admin";
    private static final int PAGE_SIZE = 8;
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss 'UTC'")
        .withZone(ZoneOffset.UTC);
    private final Server server;
    private final InventoryHistoryService service;
    private final InventoryHistoryPreview preview;
    private final Executor mainThread;

    public InventoryHistoryCommand(Server server, InventoryHistoryService service, InventoryHistoryPreview preview) {
        this(server, service, preview, Runnable::run);
    }

    public InventoryHistoryCommand(Server server, InventoryHistoryService service, InventoryHistoryPreview preview,
                                   Executor mainThread) {
        this.server = server;
        this.service = service;
        this.preview = preview;
        this.mainThread = mainThread;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            sender.sendMessage("§cNo tenés permiso para administrar el historial de inventarios.");
            return true;
        }
        if (args.length < 2) {
            usage(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "list" -> list(sender, args);
            case "preview" -> openPreview(sender, args);
            case "restore" -> restore(sender, args);
            default -> usage(sender);
        }
        return true;
    }

    private void list(CommandSender sender, String[] args) {
        if (args.length > 4) {
            usage(sender);
            return;
        }
        LocalDate date = null;
        int page = 1;
        try {
            if (args.length == 4) {
                date = LocalDate.parse(args[2]);
                page = Integer.parseInt(args[3]);
            } else if (args.length == 3) {
                if (args[2].contains("-")) {
                    date = LocalDate.parse(args[2]);
                } else {
                    page = Integer.parseInt(args[2]);
                }
            }
        } catch (DateTimeParseException | NumberFormatException invalid) {
            sender.sendMessage("§cUsá una fecha yyyy-mm-dd (UTC) y un número de página positivo.");
            return;
        }
        if (page < 1) {
            sender.sendMessage("§cLa página debe ser un número positivo.");
            return;
        }
        UUID playerId = resolvePlayer(sender, args[1]);
        if (playerId == null) {
            return;
        }
        LocalDate requestedDate = date;
        int requestedPage = page;
        service.listAsync(playerId, requestedDate).whenCompleteAsync((entries, failure) -> {
            if (failure != null) {
                reportFailure(sender, failure);
                return;
            }
            if (sender instanceof Player playerSender && !playerSender.isOnline()) {
                return;
            }
            if (entries.isEmpty()) {
                sender.sendMessage("§7No hay copias guardadas para ese jugador"
                    + (requestedDate == null ? "." : " el " + requestedDate + " (UTC)."));
                return;
            }
            int pageCount = (entries.size() - 1) / PAGE_SIZE + 1;
            if (requestedPage > pageCount) {
                sender.sendMessage("§cEl historial tiene " + pageCount + " página(s).");
                return;
            }
            String playerLabel = entries.getFirst().playerName();
            sender.sendMessage("§6Historial de " + playerLabel + " (UTC) §7— página " + requestedPage + "/" + pageCount);
            int start = (requestedPage - 1) * PAGE_SIZE;
            for (var entry : entries.subList(start, Math.min(start + PAGE_SIZE, entries.size()))) {
                String row = DISPLAY_TIME.format(entry.createdAt()) + " | " + reasonLabel(entry.reason()) + " | " + entry.id();
                sender.sendMessage(Component.text(row, NamedTextColor.GRAY)
                    .append(Component.text(" [Ver]", NamedTextColor.AQUA)
                        .clickEvent(ClickEvent.runCommand("/invhistory preview " + playerId + " " + entry.id()))));
            }
            String pageCommand = "/invhistory list " + playerId + (requestedDate == null ? "" : " " + requestedDate) + " ";
            Component navigation = Component.empty();
            if (requestedPage > 1) {
                navigation = navigation.append(Component.text("[Anterior] ", NamedTextColor.AQUA)
                    .clickEvent(ClickEvent.runCommand(pageCommand + (requestedPage - 1))));
            }
            if (requestedPage < pageCount) {
                navigation = navigation.append(Component.text("[Siguiente]", NamedTextColor.AQUA)
                    .clickEvent(ClickEvent.runCommand(pageCommand + (requestedPage + 1))));
            }
            if (pageCount > 1) {
                sender.sendMessage(navigation);
            }
        }, mainThread);
    }

    private void openPreview(CommandSender sender, String[] args) {
        if (args.length != 3) {
            usage(sender);
            return;
        }
        if (!(sender instanceof Player viewer)) {
            sender.sendMessage("§cLa vista previa solo se puede abrir en el juego.");
            return;
        }
        UUID playerId = resolvePlayer(sender, args[1]);
        if (playerId == null) {
            return;
        }
        UUID id = parseSnapshotId(sender, args[2]);
        if (id == null) {
            return;
        }
        service.loadAsync(playerId, id).whenCompleteAsync((snapshot, failure) -> {
            if (failure != null) {
                reportFailure(sender, failure);
                return;
            }
            if (!viewer.isOnline()) {
                return;
            }
            if (snapshot.isEmpty()) {
                viewer.sendMessage("§cNo se encontró esa copia para el jugador indicado.");
                return;
            }
            if (!preview.open(viewer, snapshot.get())) {
                viewer.sendMessage("§cNo se pudo abrir la vista previa de esta copia.");
            }
        }, mainThread);
    }

    private void restore(CommandSender sender, String[] args) {
        if (args.length != 4 || !args[3].equalsIgnoreCase("confirm")) {
            sender.sendMessage("§eLa restauración reemplaza el inventario actual del jugador."
                + " Usá /invhistory restore <jugador|UUID> <id> confirm para aplicarla.");
            return;
        }
        UUID playerId = resolvePlayer(sender, args[1]);
        if (playerId == null) {
            return;
        }
        Player player = server.getPlayer(playerId);
        if (player == null || !player.isOnline()) {
            sender.sendMessage("§cEl jugador debe estar conectado para restaurar su inventario.");
            return;
        }
        UUID id = parseSnapshotId(sender, args[2]);
        if (id == null) {
            return;
        }
        service.loadAsync(playerId, id).whenCompleteAsync((snapshot, loadFailure) -> {
            if (loadFailure != null) {
                reportFailure(sender, loadFailure);
                return;
            }
            if (snapshot.isEmpty()) {
                sender.sendMessage("§cNo se encontró esa copia para el jugador indicado.");
                return;
            }
            Player current = server.getPlayer(playerId);
            if (current == null || !current.isOnline()) {
                sender.sendMessage("§cEl jugador debe estar conectado para restaurar su inventario.");
                return;
            }
            InventoryHistoryService.Snapshot loaded = snapshot.get();
            service.restoreAsync(current, loaded, sender.getName()).whenCompleteAsync((restored, restoreFailure) -> {
                if (restoreFailure != null) {
                    reportFailure(sender, restoreFailure);
                    return;
                }
                if (!Boolean.TRUE.equals(restored)) {
                    sender.sendMessage("§cEl inventario de ese jugador no está disponible para restaurar en este momento.");
                    return;
                }
                sender.sendMessage("§aInventario de " + current.getName() + " restaurado desde la copia "
                    + loaded.metadata().id() + ".");
                if (!sender.equals(current)) {
                    current.sendMessage("§eUn administrador restauró tu inventario.");
                }
            }, mainThread);
        }, mainThread);
    }

    private static UUID parseSnapshotId(CommandSender sender, String snapshotId) {
        UUID id = parseUuid(snapshotId);
        if (id == null) {
            sender.sendMessage("§cEl identificador de la copia debe ser un UUID.");
        }
        return id;
    }

    private void reportFailure(CommandSender sender, Throwable failure) {
        Throwable cause = failure;
        while ((cause instanceof CompletionException || cause instanceof UncheckedIOException)
            && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (server != null) {
            server.getLogger().log(Level.WARNING, "Falló una operación del historial de inventarios", cause);
        }
        if (!(sender instanceof Player playerSender) || playerSender.isOnline()) {
            sender.sendMessage("§cNo se pudo completar la operación del historial de inventarios.");
        }
    }

    private UUID resolvePlayer(CommandSender sender, String input) {
        UUID explicitId = parseUuid(input);
        if (explicitId != null) {
            return explicitId;
        }
        Player online = server.getPlayerExact(input);
        if (online != null) {
            return online.getUniqueId();
        }
        OfflinePlayer cached = server.getOfflinePlayerIfCached(input);
        if (cached != null) {
            return cached.getUniqueId();
        }
        for (OfflinePlayer known : server.getOfflinePlayers()) {
            if (input.equalsIgnoreCase(known.getName())) {
                return known.getUniqueId();
            }
        }
        sender.sendMessage("§cNo se encontró ese jugador. También podés usar su UUID.");
        return null;
    }

    private static UUID parseUuid(String input) {
        try {
            UUID id = UUID.fromString(input);
            return id.toString().equalsIgnoreCase(input) ? id : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static String reasonLabel(InventoryHistoryStore.Reason reason) {
        return switch (reason) {
            case PRE_DEATH -> "Antes de morir";
            case BEFORE_CLEAR -> "Antes de vaciar";
            case BEFORE_REPLACE -> "Antes de reemplazar";
            case BEFORE_ADMIN_RESTORE -> "Antes de una restauración";
        };
    }

    private static void usage(CommandSender sender) {
        sender.sendMessage("§6/invhistory list <jugador|UUID> [yyyy-mm-dd] [página] §7(fecha UTC)");
        sender.sendMessage("§6/invhistory preview <jugador|UUID> <id>");
        sender.sendMessage("§6/invhistory restore <jugador conectado|UUID> <id> confirm");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            return List.of();
        }
        if (args.length == 1) {
            return filter(List.of("list", "preview", "restore"), args[0]);
        }
        if (args.length == 2 && List.of("list", "preview", "restore").contains(args[0].toLowerCase(Locale.ROOT))) {
            return filter(server.getOnlinePlayers().stream().map(Player::getName).sorted().toList(), args[1]);
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("restore")) {
            return filter(List.of("confirm"), args[3]);
        }
        return List.of();
    }

    private static List<String> filter(List<String> values, String prefix) {
        String lowerPrefix = prefix.toLowerCase(Locale.ROOT);
        return values.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)).toList();
    }
}
