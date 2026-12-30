package gg.moonrise.hawkeye.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.core.repository.coreprotect.source.CoreProtectFixture;
import gg.moonrise.hawkeye.core.repository.coreprotect.source.CoreProtectFixture.Layout;
import gg.moonrise.hawkeye.core.service.importer.ImportListener;
import gg.moonrise.hawkeye.core.service.importer.ImportOutcome;
import gg.moonrise.hawkeye.core.service.importer.ImportProgress;
import gg.moonrise.hawkeye.core.service.importer.ImportScenario;
import gg.moonrise.hawkeye.core.service.importer.ImportService;
import gg.moonrise.hawkeye.support.TestCommandManager;
import gg.moonrise.hawkeye.support.TestHawkeyePlugin;
import gg.moonrise.hawkeye.support.TestPlugins;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jetbrains.annotations.NotNull;
import org.sqlite.JDBC;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;

public class ImportCommandTest {

    private static final String SKIPPED = "Skipped 6 row(s): 2 older than 2025-01-01, which Hawkeye cannot store; 1 "
            + "with no Hawkeye equivalent; 2 sign snapshots kept in other events; 1 with an unknown world, material, "
            + "entity or position.";

    @TempDir
    private Path folder;

    private ServerMock server;
    private TestHawkeyePlugin plugin;
    private TestCommandManager commands;
    private ConsoleCommandSenderMock console;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        plugin = TestPlugins.load();
        TestPlugins.awaitStorage();
        console = server.getConsoleSender();
        commands = RollbackTestSupport.commands();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void theConsoleImportsADatabaseAndRunningItAgainContinuesAndNamesRowsLeftForTheNextRun()
            throws Exception {
        Path source = scenario();

        commands.run(console, "hawkeye import coreprotect " + source);

        List<String> replies = RollbackTestSupport.tickUntilReply(server, console, "Skipped");
        assertEquals("Importing CoreProtect history from sqlite " + source.resolve("database.db") + ". Use "
                + "/he import status to follow it.", replies.getFirst());
        assertTrue(replies.get(1).startsWith("Import done: 19 event(s) imported from sqlite "), replies.toString());
        assertTrue(replies.get(1).endsWith(" (19 from this database in all)."), replies.toString());
        assertEquals(SKIPPED, replies.get(2));
        assertEquals(3, replies.size(), replies.toString());
        assertEquals(ImportScenario.EVENTS, ImportScenario.all().size());

        try (CoreProtectFixture db = CoreProtectFixture.sqlite(source.resolve("database.db"), Layout.CURRENT)) {
            // Logged while the next import runs: stamped after its start.
            long soon = System.currentTimeMillis() / 1000 + 3_600;
            db.execute("INSERT INTO {prefix}chat (time, user, wid, x, y, z, message) VALUES (" + soon
                    + ", 1, 1, 0, 70, 0, 'still logging')");
        }
        commands.run(console, "he import coreprotect " + source.resolve("database.db"));

        List<String> again = RollbackTestSupport.tickUntilReply(server, console, "too recently");
        assertEquals("Continuing the CoreProtect import from sqlite " + source.resolve("database.db") + ": 19 "
                + "event(s) were imported before.", again.getFirst());
        assertTrue(again.get(1).startsWith("Import done: 0 event(s)"), again.toString());
        assertEquals("About 1 row(s) were logged too recently or while the import ran; the next run of "
                + "/he import coreprotect imports them.", again.get(2));
        assertEquals(3, again.size(), "nothing was skipped this time: " + again);
    }

