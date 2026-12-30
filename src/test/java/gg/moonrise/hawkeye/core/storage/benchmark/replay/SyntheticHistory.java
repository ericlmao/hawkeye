package gg.moonrise.hawkeye.core.storage.benchmark.replay;

import com.github.luben.zstd.ZstdOutputStream;
import gg.moonrise.hawkeye.core.repository.coreprotect.source.CoreProtectFixture;
import gg.moonrise.hawkeye.core.repository.coreprotect.source.CoreProtectFixture.Layout;
import gg.moonrise.hawkeye.core.repository.coreprotect.source.CoreProtectFixture.Place;
import gg.moonrise.hawkeye.core.storage.benchmark.SyntheticServer;
import gg.moonrise.hawkeye.entity.action.Action;
import gg.moonrise.hawkeye.entity.event.PendingEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.util.codec.PayloadCodec;
import gg.moonrise.hawkeye.util.position.BlockPositions;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Writes a CoreProtect history that {@link SyntheticServer} made up, for the {@code benchmarkSmoke} task: two days as
 * the row export {@link ReferenceDump} reads (every table of it), and the first {@link #IMPORTED} rows as a SQLite
 * CoreProtect database. The same build writes the same rows every time. What CoreProtect does not log is left out.
 */
public final class SyntheticHistory {

    /** Rows of the SQLite database. */
    private static final int IMPORTED = 40_000;

    private static final long DAY = 86_400_000;
    private static final long FIRST_DAY = 20_600;
    private static final int DAYS = 2;
    /** Enough for more than one full segment of 262,144 a day, of the nine in ten that a replay takes. */
    private static final int EVENTS = 620_000;
    private static final long SEED = 12_30;
    /** One container row in this many is of an entity. */
    private static final int ENTITY_CONTAINERS = 40;
    private static final int SPAWNS = 50;

    private static final String PLACE = "time user wid x y z ";
    private static final Map<String, String> COLUMNS = Map.of(
            "block", PLACE + "type data meta blockdata action rolled_back entity",
            "container", PLACE + "type data amount metadata action rolled_back",
            "entity_container", PLACE + "entity_spawn_rowid type data amount metadata action rolled_back",
            "entity_interaction", PLACE + "entity_spawn_rowid type action metadata rolled_back",
            "item", PLACE + "type data amount action rolled_back",
            "sign", PLACE + "action color color_secondary data waxed face line_1 line_2 line_3 line_4 line_5 line_6 "
                    + "line_7 line_8",
            "chat", PLACE + "message",
            "command", PLACE + "message",
            "session", PLACE + "action");

    private final Path dump;
    private final CoreProtectFixture database;
    private final Map<String, Integer> users = new LinkedHashMap<>();
    private final Map<String, Integer> worlds = new LinkedHashMap<>();
    private final Map<String, Integer> materials = new LinkedHashMap<>();
    private final Map<String, Integer> properties = new LinkedHashMap<>();
    private final Map<String, Integer> entities = new LinkedHashMap<>();
    private final Map<String, Table> tables = new HashMap<>();
    private int rows;
    private int containers;

    private SyntheticHistory(@NotNull Path dump, @NotNull CoreProtectFixture database) {
        this.dump = dump;
        this.database = database;
    }

    /**
     * Writes {@code dump/} and {@code coreprotect/database.db}.
     *
     * @param arguments the folder, which must not hold them yet
     * @throws IOException  when a file cannot be written
     * @throws SQLException when the database cannot be written
     */
    public static void main(@NotNull String @NotNull [] arguments) throws IOException, SQLException {
        Path folder = Path.of(arguments[0]);
        Path file = Files.createDirectories(folder.resolve("coreprotect")).resolve("database.db");
        try (CoreProtectFixture database = CoreProtectFixture.sqlite(file, Layout.CURRENT)) {
            database.connection().setAutoCommit(false);
            database.version(FIRST_DAY * DAY / 1_000, "25.0");
            new SyntheticHistory(folder.resolve("dump"), database).write();
            database.connection().commit();
        }
    }

    private void write() throws IOException, SQLException {
        long start = FIRST_DAY * DAY;
        SyntheticServer server = new SyntheticServer(SEED, start, (double) DAYS * DAY / EVENTS);
        PendingEvent event = server.next();
        for (long day = FIRST_DAY; day < FIRST_DAY + DAYS; day++) {
            for (; event.epochMillis() < (day + 1) * DAY; event = server.next()) {
                add(event);
            }
            Path folder = Files.createDirectories(dump.resolve("days").resolve(Long.toString(day)));
            for (Map.Entry<String, Table> table : tables.entrySet()) {
                table.getValue().save(folder.resolve(table.getKey() + ".rows.zst"), columns(table.getKey()));
            }
        }
        dictionary("users", users);
        dictionary("worlds", worlds);
        dictionary("materials", materials);
        dictionary("blockdata", properties);
        dictionary("entities", entities);
        Files.write(dump.resolve("meta").resolve("spawns.tsv"),
                IntStream.rangeClosed(1, SPAWNS).mapToObj(id -> id + "\t" + new UUID(SEED, id)).toList());
    }

    /** One row of the export, and of the database while that is not full. */
    private void add(@NotNull PendingEvent event) throws IOException, SQLException {
        int user = id(users, event.actor().uuid().map(uuid -> event.actor().name() + "\t" + uuid)
                .orElse(event.actor().name() + "\t"), row -> database.user(row.split("\t")[0],
                event.actor().uuid().map(UUID::toString).orElse(null)));
        int world = id(worlds, event.world(), database::world);
        Payload payload = event.data() == null ? null : PayloadCodec.decode(event.data());
        Row row = new Row(event.epochMillis() / 1_000, user, CoreProtectFixture.at(world,
                BlockPositions.x(event.position()), BlockPositions.y(event.position()),
                BlockPositions.z(event.position())));
        switch (event.action()) {
            case BLOCK_BREAK -> block(row, event.subject(), 0);
            case BLOCK_PLACE -> block(row, event.subject(), 1);
            case INTERACT -> block(row, event.subject(), 2);
            case ENTITY_KILL -> kill(row, event.subject(), payload);
            case CONTAINER_WITHDRAW -> container(row, event, payload, 0);
            case CONTAINER_DEPOSIT -> container(row, event, payload, 1);
            case ENTITY_SHEAR -> interaction(row, event.subject(), 0);
            case ENTITY_LEASH -> interaction(row, event.subject(), 2);
            case ENTITY_UNLEASH -> interaction(row, event.subject(), 3);
            case ITEM_DROP -> item(row, event, payload, 2);
            case ITEM_PICKUP -> item(row, event, payload, 3);
            case ITEM_THROW -> item(row, event, payload, 6);
            case ITEM_BREAK -> item(row, event, payload, 8);
            case ITEM_CRAFT -> item(row, event, payload, 10);
            case ITEM_TRADE -> item(row, event, payload, 12);
            case SIGN_EDIT -> sign(row, (Payload.Sign) payload);
            case CHAT -> {
                String message = ((Payload.Text) payload).text();
                table("chat").row(row, message);
                if (imports()) {
                    database.chat(row.time, row.user, row.at, message);
                }
            }
            case COMMAND -> {
                String message = ((Payload.Text) payload).text();
                table("command").row(row, message);
                if (imports()) {
                    database.command(row.time, row.user, row.at, message);
                }
            }
            case JOIN, QUIT -> {
                int action = event.action() == Action.JOIN ? 1 : 0;
                table("session").row(row, action);
                if (imports()) {
                    database.session(row.time, row.user, row.at, action);
                }
            }
            default -> {
                // Growth, spawns, books and the like: CoreProtect has no row for them, or a different one.
            }
        }
    }

    private void block(@NotNull Row row, @NotNull String state, int action) throws IOException, SQLException {
        int bracket = state.indexOf('[');
        int type = material(bracket < 0 ? state : state.substring(0, bracket));
        String blockData = null;
        if (bracket >= 0) {
            StringJoiner ids = new StringJoiner(",");
            for (String property : state.substring(bracket + 1, state.length() - 1).split(",")) {
                ids.add(Integer.toString(id(properties, property, database::blockData)));
            }
            blockData = ids.toString();
        }
        table("block").row(row, type, 0, null, blockData == null ? null
                : blockData.getBytes(StandardCharsets.US_ASCII), action, 0, null);
        if (imports()) {
            database.block(row.time, row.user, row.at, type, 0, blockData, action, 0);
        }
    }

    private void kill(@NotNull Row row, @NotNull String entity, @Nullable Payload payload)
            throws IOException, SQLException {
        int type = entity(entity);
        table("block").row(row, type, 0, null, null, 3, 0,
                payload instanceof Payload.Entity killed ? killed.bytes() : null);
        if (imports()) {
            database.block(row.time, row.user, row.at, type, 0, null, 3, 0);
        }
    }

    private void container(@NotNull Row row, @NotNull PendingEvent event, @Nullable Payload payload, int action)
            throws IOException, SQLException {
        int type = material(event.subject());
        if (++containers % ENTITY_CONTAINERS == 0) {
            table("entity_container").row(row, spawn(), type, 0, event.amount(), bytes(payload), action, 0);
            return;
        }
        table("container").row(row, type, 0, event.amount(), bytes(payload), action, 0);
        if (imports()) {
            // Its item blobs are Bukkit's Java serialization, which this does not imitate.
            database.container(row.time, row.user, row.at, type, event.amount(), null, action, 0);
        }
    }

    private void interaction(@NotNull Row row, @NotNull String entity, int action) throws IOException, SQLException {
        table("entity_interaction").row(row, spawn(), entity(entity), action, null, 0);
    }

    private void item(@NotNull Row row, @NotNull PendingEvent event, @Nullable Payload payload, int action)
            throws IOException, SQLException {
        int type = material(event.subject());
        table("item").row(row, type, bytes(payload), event.amount(), action, 0);
        if (imports()) {
            database.item(row.time, row.user, row.at, type, event.amount(), null, action);
        }
    }

    private void sign(@NotNull Row row, @NotNull Payload.Sign sign) throws IOException, SQLException {
        List<String> lines = new ArrayList<>(sign.after().front());
        lines.addAll(sign.after().back());
        while (lines.size() < 8) {
            lines.add("");
        }
        List<Object> values = new ArrayList<>(List.of(2, 0, 0, 0, 0, 0));
        values.addAll(lines);
        table("sign").row(row, values.toArray());
        if (imports()) {
            database.sign(row.time, row.user, row.at, 2, 0, lines, 0);
        }
    }

    private boolean imports() {
        return rows++ < IMPORTED;
    }

    private int spawn() {
        return 1 + rows % SPAWNS;
    }

    private int material(@NotNull String name) throws SQLException {
        return id(materials, name, database::material);
    }

    private int entity(@NotNull String name) throws SQLException {
        return id(entities, name.substring(name.indexOf(':') + 1), database::entity);
    }

    private @NotNull Table table(@NotNull String name) {
        return tables.computeIfAbsent(name, key -> new Table());
    }

    private static byte @Nullable [] bytes(@Nullable Payload payload) {
        return payload instanceof Payload.Item item ? item.bytes() : null;
    }

    private static @NotNull List<String> columns(@NotNull String table) {
        return Arrays.asList(COLUMNS.get(table).split(" "));
    }

    /** The id of a name, the same in the export and the database. */
    private static int id(@NotNull Map<String, Integer> ids, @NotNull String name, @NotNull Insert insert)
            throws SQLException {
        Integer known = ids.get(name);
        if (known == null) {
            known = insert.into(name);
            ids.put(name, known);
        }
        return known;
    }

    private void dictionary(@NotNull String name, @NotNull Map<String, Integer> ids) throws IOException {
        Files.write(Files.createDirectories(dump.resolve("meta")).resolve(name + ".tsv"),
                ids.entrySet().stream().map(entry -> entry.getValue() + "\t" + entry.getKey()).toList());
    }

    /** Adds a name to a dictionary table. */
    @FunctionalInterface
    private interface Insert {

        int into(@NotNull String name) throws SQLException;
    }

    /** What every row begins with. */
    private record Row(long time, int user, @NotNull Place at) {
    }

    /** A day's rows of one table, encoded as {@link ReferenceDump.Rows} reads them. */
    private static final class Table {

        private final ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        private long rowId;
        private long count;

        private void row(@NotNull Row row, @Nullable Object... values) throws IOException {
            varint(++rowId);
            count++;
            for (long value : new long[] {row.time, row.user, row.at.world(), row.at.x(), row.at.y(), row.at.z()}) {
                integer(value);
            }
            for (Object value : values) {
                switch (value) {
                    case null -> encoded.write(0);
                    case Integer number -> integer(number);
                    case byte[] bytes -> bytes(2, bytes);
                    default -> bytes(3, value.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
        }

        private void integer(long value) {
            encoded.write(1);
            varint(value << 1 ^ value >> 63);
        }

        private void bytes(int kind, byte @NotNull [] bytes) throws IOException {
            encoded.write(kind);
            varint(bytes.length);
            encoded.write(bytes);
        }

        private void varint(long value) {
            long rest = value;
            for (; (rest & ~0x7FL) != 0; rest >>>= 7) {
                encoded.write((int) (rest & 0x7F | 0x80));
            }
            encoded.write((int) rest);
        }

        /** Writes the rows to a file and forgets them; row ids go on. */
        private void save(@NotNull Path file, @NotNull List<String> columns) throws IOException {
            try (DataOutputStream out = new DataOutputStream(new ZstdOutputStream(Files.newOutputStream(file)))) {
                out.writeBytes("HKD1");
                out.writeInt(columns.size());
                for (String column : columns) {
                    out.writeUTF(column);
                }
                out.writeLong(count);
                encoded.writeTo(out);
            }
            encoded.reset();
            count = 0;
        }
    }
}
