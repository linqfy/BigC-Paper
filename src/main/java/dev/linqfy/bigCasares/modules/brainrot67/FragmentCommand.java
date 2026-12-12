package dev.linqfy.bigCasares.modules.brainrot67;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/** {@code /brainrot67 spawn <entidad|todos> | give <fragmento|pechera> [cantidad] | info}. spawn anda en bloques de comando. */
final class FragmentCommand implements CommandExecutor, TabCompleter {

    private static final List<String> GIVES = List.of("fragmento", "pechera");
    private static final String ALL = "todos";
    /** A que distancia del centro aparecen con {@code spawn todos}, para que no queden una encima de otra. */
    private static final double ALL_RADIUS = 3.0;

    private final FragmentRuntime runtime;
    private final FragmentItems items;

    FragmentCommand(FragmentRuntime runtime, FragmentItems items) {
        this.runtime = runtime;
        this.items = items;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String action = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (action.equals("info")) {
            sender.sendMessage(ChatColor.GOLD + "Entidades de brainrot67 cargadas: " + ChatColor.WHITE + runtime.alive());
            return true;
        }
        if (action.equals("spawn")) {
            spawn(sender, label, args.length > 1 ? args[1] : "");
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Solo jugadores.");
            return true;
        }
        switch (action) {
            case "give" -> {
                String what = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                int amount = 1;
                if (args.length > 2) {
                    try {
                        amount = Math.max(1, Math.min(64, Integer.parseInt(args[2])));
                    } catch (NumberFormatException invalid) {
                        player.sendMessage(ChatColor.RED + "Cantidad inválida.");
                        return true;
                    }
                }
                ItemStack item = switch (what) {
                    case "fragmento" -> items.fragment(amount);
                    case "pechera" -> items.chestplate();
                    default -> null;
                };
                if (item == null) {
                    player.sendMessage(ChatColor.YELLOW + "Uso: /" + label + " give <fragmento|pechera> [cantidad]");
                    return true;
                }
                player.getInventory().addItem(item).values()
                    .forEach(left -> player.getWorld().dropItem(player.getLocation(), left));
            }
            default -> player.sendMessage(ChatColor.YELLOW + "Uso: /" + label
                + " <spawn <entidad>|give <fragmento|pechera> [cantidad]|info>");
        }
        return true;
    }

    private void spawn(CommandSender sender, String label, String id) {
        Location origin = null;
        if (sender instanceof Player player) {
            origin = player.getLocation();
        } else if (sender instanceof BlockCommandSender block) {
            origin = block.getBlock().getLocation().add(0.5, 1.0, 0.5);
        }
        if (origin == null) {
            sender.sendMessage(ChatColor.RED + "Solo jugadores o bloques de comando.");
            return;
        }
        if (id.equalsIgnoreCase(ALL)) {
            FragmentMob[] mobs = FragmentMob.values();
            int spawned = 0;
            for (int i = 0; i < mobs.length; i++) {
                double angle = Math.PI * 2.0 * i / mobs.length;
                if (runtime.spawn(mobs[i], origin.clone().add(Math.cos(angle) * ALL_RADIUS, 0.0, Math.sin(angle) * ALL_RADIUS))) {
                    spawned++;
                }
            }
            sender.sendMessage(ChatColor.GREEN + "Aparecieron " + spawned + " de " + mobs.length + " entidades.");
            return;
        }
        Optional<FragmentMob> mob = FragmentMob.fromId(id);
        if (mob.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "Uso: /" + label + " spawn <" + ALL + "|" + String.join("|", ids()) + ">");
            return;
        }
        if (runtime.spawn(mob.get(), origin)) {
            sender.sendMessage(ChatColor.GREEN + "Apareció " + mob.get().displayName() + ChatColor.GREEN + ".");
        } else {
            sender.sendMessage(ChatColor.RED + "No se pudo generar la entidad.");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return filter(List.of("spawn", "give", "info"), args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("spawn")) {
            return filter(Stream.concat(Stream.of(ALL), ids().stream()).toList(), args[1]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
            return filter(GIVES, args[1]);
        }
        return List.of();
    }

    private static List<String> ids() {
        return Arrays.stream(FragmentMob.values()).map(FragmentMob::id).toList();
    }

    private static List<String> filter(List<String> options, String prefix) {
        String wanted = prefix.toLowerCase(Locale.ROOT);
        return options.stream().filter(option -> option.startsWith(wanted)).toList();
    }
}
