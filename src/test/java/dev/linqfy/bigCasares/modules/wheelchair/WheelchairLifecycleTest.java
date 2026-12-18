package dev.linqfy.bigCasares.modules.wheelchair;

import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El ciclo de vida de las sillas con fakes del servidor: colocar, manejar, romper, descargar y apagar. */
class WheelchairLifecycleTest {

    private static final NamespacedKey CHAIR_KEY = new NamespacedKey("bigcasares", "wheelchair");
    private static final NamespacedKey CUSTOM_KEY = new NamespacedKey("bigcasares", "custom_entity");

    private final List<String> log = new ArrayList<>();
    private final FakeModels models = new FakeModels(log);
    private final FakePlatform platform = new FakePlatform(log);
    private final List<LogRecord> warnings = new ArrayList<>();
    private final FakeWorld world = new FakeWorld(log);
    private final WheelchairRuntime runtime = new WheelchairRuntime(CHAIR_KEY, CUSTOM_KEY, stack -> false,
        () -> null, new WheelchairSettings(18.0, 0.8), models, platform, logger());

    // ------------------------------------------------------------------ colocar

    @Test
    void placingAsksTheProtectionsAndMarksTheChairForTheOtherModules() {
        assertTrue(runtime.place(world.at(), player("Ana"), null, BlockFace.UP, EquipmentSlot.HAND));
        FakeChair chair = world.spawned.getFirst();
        assertTrue(runtime.isChair(chair.entity));
        assertEquals("wheelchair", chair.data.get(CUSTOM_KEY), "mob scaling and blood moon skip it");
        assertEquals(List.of("dress", "allowPlacement", "placed"), log);
        assertTrue(chair.valid);
    }

    @Test
    void aRefusedPlacementTakesTheChairBackAndKeepsTheItem() {
        platform.allow = false;
        assertFalse(runtime.place(world.at(), player("Ana"), null, BlockFace.UP, EquipmentSlot.HAND));
        assertFalse(world.spawned.getFirst().valid, "the chair the protection refused is gone");
        assertFalse(log.contains("placed"));
    }

    @Test
    void noRoomIsToldToThePlayerAndSpawnsNothing() {
        platform.blocked = true;
        assertFalse(runtime.place(world.at(), player("Ana"), null, BlockFace.UP, EquipmentSlot.HAND));
        assertTrue(world.spawned.isEmpty());
        assertEquals(List.of("noRoom"), log);
    }

    // ------------------------------------------------------------------ romper y descargar

    @Test
    void breakingClosesTheModelBeforeRemovingTheChairAndDropsTheItem() {
        FakeChair chair = world.chair();
        runtime.hit(chair.entity, 7.0, false);
        assertEquals(List.of("detach", "remove", "broke", "drop"), log);
    }

    @Test
    void creativeBreaksAtOnceWithoutADrop() {
        FakeChair chair = world.chair();
        runtime.hit(chair.entity, 0.5, true);
        assertEquals(List.of("detach", "remove", "broke"), log);
    }

    @Test
    void aSoftHitOnlyShakesIt() {
        FakeChair chair = world.chair();
        runtime.hit(chair.entity, 1.0, false);
        assertEquals(List.of("hurt-model", "hurt"), log);
        assertTrue(chair.valid);
    }

    @Test
    void aChairLeavingTheWorldLetsGoOfItsModelAndItsRider() {
        FakeChair chair = world.chair();
        Player rider = player("Ana");
        runtime.mount(chair.entity, rider);
        assertEquals(1, runtime.drivenChairs());
        runtime.forget(chair.entity);
        assertEquals(0, runtime.drivenChairs());
        assertTrue(log.contains("detach"), "unload and dimension change close the BetterModel tracker");
    }

    // ------------------------------------------------------------------ manejar

