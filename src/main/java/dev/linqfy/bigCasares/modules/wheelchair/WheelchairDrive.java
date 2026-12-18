package dev.linqfy.bigCasares.modules.wheelchair;

import org.bukkit.util.Vector;

/** Cómo responde la silla a las teclas: acelera y frena de a poco, como algo con ruedas. */
final class WheelchairDrive {

    private static final double TICKS_PER_SECOND = 20.0;
    private static final double GROUND_GRIP = 0.18;
    /** En el aire casi no se corrige: el salto sigue para donde iba. */
    private static final double AIR_GRIP = 0.05;
    private static final double REVERSE = 0.4;

    private WheelchairDrive() {
    }

    /**
     * Velocidad horizontal del próximo tick, en bloques por tick. No toca la vertical.
     *
     * @param yaw      hacia dónde mira el que maneja
     * @param forward  1 adelante, -1 atrás, 0 nada
     * @param left     1 izquierda, -1 derecha, 0 nada
     * @param topSpeed velocidad máxima en bloques por segundo
     */
    static Vector steer(Vector velocity, float yaw, int forward, int left, double topSpeed, boolean onGround) {
        double angle = Math.toRadians(yaw);
        Vector wanted = new Vector(
            -Math.sin(angle) * forward + Math.cos(angle) * left,
            0.0,
            Math.cos(angle) * forward + Math.sin(angle) * left);
        if (forward != 0 || left != 0) {
            wanted.normalize().multiply(topSpeed / TICKS_PER_SECOND * (forward < 0 ? REVERSE : 1.0));
        }
        double grip = onGround ? GROUND_GRIP : AIR_GRIP;
        return new Vector(
            velocity.getX() + (wanted.getX() - velocity.getX()) * grip,
            velocity.getY(),
            velocity.getZ() + (wanted.getZ() - velocity.getZ()) * grip);
    }
}
