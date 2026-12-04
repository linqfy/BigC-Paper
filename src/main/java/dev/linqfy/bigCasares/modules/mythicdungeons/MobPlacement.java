package dev.linqfy.bigCasares.modules.mythicdungeons;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * Donde puede aparecer (o reaparecer) un mob mitico sin quedar adentro de una pared (sin servidor). Un lugar es el
 * bloque de los pies: el mob queda centrado en el, toda su hitbox (ancho por alto) tiene que caer en aire y el bloque
 * de abajo tiene que ser piso. Ademas el lugar tiene que poder alcanzarse por el aire desde donde empieza la busqueda
 * (no del otro lado de una pared, ni abajo del piso), y se prefieren los que dejan medio bloque libre alrededor de la
 * hitbox para que el mob no quede encajado en una esquina.
 */
public final class MobPlacement {

    private static final double EDGE = 1.0E-6;

    /** Medio bloque libre de cada lado de la hitbox: un lugar asi se prefiere a uno justo. */
    static final double ROOM_MARGIN = 1.0;
    private static final int[][] STEPS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /** El bloque de los pies de un lugar. */
    public record Spot(int x, int y, int z) {
    }

    /** El mob elegido y donde va. */
    public record Placement<T>(T mob, Spot spot) {
    }

    private MobPlacement() {
    }

