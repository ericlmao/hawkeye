package gg.moonrise.hawkeye.core.service.capture;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import gg.moonrise.moss.spring.SpringComponent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.jetbrains.annotations.NotNull;

/**
 * Short-lived memory of who caused what at a block position, for changes the server reports without a
 * cause: a torch falling off the wall a player broke, water flowing from a bucket a player poured, TNT
 * lit by redstone that a player placed, a bed exploding in the nether after a player clicked it.
 * Every map is bounded and expires on its own; a miss simply means the generic source is recorded.
 * Thread-safe (events arrive on every region thread on Folia).
 */
@SpringComponent
public final class CauseTracker {

    /** How long a removed block's neighbours remember who removed it (cascades take a few ticks). */
    public static final Duration NEIGHBOUR_TTL = Duration.ofSeconds(5);

    /** How long a poured liquid and its flow remember who poured it. */
    public static final Duration FLUID_TTL = Duration.ofMinutes(30);

    /** How long a placed TNT block remembers who placed it. */
    public static final Duration TNT_TTL = Duration.ofHours(6);

    /** How long a recorded position is remembered to avoid recording the same change twice. */
    public static final Duration RECORDED_TTL = Duration.ofSeconds(2);

    /** How many blocks above a removed block inherit its cause (sugar cane, cactus, bamboo, scaffolding). */
    public static final int COLUMN = 24;

    /**
     * Where a removed block's cause reaches, as offsets from the asking block to the removed one: the block
     * itself, then the removed block above it and on each side (the asking block is below or beside it),
     * then the removed blocks below it, up to {@link #COLUMN} (the asking block is in their column).
     */
    private static final int[][] REMOVED_FROM = removedFrom();

    /** Orders remembered causes across both maps and every thread: the highest number was written last. */
    private final AtomicLong written = new AtomicLong();
    private final Cache<Key, Cause> blocks = Caffeine.newBuilder().maximumSize(200_000)
            .expireAfterWrite(NEIGHBOUR_TTL).build();
    private final Cache<Key, Cause> removals = Caffeine.newBuilder().maximumSize(200_000)
            .expireAfterWrite(NEIGHBOUR_TTL).build();
    private final Cache<Key, Actor> fluids = Caffeine.newBuilder().maximumSize(200_000)
            .expireAfterWrite(FLUID_TTL).build();
    private final Cache<Key, Actor> tnt = Caffeine.newBuilder().maximumSize(50_000)
            .expireAfterWrite(TNT_TTL).build();
    private final Cache<Key, Boolean> recorded = Caffeine.newBuilder().maximumSize(200_000)
            .expireAfterWrite(RECORDED_TTL).build();
    private final Cache<Key, BlockData> entityChanges = Caffeine.newBuilder().maximumSize(10_000)
            .expireAfterWrite(RECORDED_TTL).build();

    /**
     * Remembers that an actor changed a block, for the blocks that may fall off because of it: the block
     * itself, its neighbours to the sides and below, and the column above it. Called for every recorded
     * removal, so it writes one entry at the block; {@link #recentCause} looks the other way.
     *
     * @param block the changed block
     * @param actor who changed it
     */
    public void rememberAround(@NotNull Block block, @NotNull Actor actor) {
        Cause cause = new Cause(actor, written.incrementAndGet());
        if (inRange(block)) {
            removals.put(key(block), cause);
            return;
        }
        // A block outside the packable range has no key, but its neighbours inside it are still reached.
        UUID world = block.getWorld().getUID();
        for (int[] offset : REMOVED_FROM) {
            int x = block.getX() - offset[0];
            int y = block.getY() - offset[1];
            int z = block.getZ() - offset[2];
            if (BlockPositions.contains(x, y, z)) {
                blocks.put(new Key(world, BlockPositions.pack(x, y, z)), cause);
            }
        }
    }

    /**
     * Who recently changed a block or its support: the newest of what {@link #remember} wrote for the
     * block and what {@link #rememberAround} wrote for it, a block beside or above it, or one up to
     * {@link #COLUMN} blocks below it.
     *
     * @param block the block
     * @return the actor, or empty when nobody is remembered
     */
    public @NotNull Optional<Actor> recentCause(@NotNull Block block) {
        int x = block.getX();
        int y = block.getY();
        int z = block.getZ();
        if (!BlockPositions.contains(x, y, z)) {
            return Optional.empty();
        }
        UUID world = block.getWorld().getUID();
        Cause newest = blocks.getIfPresent(new Key(world, BlockPositions.pack(x, y, z)));
        for (int[] offset : REMOVED_FROM) {
            int fromX = x + offset[0];
            int fromY = y + offset[1];
            int fromZ = z + offset[2];
            if (BlockPositions.contains(fromX, fromY, fromZ)) {
                Cause cause = removals.getIfPresent(new Key(world, BlockPositions.pack(fromX, fromY, fromZ)));
                if (cause != null && (newest == null || cause.written() > newest.written())) {
                    newest = cause;
                }
            }
        }
        return newest == null ? Optional.empty() : Optional.of(newest.actor());
    }

