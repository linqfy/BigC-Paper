package dev.linqfy.bigCasares.command;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

class PluginCommandDeclarationTest {

    private static final Pattern COMMAND = Pattern.compile("^  ([a-z0-9_-]+):$");

    @Test
    void declaresEveryWrapperAndItsLeaves() throws Exception {
        Set<String> declared = declaredCommands();
        for (CommandWrappers.Wrapper wrapper : CommandWrappers.ALL) {
            assertTrue(declared.contains(wrapper.name()),
                "falta declarar /" + wrapper.name() + " en plugin.yml");
            for (CommandWrappers.Entry entry : wrapper.entries()) {
                assertTrue(declared.contains(entry.root()),
                    "falta declarar /" + entry.root() + " (hoja " + entry.leaf() + " de /" + wrapper.name() + ")");
            }
        }
    }

    private static Set<String> declaredCommands() throws Exception {
        Set<String> names = new LinkedHashSet<>();
        try (InputStream stream = PluginCommandDeclarationTest.class.getClassLoader()
            .getResourceAsStream("plugin.yml")) {
            if (stream == null) {
                throw new IllegalStateException("plugin.yml is not on the test classpath");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            boolean inCommands = false;
            String line;
            while ((line = reader.readLine()) != null) {
                if (!inCommands) {
                    inCommands = "commands:".equals(line);
                    continue;
                }
                if (line.isBlank()) {
                    continue;
                }
                if (!line.startsWith(" ") || line.startsWith("#")) {
                    break;
                }
                Matcher matcher = COMMAND.matcher(line);
                if (matcher.matches()) {
                    names.add(matcher.group(1));
                }
            }
        }
        return names;
    }
}
