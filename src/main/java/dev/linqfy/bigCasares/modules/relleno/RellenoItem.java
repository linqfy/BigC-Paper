package dev.linqfy.bigCasares.modules.relleno;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * Los objetos de relleno que pueden aparecer en los cofres de las estructuras. El id es estable: lo guarda cada
 * objeto, arma su item_model ({@code relleno:<id>}) y su icono de Bedrock ({@code bigcasares.relleno_<id>}).
 */
public enum RellenoItem {
    BOINA("boina", "Boina", Kind.WEARABLE),
    LABUBU("labubu", "Labubu", Kind.JUNK),
    MATCHA("matcha", "Matcha", Kind.DRINK),
    LIBRO_FEMINISTA("libro_feminista", "Libro de Literatura Feminista", Kind.READ),
    CIGARRILLO("cigarrillo", "Cigarrillo", Kind.JUNK),
    PORRO("porro", "Porro", Kind.SMOKE),
    ANTEOJOS("anteojos", "Anteojos", Kind.WEARABLE),
    TECLADO("teclado", "Teclado", Kind.JUNK),
    MOUSE("mouse", "Mouse", Kind.JUNK),
    FUSTA("fusta", "Fusta", Kind.JUNK),
    GORRA("gorra", "Gorra", Kind.WEARABLE),
    GORRO_JUDIO("gorro_judio", "Gorro Judío con Trenzas Judías", Kind.WEARABLE),
    MATE("mate", "Mate", Kind.DRINK),
    TERMO("termo", "Termo", Kind.JUNK),
    BOMBILLA("bombilla", "Bombilla", Kind.JUNK),
    ALFAJOR("alfajor", "Alfajor", Kind.FOOD),
    FERNET("fernet", "Fernet", Kind.DRINK),
    MANAOS("manaos", "Manaos", Kind.DRINK),
    BIZCOCHITOS("bizcochitos", "Bizcochitos", Kind.FOOD),
    MEDIALUNAS("medialunas", "Medialunas", Kind.FOOD),
    MILANESA("milanesa", "Milanesa", Kind.FOOD),
    CHORIZO("chorizo", "Chorizo", Kind.FOOD),
    CHORIPAN("choripan", "Choripán", Kind.FOOD),
    FACTURAS("facturas", "Facturas", Kind.FOOD),
    YERBA("yerba", "Yerba", Kind.JUNK),
    BOLSA_CONSORCIO("bolsa_consorcio", "Bolsa de Consorcio", Kind.JUNK);

    /** Qué hace el objeto. */
    public enum Kind {
        /** Va en la cabeza y protege menos que un casco de cuero. */
        WEARABLE,
        /** Se come y llena lo mismo que una manzana. */
        FOOD,
        /** Se toma y no hace nada. */
        DRINK,
        /** Se fuma: náuseas y caras en la pantalla (ver {@link RellenoViaje}). */
        SMOKE,
        /** Se lee: cada click derecho tira una frase (ver {@link RellenoLibro}). */
        READ,
        /** No hace nada. */
        JUNK
    }

    public static final String NAMESPACE = "relleno";

    private final String id;
    private final String displayName;
    private final Kind kind;

    RellenoItem(String id, String displayName, Kind kind) {
        this.id = id;
        this.displayName = displayName;
        this.kind = kind;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public Kind kind() {
        return kind;
    }

    /** El item_model de Java que lleva el objeto. */
    public String itemModel() {
        return NAMESPACE + ":" + id;
    }

    /** La clave del icono en el pack Bedrock, generada desde la entrada {@code relleno-<id>} del registro. */
    public String bedrockIcon() {
        return "bigcasares.relleno_" + id;
    }

    /** Los que no hacen nada llevan la descripción de relleno. */
    public boolean doesNothing() {
        return kind == Kind.JUNK || kind == Kind.DRINK;
    }

    public static Optional<RellenoItem> byId(String id) {
        if (id == null) {
            return Optional.empty();
        }
        String wanted = id.trim().toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(item -> item.id.equals(wanted)).findFirst();
    }
}
