package gg.moonrise.hawkeye.core.service.rollback;

import gg.moonrise.hawkeye.config.provider.HawkeyeConfigProvider;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.rollback.apply.WorldWriter;
import gg.moonrise.hawkeye.core.service.rollback.plan.RollbackPlan;
import gg.moonrise.hawkeye.core.service.thread.ServerThreads;
import gg.moonrise.moss.spring.Disableable;
import gg.moonrise.moss.spring.SpringComponent;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * The previews players are looking at. A preview sends the planned blocks to its player only (the
 * world does not change) and keeps the plan until {@code /hawkeye apply}, {@code cancel}, expiry or the
 * player leaving; cancelling or expiring sends the real blocks back. {@link PreviewView} spreads both over ticks.
 */
@Slf4j
@SpringComponent
@RequiredArgsConstructor
public final class RollbackPreviews implements Disableable {

    private final @NotNull ServerThreads threads;
    private final @NotNull WorldWriter writer;
    private final @NotNull HawkeyeExecutors executors;
    private final @NotNull HawkeyeConfigProvider configProvider;
    private final @NotNull Clock clock;
    /** What players see of their previews; one stays until the last real block is back. */
    private final Map<UUID, PreviewView> views = new ConcurrentHashMap<>();
    private final AtomicLong numbers = new AtomicLong();
    private volatile boolean stopped;

    /**
     * A preview on show.
     *
     * @param request         the operation it previews
     * @param plan            its plan
     * @param events          the plan's events
     * @param player          who sees it
     * @param expiresAtMillis when it expires, Unix milliseconds
     * @param number          tells it apart from every other one
     */
    public record Preview(@NotNull RollbackRequest request, @NotNull RollbackPlan plan, @NotNull EventIdSet events,
            @NotNull Player player, long expiresAtMillis, long number) {
    }

    /**
     * Shows a plan to a player, replacing their previous preview.
     *
     * @param request the operation
     * @param plan    its plan
     * @param player  who sees it
     * @param minutes until it expires
     * @return the preview
     */
    public @NotNull Preview show(@NotNull RollbackRequest request, @NotNull RollbackPlan plan, @NotNull Player player,
            int minutes) {
        // The ids are collected here, off the server thread: there can be millions.
        Preview preview = new Preview(request, plan, EventIdSet.of(plan.eventIds()), player,
                clock.millis() + TimeUnit.MINUTES.toMillis(minutes), numbers.incrementAndGet());
        PreviewView own = new PreviewView(player, threads, writer,
                () -> configProvider.get().rollback().blocksPerTick(), () -> dropWhenOver(player.getUniqueId()));
        if (stopped || !own.isConnected()) {
            return preview;
        }
        UUID uuid = player.getUniqueId();
        views.compute(uuid, (key, existing) -> {
            PreviewView view = existing != null && existing.isOf(player) ? existing : own;
            if (existing != null && existing != view) {
                existing.close();
            }
            view.show(preview);
            return view;
        });
        // Asked again: leaving and stopping drop only the previews that are there.
        if (stopped || !own.isConnected()) {
            discard(uuid);
            return preview;
        }
        try {
            // Names the preview by its number, so one that ends early is not kept in memory until then.
            long number = preview.number();
            executors.maintenance().schedule(() -> expire(uuid, shown -> shown.number() == number), minutes,
                    TimeUnit.MINUTES);
        } catch (RejectedExecutionException e) {
            log.debug("Not scheduling the preview expiry: the plugin is shutting down");
        }
        return preview;
    }

    /**
     * Takes a player's preview to apply it; the player keeps seeing the planned blocks sent so far, which the
     * applied change then makes real. Ends with {@link #putBack}, {@link #applied} or {@link #revert}.
     *
     * @param player the player's UUID
     * @return the preview, or empty when they have none (or it expired)
     */
    public @NotNull Optional<Preview> take(@NotNull UUID player) {
        long now = clock.millis();
        if (expire(player, preview -> preview.expiresAtMillis() <= now)) {
            return Optional.empty();
        }
        return view(player).flatMap(PreviewView::take);
    }

    /**
     * Gives a player the preview back that {@link #take} took, when nothing of it was applied.
     *
     * @param preview the preview
     * @return {@code false} when it expired meanwhile, the player left or they have a newer one
     */
    public boolean putBack(@NotNull Preview preview) {
        return preview.expiresAtMillis() > clock.millis()
                && view(preview.player().getUniqueId()).filter(view -> view.putBack(preview)).isPresent();
    }

    /**
     * Ends a preview that {@link #take} took and that was applied in full: the world shows it now.
     *
     * @param preview the preview
     */
    public void applied(@NotNull Preview preview) {
        UUID player = preview.player().getUniqueId();
        view(player).ifPresent(view -> view.applied(preview));
        dropWhenOver(player);
    }

    /**
     * Ends a preview that {@link #take} took and sends the real blocks to its player.
     *
     * @param preview the preview
     */
    public void revert(@NotNull Preview preview) {
        UUID player = preview.player().getUniqueId();
        view(player).ifPresent(view -> view.revert(preview));
        dropWhenOver(player);
    }

    /**
     * Drops a player's preview and sends the real blocks back.
     *
     * @param player the player's UUID
     * @return whether they had one
     */
    public boolean cancel(@NotNull UUID player) {
        return end(player, preview -> true).isPresent();
    }

    /**
     * Drops a player's preview without sending blocks back, for a player who left: their client
     * dropped the fake blocks with the world, and after a reconnect it shows the real ones.
     *
     * @param player the player's UUID
     * @return whether they had one
     */
    public boolean discard(@NotNull UUID player) {
        PreviewView view = views.remove(player);
        return view != null && view.close();
    }

    /**
     * Whether a player has a preview on show.
     *
     * @param player the player's UUID
     * @return {@code true} when they have one
     */
    public boolean has(@NotNull UUID player) {
        return view(player).filter(PreviewView::hasPreview).isPresent();
    }

    /**
     * Expires every preview due by a time.
     *
     * @param nowMillis the time, Unix milliseconds
     * @return how many expired
     */
    public int expireDue(long nowMillis) {
        return (int) views.keySet().stream()
                .filter(player -> expire(player, preview -> preview.expiresAtMillis() <= nowMillis))
                .count();
    }

    /** Forgets every preview; the players' clients drop the fake blocks when they reconnect. */
    @Override
    public void onDisable() {
        stopped = true;
        views.keySet().forEach(this::discard);
    }

    private boolean expire(@NotNull UUID player, @NotNull Predicate<Preview> due) {
        Optional<Preview> expired = end(player, due);
        expired.ifPresent(preview -> {
            try {
                preview.request().listener().previewExpired(preview.request().mode());
            } catch (RuntimeException e) {
                log.warn("A preview listener failed", e);
            }
        });
        return expired.isPresent();
    }

    private @NotNull Optional<Preview> end(@NotNull UUID player, @NotNull Predicate<Preview> which) {
        Optional<Preview> ended = view(player).flatMap(view -> view.endIf(which));
        dropWhenOver(player);
        return ended;
    }

    /** What a player sees. Someone who left and came back sees nothing of what they had, even if leaving missed it. */
    private @NotNull Optional<PreviewView> view(@NotNull UUID player) {
        Optional<PreviewView> view = Optional.ofNullable(views.get(player));
        if (view.isPresent() && !view.get().isConnected()) {
            views.remove(player, view.get());
            view.get().close();
            return Optional.empty();
        }
        return view;
    }

    private void dropWhenOver(@NotNull UUID player) {
        views.computeIfPresent(player, (key, view) -> view.isOver() ? null : view);
    }
}
