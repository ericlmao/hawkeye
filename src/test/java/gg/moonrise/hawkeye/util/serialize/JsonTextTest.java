package gg.moonrise.hawkeye.util.serialize;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
    }

    @Test
    public void refusesWhatIsNotStrictJson() {
        assertEquals(Optional.empty(), JsonText.plain("[Chapter one]"));
        assertEquals(Optional.empty(), JsonText.plain("{text:\"a\"}"));
        assertEquals(Optional.empty(), JsonText.plain("{\"text\":\"a\"} trailing"));
        assertEquals(Optional.empty(), JsonText.plain("\"unterminated"));
        assertEquals(Optional.empty(), JsonText.plain("\"bad \\x escape\""));
        assertEquals(Optional.empty(), JsonText.plain("[".repeat(100) + "]".repeat(100)), "too deep");
        assertEquals(Optional.empty(), JsonText.plain("{\"text\":\"a\",}"));
    }
}
