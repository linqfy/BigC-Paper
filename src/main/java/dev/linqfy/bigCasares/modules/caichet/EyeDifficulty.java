package dev.linqfy.bigCasares.modules.caichet;

/**
 * Que tan dificil sale el Ojo segun el nivel de equipo (Toffy Complementaries) de quien lo invoco (sin Bukkit).
 * {@code progress} va de 0 (sin equipo: el ojo de siempre) a 1 (nivel maximo, 200 por defecto). Todo crece en forma
 * exponencial: cada tramo de nivel multiplica lo anterior en vez de sumar, asi que sube despacio al principio y fuerte
 * al final.
 */
record EyeDifficulty(double progress) {

    static final int BASE_HITS = 3;
    static final int MAX_HITS = 20;
    /** Parte de la vida maxima que saca el rayo sin equipo: 4 de 20, como siempre. */
    static final double BASE_BEAM_FRACTION = 0.2;
    /** Desde aca (nivel 200 de 200) el rayo mata de un golpe. */
    private static final double LETHAL_PROGRESS = 0.999;

    /** Como se ve la armadura que le va apareciendo, como a los Mutangos. */
    enum Armor {
        NONE("", null, 0),
        COPPER("cobre", "COPPER_CHESTPLATE", 0xC06A4A),
        IRON("hierro", "IRON_CHESTPLATE", 0xD8D8D8),
        DIAMOND("diamante", "DIAMOND_CHESTPLATE", 0x4AEDD9),
        NETHERITE("netherite", "NETHERITE_CHESTPLATE", 0x443A3B);

        final String title;
        final String material;
        /** El color de las motas que la muestran en Bedrock. */
        final int color;

        Armor(String title, String material, int color) {
            this.title = title;
            this.material = material;
            this.color = color;
        }
    }

    EyeDifficulty {
        progress = Double.isFinite(progress) ? Math.max(0, Math.min(1, progress)) : 0;
    }

    static EyeDifficulty of(double level, double maximum) {
        return new EyeDifficulty(maximum > 0 ? level / maximum : 0);
    }

    /** Golpes que aguanta: de 3 a 20. */
    int hits() {
        return (int) Math.round(exponential(BASE_HITS, MAX_HITS));
    }

    /** Cuanto da vueltas antes de atacar. */
    int hoverTicks() {
        return (int) Math.round(exponential(70, 20));
    }

    /** Aviso antes del rayo: se acorta, pero siempre queda tiempo para correrse. */
    int chargeTicks() {
        return (int) Math.round(exponential(24, 11));
    }

    /** Cuanto tarda la picada: mas corta es mas dificil pegarle. */
    int swoopTicks() {
        return (int) Math.round(exponential(70, 34));
    }

    /** Parte de la vida maxima que saca cada rayo, sin que la armadura la frene. */
    double beamFraction() {
        return exponential(BASE_BEAM_FRACTION, 1);
    }

    boolean lethal() {
        return progress >= LETHAL_PROGRESS;
    }

    /**
     * Daño magico del rayo. En el nivel maximo es tan alto que ni Proteccion, Resistencia IV o los corazones de
     * absorcion alcanzan (un totem si salva).
     */
    double beamDamage(double maxHealth, double absorption) {
        return lethal() ? (maxHealth + absorption) * 100 : maxHealth * beamFraction();
    }

    Armor armor() {
        Armor[] tiers = Armor.values();
        return tiers[Math.min(tiers.length - 1, (int) (progress * tiers.length))];
    }

    private double exponential(double from, double to) {
        return from * Math.pow(to / from, progress);
    }
}
