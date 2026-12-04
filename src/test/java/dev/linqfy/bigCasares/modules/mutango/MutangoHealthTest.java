package dev.linqfy.bigCasares.modules.mutango;

import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Cow;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Runs the health setter that the spawns of Lef, Lihuen, Lican and Neguechen use on a fake cow, and reads back the
 * maximum and current health it leaves. The lookup of the maximum-health attribute needs the server's registries,
 * so the test hands the setter the cow's attribute directly.
 */
class MutangoHealthTest {

    @Test
    void theFirstFightHasOneHundredFiftyHealthInTotal() {
        MutangoDifficulty first = new MutangoDifficulty(0);
        FakeCow trioMember = new FakeCow();
        FakeCow neguechen = new FakeCow();

        MutangoFights.setHealth(trioMember.cow(), trioMember.attribute(), MutangoFights.trioHealth(first));
        MutangoFights.setHealth(neguechen.cow(), neguechen.attribute(), MutangoPhaseThree.neguechenHealth(first));

        assertEquals(50.0 / 3.0, trioMember.maxHealth, 1e-9);
        assertEquals(trioMember.maxHealth, trioMember.health, 1e-9, "aparece con la vida llena");
        assertEquals(50.0, neguechen.maxHealth, 1e-9);
        assertEquals(50.0, neguechen.health, 1e-9);
        // los tres en la fase 1, los mismos tres curados en la fase 2 y Neguechen en la fase 3
        assertEquals(150.0, 3 * trioMember.maxHealth * 2 + neguechen.maxHealth, 1e-9);
    }

    @Test
    void winsAndGearStillRaiseTheHealthTheEntitiesGet() {
        MutangoDifficulty veteran = new MutangoDifficulty(1, 1.0);
        FakeCow trioMember = new FakeCow();
        FakeCow neguechen = new FakeCow();

        MutangoFights.setHealth(trioMember.cow(), trioMember.attribute(), MutangoFights.trioHealth(veteran));
        MutangoFights.setHealth(neguechen.cow(), neguechen.attribute(), MutangoPhaseThree.neguechenHealth(veteran));

        assertEquals(50.0 / 3.0 * 2.25, trioMember.maxHealth, 1e-9, "1 victoria (x1,5) y el kit completo (x1,5)");
        assertEquals(112.5, neguechen.health, 1e-9);
    }

    /** A cow with the maximum-health attribute and the current health kept in fields. */
    private static final class FakeCow {
        double maxHealth = 10.0;
        double health = 10.0;

        AttributeInstance attribute() {
            return (AttributeInstance) Proxy.newProxyInstance(
                AttributeInstance.class.getClassLoader(), new Class<?>[] {AttributeInstance.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setBaseValue" -> {
                        maxHealth = (Double) args[0];
                        yield null;
                    }
                    case "getBaseValue", "getValue" -> maxHealth;
                    default -> null;
                });
        }

        Cow cow() {
            return (Cow) Proxy.newProxyInstance(Cow.class.getClassLoader(), new Class<?>[] {Cow.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setHealth" -> {
                        health = (Double) args[0];
                        yield null;
                    }
                    case "getHealth" -> health;
                    default -> null;
                });
        }
    }
}
