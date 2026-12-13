package dev.linqfy.bigCasares.modules.missions;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MissionPanelTest {
    @Test
    void allAssignmentsAreReachableAndAResetClampsThePage() {
        Map<String, MissionAssignment> daily = new LinkedHashMap<>();
        for (int i = 0; i < 7; i++) {
            var definition = mission("m" + i, Map.of());
            daily.put(definition.id(), new MissionAssignment(definition, MissionProgressSnapshot.fresh()));
        }
        var state = new MissionPlayerState(UUID.randomUUID(), Instant.EPOCH, Instant.EPOCH, Instant.EPOCH,
            daily, Map.of(), null);
        var middle = MissionPanel.Page.of(state, MissionScope.DAILY, 1);
        assertEquals(3, middle.count());
        assertEquals(List.of("m3", "m4", "m5"), middle.rows().stream().map(row -> row.definition().id()).toList());
        var last = MissionPanel.Page.of(state, MissionScope.DAILY, 15);
        assertEquals(2, last.index());
        assertEquals("m6", last.rows().getFirst().definition().id());
        var empty = MissionPanel.Page.of(state, MissionScope.WEEKLY, 2);
        assertEquals(0, empty.index());
        assertEquals(1, empty.count());
        assertTrue(empty.rows().isEmpty());
    }

    @Test
    void missionShowsItsMaterialWhenDrawableAndAnAvailableFallbackOtherwise() {
        var mission = mission("collect", Map.of("material", "TUFF"));
        assertEquals("tuff", MissionPanel.icon(mission, Set.of("tuff", "bundle", "paper")::contains));
        assertEquals("bundle", MissionPanel.icon(mission, Set.of("bundle", "paper")::contains));
        assertEquals("paper", MissionPanel.icon(mission, Set.of("paper")::contains));
        // A material that only has an icon on the shop grid rows keeps the type's own icon on a mission row.
        var ore = mission("ore", Map.of("material", "DIAMOND_ORE"));
        assertEquals("diamond_ore", MissionPanel.icon(ore, id -> dev.linqfy.bigCasares.modules.tideframe.Panel.drawsItem(id, 53)));
        assertEquals("bundle", MissionPanel.icon(ore, id -> dev.linqfy.bigCasares.modules.tideframe.Panel.drawsItem(id, 92)));
    }

    @Test
    void aRowsTooltipShowsTheWholeObjectiveSoItsRequirementCanBeRead() {
        // The review case: the exact name the hoe must get is in the objective, and the plate only shows the title.
        var hoe = new MissionDefinition("daily-rename-hoe", MissionScope.DAILY, "Diplomacia rural",
            "Renombra una azada de netherita a Tel Aviv 2027.", MissionType.RENAME_ITEM_TO_EXACT_NAME, 1, 500.0, 1,
            true, Map.of());
        var tip = MissionPanel.tip(hoe, MissionProgressSnapshot.fresh());
        List<String> lines = tip.lines();
        assertEquals("Diplomacia rural", lines.getFirst());
        assertEquals("Renombra una azada de netherita a Tel Aviv 2027.",
            String.join(" ", lines.subList(1, lines.size() - 2)), "the objective is wrapped, never cut");
        assertEquals("Progreso: 0/1", lines.get(lines.size() - 2));
        assertEquals("Premio: $ 500", lines.getLast());
        var font = dev.linqfy.bigCasares.modules.tideframe.PixelFont.get();
        for (String line : lines.subList(1, lines.size() - 2)) {
            assertTrue(font.width(line) <= MissionPanel.TIP_WIDTH, "line too wide: " + line);
        }
        assertEquals(lines.size(), tip.colours().size());
        // It is drawable: no taller than the tallest tooltip the shader knows.
        dev.linqfy.bigCasares.modules.tideframe.ScreenArt.tooltip(lines, tip.colours());
    }

    @Test
    void aLongObjectiveIsWrappedWiderAndKeptWhole() {
        // About 340 characters: more than the seven lines that leave room for progress and reward.
        String text = "objetivo ".repeat(36) + "Tel Aviv 2027.";
        var long_ = new MissionDefinition("long", MissionScope.DAILY, "Larga", text, MissionType.RENAME_ITEM_TO_EXACT_NAME,
            1, 500.0, 1, true, Map.of());
        var tip = MissionPanel.tip(long_, MissionProgressSnapshot.fresh());
        List<String> lines = tip.lines();
        // Too long for the progress and reward lines: the objective takes them, and stays whole.
        assertEquals(text, String.join(" ", lines.subList(1, lines.size())));
        assertTrue(lines.size() <= dev.linqfy.bigCasares.modules.tideframe.ScreenArt.TOOLTIP_LINES);
        var art = dev.linqfy.bigCasares.modules.tideframe.ScreenArt.tooltip(lines, tip.colours());
        assertTrue(art.width() <= 228, "wider than the visible canvas: " + art.width());
    }

    /**
     * Codex's case: an objective longer than a tooltip can hold (the loader sets no limit). Its start is in the tooltip,
     * the last line says to click the row, and the click hands the whole mission to the chat writer.
     */
    @Test
    void anObjectiveTooLongForTheTooltipCanStillBeReadWhole() throws Exception {
        String text = "objetivo ".repeat(100) + "Tel Aviv 2027.";
        var huge = new MissionDefinition("huge", MissionScope.DAILY, "Enorme", text, MissionType.RENAME_ITEM_TO_EXACT_NAME,
            1, 500.0, 1, true, Map.of());
        var tip = MissionPanel.tip(huge, MissionProgressSnapshot.fresh());
        assertTrue(tip.cut());
        assertEquals(MissionPanel.READ_ALL, tip.lines().getLast());
        assertTrue(tip.lines().size() <= dev.linqfy.bigCasares.modules.tideframe.ScreenArt.TOOLTIP_LINES);
        assertTrue(dev.linqfy.bigCasares.modules.tideframe.ScreenArt.tooltip(tip.lines(), tip.colours()).width() <= 228);

        var shortOne = mission("short", Map.of());
        Map<String, MissionAssignment> daily = new LinkedHashMap<>();
        daily.put("huge", new MissionAssignment(huge, MissionProgressSnapshot.fresh()));
        daily.put("short", new MissionAssignment(shortOne, MissionProgressSnapshot.fresh()));
        var state = new MissionPlayerState(UUID.randomUUID(), Instant.EPOCH, Instant.EPOCH, Instant.EPOCH,
            daily, Map.of(), null);
        List<MissionDefinition> read = new ArrayList<>();
        var panel = MissionPanel.draw(MissionPanel.Page.of(state, MissionScope.DAILY, 0), 0, false, (scope, page) -> {},
            () -> {}, () -> {}, read::add);
        assertTrue(click(panel, 100, 60), "the long mission's row (y 53) is clickable");
        assertEquals(List.of(huge), read);
        assertFalse(click(panel, 100, 79), "a mission whose tooltip shows it all has no click");
        assertFalse(MissionPanel.tip(shortOne, MissionProgressSnapshot.fresh()).cut());
    }

    /** Clicks the panel's button at (x, y), if there is one. The button list is private to the tideframe package. */
    @SuppressWarnings("unchecked")
    private static boolean click(dev.linqfy.bigCasares.modules.tideframe.Panel panel, int x, int y) throws Exception {
        var field = dev.linqfy.bigCasares.modules.tideframe.Panel.class.getDeclaredField("buttons");
        field.setAccessible(true);
        for (Object button : (List<?>) field.get(panel)) {
            var boxOf = button.getClass().getDeclaredMethod("box");
            boxOf.setAccessible(true);
            Object box = boxOf.invoke(button);
            var contains = box.getClass().getDeclaredMethod("contains", int.class, int.class);
            contains.setAccessible(true);
            if ((boolean) contains.invoke(box, x, y)) {
                var action = button.getClass().getDeclaredMethod("action");
                action.setAccessible(true);
                ((java.util.function.Consumer<Boolean>) action.invoke(button)).accept(false);
                return true;
            }
        }
        return false;
    }

    @Test
    void anAbsurdRewardStillFitsTheCanvas() {
        var rich = new MissionDefinition("rich", MissionScope.DAILY, "Rica", "Corta.", MissionType.HOLD_EXACT_ITEM_COUNT,
            1, 1e35, 1, true, Map.of());
        var tip = MissionPanel.tip(rich, MissionProgressSnapshot.fresh());
        assertTrue(dev.linqfy.bigCasares.modules.tideframe.ScreenArt.tooltip(tip.lines(), tip.colours()).width() <= 228);
    }

    @Test
    void aTooltipNeverLeavesTheVisibleCanvas() {
        for (int row = 0; row < MissionPanel.ROWS; row++) {
            int y = 53 + 19 * row;
            for (int lines = 1; lines <= dev.linqfy.bigCasares.modules.tideframe.ScreenArt.TOOLTIP_LINES; lines++) {
                int height = lines * 10 + 6;
                int top = MissionPanel.tipY(y, height);
                assertTrue(top >= 8 && top + height <= 136, "row " + row + ", " + lines + " lines: " + top);
            }
        }
    }

    @Test
    void theTooltipFollowsTheMissionsStateAndSplitsAWordTooLongForALine() {
        var mission = mission("m", Map.of());
        assertEquals("Completada: cobrala con Cobrar todo",
            MissionPanel.tip(mission, new MissionProgressSnapshot(30, true, false)).lines().get(1));
        assertEquals("Reclamada", MissionPanel.tip(mission, new MissionProgressSnapshot(30, true, true)).lines().get(1));
        List<String> split = MissionPanel.wrap("a".repeat(120), MissionPanel.TIP_WIDTH);
        assertTrue(split.size() > 1);
        assertEquals("a".repeat(120), String.join("", split));
    }

    private MissionDefinition mission(String id, Map<String, Object> params) {
        return new MissionDefinition(id, MissionScope.DAILY, id, "", MissionType.HOLD_EXACT_ITEM_COUNT, 30, 150, 1, true, params);
    }
}
