package gg.moonrise.hawkeye;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gg.moonrise.hawkeye.core.repository.network.JobRepository;
import gg.moonrise.hawkeye.core.scheduler.HawkeyeExecutors;
import gg.moonrise.hawkeye.core.service.network.NetworkJobService;
import gg.moonrise.hawkeye.core.sql.Database;
import gg.moonrise.hawkeye.entity.job.JobKind;
import gg.moonrise.hawkeye.entity.query.Area;
import gg.moonrise.hawkeye.entity.query.LookupQuery;
import gg.moonrise.hawkeye.entity.query.RollbackState;
import gg.moonrise.hawkeye.entity.query.ServerScope;
import gg.moonrise.hawkeye.entity.query.TimeWindow;
import gg.moonrise.hawkeye.support.StoppingHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

public class HawkeyePluginStopTest {

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    /** The event writer may drain for many seconds before the rollbacks stop, and would refuse each job meanwhile. */
    @Test
    public void noNetworkJobIsClaimedFromTheMomentThePluginIsDisabled() throws Exception {
        StoppingHawkeyePlugin plugin = MockBukkit.load(StoppingHawkeyePlugin.class);
        TestPlugins.awaitStorage();
        HawkeyeExecutors executors = TestPlugins.bean(HawkeyeExecutors.class);

        // The server disables a plugin before it tells it so, and refuses its tasks from then on.
        Field enabled = JavaPlugin.class.getDeclaredField("isEnabled");
        enabled.setAccessible(true);
        enabled.set(plugin, false);
        assertEquals(List.of("ROLLBACK Alex PENDING"), polledWith(JobKind.ROLLBACK, "Alex"));

        // This gate alone now, and no poll before the stop begins.
        CountDownLatch stopping = new CountDownLatch(1);
        executors.maintenance().execute(() -> {
            try {
                stopping.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        enabled.set(plugin, true);
        List<String> open = new ArrayList<>();
        plugin.whileStopping(() -> {
            stopping.countDown();
            try {
                open.addAll(polledWith(JobKind.RESTORE, "Steve"));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        plugin.disableComponents();
        assertEquals(List.of("ROLLBACK Alex PENDING", "RESTORE Steve PENDING"), open);
    }

    /** Asks this server for a job and returns those that are open once it has looked for them. */
    private static @NotNull List<String> polledWith(@NotNull JobKind kind, @NotNull String issuer) throws Exception {
        TestPlugins.bean(NetworkJobService.class).dispatch(kind, new LookupQuery(
                new ServerScope.Named(Set.of("server")), new Area.Everywhere(), TimeWindow.ALL, Set.of(), Set.of(),
                Set.of(), Set.of(), Set.of(), RollbackState.ANY), issuer, (server, result) -> { })
                .get(10, TimeUnit.SECONDS);
        TestPlugins.bean(HawkeyeExecutors.class).maintenance().submit(() -> { }).get(10, TimeUnit.SECONDS);
        Database database = TestPlugins.awaitStorage().home().database();
        return database.read(connection -> TestPlugins.bean(JobRepository.class).open(connection, database.sql(),
                "server")).stream().map(job -> job.kind() + " " + job.issuer() + " " + job.status()).toList();
    }
}
