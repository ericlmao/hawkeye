package gg.moonrise.hawkeye.core.update;

import gg.moonrise.hawkeye.entity.update.UpdateType;
import java.net.URI;
import org.jetbrains.annotations.NotNull;

/** Where builds are published. The jar lies next to its description. */
@FunctionalInterface
public interface UpdateSources {

    /**
     * The address that always describes the newest build of a type.
     *
     * @param type the type
     * @return the address of its {@code hawkeye-update.json}
     */
    @NotNull URI manifest(@NotNull UpdateType type);
}
