package gg.moonrise.hawkeye.ui.dialog;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.support.dialog.DialogPlayer;
import gg.moonrise.hawkeye.support.dialog.FakeDialogParts;
import gg.moonrise.hawkeye.support.dialog.ShownDialog;
import io.papermc.paper.registry.data.dialog.DialogBase;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.kyori.adventure.dialog.DialogLike;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

public class PaperDialogScreensTest {

    private static final Component TITLE = Component.text("Lookup", NamedTextColor.GOLD);
    private static final List<Component> BODY = List.of(Component.text("1. Alex broke stone"),
            Component.text("2. Steve placed dirt", NamedTextColor.GRAY));
    private static final List<DialogScreen.Field> FIELDS = List.of(
            new DialogScreen.Field.Text("user", Component.text("User"), "Alex", 16),
            new DialogScreen.Field.Text("time", Component.text("Time"), "1h", 8),
            new DialogScreen.Field.Toggle("count", Component.text("Count only"), true),
            new DialogScreen.Field.Toggle("network", Component.text("Network"), false));

    private final PaperDialogScreens screens = new PaperDialogScreens();
    private ServerMock server;
    private DialogPlayer alex;

    @BeforeEach
    public void setUp() {
        server = MockBukkit.mock();
        alex = new DialogPlayer(server, "Alex");
        server.addPlayer(alex);
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aScreenIsShownOnceAsAPaperDialogWhoseButtonsPassWhatWasEntered() {
        assertTrue(screens.supported());
        assertTrue(alex.lastDialog().isEmpty());
        AtomicReference<DialogAnswers> received = new AtomicReference<>();

        ShownDialog shown = show(listed(250, press("Other", answers -> {
        }), press("Search", received::set)));

        assertEquals(TITLE, shown.title());
        assertEquals(BODY, shown.body());
        assertSame(BODY.get(1), shown.body().get(1));
        assertEquals(List.of("1. Alex broke stone", "2. Steve placed dirt"), shown.plainBody());
        assertEquals(List.of(250, 250), shown.bodyWidths());
        assertEquals(DialogBase.DialogAfterAction.CLOSE, shown.afterAction());
        assertFalse(shown.pause());
        assertTrue(shown.canCloseWithEscape());
        assertNull(shown.base().externalTitle());

        assertEquals(List.of("user", "time", "count", "network"), List.copyOf(shown.inputLabels().keySet()));
        assertEquals(Map.of("user", "User", "time", "Time", "count", "Count only", "network", "Network"),
                shown.inputLabels());
        assertEquals(Map.of("user", "Alex", "time", "1h"), shown.textInitials());
        assertEquals(Map.of("user", 16, "time", 8), shown.maxLengths());
        assertEquals(Map.of("user", 250, "time", 250), shown.textWidths());
        assertEquals(Map.of("count", true, "network", false), shown.toggleInitials());

        assertEquals(1, shown.options("Search").uses());
        assertEquals(Duration.ofHours(1), shown.options("Search").lifetime());
        shown.press("Search", Map.of("user", "Steve", "time", "2d"), Map.of("count", false, "network", true));
        assertEquals(new DialogAnswers(Map.of("user", "Steve", "time", "2d"),
                Map.of("count", false, "network", true)), received.get());

        ShownDialog choice = show(new DialogScreen(TITLE, BODY, 200, FIELDS, new DialogScreen.Buttons.Choice(
                press("Apply", answers -> {
                }), new DialogScreen.Close(Component.text("Cancel")))));
        assertTrue(choice.isChoice());
        assertEquals(List.of("Apply"), choice.buttons());
        assertEquals("Cancel", choice.exit());
        assertNull(choice.exitButton().action());
        assertEquals(100, choice.button("Apply").width());

        AtomicReference<DialogAnswers> saved = new AtomicReference<>();
        ShownDialog slider = show(new DialogScreen(TITLE, BODY, 300, List.of(
                new DialogScreen.Field.Range("size", Component.text("Page size"), 1, 100, 8),
                new DialogScreen.Field.Text("alias__1", Component.text("Aliases"), false, "co", 32, 120)),
                new DialogScreen.Buttons.Listed(List.of(new DialogScreen.Press(Component.text("Save"),
                        Component.text("Writes it"), saved::set)), new DialogScreen.Close(Component.text("Close")))));
        FakeDialogParts.FakeNumberRangeInput range = slider.ranges().getFirst();
        assertEquals(List.of(1f, 100f, 8f, 1f, 300f),
                List.of(range.start(), range.end(), range.initial(), range.step(), (float) range.width()));
        assertEquals(Map.of("alias__1", 120), slider.textWidths(), "a box narrower than the dialog");
        assertFalse(((FakeDialogParts.FakeTextInput) slider.inputs().get(1)).labelVisible());
        assertEquals(Component.text("Writes it"), slider.button("Save").tooltip());
        slider.press("Save", Map.of("alias__1", "co"), Map.of(), Map.of("size", 12.4f));
        assertEquals(Optional.of(12), saved.get().number("size"), "a slider's value, whole");
        assertEquals("co", saved.get().text("alias__1"));
    }

    @Test
    public void listedButtonsKeepTheirOrderAndSpreadOverAtMostThreeColumns() {
        DialogScreen.Press first = press("First", answers -> {
        });
        DialogScreen.Press second = press("Second", answers -> {
        });
        DialogScreen.Press third = press("Third", answers -> {
        });
        DialogScreen.Press fourth = press("Fourth", answers -> {
        });

        ShownDialog one = show(listed(200, first));
        assertFalse(one.isChoice());
        assertEquals(List.of("First"), one.buttons());
        assertEquals("Close", one.exit());
        assertEquals(1, one.columns());
        assertNull(one.exitButton().action(), "the exit button only closes");

        assertEquals(2, show(listed(200, first, second)).columns());
        assertEquals(3, show(listed(200, first, second, third)).columns());
        ShownDialog four = show(listed(200, first, second, third, fourth));
        assertEquals(List.of("First", "Second", "Third", "Fourth"), four.buttons());
        assertEquals(3, four.columns());
        assertEquals(100, four.button("Fourth").width());
        assertEquals(100, four.exitButton().width());
    }

    @Test
    public void whatTheClientLeftOutArrivesEmptyAndUnticked() {
        AtomicReference<DialogAnswers> received = new AtomicReference<>();
        ShownDialog shown = show(listed(200, press("Search", received::set)));

        shown.press("Search", Map.of("user", "Steve"), Map.of());

        DialogAnswers answers = received.get();
        assertEquals("Steve", answers.text("user"));
        assertEquals("", answers.text("time"));
        assertFalse(answers.toggle("count"));
        assertFalse(answers.toggle("network"));
        assertEquals(Map.of("user", "Steve", "time", ""), answers.texts());
        assertEquals(Map.of("count", false, "network", false), answers.toggles());
    }

    @Test
    public void aFailingHandlerDoesNotReachTheCaller() {
        ShownDialog shown = show(listed(200, press("Search", answers -> {
            throw new IllegalStateException("handler failed");
        })));

        assertDoesNotThrow(() -> shown.press("Search", Map.of(), Map.of()));
    }

    @Test
    public void aDialogThatCannotBeShownReportsFalseAndOldServersShowNone() {
        FailingPlayer steve = new FailingPlayer(server, "Steve");
        server.addPlayer(steve);
        DialogScreen screen = listed(200, press("Search", answers -> {
        }));

        assertFalse(screens.show(steve, screen));
        assertEquals(0, steve.dialogCount());

        NoDialogScreens none = new NoDialogScreens();
        assertFalse(none.supported());
        assertFalse(none.show(alex, screen));
        assertEquals(0, alex.dialogCount());
    }

    private @NotNull ShownDialog show(@NotNull DialogScreen screen) {
        int before = alex.dialogCount();
        assertTrue(screens.show(alex, screen));
        assertEquals(before + 1, alex.dialogCount());
        return alex.lastDialog().orElseThrow();
    }

    private static @NotNull DialogScreen listed(int width, @NotNull DialogScreen.Press @NotNull ... actions) {
        return new DialogScreen(TITLE, BODY, width, FIELDS, new DialogScreen.Buttons.Listed(List.of(actions),
                new DialogScreen.Close(Component.text("Close"))));
    }

    private static @NotNull DialogScreen.Press press(@NotNull String label,
            @NotNull Consumer<DialogAnswers> handler) {
        return new DialogScreen.Press(Component.text(label), handler);
    }

    /** A player whose client cannot be sent a dialog. */
    private static final class FailingPlayer extends DialogPlayer {

        private FailingPlayer(@NotNull ServerMock server, @NotNull String name) {
            super(server, name);
        }

        @Override
        public void showDialog(@NotNull DialogLike dialog) {
            throw new IllegalStateException("the connection is gone");
        }
    }
}
