package dev.linqfy.bigCasares.modules.relleno;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Las caras que aparecen al fumar el porro, en la fuente {@code relleno:caras}. Cada cara tiene {@link #WOBBLES}
 * cuadros ondulados que se van alternando, y cada cuadro está en {@link #PLACES} ubicaciones de la pantalla (grande
 * al medio, chica arriba, chica abajo). La fuente la genera el mismo script que las imágenes; el orden de las letras
 * es cara, cuadro, ubicación.
 */
final class RellenoCaras {

    static final int FACES = 4;
    static final int WOBBLES = 3;
    static final int PLACES = 3;
    static final int FIRST_GLYPH = 0xE200;
    /** Cada cuántos ticks cambia la imagen. */
    static final int TICKS_PER_FRAME = 4;
    /** Espacios de la fuente: uno negativo que pega las letras y cuatro positivos para correr las caras. */
    static final char NO_GAP = '';
    static final List<Character> SHIFTS = List.of('', '', '', '');
    /** Tintes que se multiplican sobre la imagen: verde, amarillo, violeta, blanco (sin tinte). */
    static final List<Integer> TINTS = List.of(0xB8F0A0, 0xE8F08A, 0xD0B0F0, 0xFFFFFF);

    private RellenoCaras() {
    }

    static char glyph(int face, int wobble, int place) {
        if (face < 0 || face >= FACES || wobble < 0 || wobble >= WOBBLES || place < 0 || place >= PLACES) {
            throw new IllegalArgumentException(face + "/" + wobble + "/" + place);
        }
        return (char) (FIRST_GLYPH + (face * WOBBLES + wobble) * PLACES + place);
    }

    /** El cuadro ondulado que toca en este tick: avanza solo, para que la cara parezca moverse. */
    static int wobbleAt(int tick) {
        return Math.floorMod(Math.max(0, tick) / TICKS_PER_FRAME, WOBBLES);
    }

    /**
     * Lo que se ve en este paso: una o dos caras distintas, en ubicaciones distintas, corridas a un costado al azar.
     * El título centra el texto, así que los espacios de adelante o de atrás mueven las caras.
     */
    static String frame(int tick, RandomGenerator random) {
        int wobble = wobbleAt(tick);
        int first = random.nextInt(FACES);
        StringBuilder text = new StringBuilder();
        appendShift(text, random);
        text.append(glyph(first, wobble, random.nextInt(PLACES)));
        if (random.nextInt(3) > 0) {
            int second = Math.floorMod(first + 1 + random.nextInt(FACES - 1), FACES);
            text.append(SHIFTS.get(random.nextInt(SHIFTS.size())));
            text.append(glyph(second, (wobble + 1) % WOBBLES, random.nextInt(PLACES)));
        }
        appendShift(text, random);
        return text.toString();
    }

    static int tintAt(int tick) {
        return TINTS.get(Math.floorMod(Math.max(0, tick) / (TICKS_PER_FRAME * 3), TINTS.size()));
    }

    private static void appendShift(StringBuilder text, RandomGenerator random) {
        int count = random.nextInt(3);
        for (int i = 0; i < count; i++) {
            text.append(SHIFTS.get(random.nextInt(SHIFTS.size())));
        }
    }
}
