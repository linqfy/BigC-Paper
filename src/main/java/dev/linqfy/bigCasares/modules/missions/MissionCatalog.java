package dev.linqfy.bigCasares.modules.missions;

import java.util.List;
import java.util.function.Predicate;

public final class MissionCatalog {

    private final List<MissionDefinition> definitions;

    private MissionCatalog(List<MissionDefinition> definitions) {
        this.definitions = List.copyOf(definitions);
    }

    public static MissionCatalog of(List<MissionDefinition> definitions) {
        return new MissionCatalog(definitions);
    }

    public List<MissionDefinition> byScope(MissionScope scope) {
        return definitions.stream()
            .filter(MissionDefinition::enabled)
            .filter(definition -> definition.scope() == scope)
            .toList();
    }

    /** The same catalog without the definitions that fail the filter. */
    public MissionCatalog only(Predicate<MissionDefinition> filter) {
        return new MissionCatalog(definitions.stream().filter(filter).toList());
    }

    public List<MissionDefinition> all() {
        return definitions;
    }
}
