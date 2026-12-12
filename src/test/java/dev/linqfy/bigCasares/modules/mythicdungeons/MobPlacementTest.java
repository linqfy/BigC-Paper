package dev.linqfy.bigCasares.modules.mythicdungeons;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Donde entra un mob, con una grilla de bloques de mentira. */
class MobPlacementTest {

    /** Una sala cerrada: piso en y=0, aire de y=1 a y=height, paredes alrededor de [min..max] en x y z. */
    private static final class Room implements BlockGrid {
        private final int min;
        private final int max;
        private final int height;
        private final Set<List<Integer>> extra = new HashSet<>();

        Room(int min, int max, int height) {
            this.min = min;
            this.max = max;
            this.height = height;
        }

        Room block(int x, int y, int z) {
            extra.add(List.of(x, y, z));
            return this;
        }

        @Override
        public boolean solid(int x, int y, int z) {
            return y <= 0 || y > height || x < min || x > max || z < min || z > max || extra.contains(List.of(x, y, z));
        }
    }

    private final MythicMobCatalog catalog = MythicMobCatalog.defaults();

    @Test
    void aMobFitsOnlyWithFloorAndAirForItsWholeHitbox() {
        Room room = new Room(0, 4, 3);
        MobPlacement.Spot middle = new MobPlacement.Spot(2, 1, 2);
        assertTrue(MobPlacement.fits(room, middle, 0.6, 1.95));
        assertTrue(MobPlacement.fits(room, middle, 2.4, 3.0), "2.4 wide covers x 1..3, all air");
        assertFalse(MobPlacement.fits(room, middle, 2.4, 3.4), "4 blocks high hits the ceiling");
        assertFalse(MobPlacement.fits(room, new MobPlacement.Spot(0, 1, 2), 1.4, 1.0), "half of it in the wall");
        assertFalse(MobPlacement.fits(room, new MobPlacement.Spot(2, 2, 2), 0.6, 1.0), "no floor below");
        assertFalse(MobPlacement.fits(room.block(2, 2, 2), middle, 0.6, 1.95), "a block at head height");
    }

    @Test
    void theNearestFreeSpotIsUsedAndNothingWhenNoneFits() {
        Room corridor = new Room(0, 0, 2); // 1 wide, 2 high
        MobPlacement.Spot spawner = new MobPlacement.Spot(0, 1, 0);
        MobPlacement.Spot wall = new MobPlacement.Spot(3, 1, 0);
        assertEquals(Optional.of(spawner), MobPlacement.nearestFit(corridor, wall, spawner, 4, 1, 0.6, 1.95));
        assertTrue(MobPlacement.nearestFit(corridor, wall, spawner, 4, 1, 1.4, 0.9).isEmpty(), "a spider never fits");
        assertTrue(MobPlacement.nearestFit(corridor, wall, spawner, 4, 1, 0.6, 2.5).isEmpty(), "too tall");
    }

    @Test
    void aSmallRoomFallsBackToASmallerMobOfTheCulture() {
        // Egipcia: el sorteo con 0.0 da Ammit (elite, 1.56 de ancho), que no entra en un pasillo de 1
        Room tiny = new Room(0, 0, 2);
        MobPlacement.Spot spot = new MobPlacement.Spot(0, 1, 0);
        List<MythicMobType> egyptian = catalog.ofCulture(MythicCulture.EGYPTIAN);
        MobPlacement.Placement<MythicMobType> placed = MobPlacement.place(egyptian, 0.0, tiny, spot, spot, 4, 1, any -> true)
            .orElseThrow();
        assertEquals("mummy", placed.mob().id());
        assertEquals(spot, placed.spot());

        Room hall = new Room(-3, 3, 5);
        assertEquals("ammit", MobPlacement.place(egyptian, 0.0, hall, spot, spot, 4, 1, any -> true).orElseThrow().mob().id());
    }

    @Test
    void theAttemptLapsesWhenNothingFits() {
        Room crawlspace = new Room(0, 0, 0); // ni un bloque de aire
        MobPlacement.Spot spot = new MobPlacement.Spot(0, 1, 0);
        for (MythicCulture culture : MythicCulture.values()) {
            assertTrue(MobPlacement.place(catalog.ofCulture(culture), 0.5, crawlspace, spot, spot, 4, 1, any -> true).isEmpty(),
                culture.id());
        }
    }

