package gg.moonrise.hawkeye.support;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.jetbrains.annotations.NotNull;

/**
 * Looks for the login of a refused connection in what an operator gets to see. It does not use the plugin's own
 * redactor, and its failures show neither the user (that of a test server exists) nor the password.
 *
 * @param user     the user name, looked for where it stands on its own: it can be part of a class or a table name
 * @param password the password, looked for everywhere
 */
public record HiddenCredentials(@NotNull String user, @NotNull String password) {

    /**
     * Fails when a text shows one of them.
     *
     * @param shown the text; without the database's address, whose name can be the user's
     */
    public void assertNotIn(@NotNull String shown) {
        // A likely user name is in the plugin's package, so in every stack trace, and in the folder of the checkout.
        String text = shown.replace("gg.moonrise.hawkeye", "").replace(System.getProperty("user.dir"), "");
        Pattern name = Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(user) + "(?![A-Za-z0-9_])");
        String masked = name.matcher(text.replace(password, "[THE PASSWORD]")).replaceAll("[THE USER]");
        assertFalse(text.contains(password) || name.matcher(text).find(), () -> "shows a credential: " + masked);
    }

    /**
     * Every message a printed exception shows: its own, its causes', the suppressed and the next ones'.
     *
     * @param error the exception
     * @return the messages, its own first
     */
    public static @NotNull List<String> messages(@NotNull Throwable error) {
        List<String> messages = new ArrayList<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Throwable> pending = new ArrayList<>(List.of(error));
        while (!pending.isEmpty()) {
            Throwable next = pending.removeFirst();
            if (!seen.add(next)) {
                continue;
            }
            messages.add(String.valueOf(next.getMessage()));
            if (next.getCause() != null) {
                pending.add(next.getCause());
            }
            pending.addAll(List.of(next.getSuppressed()));
            if (next instanceof SQLException sql && sql.getNextException() != null) {
                pending.add(sql.getNextException());
            }
        }
        return messages;
    }
}