    /**
     * Remembers who a single block's next change belongs to (a clicked bed, a used spawn egg).
     *
     * @param block the block
     * @param actor the actor
     */
    public void remember(@NotNull Block block, @NotNull Actor actor) {
        if (inRange(block)) {
            blocks.put(key(block), new Cause(actor, written.incrementAndGet()));
        }
    }

    /**
     * Remembers who poured the liquid at a block.
     *
     * @param block the liquid block
     * @param actor who poured it (or who poured the liquid it flowed from)
     */
    public void rememberFluid(@NotNull Block block, @NotNull Actor actor) {
        put(fluids, block, actor);
    }

    /**
     * Who poured the liquid at a block.
     *
     * @param block the liquid block
     * @return the actor, or empty when the liquid is natural or forgotten
     */
    public @NotNull Optional<Actor> fluidCause(@NotNull Block block) {
        return get(fluids, block);
    }

    /**
     * Remembers who placed a TNT block.
     *
     * @param block the TNT block
     * @param actor who placed it
     */
    public void rememberTnt(@NotNull Block block, @NotNull Actor actor) {
        put(tnt, block, actor);
    }

    /**
     * Who placed a TNT block, forgetting it (the block becomes primed TNT once).
     *
     * @param block the TNT block
     * @return the actor, or empty when unknown
     */
    public @NotNull Optional<Actor> takeTnt(@NotNull Block block) {
        Key key = key(block);
        Actor actor = tnt.getIfPresent(key);
        tnt.invalidate(key);
        return Optional.ofNullable(actor);
    }

    /**
     * Marks a block position as recorded just now.
     *
     * @param world the world
     * @param x     block x
     * @param y     block y
     * @param z     block z
     */
    public void markRecorded(@NotNull World world, int x, int y, int z) {
        recorded.put(new Key(world.getUID(), BlockPositions.pack(x, y, z)), Boolean.TRUE);
    }

    /**
     * Whether a change at a block was recorded in the last {@link #RECORDED_TTL}, so a second event for
     * the same change (a piston break the server also reports as a destroyed block) is skipped.
     *
     * @param block the block
     * @return {@code true} when recently recorded
     */
    public boolean recentlyRecorded(@NotNull Block block) {
        return recorded.getIfPresent(key(block)) != null;
    }

    /**
     * Remembers a recorded change by an entity, which the server may report again as a fade.
     *
     * @param block the block
     * @param after the state it changes to
     */
    public void rememberEntityChange(@NotNull Block block, @NotNull BlockData after) {
        if (inRange(block)) {
            entityChanges.put(key(block), after);
        }
    }

    /**
     * Whether a change was just recorded with {@link #rememberEntityChange}, forgetting it.
     *
     * @param block the block
     * @param after the state it changes to
     * @return {@code true} for the second report of the same change
     */
    public boolean takeEntityChange(@NotNull Block block, @NotNull BlockData after) {
        return inRange(block) && entityChanges.asMap().remove(key(block), after);
    }

    private static void put(@NotNull Cache<Key, Actor> cache, @NotNull Block block, @NotNull Actor actor) {
        if (inRange(block)) {
            cache.put(key(block), actor);
        }
    }

    private static @NotNull Optional<Actor> get(@NotNull Cache<Key, Actor> cache, @NotNull Block block) {
        return inRange(block) ? Optional.ofNullable(cache.getIfPresent(key(block))) : Optional.empty();
    }

    private static boolean inRange(@NotNull Block block) {
        return BlockPositions.contains(block.getX(), block.getY(), block.getZ());
    }

    private static @NotNull Key key(@NotNull Block block) {
        return new Key(block.getWorld().getUID(), BlockPositions.pack(block.getX(), block.getY(), block.getZ()));
    }

    private static int @NotNull [] @NotNull [] removedFrom() {
        List<int[]> offsets = new ArrayList<>();
        offsets.add(new int[] {0, 0, 0});
        for (BlockFace face : new BlockFace[] {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST,
                BlockFace.DOWN}) {
            // The asking block lies on this face of the removed one.
            offsets.add(new int[] {-face.getModX(), -face.getModY(), -face.getModZ()});
        }
        for (int down = 1; down <= COLUMN; down++) {
            offsets.add(new int[] {0, -down, 0});
        }
        return offsets.toArray(int[][]::new);
    }

    private record Key(@NotNull UUID world, long position) {
    }

    /** A remembered actor and when it was written, relative to every other. */
    private record Cause(@NotNull Actor actor, long written) {
    }
}