    @Test
    void oneBrokenChairDoesNotStopTheOthersAndIsReportedOnce() {
        FakeChair broken = world.chair();
        FakeChair fine = world.chair();
        runtime.mount(broken.entity, fake(Player.class, Map.of(
            "getCurrentInput", args -> {
                throw new IllegalArgumentException("x not finite");
            },
            "getName", args -> "Roto")));
        runtime.mount(fine.entity, player("Ana"));

        runtime.tick();
        runtime.tick();

        assertEquals(2, fine.velocities.size(), "the healthy chair moved on both ticks");
        assertEquals(1, warnings.size(), "the failing chair is logged only once");
        assertEquals(2, models.ticks);
    }

    @Test
    void notANumberInTheConfigFallsBackToTheDefaults() {
        org.bukkit.configuration.file.YamlConfiguration config = new org.bukkit.configuration.file.YamlConfiguration();
        config.set("wheelchair.speed", Double.NaN);
        config.set("wheelchair.jump-strength", Double.POSITIVE_INFINITY);
        assertEquals(new WheelchairSettings(WheelchairSettings.DEFAULT_SPEED, WheelchairSettings.DEFAULT_JUMP_STRENGTH),
            WheelchairSettings.load(config));
    }

    // ------------------------------------------------------------------ apagar

    @Test
    void shutdownPutsRidersBackAndClosesEveryLoadedChair() {
        FakeChair chair = world.chair();
        platform.worlds = List.of(world.world);
        runtime.mount(chair.entity, player("Ana"));
        runtime.shutdown();
        assertEquals(List.of("restoreRiders", "detach"), log);
        assertEquals(0, runtime.drivenChairs());
    }

    // ------------------------------------------------------------------ el giro

    @Test
    void anOldAnimationCallbackDoesNotEndTheNextFlip() {
        Flips<String> flips = new Flips<>();
        UUID rider = UUID.randomUUID();
        assertNull(flips.start(rider, "first", 30));
        assertEquals("first", flips.start(rider, "second", 60));
        assertFalse(flips.finish(rider, "first"), "the first flip's late callback");
        assertSame("second", flips.get(rider));
        assertTrue(flips.finish(rider, "second"));
        assertTrue(flips.riders().isEmpty());
    }

    @Test
    void aFlipWhoseCallbackNeverCameEndsAtItsDeadline() {
        Flips<String> flips = new Flips<>();
        UUID rider = UUID.randomUUID();
        flips.start(rider, "flip", 40);
        assertTrue(flips.expire(40).isEmpty());
        assertEquals(List.of("flip"), flips.expire(41));
        assertTrue(flips.riders().isEmpty());
    }

    @Test
    void theTeamGoesBackOnAfterTheFlipAndTheRecordIsCleared() {
        FakeBoard board = new FakeBoard();
        FakeTeam team = board.team("bc_danger_gray", "Ana", "Beto");
        Set<String> ledger = new HashSet<>();
        FlipGhosts ghosts = new FlipGhosts(() -> board.scoreboard, List::of, ledger(ledger));

        ghosts.update(List.of("Ana"));
        assertFalse(team.seeInvisibles);
        assertEquals(Set.of("bc_danger_gray"), ledger, "written down in case the server dies mid-flip");

        ghosts.update(List.of("Ana"));
        assertEquals(1, team.changes, "nothing is rewritten while the flip lasts");

        ghosts.update(List.of());
        assertTrue(team.seeInvisibles);
        assertTrue(ledger.isEmpty());
        assertEquals(0, ghosts.hiddenTeams());
    }

    @Test
    void aTeamLeftOffByACrashIsTurnedBackOnAtStartup() {
        FakeBoard board = new FakeBoard();
        FakeTeam team = board.team("bc_danger_gray", "Ana");
        team.seeInvisibles = false;
        Set<String> ledger = new HashSet<>(Set.of("bc_danger_gray", "deleted_meanwhile"));
        new FlipGhosts(() -> board.scoreboard, List::of, ledger(ledger)).recover();
        assertTrue(team.seeInvisibles);
        assertTrue(ledger.isEmpty());
    }

