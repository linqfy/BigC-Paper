package dev.linqfy.bigCasares.command;

import java.util.List;

/**
 * Declares which existing command roots are exposed under each staff wrapper.
 * The roots stay declared in plugin.yml and keep working on their own.
 */
public final class CommandWrappers {

    public record Entry(String leaf, String root) {
    }

    public record Wrapper(String name, List<Entry> entries) {
    }

    public static final List<Wrapper> ALL = List.of(
        new Wrapper("moderacion", List.of(
            new Entry("control", "servercontrol"),
            new Entry("invisible", "adminme"),
            new Entry("inventarios", "invhistory"),
            new Entry("dupes", "duperestore")
        )),
        new Wrapper("jefes", List.of(
            new Entry("abismo", "boss"),
            new Entry("donpollo", "donpollo"),
            new Entry("mutango", "mutango"),
            new Entry("caichet", "caichet"),
            new Entry("jeremy", "jeremy"),
            new Entry("esquizo", "esquizo"),
            new Entry("piraña", "piranha")
        )),
        new Wrapper("ambiente", List.of(
            new Entry("airdrop", "airdrop"),
            new Entry("lluviaacida", "acidrain"),
            new Entry("lunadesangre", "bloodmoon"),
            new Entry("fin", "endevent"),
            new Entry("temporizador", "timer")
        )),
        new Wrapper("contenido", List.of(
            new Entry("items", "content"),
            new Entry("celular", "celular"),
            new Entry("planeador", "glider"),
            new Entry("pack", "resourcepack"),
            new Entry("mobs", "mobscaling")
        ))
    );

    private CommandWrappers() {
    }
}
