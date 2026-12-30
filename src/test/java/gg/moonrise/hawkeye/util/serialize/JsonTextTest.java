package gg.moonrise.hawkeye.util.serialize;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

public class JsonTextTest {

    @Test
    public void readsThePlainTextOfEveryComponentShape() {
        assertEquals(Optional.of("Excalibur"), JsonText.plain("{\"text\":\"Excalibur\",\"italic\":false}"));
        assertEquals(Optional.of("Excalibur"), JsonText.plain(
                "{\"extra\":[{\"text\":\"Ex\",\"color\":\"gold\"},\"cal\",[{\"text\":\"ibur\"}]],\"text\":\"\"}"),
                "text first, then extra, whatever the key order");
        assertEquals(Optional.of("a\"b\\c§d/"), JsonText.plain("\"a\\\"b\\\\c\\u00a7d\\/\""));
        assertEquals(Optional.of(""), JsonText.plain("{\"translate\":\"item.minecraft.stick\",\"with\":[{\"a\":"
                + "[1,2.5e3,true,null]}]}"), "translations contribute nothing");
        assertEquals(Optional.of("12true"), JsonText.plain(" [12, true , null] "));
        assertEquals(Optional.of(""), JsonText.plain("[]"));
        assertEquals(Optional.of("Excalibur"), JsonText.plain("{\"te\\u0078t\":\"Excalibur\"}"), "an escaped key");
        assertEquals(Optional.of("ab"), JsonText.plain("{\"\\u0065xtra\":[\"b\"],\"text\":\"a\"}"));
        assertEquals(Optional.of("a"), JsonText.plain(
                "{\"text\":\"a\",\"color\":\"\\u0067old \\\"x\\\"\",\"texts\":\"no\",\"tex\":\"no\",\"\":\"no\"}"),
                "keys that only start like text, and escapes inside skipped strings");
        assertEquals(Optional.of("atrue"), JsonText.plain("{\"text\":\"a\",\"extra\":[true,null],\"bold\":false}"));
        assertEquals(Optional.of("1.5"), JsonText.plain("{\"text\":1.5,\"italic\":false,\"n\":-2e3}"));
    }

    /** Values that contribute nothing are skipped without being built, and checked as strictly as read ones. */
    @Test
    public void refusesWhatIsNotStrictJsonInReadAndInSkippedValues() {
        for (String input : List.of(
                "[Chapter one]",
                "{text:\"a\"}",
                "{\"text\":\"a\"} trailing",
                "\"unterminated",
                "\"bad \\x escape\"",
                "[".repeat(100) + "]".repeat(100),
                "{\"text\":\"a\",}",
                "{\"te\\qt\":\"a\"}",
                "{\"text\":\"a\",\"color\":\"bad \\x\"}",
                "{\"text\":\"a\",\"color\":\"\\u12\"}",
                "{\"text\":\"a\",\"color\":\"\\uzzzz\"}",
                "{\"text\":\"a\",\"bold\":tru}",
                "{\"text\":\"a\",\"x\":[1,nul]}",
                "{\"text\":\"a\",\"x\":.5}")) {
            assertEquals(Optional.empty(), JsonText.plain(input), input);
        }
    }
}
