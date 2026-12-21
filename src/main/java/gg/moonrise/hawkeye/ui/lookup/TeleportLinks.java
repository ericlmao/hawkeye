package gg.moonrise.hawkeye.ui.lookup;

import gg.moonrise.hawkeye.core.service.lookup.EventDestination;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import java.math.BigDecimal;
import java.util.function.Function;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.jetbrains.annotations.NotNull;

/** A player click goes straight to the network's router, even for a world absent on this instance. */
public record TeleportLinks(@NotNull String command, boolean allowed,
        @NotNull Function<StoredEvent, EventDestination> destinations) {

    public static final TeleportLinks DEFAULT = new TeleportLinks("", false, EventDestination::recorder);

    private static final Pattern WORLD = Pattern.compile("[\\p{L}\\p{N}_.:/-]+");

    public @NotNull Component location(@NotNull Component rendered, @NotNull StoredEvent event,
            @NotNull EventDestination destination) {
        if (command.isEmpty()) {
            return rendered;
        }
        Component label = withoutClicks(rendered);
        if (!allowed || (!destination.assigned() && command.contains("{server}"))
                || (command.contains("{world}") && !WORLD.matcher(event.world()).matches())) {
            return label;
        }
        String target = "/" + command.replace("{x}", centre(event.x())).replace("{z}", centre(event.z()))
                .replace("{y}", Integer.toString(event.y())).replace("{world}", event.world())
                .replace("{server}", destination.label());
        return label.clickEvent(ClickEvent.runCommand(target));
    }

    /** A nested MiniMessage click would take precedence over the parent's command. */
    private static @NotNull Component withoutClicks(@NotNull Component part) {
        Component clean = part.clickEvent(null);
        return part.children().isEmpty() ? clean : clean.children(part.children().stream()
                .map(TeleportLinks::withoutClicks).toList());
    }

    private static @NotNull String centre(int block) {
        return BigDecimal.valueOf(block + 0.5).toPlainString();
    }
}
