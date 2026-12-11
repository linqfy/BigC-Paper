package dev.linqfy.bigCasares.modules.inventoryhistory;

import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryHistoryCommandTest {
    private final List<String> messages = new ArrayList<>();
    private final InventoryHistoryCommand command = new InventoryHistoryCommand(null, null, null);
    private final String[] restore = {"restore", UUID.randomUUID().toString(), UUID.randomUUID().toString()};

    @Test
    void restoreWithoutConfirmationDoesNotLookUpThePlayerOrSnapshot() {
        assertTrue(command.onCommand(sender(true), null, "invhistory", restore));
        assertEquals(1, messages.size());
        assertTrue(messages.getFirst().contains("<id> confirm"));
    }

    @Test
    void permissionIsRequiredEvenWithConfirmation() {
        String[] confirmed = {restore[0], restore[1], restore[2], "confirm"};
        assertTrue(command.onCommand(sender(false), null, "invhistory", confirmed));
        assertEquals(1, messages.size());
        assertTrue(messages.getFirst().contains("No tenés permiso"));
        assertTrue(command.onTabComplete(sender(false), null, "invhistory", new String[]{""}).isEmpty());
    }

    private CommandSender sender(boolean permitted) {
        return (CommandSender) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{CommandSender.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "hasPermission" -> InventoryHistoryCommand.PERMISSION.equals(args[0]) && permitted;
                case "sendMessage" -> {
                    messages.add((String) args[0]);
                    yield null;
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }
}
