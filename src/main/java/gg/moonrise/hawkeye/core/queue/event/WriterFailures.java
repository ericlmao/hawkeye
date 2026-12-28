package gg.moonrise.hawkeye.core.queue.event;

import gg.moonrise.hawkeye.entity.storage.SaveFailure;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Why the writer cannot store events at the moment, and how often it failed. {@link #current()} and {@link #count()}
 * may be called from any thread, everything else from the writer thread only.
 */
@Slf4j
final class WriterFailures {

    /** Every how many failures in a row one is logged. */
    private static final int LOGGED_EVERY = 20;

    /** Where an attempt failed; each logs with its own format string. */
    enum Where {
        LOOP,
        NEWEST_ID,
        SPOOL,
        WRITE,
        TEST,
        UNANSWERED
    }

    private final AtomicLong count = new AtomicLong();
    /** Why events cannot be saved now; {@code null} while everything that was tried is stored. */
    private final AtomicReference<SaveFailure> current = new AtomicReference<>();
    private int consecutive;
    private @Nullable Where last;
    /**
     * Set once events may be gone that were taken from the queue and not numbered yet, or once the writer has ended:
     * nothing counts as saved from then on, or a rollback would miss them. {@code null} normally.
     */
    private @Nullable SaveFailure damage;

    /**
     * Counts a failure and logs it when it is the first, one that failed elsewhere than the one before (so a second
     * kind of failure is shown at once), or the 20th in a row. Each kind has a format string of its own: the error
     * log tells problems apart by it.
     *
     * @param where  where it failed
     * @param events how many events were to be written
     * @param e      what was thrown
     */
    void failed(@NotNull Where where, int events, @NotNull Throwable e) {
        count.incrementAndGet();
        consecutive++;
        SaveFailure earlier = current.get();
        String reason = reason(e);
        current.set(new SaveFailure(reason, earlier == null ? System.currentTimeMillis() : earlier.sinceMillis()));
        boolean changed = where != last;
        last = where;
        if (!changed && consecutive != 1 && consecutive % LOGGED_EVERY != 0) {
            return;
        }
        switch (where) {
            case LOOP -> log.error("The writer loop failed (attempt {}), retrying", consecutive, e);
            case NEWEST_ID -> log.warn("Could not read the newest stored id, keeping captured events queued (attempt "
                    + "{}): {}", consecutive, reason);
            case SPOOL -> log.warn("Could not read the events of an earlier run (attempt {}): {}", consecutive, reason);
            case WRITE -> log.warn("Could not write {} event(s), keeping them queued (attempt {}): {}", events,
                    consecutive, reason);
            case TEST -> log.warn("The database takes no writes (attempt {}): {}", consecutive, reason);
            case UNANSWERED -> log.warn("The writer still waits for an answer of the database (attempt {}): {}",
                    consecutive, reason);
        }
    }

    /** Ends the run of failures: the database took something. */
    void succeeded() {
        consecutive = 0;
    }

    /** Forgets why events could not be saved, unless some may be gone. */
    void recovered() {
        current.set(damage);
    }

    /**
     * From now on nothing counts as saved until the server restarts.
     *
     * @param reason why
     */
    void damaged(@NotNull String reason) {
        damage = new SaveFailure(reason, System.currentTimeMillis());
        current.set(damage);
    }

    /**
     * Whether events may be gone, or the writer has ended.
     *
     * @return {@code true} once {@link #damaged} was called
     */
    boolean damaged() {
        return damage != null;
    }

    /**
     * Whether a failure is remembered that may be over by now.
     *
     * @return {@code true} from {@link #failed} until {@link #recovered()}
     */
    boolean remembered() {
        return current.get() != damage;
    }

    /**
     * Why events cannot be saved now.
     *
     * @return the failure, empty while they can
     */
    @NotNull Optional<SaveFailure> current() {
        return Optional.ofNullable(current.get());
    }

    /**
     * The failures since the last success.
     *
     * @return the count
     */
    int consecutive() {
        return consecutive;
    }

    /**
     * The failures since start.
     *
     * @return the count
     */
    long count() {
        return count.get();
    }

    static @NotNull String reason(@NotNull Throwable e) {
        return Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
    }
}
