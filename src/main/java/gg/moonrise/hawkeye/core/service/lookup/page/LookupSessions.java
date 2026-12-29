package gg.moonrise.hawkeye.core.service.lookup.page;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.moss.spring.SpringComponent;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.jetbrains.annotations.NotNull;

/**
 * Every sender's last lookup, for {@code /hawkeye page}: keyed by player UUID (the console and other
 * non-entity senders by name), and forgotten after {@code lookup.session-minutes} without use. Safe
 * from any thread.
 */
@SpringComponent
public final class LookupSessions {

    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull Cache<String, LookupSession> sessions;

    /**
     * Builds the cache, timed by the plugin clock.
     *
     * @param configProvider the configuration (for {@code lookup.session-minutes})
     * @param clock          the clock that times expiry
     */
    public LookupSessions(@NotNull HawkeyeConfigProvider configProvider, @NotNull Clock clock) {
        this.configProvider = configProvider;
        this.sessions = Caffeine.newBuilder()
                .expireAfterAccess(lifetime())
                .ticker(() -> TimeUnit.MILLISECONDS.toNanos(clock.millis()))
                // Maintenance runs on the calling thread, never on the common pool.
                .executor(Runnable::run)
                .build();
    }

    /**
     * The key of a sender's session.
     *
     * @param sender the sender
     * @return the UUID of an entity, or {@code #name} for the console and other senders
     */
    public static @NotNull String key(@NotNull CommandSender sender) {
        return sender instanceof Entity entity ? entity.getUniqueId().toString()
                : "#" + sender.getName().toLowerCase(Locale.ROOT);
    }

    /**
     * A sender's session.
     *
     * @param sender the sender
     * @return the session, or empty when there is none or it expired
     */
    public @NotNull Optional<LookupSession> get(@NotNull CommandSender sender) {
        return Optional.ofNullable(sessions.getIfPresent(key(sender)));
    }

    /**
     * Starts a sender's session, replacing any previous one.
     *
     * @param sender  the sender
     * @param session the new session
     */
    public void put(@NotNull CommandSender sender, @NotNull LookupSession session) {
        applyLifetime();
        sessions.put(key(sender), session);
    }

    /**
     * Changes a sender's session atomically, only while it is still the lookup of {@code query} (the same
     * instance, so a newer lookup of the same text is never touched): a page walk and the exact count running
     * behind it ({@link LookupPager}) both apply their change to the latest state, and neither loses the other's.
     *
     * @param sender the sender
     * @param query  the query of the session to change
     * @param change the change, given the latest state
     * @return the changed session, or empty when the sender has no session of that lookup
     */
    public @NotNull Optional<LookupSession> update(@NotNull CommandSender sender, @NotNull LookupQuery query,
            @NotNull UnaryOperator<LookupSession> change) {
        LookupSession updated = sessions.asMap().computeIfPresent(key(sender),
                (key, current) -> current.query() == query ? change.apply(current) : current);
        return updated != null && updated.query() == query ? Optional.of(updated) : Optional.empty();
    }

    /**
     * Whether a sender has opened another lookup since: {@code false} while theirs is still the one of {@code query},
     * and when it expired or was cleared.
     *
     * @param sender the sender
     * @param query  the query of the lookup (the same instance as its session's)
     * @return {@code true} when their session is of another lookup
     */
    public boolean replaced(@NotNull CommandSender sender, @NotNull LookupQuery query) {
        return get(sender).filter(session -> session.query() != query).isPresent();
    }

    /**
     * Forgets a sender's session.
     *
     * @param sender the sender
     */
    public void clear(@NotNull CommandSender sender) {
        sessions.invalidate(key(sender));
    }

    private void applyLifetime() {
        Duration lifetime = lifetime();
        sessions.policy().expireAfterAccess().ifPresent(expiry -> {
            if (!expiry.getExpiresAfter().equals(lifetime)) {
                expiry.setExpiresAfter(lifetime);
            }
        });
    }

    private @NotNull Duration lifetime() {
        return Duration.ofMinutes(configProvider.get().lookup().sessionMinutes());
    }
}
