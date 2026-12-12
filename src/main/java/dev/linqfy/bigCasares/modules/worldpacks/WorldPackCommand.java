package dev.linqfy.bigCasares.modules.worldpacks;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.List;
import java.util.Locale;

/** Admin command for the world-pack installer. */
final class WorldPackCommand implements CommandExecutor, TabCompleter {

    private static final String PREFIX = "§8[§6WorldPacks§8] §r";
    private static final List<String> ARGUMENTS = List.of("status", "install", "list");

    private final WorldPackModule module;

    WorldPackCommand(WorldPackModule module) {
        this.module = module;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String action = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "status" -> status(sender);
            case "install" -> install(sender);
            case "list" -> list(sender);
            default -> sender.sendMessage(PREFIX + "§cUso: /" + label + " <status|install|list>");
        }
        return true;
    }

    private void status(CommandSender sender) {
        WorldPackSettings settings = module.settings();
        if (settings == null) {
            sender.sendMessage(PREFIX + "§cEl módulo no está activo.");
            return;
        }
        sender.sendMessage(PREFIX + "§fPacks:");
        for (WorldPack pack : WorldPackCatalog.packs()) {
            String state = settings.enabled(pack.id())
                ? (module.installedMarker(pack.id()) ? "§ainstalado" : "§ependiente")
                : "§8apagado";
            sender.sendMessage("§8- §f" + pack.id() + " §7(" + pack.folder() + ") " + state);
        }
        WorldPackInstaller.InstallReport report = module.lastReport();
        if (report != null && report.restartRequired()) {
            sender.sendMessage(PREFIX + "§eHay cambios instalados; reiniciá el servidor para generarlos.");
        }
        if (report != null && !report.failures().isEmpty()) {
            sender.sendMessage(PREFIX + "§cFallaron: " + report.failures().size()
                + " (mirá la consola)");
        }
    }

    private void install(CommandSender sender) {
        if (module.installAsync(report -> sendInstallReport(sender, report))) {
            sender.sendMessage(PREFIX + "§7Instalando y parchando packs...");
        } else {
            sender.sendMessage(PREFIX + "§eEl instalador no está disponible o ya está trabajando.");
        }
    }

    private void sendInstallReport(CommandSender sender, WorldPackInstaller.InstallReport report) {
        long installed = report.results().stream()
            .filter(result -> result.outcome() == WorldPackInstaller.Outcome.INSTALLED
                || result.outcome() == WorldPackInstaller.Outcome.UPDATED)
            .count();
        long removed = report.results().stream()
            .filter(result -> result.outcome() == WorldPackInstaller.Outcome.REMOVED)
            .count();
        long unchanged = report.results().stream()
            .filter(result -> result.outcome() == WorldPackInstaller.Outcome.UNCHANGED)
            .count();
        sender.sendMessage(PREFIX + "§f" + installed + " instalados/actualizados, "
            + removed + " retirados, " + unchanged + " sin cambios, "
            + report.failures().size() + " fallaron.");
        if (report.restartRequired()) {
            sender.sendMessage(PREFIX + "§eReiniciá el servidor para cargar el worldgen nuevo.");
        }
    }

    private void list(CommandSender sender) {
        sender.sendMessage(PREFIX + "§fCatálogo:");
        for (WorldPack pack : WorldPackCatalog.packs()) {
            sender.sendMessage("§8- §f" + pack.id() + " §7" + pack.fileName()
                + (pack.downloadable() ? "" : " §8(solo local)"));
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) {
            return List.of();
        }
        String prefix = args[0].toLowerCase(Locale.ROOT);
        return ARGUMENTS.stream().filter(argument -> argument.startsWith(prefix)).toList();
    }
}