    @Test
    public void aMissingSourceStartsNothingAndStatusAndCancelTellOfARunningImportThatRefusesASecondOne()
            throws Exception {
        // Without a source, CoreProtect's own folder.
        commands.run(console, "hawkeye import coreprotect");
        Path expected = plugin.getDataPath().toAbsolutePath().getParent().resolve("CoreProtect");
        RollbackTestSupport.tickUntilReply(server, console, "No CoreProtect database found at " + expected + ".");
        commands.run(console, "hawkeye import status");
        assertEquals(List.of("No import is running."), RollbackTestSupport.tickUntilReply(server, console,
                "No import"));
        commands.run(console, "hawkeye import cancel");
        assertEquals(List.of("No import is running."), RollbackTestSupport.tickUntilReply(server, console,
                "No import"));

        Path source = scenario();
        ImportService service = TestPlugins.bean(ImportService.class);
        CountDownLatch opened = new CountDownLatch(1);
        CountDownLatch hold = new CountDownLatch(1);
        CompletableFuture<ImportOutcome> running = service.start(source.toString(), new ImportListener() {
            @Override
            public void started(@NotNull ImportProgress progress) {
                opened.countDown();
                await(hold);
            }
        });
        try {
            assertTrue(opened.await(20, TimeUnit.SECONDS));
            commands.run(console, "hawkeye import status");
            String status = RollbackTestSupport.tickUntilReply(server, console, "Importing from").getFirst();
            assertTrue(status.startsWith("Importing from sqlite " + source.resolve("database.db") + " for "), status);
            assertTrue(status.endsWith(": 0 event(s) (0 in all), 0% read, 0 events/s."), status);

            commands.run(console, "hawkeye import coreprotect " + source);
            RollbackTestSupport.tickUntilReply(server, console, "An import is already running; see /he import "
                    + "status.");

            commands.run(console, "he import cancel");
            assertEquals(List.of("Stopping the import after the current batch..."),
                    RollbackTestSupport.tickUntilReply(server, console, "Stopping"));
        } finally {
            hold.countDown();
        }
        ImportOutcome.Cancelled cancelled = assertInstanceOf(ImportOutcome.Cancelled.class,
                running.get(20, TimeUnit.SECONDS));
        assertEquals(0, cancelled.totals().imported());
    }

    /** Opening can take minutes: a driver is downloaded, a large database is counted. Nothing may say it is over. */
    @Test
    public void anImportThatStillOpensItsSourceIsShownAsRunningAndThenAsStopping() throws Exception {
        Path source = scenario();
        ImportService service = TestPlugins.bean(ImportService.class);
        CompletableFuture<ImportOutcome> running;
        try (Connection lock = new JDBC().connect("jdbc:sqlite:" + source.resolve("database.db"), new Properties());
                Statement statement = lock.createStatement()) {
            // The import waits for the lock as soon as it reads the file.
            statement.execute("BEGIN EXCLUSIVE");
            running = service.start(source.toString(), ImportListener.NONE);
            commands.run(console, "hawkeye import status");
            assertEquals(List.of("An import is starting: it is still opening its source."),
                    RollbackTestSupport.tickUntilReply(server, console, "import is"));

            commands.run(console, "hawkeye import cancel");
            RollbackTestSupport.tickUntilReply(server, console, "Stopping");
            commands.run(console, "hawkeye import status");
            assertEquals(List.of("Stopping the import after the current batch..."),
                    RollbackTestSupport.tickUntilReply(server, console, "import"));
            assertFalse(running.isDone(), "it was still opening");
            statement.execute("ROLLBACK");
        }
        ImportOutcome.Cancelled cancelled = assertInstanceOf(ImportOutcome.Cancelled.class,
                running.get(20, TimeUnit.SECONDS));
        assertEquals(0, cancelled.totals().imported());
        commands.run(console, "hawkeye import status");
        RollbackTestSupport.tickUntilReply(server, console, "No import is running.");
    }

    private @NotNull Path scenario() throws Exception {
        Path dir = Files.createDirectories(folder.resolve("CoreProtect"));
        try (CoreProtectFixture db = CoreProtectFixture.sqlite(dir.resolve("database.db"), Layout.CURRENT)) {
            ImportScenario.populate(db, "25.0");
        }
        return dir;
    }

    private static void await(@NotNull CountDownLatch latch) {
        try {
            latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
