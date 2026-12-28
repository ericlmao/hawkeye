package gg.moonrise.hawkeye.entity.update;

import java.util.Arrays;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Which builds {@code auto-update} installs. */
public enum UpdateType {

    /** The latest GitHub release; pre-releases are never taken. */
    RELEASE,
    /** The latest build of the main branch on Jenkins that passed its tests. */
    DEV;

    /**
     * Reads the {@code auto-update-type} setting, in any case.
     *
     * @param text the setting
     * @return the type, empty when there is none of that name
     */
    public static @NotNull Optional<UpdateType> parse(@Nullable String text) {
        return Arrays.stream(values())
                .filter(type -> text != null && type.name().equalsIgnoreCase(text.strip()))
                .findFirst();
    }
}
