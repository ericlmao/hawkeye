package gg.moonrise.hawkeye.core.service.settings;

import java.util.List;
import org.jetbrains.annotations.NotNull;

/** Outcome of {@link GlobalSettingsService#save}. */
public sealed interface SettingsSaveOutcome {

    /**
     * The values were written and are active on this server; the other servers read them within their
     * {@code global-settings.poll-seconds}.
     *
     * @param changed         the keys whose active value changed
     * @param restartRequired files whose changed values only apply after a restart ({@code commands.yml})
     */
    record Saved(@NotNull List<String> changed, @NotNull List<String> restartRequired) implements SettingsSaveOutcome {

        /** Copies the lists. */
        public Saved {
            changed = List.copyOf(changed);
            restartRequired = List.copyOf(restartRequired);
        }
    }

    /**
     * The values were not written: with them the settings would not be valid.
     *
     * @param problems one message per problem, naming its key
     */
    record Rejected(@NotNull List<String> problems) implements SettingsSaveOutcome {

        /** Copies the list. */
        public Rejected {
            problems = List.copyOf(problems);
        }
    }

    /**
     * Nothing was written: global settings are not active.
     *
     * @param status why
     */
    record Unavailable(@NotNull GlobalSettingsStatus status) implements SettingsSaveOutcome {
    }

    /**
     * Writing failed.
     *
     * @param reason the database's error
     */
    record Failed(@NotNull String reason) implements SettingsSaveOutcome {
    }
}
