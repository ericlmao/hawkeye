package gg.moonrise.hawkeye.ui.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

public class DialogScreenTest {

    private static final DialogScreen.Close CLOSE = new DialogScreen.Close(Component.text("Close"));
    private static final DialogScreen.Press PRESS = new DialogScreen.Press(Component.text("Search"), answers -> {
    });

    @Test
    public void aTextFieldCutsItsInitialTextToItsMaxLength() {
        DialogScreen.Field.Text text = new DialogScreen.Field.Text("user", Component.text("User"), "abcdefgh", 5);
        assertEquals("abcde", text.initial());
        assertEquals("abc", new DialogScreen.Field.Text("user", Component.text("User"), "abc", 5).initial());
        assertEquals("abcde", new DialogScreen.Field.Text("user", Component.text("User"), "abcde", 5).initial());
    }

    @Test
    public void valuesTheClientWouldRejectAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new DialogScreen.Field.Text("user", Component.text("User"), "", 0));
        assertEquals(1, new DialogScreen.Field.Text("user", Component.text("User"), "", 1).maxLength());
        assertEquals("Max_radius2", new DialogScreen.Field.Toggle("Max_radius2", Component.text("R"), true).key());
        for (String key : List.of("", "a b", "a-b", "a:b", "é")) {
            assertThrows(IllegalArgumentException.class,
                    () -> new DialogScreen.Field.Text(key, Component.text("L"), "", 10), key);
            assertThrows(IllegalArgumentException.class,
                    () -> new DialogScreen.Field.Toggle(key, Component.text("L"), false), key);
        }
        assertEquals(1, screen(1).width());
        assertEquals(1024, screen(1024).width());
        assertThrows(IllegalArgumentException.class, () -> screen(0));
        assertThrows(IllegalArgumentException.class, () -> screen(1025));
        assertThrows(IllegalArgumentException.class, () -> new DialogScreen.Buttons.Listed(List.of(), CLOSE));
    }

    private static @NotNull DialogScreen screen(int width) {
        return new DialogScreen(Component.text("Title"), List.of(), width, List.of(),
                new DialogScreen.Buttons.Choice(PRESS, CLOSE));
    }
}