    @Test
    void recoveringDuringAFlipLeavesThatFlipAlone() {
        FakeBoard board = new FakeBoard();
        FakeTeam flipping = board.team("bc_danger_gray", "Ana");
        Set<String> ledger = new HashSet<>();
        FlipGhosts ghosts = new FlipGhosts(() -> board.scoreboard, List::of, ledger(ledger));
        ghosts.update(List.of("Ana"));
        ghosts.recover();
        assertFalse(flipping.seeInvisibles, "the late startup recovery does not cut a flip in progress");
        assertEquals(Set.of("bc_danger_gray"), ledger);
        ghosts.update(List.of());
        assertTrue(flipping.seeInvisibles);
    }

    @Test
    void aTeamThatAlreadyHidItsInvisiblesIsLeftAlone() {
        FakeBoard board = new FakeBoard();
        FakeTeam team = board.team("stealth", "Ana");
        team.seeInvisibles = false;
        Set<String> ledger = new HashSet<>();
        FlipGhosts ghosts = new FlipGhosts(() -> board.scoreboard, List::of, ledger(ledger));
        ghosts.update(List.of("Ana"));
        ghosts.update(List.of());
        assertFalse(team.seeInvisibles, "it was off before the flip, so it stays off");
        assertEquals(0, team.changes);
        assertTrue(ledger.isEmpty());
    }

    @Test
    void aPersonalScoreboardIsRestoredButNotWrittenDown() {
        FakeBoard main = new FakeBoard();
        FakeBoard personal = new FakeBoard();
        FakeTeam team = personal.team("sidebar", "Ana");
        Set<String> ledger = new HashSet<>();
        FlipGhosts ghosts = new FlipGhosts(() -> main.scoreboard, () -> List.of(personal.scoreboard), ledger(ledger));
        ghosts.update(List.of("Ana"));
        assertFalse(team.seeInvisibles);
        assertTrue(ledger.isEmpty(), "only the main scoreboard is saved with the world");
        ghosts.update(List.of());
        assertTrue(team.seeInvisibles);
    }

    // ------------------------------------------------------------------ skins

    @Test
    void aSkinIsRequestedOnceWhileItLoads() {
        SkinRequests requests = new SkinRequests();
        UUID player = UUID.randomUUID();
        UUID skin = UUID.randomUUID();
        AtomicInteger fetches = new AtomicInteger();
        CompletableFuture<Boolean> loading = new CompletableFuture<>();
        for (int jump = 0; jump < 5; jump++) {
            assertFalse(requests.ready(player, skin, () -> {
                fetches.incrementAndGet();
                return loading;
            }, jump * 1_000L));
        }
        loading.complete(true);
        assertTrue(requests.ready(player, skin, () -> loading, 6_000L));
        assertEquals(1, fetches.get());
    }

    @Test
    void aFailedSkinWaitsBeforeAskingAgain() {
        SkinRequests requests = new SkinRequests();
        UUID player = UUID.randomUUID();
        UUID skin = UUID.randomUUID();
        AtomicInteger fetches = new AtomicInteger();
        Function<Boolean, java.util.function.Supplier<CompletableFuture<Boolean>>> fetch = ok -> () -> {
            fetches.incrementAndGet();
            return ok ? CompletableFuture.completedFuture(true) : CompletableFuture.failedFuture(new Exception("offline"));
        };
        assertFalse(requests.ready(player, skin, fetch.apply(false), 0L));
        assertFalse(requests.ready(player, skin, fetch.apply(false), SkinRequests.RETRY_AFTER_MILLIS - 1));
        assertEquals(1, fetches.get(), "no request per jump while the texture server is down");
        assertTrue(requests.ready(player, skin, fetch.apply(true), SkinRequests.RETRY_AFTER_MILLIS));
        assertEquals(2, fetches.get());
    }

    @Test
    void aNewSkinIsAskedForAndLeavingForgetsTheRequest() {
        SkinRequests requests = new SkinRequests();
        UUID player = UUID.randomUUID();
        assertTrue(requests.ready(player, UUID.randomUUID(), () -> CompletableFuture.completedFuture(true), 0L));
        assertFalse(requests.ready(player, UUID.randomUUID(), CompletableFuture::new, 1L), "changed skin");
        requests.forget(player);
        assertEquals(0, requests.pending());
    }