    @Test
    void everyMobFitsTheDungeonCorridorsAndDoorways() {
        // pasillos de 5x5 por dentro y puertas de 3 de ancho por 4 de alto
        Room corridor = new Room(0, 4, 5);
        Room doorway = new Room(0, 2, 4);
        for (MythicMobType mob : catalog.all()) {
            assertTrue(MobPlacement.fits(corridor, new MobPlacement.Spot(2, 1, 2), mob.hitboxWidth(),
                mob.hitboxHeight()), mob.id());
            assertTrue(MobPlacement.fits(doorway, new MobPlacement.Spot(1, 1, 1), mob.hitboxWidth(),
                mob.hitboxHeight()), mob.id());
        }
    }

    /** Dos salas separadas por una pared en x=5 y una cueva abajo del piso (y=-3..-1). */
    private static final BlockGrid TWO_ROOMS_AND_A_CAVE = (x, y, z) -> {
        boolean cave = y >= -3 && y <= -1 && x >= -2 && x <= 12 && z >= -2 && z <= 12;
        boolean room = y >= 1 && y <= 3 && x >= 0 && x <= 10 && z >= 0 && z <= 10 && x != 5;
        return !(cave || room);
    };

    @Test
    void aSpawnerNeverPutsAMobBehindAWallOrUnderTheFloor() {
        // spawner pegado a la pared, en la sala de la izquierda; el lugar "preferido" esta del otro lado
        MobPlacement.Spot spawner = new MobPlacement.Spot(4, 1, 5);
        MobPlacement.Spot behindTheWall = new MobPlacement.Spot(6, 1, 5);
        MobPlacement.Spot found = MobPlacement.nearestFit(TWO_ROOMS_AND_A_CAVE, behindTheWall, spawner, 4, 1,
            0.6, 1.95).orElseThrow();
        assertTrue(found.x() < 5, "same room as the spawner: " + found);
        assertTrue(found.y() >= 1, "never in the cave under the floor: " + found);

        // un spawner en el piso (y=0 solido) con la cueva justo abajo: la cueva no se alcanza por el aire de la sala
        MobPlacement.Spot onTheFloor = new MobPlacement.Spot(2, 0, 2);
        for (int attempt = 0; attempt < 3; attempt++) {
            MobPlacement.Spot spot = MobPlacement.nearestFit(TWO_ROOMS_AND_A_CAVE, new MobPlacement.Spot(2, -1, 2),
                onTheFloor, 4, 1, 0.6, 1.95).orElseThrow();
            assertTrue(spot.y() >= 1, "above the floor: " + spot);
        }
    }

    @Test
    void onlyAllowedSpotsAreUsedAndTheRoomyOnesComeFirst() {
        Room room = new Room(0, 6, 3);
        MobPlacement.Spot corner = new MobPlacement.Spot(0, 1, 0);
        // pegado a la esquina entra justo; con medio bloque libre alrededor se elige otro lugar cercano
        MobPlacement.Spot chosen = MobPlacement.nearestFit(room, corner, corner, 4, 1, 0.9, 1.95).orElseThrow();
        assertTrue(MobPlacement.fits(room, chosen, 0.9 + MobPlacement.ROOM_MARGIN, 1.95), "roomy: " + chosen);
        assertNotEquals(corner, chosen);
        // fuera de la mazmorra (x >= 3 no permitido) no se usa aunque sea el mas cercano
        MobPlacement.Spot inside = MobPlacement.nearestFit(room, new MobPlacement.Spot(5, 1, 3),
            new MobPlacement.Spot(5, 1, 3), 4, 1, 0.6, 1.95, spot -> spot.x() < 3).orElseThrow();
        assertTrue(inside.x() < 3, "allowed only: " + inside);
        // si solo entra justo, se usa igual
        Room tight = new Room(0, 0, 2);
        assertEquals(Optional.of(new MobPlacement.Spot(0, 1, 0)), MobPlacement.nearestFit(tight,
            new MobPlacement.Spot(0, 1, 0), new MobPlacement.Spot(0, 1, 0), 4, 1, 0.6, 1.95));
    }
}
