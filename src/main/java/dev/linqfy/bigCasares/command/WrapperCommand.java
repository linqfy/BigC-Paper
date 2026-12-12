package dev.linqfy.bigCasares.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Groups several existing commands under one root command:
 * {@code /jefes mutango fase} runs the {@code /mutango} executor with
 * {@code [fase]}. The old roots keep working on their own.
 */
public final class WrapperCommand implements CommandExecutor, TabCompleter {

    public record Leaf(
        String name,
        Command command,
        CommandExecutor executor,
        TabCompleter completer,
        String permission
    ) {
    }

    private final List<Leaf> leaves;
    private final Map<String, Leaf> byName;

    public WrapperCommand(List<Leaf> leaves) {
        this.leaves = List.copyOf(leaves);
        Map<String, Leaf> indexed = new LinkedHashMap<>();
        for (Leaf leaf : this.leaves) {
            indexed.put(leaf.name().toLowerCase(Locale.ROOT), leaf);
        }
        this.byName = Map.copyOf(indexed);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sendUsage(sender, label);
            return true;
        }

        Leaf leaf = byName.get(args[0].toLowerCase(Locale.ROOT));
        if (leaf == null) {
            sender.sendMessage("§cSubcomando desconocido: " + args[0]);
            sendUsage(sender, label);
            return true;
        }
        if (leaf.permission() != null && !sender.hasPermission(leaf.permission())) {
            sender.sendMessage("§cNo tenes permiso para usar /" + label + " " + leaf.name() + ".");
            return true;
        }
        if (leaf.executor() == null) {
            sender.sendMessage("§cEse modulo esta desactivado.");
            return true;
        }
        return leaf.executor().onCommand(sender, leaf.command(), pathLabel(label, leaf), dropFirst(args));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length <= 1) {
            String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            return visibleLeaves(sender).stream()
                .map(Leaf::name)
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                .toList();
        }

        Leaf leaf = byName.get(args[0].toLowerCase(Locale.ROOT));
        if (leaf == null || leaf.completer() == null || !mayUse(sender, leaf)) {
            return List.of();
        }
        return leaf.completer().onTabComplete(sender, leaf.command(), pathLabel(alias, leaf), dropFirst(args));
    }

    private List<String> visibleLeafNames(CommandSender sender) {
        return visibleLeaves(sender).stream().map(Leaf::name).toList();
    }

    private List<Leaf> visibleLeaves(CommandSender sender) {
        List<Leaf> visible = new ArrayList<>();
        for (Leaf leaf : leaves) {
            if (mayUse(sender, leaf)) {
                visible.add(leaf);
            }
        }
        return visible;
    }

    private static boolean mayUse(CommandSender sender, Leaf leaf) {
        return leaf.permission() == null || sender.hasPermission(leaf.permission());
    }

    private void sendUsage(CommandSender sender, String label) {
        sender.sendMessage("§eUso de /" + label + ": §7" + String.join(" | ", visibleLeafNames(sender)));
    }

    private static String[] dropFirst(String[] args) {
        return Arrays.copyOfRange(args, 1, args.length);
    }

    private static String pathLabel(String label, Leaf leaf) {
        return label + " " + leaf.name();
    }
}
