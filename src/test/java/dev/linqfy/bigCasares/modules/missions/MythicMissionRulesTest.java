package dev.linqfy.bigCasares.modules.missions;

import dev.linqfy.bigCasares.modules.mythicdungeons.MythicCulture;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MythicMissionRulesTest {

    @Test
    void aMobMissionCountsOnlyItsDungeonAndItsMobs() {
        Map<String, Object> params = Map.of("culture", "medieval", "mobs", "goblin, kobold");

        assertTrue(MythicMissionRules.countsMob(params, "goblin", "medieval"));
        assertTrue(MythicMissionRules.countsMob(params, "KOBOLD", "medieval"));
        assertFalse(MythicMissionRules.countsMob(params, "ghost", "medieval"));
        assertFalse(MythicMissionRules.countsMob(params, "goblin", "greek"));
        assertFalse(MythicMissionRules.countsMob(params, null, "medieval"));
    }

    @Test
    void withoutParamsAnyMythicMobOrBossCounts() {
        assertTrue(MythicMissionRules.countsMob(Map.of(), "oni", "japanese"));
        assertTrue(MythicMissionRules.countsMob(Map.of("mobs", List.of("oni", "shikome")), "shikome", null));
        assertTrue(MythicMissionRules.countsBoss(Map.of(), "myth-zeus", "greek"));
        assertFalse(MythicMissionRules.countsBoss(Map.of(), "", "greek"));
    }

    @Test
    void aBossMissionCanAskForOneBossOrOneDungeon() {
        assertTrue(MythicMissionRules.countsBoss(Map.of("boss", "myth-odin"), "myth-odin", "norse"));
        assertFalse(MythicMissionRules.countsBoss(Map.of("boss", "myth-odin"), "myth-zeus", "greek"));
        assertTrue(MythicMissionRules.countsBoss(Map.of("culture", "andean"), "myth-pachamama", "andean"));
        assertFalse(MythicMissionRules.countsBoss(Map.of("culture", "andean"), "myth-enma", "japanese"));
    }

    @Test
    void everyDungeonShipsOneDailyAndThereAreThreeWeeklies() throws Exception {
        List<MissionDefinition> mythic = bundledCatalog().all().stream()
            .filter(definition -> definition.type().name().startsWith("MYTHIC_"))
            .toList();

        Set<Object> dailyCultures = mythic.stream()
            .filter(definition -> definition.scope() == MissionScope.DAILY)
            .map(definition -> definition.params().get("culture"))
            .collect(Collectors.toSet());
        Set<Object> expected = MythicCulture.mobCultures().stream().map(MythicCulture::id).collect(Collectors.toSet());
        assertEquals(expected, dailyCultures);
        assertEquals(expected.size(), mythic.stream().filter(d -> d.scope() == MissionScope.DAILY).count());
        assertEquals(3, mythic.stream().filter(d -> d.scope() == MissionScope.WEEKLY).count());

        // los mobs pedidos existen en su mazmorra: si no, la mision no se puede completar
        for (MissionDefinition definition : mythic) {
            Object mobs = definition.params().get("mobs");
            if (mobs == null) {
                continue;
            }
            MythicCulture culture = MythicCulture.mobCultures().stream()
                .filter(candidate -> candidate.id().equals(definition.params().get("culture")))
                .findFirst().orElseThrow();
            for (String mob : String.valueOf(mobs).split(",")) {
                assertTrue(culture.mobIds().contains(mob.trim()), definition.id() + " asks for unknown mob " + mob);
            }
        }
    }

    @Test
    void aMobIdTellsItsDungeon() {
        assertEquals("greek", MythicCulture.ofMob("minotaur").orElseThrow().id());
        assertEquals("andean", MythicCulture.ofMob("salamanca_goat").orElseThrow().id());
        assertTrue(MythicCulture.ofMob("zombie").isEmpty());
    }

    private static MissionCatalog bundledCatalog() throws Exception {
        var stream = MythicMissionRulesTest.class.getResourceAsStream("/config.yml");
        assertNotNull(stream);
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return new MissionCatalogLoader().load(YamlConfiguration.loadConfiguration(reader));
        }
    }
}
