package gg.moonrise.hawkeye.entity.importer.source;

import org.jetbrains.annotations.NotNull;

/**
 * An id by which a CoreProtect row names something.
 *
 * @param dictionary the table the name is in
 * @param id         the id
 */
public record SourceReference(@NotNull SourceDictionary dictionary, int id) {
}