    /** Si una hitbox de {@code width} x {@code height} centrada en el bloque entra ahi parada sobre piso. */
    public static boolean fits(BlockGrid grid, Spot spot, double width, double height) {
        if (!grid.solid(spot.x(), spot.y() - 1, spot.z())) {
            return false;
        }
        double half = width / 2.0;
        int minX = (int) Math.floor(spot.x() + 0.5 - half);
        int maxX = (int) Math.floor(spot.x() + 0.5 + half - EDGE);
        int minZ = (int) Math.floor(spot.z() + 0.5 - half);
        int maxZ = (int) Math.floor(spot.z() + 0.5 + half - EDGE);
        int top = spot.y() + Math.max(1, (int) Math.ceil(height - EDGE)) - 1;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = spot.y(); y <= top; y++) {
                    if (grid.solid(x, y, z)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * El lugar mas cercano a {@code preferred} donde entra la hitbox, buscando en la caja de {@code range} bloques
     * horizontales y {@code vertical} verticales alrededor de {@code center}.
     */
    public static Optional<Spot> nearestFit(BlockGrid grid, Spot preferred, Spot center, int range, int vertical,
                                            double width, double height) {
        return nearestFit(grid, preferred, center, range, vertical, width, height, spot -> true);
    }

    /**
     * Igual, pero solo en lugares {@code allowed} (por ejemplo, adentro de una pieza de la mazmorra) y alcanzables por
     * el aire desde {@code center} o desde los bloques libres que lo tocan (el spawner es solido). Primero los que
     * dejan margen alrededor ({@link #ROOM_MARGIN}), cada grupo del mas cercano al mas lejano.
     */
    public static Optional<Spot> nearestFit(BlockGrid grid, Spot preferred, Spot center, int range, int vertical,
                                            double width, double height, Predicate<Spot> allowed) {
        Set<Spot> reachable = reachable(grid, center, range, vertical);
        List<Spot> candidates = new ArrayList<>();
        for (int dx = -range; dx <= range; dx++) {
            for (int dz = -range; dz <= range; dz++) {
                for (int dy = -vertical; dy <= vertical; dy++) {
                    Spot spot = new Spot(center.x() + dx, center.y() + dy, center.z() + dz);
                    if (reachable.contains(spot) && allowed.test(spot)) {
                        candidates.add(spot);
                    }
                }
            }
        }
        candidates.sort(Comparator.comparingDouble((Spot spot) -> distanceSquared(spot, preferred))
            .thenComparingInt(Spot::y).thenComparingInt(Spot::x).thenComparingInt(Spot::z));
        for (Spot spot : candidates) {
            if (fits(grid, spot, width + ROOM_MARGIN, height)) {
                return Optional.of(spot);
            }
        }
        for (Spot spot : candidates) {
            if (fits(grid, spot, width, height)) {
                return Optional.of(spot);
            }
        }
        return Optional.empty();
    }

    /**
     * Los bloques libres de la caja de busqueda (un bloque mas de margen) a los que se llega por el aire, en las seis
     * direcciones, desde {@code center} si esta libre y desde los libres que lo tocan.
     */
    static Set<Spot> reachable(BlockGrid grid, Spot center, int range, int vertical) {
        int minX = center.x() - range - 1;
        int maxX = center.x() + range + 1;
        int minY = center.y() - vertical - 1;
        int maxY = center.y() + vertical + 1;
        int minZ = center.z() - range - 1;
        int maxZ = center.z() + range + 1;
        Set<Spot> seen = new HashSet<>();
        ArrayDeque<Spot> queue = new ArrayDeque<>();
        // solo desde el centro (el spawner o el lugar del spawn): el preferido de un spawner vanilla puede caer del
        // otro lado de una pared
        List<Spot> seeds = new ArrayList<>();
        seeds.add(center);
        for (int[] step : STEPS) {
            seeds.add(new Spot(center.x() + step[0], center.y() + step[1], center.z() + step[2]));
        }
        for (Spot seed : seeds) {
            if (inBox(seed, minX, maxX, minY, maxY, minZ, maxZ) && !grid.solid(seed.x(), seed.y(), seed.z())
                && seen.add(seed)) {
                queue.add(seed);
            }
        }
        while (!queue.isEmpty()) {
            Spot at = queue.poll();
            for (int[] step : STEPS) {
                Spot next = new Spot(at.x() + step[0], at.y() + step[1], at.z() + step[2]);
                if (inBox(next, minX, maxX, minY, maxY, minZ, maxZ) && !seen.contains(next)
                    && !grid.solid(next.x(), next.y(), next.z())) {
                    seen.add(next);
                    queue.add(next);
                }
            }
        }
        return seen;
    }

    private static boolean inBox(Spot spot, int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        return spot.x() >= minX && spot.x() <= maxX && spot.y() >= minY && spot.y() <= maxY
            && spot.z() >= minZ && spot.z() <= maxZ;
    }

    /**
     * El mob que nace de un spawner: primero el del sorteo con pesos ({@code roll} uniforme en [0, 1)); si no entra
     * en ningun lugar del alcance, los demas del grupo de mas chico a mas grande. Vacio si ninguno entra: ese intento
     * del spawner se pierde en vez de meter un mob en la pared.
     */
    public static Optional<Placement<MythicMobType>> place(List<MythicMobType> pool, double roll, BlockGrid grid,
                                                           Spot preferred, Spot center, int range, int vertical,
                                                           Predicate<Spot> allowed) {
        return place(pool, MythicMobType::weight, MythicMobType::hitboxWidth, MythicMobType::hitboxHeight, roll,
            grid, preferred, center, range, vertical, allowed);
    }

    static <T> Optional<Placement<T>> place(List<T> pool, ToDoubleFunction<T> weight, ToDoubleFunction<T> width,
                                            ToDoubleFunction<T> height, double roll, BlockGrid grid, Spot preferred,
                                            Spot center, int range, int vertical, Predicate<Spot> allowed) {
        Optional<T> first = WeightedPicker.pick(pool, weight, roll);
        if (first.isEmpty()) {
            return Optional.empty();
        }
        List<T> order = new ArrayList<>();
        order.add(first.get());
        pool.stream()
            .filter(candidate -> candidate != first.get() && weight.applyAsDouble(candidate) > 0.0)
            .sorted(Comparator.comparingDouble((T candidate) -> width.applyAsDouble(candidate)
                * width.applyAsDouble(candidate) * height.applyAsDouble(candidate)))
            .forEach(order::add);
        for (T candidate : order) {
            Optional<Spot> spot = nearestFit(grid, preferred, center, range, vertical,
                width.applyAsDouble(candidate), height.applyAsDouble(candidate), allowed);
            if (spot.isPresent()) {
                return Optional.of(new Placement<>(candidate, spot.get()));
            }
        }
        return Optional.empty();
    }

    private static double distanceSquared(Spot a, Spot b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }
}
