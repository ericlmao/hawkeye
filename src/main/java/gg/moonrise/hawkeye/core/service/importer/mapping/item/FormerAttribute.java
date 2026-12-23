package gg.moonrise.hawkeye.core.service.importer.mapping.item;

/**
 * The constants of {@code org.bukkit.attribute.Attribute} while it was an enum (until Minecraft 1.21.2). CoreProtect 22
 * wrote them as they were, and a server whose {@code Attribute} is an interface cannot read such a stream.
 * {@link ItemMetaStream} reads them as these; {@link ItemExtras#attribute} finds the server's attribute by the name.
 */
enum FormerAttribute {
    GENERIC_MAX_HEALTH,
    GENERIC_FOLLOW_RANGE,
    GENERIC_KNOCKBACK_RESISTANCE,
    GENERIC_MOVEMENT_SPEED,
    GENERIC_FLYING_SPEED,
    GENERIC_ATTACK_DAMAGE,
    GENERIC_ATTACK_KNOCKBACK,
    GENERIC_ATTACK_SPEED,
    GENERIC_ARMOR,
    GENERIC_ARMOR_TOUGHNESS,
    GENERIC_FALL_DAMAGE_MULTIPLIER,
    GENERIC_LUCK,
    GENERIC_MAX_ABSORPTION,
    GENERIC_SAFE_FALL_DISTANCE,
    GENERIC_SCALE,
    GENERIC_STEP_HEIGHT,
    GENERIC_GRAVITY,
    GENERIC_JUMP_STRENGTH,
    GENERIC_BURNING_TIME,
    GENERIC_EXPLOSION_KNOCKBACK_RESISTANCE,
    GENERIC_MOVEMENT_EFFICIENCY,
    GENERIC_OXYGEN_BONUS,
    GENERIC_WATER_MOVEMENT_EFFICIENCY,
    PLAYER_BLOCK_INTERACTION_RANGE,
    PLAYER_ENTITY_INTERACTION_RANGE,
    PLAYER_BLOCK_BREAK_SPEED,
    PLAYER_MINING_EFFICIENCY,
    PLAYER_SNEAKING_SPEED,
    PLAYER_SUBMERGED_MINING_SPEED,
    PLAYER_SWEEPING_DAMAGE_RATIO,
    ZOMBIE_SPAWN_REINFORCEMENTS,
    /** {@link #GENERIC_JUMP_STRENGTH} before Minecraft 1.20.5. */
    HORSE_JUMP_STRENGTH
}
