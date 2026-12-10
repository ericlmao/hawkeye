package gg.moonrise.hawkeye.core.service.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

public class CauseTrackerTest {

    private static final List<Actor> ACTORS = List.of(Actors.TNT, Actors.EXPLOSION, Actors.WATER, Actors.LAVA,
            Actors.HOPPER, Actors.PISTON);

    private ServerMock server;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    /**
     * {@link CauseTracker#rememberAround} writes one entry and {@link CauseTracker#recentCause} looks for the
     * removals that reach a block. Replayed against the earlier form, which wrote every reached position
     * (last writer wins), on dense random removals, single remembers and lookups in two worlds, also where the
     * column above a removal reaches the top of the packable range and a removal lies just past it.
     */
    @Test
    public void recentCauseAnswersAsWhenEveryReachedPositionWasWritten() {
        List<World> worlds = List.of(world(), world());
        CauseTracker tracker = new CauseTracker();
        WrittenAround reference = new WrittenAround();
        Random random = new Random(20261210L);
        int lookups = 0;
        int found = 0;
        for (int step = 0; step < 40_000; step++) {
            World world = worlds.get(random.nextInt(worlds.size()));
            int baseY = random.nextInt(4) == 0 ? BlockPositions.MAX_Y - 30 : 60;
            Block block = world.getBlockAt(random.nextInt(5) - 2, baseY + random.nextInt(32), random.nextInt(5) - 2);
            Actor actor = ACTORS.get(random.nextInt(ACTORS.size()));
            int operation = random.nextInt(10);
            if (operation < 4) {
                tracker.rememberAround(block, actor);
                reference.rememberAround(block, actor);
            } else if (operation < 5) {
                tracker.remember(block, actor);
                reference.remember(block, actor);
            } else {
                Optional<Actor> expected = reference.recentCause(block);
                assertEquals(expected, tracker.recentCause(block), "step " + step + " at " + block.getLocation());
                lookups++;
                found += expected.isPresent() ? 1 : 0;
            }
        }
        assertTrue(found > lookups / 2 && found < lookups, found + " of " + lookups + " lookups found a cause");
    }

    /** A world as tall as the packable range and one block more, so positions past its top can be asked about. */
    private @NotNull World world() {
        WorldMock world = new WorldMock(Material.STONE, BlockPositions.MIN_Y, BlockPositions.MAX_Y + 2, 0);
        server.addWorld(world);
        return world;
    }

    /** The earlier {@link CauseTracker}: every removal wrote its 30 reached positions. No expiry or bound. */
    private static final class WrittenAround {

        private final Map<Key, Actor> neighbours = new HashMap<>();

        private void rememberAround(@NotNull Block block, @NotNull Actor actor) {
            put(block, actor);
            for (BlockFace face : new BlockFace[] {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST,
                    BlockFace.DOWN}) {
                put(block.getRelative(face), actor);
            }
            for (int up = 1; up <= CauseTracker.COLUMN && block.getY() + up <= BlockPositions.MAX_Y; up++) {
                put(block.getRelative(0, up, 0), actor);
            }
        }

        private void remember(@NotNull Block block, @NotNull Actor actor) {
            put(block, actor);
        }

        private @NotNull Optional<Actor> recentCause(@NotNull Block block) {
            return inRange(block) ? Optional.ofNullable(neighbours.get(key(block))) : Optional.empty();
        }

        private void put(@NotNull Block block, @NotNull Actor actor) {
            if (inRange(block)) {
                neighbours.put(key(block), actor);
            }
        }

        private static boolean inRange(@NotNull Block block) {
            return BlockPositions.contains(block.getX(), block.getY(), block.getZ());
        }

        private static @NotNull Key key(@NotNull Block block) {
            return new Key(block.getWorld().getUID(),
                    BlockPositions.pack(block.getX(), block.getY(), block.getZ()));
        }

        private record Key(@NotNull UUID world, long position) {
        }
    }
}