    // ================================================================== fakes

    private Logger logger() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                warnings.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }

    private static FlipGhosts.Ledger ledger(Set<String> stored) {
        return new FlipGhosts.Ledger() {
            @Override
            public Set<String> load() {
                return Set.copyOf(stored);
            }

            @Override
            public void save(Set<String> teams) {
                stored.clear();
                stored.addAll(teams);
            }
        };
    }

    private static Player player(String name) {
        UUID id = UUID.randomUUID();
        Input still = fake(Input.class, Map.of());
        return fake(Player.class, Map.of("getCurrentInput", args -> still, "getName", args -> name,
            "getUniqueId", args -> id, "getLocation", args -> new Location(null, 0.0, 64.0, 0.0, -90.0F, 0.0F)));
    }

    /** Un fake de una interfaz: responde lo que se le da y, lo demás, con el valor por defecto del tipo. */
    @SuppressWarnings("unchecked")
    static <T> T fake(Class<T> type, Map<String, Function<Object[], Object>> answers) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            Object[] given = args == null ? new Object[0] : args;
            return switch (method.getName()) {
                case "equals" -> proxy == given[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "toString" -> type.getSimpleName();
                default -> {
                    Function<Object[], Object> answer = answers.get(method.getName());
                    yield answer != null ? answer.apply(given) : zero(method.getReturnType());
                }
            };
        });
    }

    private static Object zero(Class<?> type) {
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class || type == short.class || type == byte.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == double.class) {
            return 0.0;
        }
        if (type == float.class) {
            return 0.0F;
        }
        if (type == List.class) {
            return List.of();
        }
        return null;
    }

    private static final class FakeModels implements ChairModels {
        private final List<String> log;
        int ticks;

        FakeModels(List<String> log) {
            this.log = log;
        }

        @Override
        public void attach(Entity chair) {
        }

        @Override
        public void detach(Entity chair) {
            log.add("detach");
        }

        @Override
        public void hurt(Entity chair) {
            log.add("hurt-model");
        }

        @Override
        public void backflip(Entity chair, Player rider, float speed, long now) {
            log.add("backflip");
        }

        @Override
        public void seated(Player rider) {
        }

        @Override
        public void restoreRider(UUID rider) {
            log.add("restoreRider");
        }

        @Override
        public void left(UUID rider) {
        }

        @Override
        public void restoreRiders() {
            log.add("restoreRiders");
        }

        @Override
        public void tick(long now) {
            ticks++;
        }
    }

    private static final class FakePlatform implements WheelchairPlatform {
        private final List<String> log;
        boolean allow = true;
        boolean blocked;
        List<World> worlds = List.of();

        FakePlatform(List<String> log) {
            this.log = log;
        }

        @Override
        public long currentTick() {
            return 100L;
        }

        @Override
        public List<World> worlds() {
            return worlds;
        }

        @Override
        public boolean allowPlacement(Entity chair, Player player, Block against, BlockFace face, EquipmentSlot hand) {
            log.add("allowPlacement");
            return allow;
        }

        @Override
        public void dress(LivingEntity chair) {
            log.add("dress");
        }

        @Override
        public boolean isClear(World world, org.bukkit.util.BoundingBox body) {
            return !blocked;
        }

        @Override
        public void face(LivingEntity chair, float yaw) {
        }

        @Override
        public void placed(Location at) {
            log.add("placed");
        }

        @Override
        public void hurt(Location at) {
            log.add("hurt");
        }

        @Override
        public void broke(Location at) {
            log.add("broke");
        }

        @Override
        public void jumped(Location at) {
            log.add("jumped");
        }

        @Override
        public void noRoom(Player player) {
            log.add("noRoom");
        }
    }

    private final class FakeChair {
        final Map<NamespacedKey, Object> data = new HashMap<>();
        final List<Vector> velocities = new ArrayList<>();
        final List<Entity> passengers = new ArrayList<>();
        final UUID id = UUID.randomUUID();
        boolean valid = true;
        final Pig entity;

        FakeChair(World world) {
            PersistentDataContainer container = fake(PersistentDataContainer.class, Map.of(
                "set", args -> data.put((NamespacedKey) args[0], args[2]),
                "has", args -> data.containsKey((NamespacedKey) args[0]),
                "get", args -> data.get((NamespacedKey) args[0])));
            Map<String, Function<Object[], Object>> answers = new HashMap<>();
            answers.put("getPersistentDataContainer", args -> container);
            answers.put("isValid", args -> valid);
            answers.put("remove", args -> {
                valid = false;
                log.add("remove");
                return null;
            });
            answers.put("getUniqueId", args -> id);
            answers.put("getWorld", args -> world);
            answers.put("getLocation", args -> new Location(world, 0.5, 64.0, 0.5));
            answers.put("getVelocity", args -> new Vector());
            answers.put("isOnGround", args -> true);
            answers.put("setVelocity", args -> velocities.add((Vector) args[0]));
            answers.put("getPassengers", args -> List.copyOf(passengers));
            answers.put("isEmpty", args -> passengers.isEmpty());
            answers.put("addPassenger", args -> passengers.add((Entity) args[0]));
            answers.put("eject", args -> {
                boolean had = !passengers.isEmpty();
                passengers.clear();
                return had;
            });
            entity = fake(Pig.class, answers);
        }
    }

    private final class FakeWorld {
        private final List<String> log;
        final List<FakeChair> spawned = new ArrayList<>();
        /** No es final: las respuestas del fake la usan y se asigna después de armarlas. */
        World world;

        FakeWorld(List<String> log) {
            this.log = log;
            Map<String, Function<Object[], Object>> answers = new HashMap<>();
            answers.put("getNearbyEntities", args -> List.of());
            answers.put("spawn", args -> {
                FakeChair chair = new FakeChair(FakeWorld.this.world);
                spawned.add(chair);
                @SuppressWarnings("unchecked")
                Consumer<Pig> setUp = (Consumer<Pig>) args[2];
                setUp.accept(chair.entity);
                return chair.entity;
            });
            answers.put("dropItemNaturally", args -> {
                log.add("drop");
                return null;
            });
            answers.put("getEntitiesByClass", args -> spawned.stream().filter(chair -> chair.valid)
                .map(chair -> (Pig) chair.entity).toList());
            world = fake(World.class, answers);
        }

        Location at() {
            return new Location(world, 0.5, 64.0, 0.5);
        }

        /** Una silla ya colocada, sin anotar lo que pasó al colocarla. */
        FakeChair chair() {
            runtime.place(at(), player("Colocador"), null, BlockFace.UP, EquipmentSlot.HAND);
            log.clear();
            return spawned.getLast();
        }
    }

    private static final class FakeTeam {
        boolean seeInvisibles = true;
        int changes;
        final Set<String> entries = new HashSet<>();
        Team team;
    }

    private static final class FakeBoard {
        final Map<String, FakeTeam> teams = new HashMap<>();
        final Scoreboard scoreboard = fake(Scoreboard.class, Map.of(
            "getTeam", args -> {
                FakeTeam team = teams.get((String) args[0]);
                return team == null ? null : team.team;
            },
            "getEntryTeam", args -> teams.values().stream().filter(team -> team.entries.contains((String) args[0]))
                .map(team -> team.team).findFirst().orElse(null)));

        FakeTeam team(String name, String... members) {
            FakeTeam team = new FakeTeam();
            team.entries.addAll(List.of(members));
            team.team = fake(Team.class, Map.of(
                "getName", args -> name,
                "canSeeFriendlyInvisibles", args -> team.seeInvisibles,
                "setCanSeeFriendlyInvisibles", args -> {
                    team.seeInvisibles = (Boolean) args[0];
                    team.changes++;
                    return null;
                }));
            teams.put(name, team);
            return team;
        }
    }
}
