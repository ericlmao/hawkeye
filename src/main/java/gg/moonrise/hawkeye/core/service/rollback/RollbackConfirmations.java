package gg.moonrise.hawkeye.core.service.rollback;

import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.moss.spring.SpringComponent;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

/**
 * Rollbacks and restores that wait for {@code /hawkeye confirm}: at most one per issuer, the newest
 * replacing the one before. One is gone once it is taken, dropped or its time has run out.
 */
@SpringComponent
@RequiredArgsConstructor
public final class RollbackConfirmations {

    private final @NotNull Clock clock;
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    /**
     * Keeps an operation until its issuer confirms it.
     *
     * @param issuer  the issuer's key ({@link RollbackIssuer#key()})
     * @param mode    rollback or restore
     * @param query   which events, with the time window of the moment it was asked for
     * @param seconds how long the issuer has to confirm
     */
    public void await(@NotNull String issuer, @NotNull RollbackMode mode, @NotNull LookupQuery query, int seconds) {
        long now = clock.millis();
        pending.values().removeIf(waiting -> waiting.expired(now));
        pending.put(issuer, new Pending(mode, query, now + TimeUnit.SECONDS.toMillis(seconds)));
    }

    /**
     * Hands out the issuer's waiting operation, once.
     *
     * @param issuer the issuer's key
     * @return the operation, or empty when none waits or its time has run out
     */
    public @NotNull Optional<Pending> take(@NotNull String issuer) {
        Pending taken = pending.remove(issuer);
        return taken == null || taken.expired(clock.millis()) ? Optional.empty() : Optional.of(taken);
    }

    /**
     * Forgets the issuer's waiting operation.
     *
     * @param issuer the issuer's key
     */
    public void drop(@NotNull String issuer) {
        pending.remove(issuer);
    }

    /**
     * An operation waiting to be confirmed.
     *
     * @param mode            rollback or restore
     * @param query           which events
     * @param expiresAtMillis the first moment it can no longer be confirmed, in epoch milliseconds
     */
    public record Pending(@NotNull RollbackMode mode, @NotNull LookupQuery query, long expiresAtMillis) {

        private boolean expired(long nowMillis) {
            return nowMillis >= expiresAtMillis;
        }
    }
}
