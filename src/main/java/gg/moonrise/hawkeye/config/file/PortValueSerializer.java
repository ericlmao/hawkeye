package gg.moonrise.hawkeye.config.file;

import de.exlll.configlib.Serializer;
import java.util.regex.Pattern;
import org.jetbrains.annotations.NotNull;

/**
 * Reads a port as text, a number ({@code port: 3306}) or a {@code ${NAME}} reference
 * ({@code port: '${HAWKEYE_DB_PORT}'}), and writes a number back as a number, so a file that had
 * {@code port: 0} keeps it unquoted.
 */
public final class PortValueSerializer implements Serializer<String, Object> {

    private static final Pattern DIGITS = Pattern.compile("[0-9]{1,9}");

    @Override
    public @NotNull Object serialize(@NotNull String element) {
        return DIGITS.matcher(element).matches() ? Long.valueOf(element) : element;
    }

    @Override
    public @NotNull String deserialize(@NotNull Object element) {
        if (element instanceof String || element instanceof Number) {
            return element.toString();
        }
        throw new IllegalArgumentException("expected a port number or a ${NAME} reference");
    }
}
