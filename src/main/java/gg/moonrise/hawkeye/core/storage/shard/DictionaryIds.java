package gg.moonrise.hawkeye.core.storage.shard;

import java.util.Map;
import org.jetbrains.annotations.NotNull;

/**
 * The ids of {@link DictionaryNames}.
 *
 * @param worlds world name to id
 * @param actors actor key to id
 * @param types  namespaced name to id
 */
public record DictionaryIds(@NotNull Map<String, Integer> worlds, @NotNull Map<String, Integer> actors,
        @NotNull Map<String, Integer> types) {
}
