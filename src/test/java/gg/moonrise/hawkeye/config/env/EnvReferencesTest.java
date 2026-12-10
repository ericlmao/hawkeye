package gg.moonrise.hawkeye.config.env;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

public class EnvReferencesTest {

    private static final Environment ENVIRONMENT = name -> Optional.ofNullable(Map.of(
            "DB_USER", "alex",
            "DB_PASSWORD", "s3cr3t",
            "EMPTY", "",
            "LOOP", "${DB_PASSWORD}",
            "DOLLAR", "a$1\\b").get(name));

    @Test
    public void referencesAreReplacedOnceAndEverythingElseStaysLiteral() {
        Map<String, EnvValue.Resolved> cases = new LinkedHashMap<>();
        cases.put("hawkeye", new EnvValue.Resolved("hawkeye", false));
        cases.put("", new EnvValue.Resolved("", false));
        cases.put("redis://${DB_USER}:${DB_PASSWORD}@localhost:6379/${DB_USER}",
                new EnvValue.Resolved("redis://alex:s3cr3t@localhost:6379/alex", true));
        // An empty variable is a value, not an unset one.
        cases.put("${EMPTY}", new EnvValue.Resolved("", true));
        for (String malformed : List.of("${", "${DB_USER", "$DB_USER", "${1DB}", "${DB-USER}", "${}", "$ {DB_USER}")) {
            cases.put(malformed, new EnvValue.Resolved(malformed, false));
        }
        cases.put("${${DB_USER}", new EnvValue.Resolved("${alex", true));
        // A substituted value is not expanded again, and its replacement characters are taken literally.
        cases.put("${LOOP}", new EnvValue.Resolved("${DB_PASSWORD}", true));
        cases.put("${DOLLAR}", new EnvValue.Resolved("a$1\\b", true));

        cases.forEach((text, expected) -> assertEquals(expected, EnvReferences.resolve(text, ENVIRONMENT), text));
    }

    @Test
    public void unsetVariablesAreListedByNameOnce() {
        assertEquals(new EnvValue.Unset(List.of("NOPE", "OTHER")),
                EnvReferences.resolve("${NOPE}:${DB_PASSWORD}:${OTHER}:${NOPE}", ENVIRONMENT));
        assertEquals(List.of("NOPE"), EnvReferences.unset("x${NOPE}", ENVIRONMENT));
        assertEquals(List.of(), EnvReferences.unset("${DB_USER}", ENVIRONMENT));
    }

    @Test
    public void neitherAFailureNorAValueShowsTheSecret() {
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> EnvReferences.require("${DB_PASSWORD}${NOPE}", ENVIRONMENT, "storage.password"));
        assertEquals("storage.password: the environment variable NOPE is not set", failure.getMessage());
        EnvValue.Resolved resolved = EnvReferences.require("${DB_PASSWORD}", ENVIRONMENT, "storage.password");
        assertEquals("s3cr3t", resolved.value());
        assertFalse(resolved.toString().contains("s3cr3t"), resolved.toString());
    }
}
