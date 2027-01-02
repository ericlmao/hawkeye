package gg.moonrise.hawkeye.util.text;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

public class CompletionsTest {

    private static final List<String> NAMES = List.of("Notch", "jeb_", "Dinnerbone");

    @Test
    public void matchesAnywhereIgnoringCase() {
        assertEquals(List.of("Notch", "Dinnerbone"), Completions.containing(NAMES, "N"));
        assertEquals(List.of("jeb_"), Completions.containing(NAMES, "EB"));
        assertEquals(NAMES, Completions.containing(NAMES, ""));
        assertEquals(List.of(), Completions.containing(NAMES, "steve"));
    }

    @Test
    public void onlyTheLastPartIsCompletedHoweverLongTheListIs() {
        assertTrue(Completions.completes("i:iron,gold", "i:iron,old"));
        assertFalse(Completions.completes("i:iron,gold", "i:dirt,old"), "another part differs");

        // On the server thread: 300,000 characters take milliseconds, their square many seconds.
        String list = "i:" + "stone,".repeat(50_000);
        assertTimeout(Duration.ofSeconds(5), () -> {
            assertTrue(Completions.completes(list + "blackstone", list + "stone"));
            assertFalse(Completions.completes(list + "dirt", list + "stone"));
        });
    }
}
