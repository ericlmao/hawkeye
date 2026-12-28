package gg.moonrise.hawkeye.config.file;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import java.util.ArrayList;
import java.util.List;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.NotNull;

/**
 * The {@code writer} section.
 */
@Getter
@Accessors(fluent = true)
@EqualsAndHashCode
@ToString
@Configuration
public final class WriterSettings {

    private static final long MAX_SPOOL_MEGABYTES = 1_000_000;

    @Comment({"Longest an event waits in memory before it is written (also how quickly other servers see it).",
            "What hoppers move waits for logging.hopper-merge-seconds first."})
    private long flushIntervalMillis = 500;

    @Comment({"Events per transaction; a full batch is written at once without waiting for the interval.",
            "SQLite takes up to 10000 at a time while more are waiting."})
    private int batchSize = 2_000;

    @Comment({"Events held in memory while the database is slow, or while it is down and they cannot be kept on disk",
            "(max-spool-megabytes). Beyond this, new events are dropped and counted in /hawkeye status; nothing ever",
            "blocks the game."})
    private int queueCapacity = 1_000_000;

    @Comment({"While the database is down, events are kept in files in the spool folder and written to the database",
            "once it is back. This is the most they may take, about 5 million events per 1000 MB; the last 512 MB of",
            "the disk are never used. Beyond it they stay in memory. 0 keeps them in memory only."})
    private long maxSpoolMegabytes = 10_240;

    @Comment({"On shutdown the queue is written for up to this long; whatever is left is spooled to disk",
            "and written on the next start."})
    private int shutdownTimeoutSeconds = 15;

    @Comment("While the database is down, retries back off up to this long.")
    private int maxRetryDelaySeconds = 30;

    /**
     * Validation problems.
     *
     * @return one message per problem
     */
    public @NotNull List<String> problems() {
        List<String> problems = new ArrayList<>();
        if (flushIntervalMillis < 50 || flushIntervalMillis > 60_000) {
            problems.add("writer.flush-interval-millis must be between 50 and 60000");
        }
        if (batchSize < 1 || batchSize > 50_000) {
            problems.add("writer.batch-size must be between 1 and 50000");
        }
        if (queueCapacity < batchSize) {
            problems.add("writer.queue-capacity must be at least writer.batch-size");
        }
        if (maxSpoolMegabytes < 0 || maxSpoolMegabytes > MAX_SPOOL_MEGABYTES) {
            problems.add("writer.max-spool-megabytes must be between 0 and " + MAX_SPOOL_MEGABYTES);
        }
        if (shutdownTimeoutSeconds < 1) {
            problems.add("writer.shutdown-timeout-seconds must be at least 1");
        }
        if (maxRetryDelaySeconds < 1) {
            problems.add("writer.max-retry-delay-seconds must be at least 1");
        }
        return problems;
    }
}
