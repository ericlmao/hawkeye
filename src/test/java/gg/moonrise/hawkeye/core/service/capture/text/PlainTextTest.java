package gg.moonrise.hawkeye.core.service.capture.text;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.junit.jupiter.api.Test;

public class PlainTextTest {

    @Test
    public void aComponentBecomesItsPlainTextOnOneLine() {
        Component reason = Component.text("Banned  \n\n", NamedTextColor.RED)
                .append(Component.text("  appeal at example.org\r\nfor help "));

        assertEquals("Banned appeal at example.org for help", PlainText.oneLine(reason));
        assertEquals("a  b", PlainText.oneLine("a  b"), "spaces inside a line are kept");
    }
}
