package gg.moonrise.hawkeye.config.file;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import gg.moonrise.hawkeye.config.env.Environment;
import gg.moonrise.hawkeye.util.redact.Redactor;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class StorageSettingsTest {

    private static final Environment NONE = name -> Optional.empty();

    private static final Environment SET = name -> Optional.ofNullable(Map.of(
            StorageSettings.USERNAME_VARIABLE, "alex",
            StorageSettings.PASSWORD_VARIABLE, "s3cr3t",
            "SSL_KEY_PASSWORD", "k3y",
            StorageSettings.HOST_VARIABLE, "db.myserver.com:3306",
            StorageSettings.PORT_VARIABLE, "3307",
            "EMPTY_PORT", "").get(name));

    @Test
    public void aServerEngineWithTheDefaultsAndNoVariableNamesBoth() {
        StorageSettings settings = server("${" + StorageSettings.USERNAME_VARIABLE + "}",
                "${" + StorageSettings.PASSWORD_VARIABLE + "}");
        assertEquals(List.of("storage.username: the environment variable HAWKEYE_DB_USERNAME is not set",
                "storage.password: the environment variable HAWKEYE_DB_PASSWORD is not set"),
                settings.problems("storage", NONE));
        assertEquals(List.of(), settings.problems("storage", SET));
        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> settings.login(NONE));
        assertTrue(failure.getMessage().contains("HAWKEYE_DB_USERNAME"), failure.getMessage());
    }

    @Test
    public void parametersResolveAndTheirSecretsAreHidden() throws ReflectiveOperationException {
        StorageSettings settings = server("${" + StorageSettings.USERNAME_VARIABLE + "}", "literal-pw");
        parameters(settings, Map.of("sslMode", "verify-full", "keyPassword", "${SSL_KEY_PASSWORD}",
                "other", "${MISSING_ONE}"));
        assertEquals(List.of("network.shards[0].storage.parameters.other: the environment variable MISSING_ONE "
                + "is not set"), settings.problems("network.shards[0].storage", SET));
        parameters(settings, Map.of("sslMode", "verify-full", "keyPassword", "${SSL_KEY_PASSWORD}"));
        StorageLogin login = settings.login(SET);
        assertEquals(Map.of("sslMode", "verify-full", "keyPassword", "k3y"), login.parameters());
        assertEquals(List.of("k3y"), login.secrets());
        assertEquals("literal-pw", login.password());
        Redactor redactor = login.redactor();
        assertEquals("user " + Redactor.MASK + " key " + Redactor.MASK + " pw " + Redactor.MASK + " verify-full",
                redactor.scrub("user alex key k3y pw literal-pw verify-full"));
        assertFalse(login.toString().contains("alex") || login.toString().contains("k3y")
                || login.toString().contains("literal-pw"), login.toString());
        String text = settings.toString();
        assertFalse(text.contains(StorageSettings.USERNAME_VARIABLE) || text.contains("literal-pw")
                || text.contains("verify-full") || text.contains("SSL_KEY_PASSWORD"), text);
        assertTrue(text.contains("db.example"), text);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "${HAWKEYE_DB_HOST}  | 0                  | db.myserver.com:3306",
        "db                  | ${HAWKEYE_DB_PORT} | db:3307",
        "db                  | ${EMPTY_PORT}      | db:5432",
        "db:3306             | 3306               | db:3306",
        "::1                 | 0                  | [::1]:5432",
        "[::1]:6000          | 0                  | [::1]:6000",
        "db:3306             | 3307               | storage.host gives port 3306 and storage.port gives 3307; give the port once",
        "db:x                | 0                  | storage.host: the port after the ':' must be a number from 1 to 65535",
        "db:0                | 0                  | storage.host: the port after the ':' must be a number from 1 to 65535",
        "db                  | 70000              | storage.port must be a number from 0 to 65535 (0 for the default)",
        "[::1]x              | 0                  | storage.host must be <host>, <host>:<port> or [<IPv6 address>]:<port>",
        "db.example.com:3306: | 0                 | storage.host must be <host>, <host>:<port> or [<IPv6 address>]:<port>",
        ":3306               | 0                  | storage.host must be set for POSTGRESQL",
        "${MISSING_HOST}     | 0                  | storage.host: the environment variable MISSING_HOST is not set",
    })
    public void theHostMayCarryThePortAndBothMayComeFromTheEnvironment(String host, String port, String expected)
            throws ReflectiveOperationException {
        StorageSettings settings = server("user", "pw");
        set(settings, "host", host);
        set(settings, "port", port);
        if (expected.startsWith("storage.")) {
            assertEquals(List.of(expected), settings.problems("storage", SET));
            IllegalStateException failure = assertThrows(IllegalStateException.class, () -> settings.address(SET));
            assertEquals(expected.replace("storage.", ""), failure.getMessage());
        } else {
            assertEquals(List.of(), settings.problems("storage", SET));
            assertEquals(expected, settings.address(SET).authority());
        }
    }

    private static StorageSettings server(String username, String password) {
        return StorageSettings.server(StorageType.POSTGRESQL, "db.example", 0, "hawkeye", username, password,
                "hawkeye_");
    }

    private static void parameters(StorageSettings settings, Map<String, String> parameters)
            throws ReflectiveOperationException {
        set(settings, "parameters", parameters);
    }

    private static void set(StorageSettings settings, String name, Object value)
            throws ReflectiveOperationException {
        Field field = StorageSettings.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(settings, value);
    }
}
