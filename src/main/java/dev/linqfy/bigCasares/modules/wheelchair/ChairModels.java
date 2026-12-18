package dev.linqfy.bigCasares.modules.wheelchair;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.UUID;

/** Los modelos de BetterModel de las sillas y de quien gira con ellas. */
interface ChairModels {

    void attach(Entity chair);

    /** Cierra el modelo de la silla y borra lo que BetterModel guardó en ella. */
    void detach(Entity chair);

    void hurt(Entity chair);

    void backflip(Entity chair, Player rider, float speed, long now);

    /** Se sentó: se le pide la skin para que esté lista en el primer salto. */
    void seated(Player rider);

    void restoreRider(UUID rider);

    /** Se fue del servidor. */
    void left(UUID rider);

    void restoreRiders();

    void tick(long now);
}
