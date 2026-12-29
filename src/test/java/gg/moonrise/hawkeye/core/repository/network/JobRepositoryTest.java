package gg.moonrise.hawkeye.core.repository.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.sql.SqlWork;
import gg.moonrise.hawkeye.core.sql.SqliteHarness;
import gg.moonrise.hawkeye.entity.job.JobKind;
import gg.moonrise.hawkeye.entity.job.JobStatus;
import gg.moonrise.hawkeye.entity.job.NetworkJob;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class JobRepositoryTest {

    @TempDir
    private Path folder;

    private SqliteHarness harness;
    private final JobRepository jobs = new JobRepository();

    @BeforeEach
    public void setUp() throws SQLException {
        harness = SqliteHarness.open(folder);
    }

    @AfterEach
    public void tearDown() {
        harness.close();
    }

    @Test
    public void aJobIsClaimedOnceFinishedAndPrunedOrAbandonedWhenStuck() throws SQLException {
        long id = insert("creative", 1000);
        List<NetworkJob> pending = open();
        assertEquals(1, pending.size());
        assertEquals(JobKind.ROLLBACK, pending.getFirst().kind());
        boolean first = read(connection -> jobs.claim(connection, harness.database().sql(), id, "mine", 1100));
        boolean second = read(connection -> jobs.claim(connection, harness.database().sql(), id, "other", 1200));
        assertTrue(first);
        assertFalse(second);
        assertTrue((boolean) read(connection -> jobs.claim(connection, harness.database().sql(), id, "mine", 1300)),
                "a claim whose answer was lost can be repeated");
        assertEquals(List.of("mine"), open().stream().map(NetworkJob::result).toList(), "whoever claimed it finds it");
        assertEquals(0, abandon("mine"), "a server does not give up what it runs");

        // a finished job carries its result, whatever comes later, and is pruned
        assertFalse(finish(id, "other", JobStatus.FAILED, "failed|no"));
        assertTrue(finish(id, "mine", JobStatus.DONE, "ok|1|0|0|5"));
        assertFalse(finish(id, "mine", JobStatus.FAILED, "failed|late"));
        assertFalse((boolean) read(connection -> jobs.claim(connection, harness.database().sql(), id, "mine", 2500)));
        NetworkJob job = read(connection -> jobs.byIds(connection, harness.database().sql(), List.of(id))).getFirst();
        assertEquals(JobStatus.DONE, job.status());
        assertEquals("ok|1|0|0|5", job.result());
        assertEquals(1, (int) read(connection -> jobs.prune(connection, harness.database().sql(), 3000)));

        // a job claimed by an earlier run that never finished it is abandoned, whatever its clock said
        long stuck = insert("creative", 1000);
        read(connection -> jobs.claim(connection, harness.database().sql(), stuck, "before", 9000));
        assertEquals(1, abandon("mine"));
        NetworkJob abandoned = read(connection -> jobs.byIds(connection, harness.database().sql(), List.of(stuck)))
                .getFirst();
        assertEquals(JobStatus.FAILED, abandoned.status());
    }

    private List<NetworkJob> open() throws SQLException {
        return read(connection -> jobs.open(connection, harness.database().sql(), "creative"));
    }

    private boolean finish(long id, String claim, JobStatus status, String result) throws SQLException {
        return read(connection -> jobs.finish(connection, harness.database().sql(), id, claim, status, result, 2000));
    }

    private int abandon(String claim) throws SQLException {
        return read(connection -> jobs.abandon(connection, harness.database().sql(), "creative", claim, "gone", 5000));
    }

    private long insert(String target, long now) throws SQLException {
        return read(connection -> jobs.insert(connection, harness.database().sql(), target, JobKind.ROLLBACK,
                "survival", "Alex", "v=1", now));
    }

    private <T> T read(SqlWork<T> work) throws SQLException {
        return harness.database().read(work);
    }
}
