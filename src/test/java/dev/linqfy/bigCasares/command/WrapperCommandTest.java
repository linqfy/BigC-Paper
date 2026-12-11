package dev.linqfy.bigCasares.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WrapperCommandTest {

    @Test
    void dispatchesArgumentsAfterTheLeafName() {
        List<String> calls = new ArrayList<>();
        CommandExecutor leaf = (sender, command, label, args) -> {
            calls.add(command.getName() + "|" + label + "|" + String.join(",", args));
            return true;
        };
        WrapperCommand wrapper = new WrapperCommand(List.of(
            new WrapperCommand.Leaf("mutango", command("mutango"), leaf, null, null)
        ));

        assertTrue(wrapper.onCommand(sender(Set.of(), new ArrayList<>()), null, "jefes",
            new String[]{"mutango", "spawn", "fase"}));
        assertEquals(List.of("mutango|jefes mutango|spawn,fase"), calls);
    }

    @Test
    void rejectsUnknownLeafWithoutCallingExecutors() {
        List<String> calls = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        CommandExecutor leaf = (sender, command, label, args) -> {
            calls.add(command.getName());
            return true;
        };
        WrapperCommand wrapper = new WrapperCommand(List.of(
            new WrapperCommand.Leaf("mutango", command("mutango"), leaf, null, null)
        ));

        assertTrue(wrapper.onCommand(sender(Set.of(), messages), null, "jefes", new String[]{"donpollo"}));
        assertEquals(List.of(), calls);
        assertTrue(messages.stream().anyMatch(message -> message.contains("donpollo")));
        assertTrue(messages.stream().anyMatch(message -> message.contains("/jefes")));
    }

    @Test
    void requiresLeafPermission() {
        List<String> calls = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        CommandExecutor leaf = (sender, command, label, args) -> {
            calls.add(command.getName());
            return true;
        };
        WrapperCommand wrapper = new WrapperCommand(List.of(
            new WrapperCommand.Leaf("mutango", command("mutango"), leaf, null, "bigcasares.mutango.admin")
        ));

        assertTrue(wrapper.onCommand(sender(Set.of(), messages), null, "jefes", new String[]{"mutango", "fase"}));
        assertEquals(List.of(), calls);
        assertTrue(messages.stream().anyMatch(message -> message.contains("permiso")));
    }

    @Test
    void suggestsOnlyLeavesTheSenderMayUse() {
        WrapperCommand wrapper = new WrapperCommand(List.of(
            new WrapperCommand.Leaf("mutango", command("mutango"), (s, c, l, a) -> true, null, "bigcasares.mutango.admin"),
            new WrapperCommand.Leaf("piraña", command("piranha"), (s, c, l, a) -> true, null, null)
        ));

        assertEquals(List.of("piraña"),
            wrapper.onTabComplete(sender(Set.of(), new ArrayList<>()), null, "jefes", new String[]{""}));
        assertEquals(List.of("mutango"),
            wrapper.onTabComplete(sender(Set.of("bigcasares.mutango.admin"), new ArrayList<>()), null, "jefes", new String[]{"mu"}));
    }

    @Test
    void delegatesTabCompletionWithShiftedArguments() {
        TabCompleter completer = (sender, command, alias, args) ->
            List.of(command.getName() + ":" + String.join(",", args));
        WrapperCommand wrapper = new WrapperCommand(List.of(
            new WrapperCommand.Leaf("mutango", command("mutango"), (s, c, l, a) -> true, completer, null)
        ));

        assertEquals(List.of("mutango:fase,1"),
            wrapper.onTabComplete(sender(Set.of(), new ArrayList<>()), null, "jefes", new String[]{"mutango", "fase", "1"}));
    }

    private static Command command(String name) {
        return new Command(name) {
            @Override
            public boolean execute(CommandSender sender, String commandLabel, String[] args) {
                return false;
            }
        };
    }

    private static CommandSender sender(Set<String> permissions, List<String> messages) {
        return (CommandSender) Proxy.newProxyInstance(
            WrapperCommandTest.class.getClassLoader(),
            new Class<?>[]{CommandSender.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "hasPermission" -> permissions.contains((String) args[0]);
                case "sendMessage" -> {
                    messages.add((String) args[0]);
                    yield null;
                }
                default -> throw new UnsupportedOperationException(method.getName());
            }
        );
    }
}
