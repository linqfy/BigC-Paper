package dev.linqfy.bigCasares.modules.missions;

public enum MissionType {
    CROUCH_ON_SLEEPING_BED,
    FINAL_HIT_PLAYER_WITH_ITEM,
    HOLD_EXACT_ITEM_COUNT,
    RENAME_ITEM_TO_EXACT_NAME,
    NAME_ENTITY_AFTER_PLAYER,
    EQUIP_SPECIFIC_ITEM,
    STAND_ON_BLOCK_AT_Y,
    KILL_ENTITY_WITH_ITEM_ONLY,
    WAX_BLOCK_COUNT,
    VISIT_BIOME,
    VISIT_BIOME_SET,
    REACH_DISTANCE_FROM_SPAWN,
    ENTER_ENVIRONMENT,
    OPEN_LOOT_TABLE,
    CATCH_FISH_IN_BIOME,
    KILL_ENTITY_IN_BIOME,
    /** Matar mobs de las mazmorras miticas (params: culture, mobs). */
    MYTHIC_MOB_KILL,
    /** Derrotar jefes miticos pegandoles (params: culture, boss). */
    MYTHIC_BOSS_KILL,
    /** Matar mobs miticos en mazmorras distintas: cada mazmorra cuenta una vez. */
    MYTHIC_DUNGEON_SET,
    ADMIN_APPROVAL,
    HIT_TARGET,
    KILL_TARGET,
    PLACE_BLOCK_COUNT,
    KILL_SAME_TEAMMATE,
    WHISPER_SAME_PLAYER,
    BREAK_CURSED_HELMET,
    HORSE_JUMP_COUNT,
    KILL_FRAGMENT_ENTITY,
    LABURINI_JUMPSCARE,
    /** Something another module reports by name (params.event), e.g. "caichet:jarra". */
    MODULE_EVENT,
    TAME_DINOSAUR
}
