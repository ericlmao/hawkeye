package gg.moonrise.hawkeye.core.service.settings;

/** Where the shared settings of this server come from right now. */
public enum GlobalSettingsStatus {

    /** {@code global-settings.enabled} is off: the files are used. */
    OFF,
    /** Global settings are on, but the storage is SQLite: the files are used. */
    NEEDS_DATABASE_SERVER,
    /** Global settings are on, and the table has not been read yet (the database is not connected). */
    CONNECTING,
    /** The table's values are active. */
    ACTIVE
}
