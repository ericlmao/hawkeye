package gg.moonrise.hawkeye.support;

import gg.moonrise.hawkeye.core.storage.shard.StorageManager;
import org.slf4j.LoggerFactory;

/** {@link TestHawkeyePlugin} that starts, but logs an ERROR on the way, as with a component that fails to enable. */
public class StartupErrorHawkeyePlugin extends TestHawkeyePlugin {

    /** The message of the startup error. */
    public static final String ERROR = "A component could not start";

    @Override
    protected void startContext() {
        LoggerFactory.getLogger(StorageManager.class).error(ERROR, new IllegalStateException("broken"));
        super.startContext();
    }
}
