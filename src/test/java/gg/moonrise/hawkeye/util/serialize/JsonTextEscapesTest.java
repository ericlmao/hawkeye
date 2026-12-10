package gg.moonrise.hawkeye.util.serialize;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Keys are matched in place unless they hold escapes, and values that contribute nothing are skipped without
 * being built: an escaped key still names {@code text} or {@code extra}, and a skipped value is checked as
 * strictly as a read one.
 */
public class JsonTextEscapesTest {

    @Test
    public void escapedKeysAreReadAndSkippedValuesAreChecked() {
        assertEquals(Optional.of("Excalibur"), JsonText.plain("{\"te\\u0078t\":\"Excalibur\"}"), "an escaped key");
        assertEquals(Optional.of("ab"), JsonText.plain("{\"\\u0065xtra\":[\"b\"],\"text\":\"a\"}"));
        assertEquals(Optional.of("a"), JsonText.plain(
                "{\"text\":\"a\",\"color\":\"\\u0067old \\\"x\\\"\",\"texts\":\"no\",\"tex\":\"no\",\"\":\"no\"}"),
                "keys that only start like text, and escapes inside skipped strings");
        assertEquals(Optional.of("atrue"), JsonText.plain("{\"text\":\"a\",\"extra\":[true,null],\"bold\":false}"));
        assertEquals(Optional.of("1.5"), JsonText.plain("{\"text\":1.5,\"italic\":false,\"n\":-2e3}"));

        assertEquals(Optional.empty(), JsonText.plain("{\"text\":\"a\",\"color\":\"bad \\x\"}"));
        assertEquals(Optional.empty(), JsonText.plain("{\"text\":\"a\",\"color\":\"\\u12\"}"));
        assertEquals(Optional.empty(), JsonText.plain("{\"text\":\"a\",\"color\":\"\\uzzzz\"}"));
        assertEquals(Optional.empty(), JsonText.plain("{\"text\":\"a\",\"bold\":tru}"));
        assertEquals(Optional.empty(), JsonText.plain("{\"text\":\"a\",\"x\":[1,nul]}"));
        assertEquals(Optional.empty(), JsonText.plain("{\"text\":\"a\",\"x\":.5}"));
        assertEquals(Optional.empty(), JsonText.plain("{\"te\\qt\":\"a\"}"));
    }
}
