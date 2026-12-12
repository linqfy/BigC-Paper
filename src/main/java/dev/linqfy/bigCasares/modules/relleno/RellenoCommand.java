package dev.linqfy.bigCasares.modules.relleno;

import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** {@code /relleno give <objeto|todos> [cantidad] [jugador]} y {@code /relleno lista}. */
final class RellenoCommand implements TabExecutor {

    private static final String ALL = "todos";

    private final Server server;
    private final RellenoItems items;

    RellenoCommand(Server server, RellenoItems items) {
        this.server = server;
        this.items = items;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("lista")) {
            sender.sendMessage("§eRelleno: §f" + String.join(", ", ids()));
            return true;
        }
        if (args.length < 2 || !args[0].equalsIgnoreCase("give")) {
            sender.sendMessage("§eUso: /" + label + " give <objeto|todos> [cantidad] [jugador] | lista");
            return true;
        }
        List<RellenoItem> chosen;
        if (args[1].equalsIgnoreCase(ALL)) {
            chosen = List.of(RellenoItem.values());
        } else {
            Optional<RellenoItem> item = RellenoItem.byId(args[1]);
            if (item.isEmpty()) {
                sender.sendMessage("§cNo existe el objeto " + args[1] + ". Mirá /" + label + " lista");
                return true;
            }
            chosen = List.of(item.get());
        }
        int amount = 1;
        if (args.length >= 3) {
            try {
                amount = Math.max(1, Math.min(64, Integer.parseInt(args[2])));
            } catch (NumberFormatException invalid) {
                sender.sendMessage("§cLa cantidad tiene que ser un número.");
                return true;
            }
        }
        Player target;
        if (args.length >= 4) {
            target = server.getPlayerExact(args[3]);
            if (target == null) {
                sender.sendMessage("§cNo encontré al jugador " + args[3] + ".");
                return true;
            }
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            sender.sendMessage("§cDesde la consola tenés que poner el jugador.");
            return true;
        }
        for (RellenoItem item : chosen) {
            // lo que se pone se apila de a uno: se entregan tantas pilas como haga falta
            int left = amount;
            while (left > 0) {
                ItemStack stack = items.create(item, left);
                left -= stack.getAmount();
                target.getInventory().addItem(stack)
                    .values().forEach(rest -> target.getWorld().dropItem(target.getLocation(), rest));
            }
        }
        sender.sendMessage("§aRelleno entregado a " + target.getName() + ".");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1) {
            return filter(List.of("give", "lista"), args[0]);
        }
        if (!args[0].equalsIgnoreCase("give")) {
            return List.of();
        }
        if (args.length == 2) {
            List<String> options = new ArrayList<>(ids());
            options.add(ALL);
            return filter(options, args[1]);
        }
        if (args.length == 4) {
            return filter(server.getOnlinePlayers().stream().map(Player::getName).toList(), args[3]);
        }
        return List.of();
    }

    private static List<String> ids() {
        return Arrays.stream(RellenoItem.values()).map(RellenoItem::id).toList();
    }

    private static List<String> filter(List<String> options, String typed) {
        String prefix = typed.toLowerCase(Locale.ROOT);
        return options.stream().filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
