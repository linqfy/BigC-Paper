package dev.linqfy.bigCasares.command;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandWrappersTest {

    @Test
    void groupsStaffCommandsUnderFourSpanishWrappers() {
        assertEquals(
            List.of("moderacion", "jefes", "ambiente", "contenido"),
            CommandWrappers.ALL.stream().map(CommandWrappers.Wrapper::name).toList()
        );
    }

    @Test
    void everyLeafPointsToAnExistingRootAndIsUnique() {
        Map<String, String> roots = new HashMap<>();
        for (CommandWrappers.Wrapper wrapper : CommandWrappers.ALL) {
            List<String> leaves = wrapper.entries().stream().map(CommandWrappers.Entry::leaf).toList();
            assertEquals(leaves.stream().map(name -> name.toLowerCase(Locale.ROOT)).distinct().count(), leaves.size(),
                "hojas repetidas en /" + wrapper.name());
            for (CommandWrappers.Entry entry : wrapper.entries()) {
                String previous = roots.put(entry.root().toLowerCase(Locale.ROOT), wrapper.name());
                assertTrue(previous == null, "el comando /" + entry.root() + " esta en dos wrappers");
            }
        }
    }

    @Test
    void keepsTheCommandWordsStaffAlreadyTypes() {
        assertEquals(List.of(
            new CommandWrappers.Entry("abismo", "boss"),
            new CommandWrappers.Entry("donpollo", "donpollo"),
            new CommandWrappers.Entry("mutango", "mutango"),
            new CommandWrappers.Entry("caichet", "caichet"),
            new CommandWrappers.Entry("jeremy", "jeremy"),
            new CommandWrappers.Entry("esquizo", "esquizo"),
            new CommandWrappers.Entry("piraña", "piranha")
        ), wrapper("jefes").entries());
        assertEquals(List.of(
            new CommandWrappers.Entry("airdrop", "airdrop"),
            new CommandWrappers.Entry("lluviaacida", "acidrain"),
            new CommandWrappers.Entry("lunadesangre", "bloodmoon"),
            new CommandWrappers.Entry("fin", "endevent"),
            new CommandWrappers.Entry("temporizador", "timer")
        ), wrapper("ambiente").entries());
        assertEquals(List.of(
            new CommandWrappers.Entry("items", "content"),
            new CommandWrappers.Entry("celular", "celular"),
            new CommandWrappers.Entry("planeador", "glider"),
            new CommandWrappers.Entry("pack", "resourcepack"),
            new CommandWrappers.Entry("mobs", "mobscaling")
        ), wrapper("contenido").entries());
        assertEquals(List.of(
            new CommandWrappers.Entry("control", "servercontrol"),
            new CommandWrappers.Entry("invisible", "adminme"),
            new CommandWrappers.Entry("inventarios", "invhistory"),
            new CommandWrappers.Entry("dupes", "duperestore")
        ), wrapper("moderacion").entries());
    }

    private static CommandWrappers.Wrapper wrapper(String name) {
        return CommandWrappers.ALL.stream()
            .filter(wrapper -> wrapper.name().equals(name))
            .findFirst()
            .orElseThrow();
    }
}
