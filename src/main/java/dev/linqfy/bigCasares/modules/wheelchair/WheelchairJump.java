package dev.linqfy.bigCasares.modules.wheelchair;

/** Cuánto dura un salto, para que el backflip termine justo al tocar el piso. */
final class WheelchairJump {

    /** Duración de la animación "backflip" de los modelos, en ticks. */
    static final int ANIMATION_TICKS = 20;
    /** Un saltito no gira más rápido que esto: se vería como un parpadeo. */
    static final int MIN_FLIP_TICKS = 8;
    private static final int MAX_FLIP_TICKS = 100;
    private static final double GRAVITY = 0.08;
    private static final double DRAG = 0.98;

    private WheelchairJump() {
    }

    /** Ticks en el aire de un salto en terreno plano con esa velocidad vertical inicial. */
    static int airTicks(double velocity) {
        double height = 0.0;
        double speed = velocity;
        int ticks = 0;
        do {
            height += speed;
            speed = (speed - GRAVITY) * DRAG;
            ticks++;
        } while (height > 0.0 && ticks < MAX_FLIP_TICKS);
        return ticks;
    }

    /** Multiplicador de velocidad de la animación para un salto con esa fuerza. */
    static float animationSpeed(double jumpStrength) {
        int ticks = Math.max(MIN_FLIP_TICKS, airTicks(jumpStrength));
        return (float) ANIMATION_TICKS / ticks;
    }
}
