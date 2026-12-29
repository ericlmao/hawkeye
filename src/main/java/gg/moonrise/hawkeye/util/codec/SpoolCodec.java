package gg.moonrise.hawkeye.util.codec;

import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.actor.Actor;
import gg.moonrise.hawkeye.entity.actor.ActorKind;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.util.codec.binary.ByteReader;
import gg.moonrise.hawkeye.util.codec.binary.ByteWriter;
import gg.moonrise.hawkeye.util.codec.binary.CodecException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.NotNull;

/**
 * The spool file format: events that wait for the database (an outage, a shutdown before they were
 * written), kept with their names and stamps so they are stored exactly as they would have been.
 * {@code "HKS1", count, events...}.
 */
public final class SpoolCodec {

    private static final byte[] MAGIC = {'H', 'K', 'S', '1'};

    private SpoolCodec() {
    }

    /**
     * Encodes events.
     *
     * @param events the events
     * @return the file contents
     */
    public static byte @NotNull [] encode(@NotNull List<PendingEvent> events) {
        ByteWriter out = new ByteWriter(64 * events.size() + 16);
        out.writeRaw(MAGIC).writeVarLong(events.size());
        // The same few names and block states again and again: turned into bytes once.
        Map<String, byte[]> texts = new HashMap<>();
        for (PendingEvent event : events) {
            out.writeLong(event.stamp())
                    .writeBytes(bytes(event.world(), texts))
                    .writeLong(event.position())
                    .writeByte(event.actor().kind().code())
                    .writeBytes(bytes(event.actor().key(), texts))
                    .writeBytes(bytes(event.actor().name(), texts))
                    .writeVarLong(event.action().code())
                    .writeBytes(bytes(event.subject(), texts));
            if (event.secondary() == null) {
                out.writeByte(0);
            } else {
                out.writeByte(1).writeBytes(bytes(event.secondary(), texts));
            }
            out.writeVarLong(Math.max(0, event.amount()));
            if (event.data() == null) {
                out.writeByte(0);
            } else {
                out.writeByte(1).writeBytes(event.data());
            }
        }
        return out.toByteArray();
    }

    private static byte @NotNull [] bytes(@NotNull String text, @NotNull Map<String, byte[]> texts) {
        return texts.computeIfAbsent(text, unknown -> unknown.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Decodes a spool file.
     *
     * @param bytes the file contents
     * @return the events
     * @throws CodecException when the file is not a valid spool file
     */
    public static @NotNull List<PendingEvent> decode(byte @NotNull [] bytes) {
        ByteReader in = new ByteReader(bytes);
        for (byte expected : MAGIC) {
            if (in.readByte() != (expected & 0xFF)) {
                throw new CodecException("not a Hawkeye spool file");
            }
        }
        int count = in.readVarInt();
        List<PendingEvent> events = new ArrayList<>(Math.min(count, 1 << 16));
        for (int i = 0; i < count; i++) {
            long stamp = in.readLong();
            String world = in.readString();
            long position = in.readLong();
            int kindCode = in.readByte();
            ActorKind kind = ActorKind.byCode(kindCode)
                    .orElseThrow(() -> new CodecException("unknown actor kind " + kindCode));
            Actor actor = new Actor(kind, in.readString(), in.readString());
            int actionCode = in.readVarInt();
            Action action = Action.byCode(actionCode)
                    .orElseThrow(() -> new CodecException("unknown action " + actionCode));
            String subject = in.readString();
            String secondary = in.readByte() == 1 ? in.readString() : null;
            int amount = in.readVarInt();
            byte[] data = in.readByte() == 1 ? in.readBytes() : null;
            events.add(new PendingEvent(stamp, world, position, actor, action, subject, secondary, amount, data));
        }
        return events;
    }
}
