package gg.moonrise.hawkeye.config.provider;

import java.util.List;
import org.jetbrains.annotations.NotNull;

/** Outcome of handing the database's global settings to {@link HawkeyeConfigProvider}. */
public sealed interface GlobalResult {

    /**
     * The values are now active.
     *
     * @param changed         the keys whose value changed, in table order
     * @param restartRequired files whose changed values only apply after a restart ({@code commands.yml})
     */
    record Applied(@NotNull List<String> changed, @NotNull List<String> restartRequired) implements GlobalResult {

        /** Copies the lists. */
        public Applied {
            changed = List.copyOf(changed);
            restartRequired = List.copyOf(restartRequired);
        }
    }

    /** The values are the active ones already, or global settings are off and nothing was active. */
    record Unchanged() implements GlobalResult {
    }

    /**
     * The values cannot be used; the previous settings stay active.
     *
     * @param problems one message per problem, naming its key
     */
    record Rejected(@NotNull List<String> problems) implements GlobalResult {

        /** Copies the list. */
        public Rejected {
            problems = List.copyOf(problems);
        }
    }
}
