package gg.moonrise.hawkeye.core.storage.shard;

import gg.moonrise.hawkeye.entity.actor.Actor;
import java.util.Collection;
import java.util.Set;
import org.jetbrains.annotations.NotNull;

/**
 * What a batch of events needs from a shard's dictionaries.
 *
 * @param worlds world names
 * @param actors actors, each key once
 * @param types  namespaced names
 */
public record DictionaryNames(@NotNull Set<String> worlds, @NotNull Collection<Actor> actors,
        @NotNull Set<String> types) {
}
