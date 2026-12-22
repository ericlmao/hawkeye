package gg.moonrise.hawkeye.core.service.rollback.plan;

import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/**
 * One change a plan makes to the world at a block position, with the events it stands for. Those events
 * are flagged when, and only when, the change was made.
 */
public sealed interface PlannedChange {

    /**
     * Where.
     *
     * @return the packed block position
     */
    long position();

    /**
     * The events this change undoes or redoes.
     *
     * @return their ids, oldest first
     */
    @NotNull List<Long> events();

    /**
     * Block x.
     *
     * @return x
     */
    default int x() {
        return BlockPositions.x(position());
    }

    /**
     * Block y.
     *
     * @return y
     */
    default int y() {
        return BlockPositions.y(position());
    }

    /**
     * Block z.
     *
     * @return z
     */
    default int z() {
        return BlockPositions.z(position());
    }

    /**
     * Sets a block state, then optionally its own data, its sign text and its container contents.
     *
     * @param position the packed position
     * @param state    the block state ({@code minecraft:oak_stairs[facing=east,...]})
     * @param data     the NBT of an item carrying the block's own data (a spawner's mob, a head's owner), or of what
     *                 plugins stored on a sign; empty for none
     * @param sign     the sign text to write, {@link SignPatch#NONE} for none
     * @param contents the container slots to fill, empty for none
     * @param leaving  what the container this change replaces held when it was broken or placed, which leaves
     *                 with it instead of moving on into the container set here; empty for none
     * @param renewed  whether a block was broken or placed here, so that nothing the present block holds beyond its
     *                 state belongs to the one set here, even when both are of the same kind
     * @param events   the events, among them item changes of containers that stood here in between
     */
    record SetBlock(long position, @NotNull String state, byte @NotNull [] data, @NotNull SignPatch sign,
            @NotNull List<Payload.Slot> contents, @NotNull List<Payload.Slot> leaving, boolean renewed,
            @NotNull List<Long> events) implements PlannedChange {

        /**
         * Copies the lists.
         *
         * @param position the packed position
         * @param state    the block state
         * @param data     the block's own data
         * @param sign     the sign text
         * @param contents the container slots
         * @param leaving  the replaced container's slots
         * @param renewed  whether a block was broken or placed here
         * @param events   the events
         */
        public SetBlock {
            contents = List.copyOf(contents);
            leaving = List.copyOf(leaving);
            events = List.copyOf(events);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof SetBlock that && position == that.position && state.equals(that.state)
                    && Arrays.equals(data, that.data) && sign.equals(that.sign) && contents.equals(that.contents)
                    && leaving.equals(that.leaving) && renewed == that.renewed && events.equals(that.events);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(position, state, sign, contents, leaving, renewed, events) + Arrays.hashCode(data);
        }

        @Override
        public @NotNull String toString() {
            return "SetBlock[" + position + ", " + state + ", " + data.length + " bytes, " + sign + ", " + contents
                    + ", " + leaving + ", renewed=" + renewed + ", " + events + "]";
        }
    }

    /**
     * Rewrites the text of the sign already there, keeping its block state.
     *
     * @param position the packed position
     * @param sign     the text; nothing is written for {@link SignPatch#NONE}
     * @param events   the events
     */
    record SetSignText(long position, @NotNull SignPatch sign, @NotNull List<Long> events) implements PlannedChange {

        /**
         * Copies the events.
         *
         * @param position the packed position
         * @param sign     the text
         * @param events   the events
         */
        public SetSignText {
            events = List.copyOf(events);
        }
    }

    /**
     * One event's part of an item change.
     *
     * @param event the event id
     * @param delta how many items it puts in ({@code > 0}) or takes out ({@code < 0})
     */
    record ItemEvent(long event, int delta) {
    }

    /**
     * Puts items of one kind into, or takes them out of, the container there: the sum of its events.
     *
     * @param position the packed position
     * @param material the item material ({@code minecraft:diamond})
     * @param item     Paper's item bytes for an item with components, or empty for a plain material
     * @param changes  each event's part, oldest first
     * @param replaced whether a {@link SetBlock} replaces the container next
     */
    record AdjustItems(long position, @NotNull String material, byte @NotNull [] item,
            @NotNull List<ItemEvent> changes, boolean replaced) implements PlannedChange {

        /**
         * Copies the changes.
         *
         * @param position the packed position
         * @param material the item material
         * @param item     the item bytes
         * @param changes  each event's part
         * @param replaced whether the container is replaced next
         */
        public AdjustItems {
            changes = List.copyOf(changes);
        }

        /**
         * How many items move when every event is carried out.
         *
         * @return put in when positive, taken out when negative
         */
        public int delta() {
            return changes.stream().mapToInt(ItemEvent::delta).sum();
        }

        @Override
        public @NotNull List<Long> events() {
            return changes.stream().map(ItemEvent::event).toList();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof AdjustItems that && position == that.position && changes.equals(that.changes)
                    && material.equals(that.material) && Arrays.equals(item, that.item)
                    && replaced == that.replaced;
        }

        @Override
        public int hashCode() {
            return 31 * (31 * (31 * Long.hashCode(position) + material.hashCode()) + Arrays.hashCode(item))
                    + changes.hashCode();
        }

        @Override
        public @NotNull String toString() {
            return "AdjustItems[" + position + ", " + material + ", " + item.length + " bytes, " + changes
                    + (replaced ? ", replaced]" : "]");
        }
    }

    /**
     * Spawns a killed or removed entity again.
     *
     * @param position the packed position it died or was removed at
     * @param entity   Paper's entity bytes
     * @param event    the event
     */
    record SpawnEntity(long position, byte @NotNull [] entity, long event) implements PlannedChange {

        @Override
        public @NotNull List<Long> events() {
            return List.of(event);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof SpawnEntity that && position == that.position && event == that.event
                    && Arrays.equals(entity, that.entity);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * Long.hashCode(position) + Long.hashCode(event)) + Arrays.hashCode(entity);
        }

        @Override
        public @NotNull String toString() {
            return "SpawnEntity[" + position + ", " + entity.length + " bytes, " + event + "]";
        }
    }

    /**
     * Removes a placed or spawned entity, found by its UUID wherever it went in the world. The change
     * runs on the region of the position it was spawned at and only removes the entity when that region
     * owns it.
     *
     * @param position the packed position it was spawned at
     * @param entity   the entity's UUID
     * @param event    the event
     */
    record RemoveEntity(long position, @NotNull UUID entity, long event) implements PlannedChange {

        @Override
        public @NotNull List<Long> events() {
            return List.of(event);
        }
    }
}
