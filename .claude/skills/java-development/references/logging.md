# Java Logging Examples & Rules

## Logging
Use the project's logging framework (SLF4J via Lombok's `@Slf4j` by default) and never
`System.out.println` or `printStackTrace()`. Use appropriate levels (DEBUG, INFO, WARN,
ERROR), parameterized messages rather than string concatenation, and pass the exception
as the last argument so the stack trace is kept.

Bad:
```java
public class Example {
    public void doSomething() {
        System.out.println("Doing something for " + user);
    }
}
```

Good:
```java
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class Example {
    public void doSomething() {
        log.info("Doing something for {}", user);
    }
}
```

# Unit Testing
New and modified behaviour must be covered by tests that would fail on a plausible bug,
using the project's test framework (JUnit 5 by default). Tests must be isolated,
repeatable, and make meaningful assertions. Run the affected tests before calling the
work done. Test the behaviour, not each method: a test that repeats a branch another test
already asserts, restates a constant or default, checks accessors or pure delegation, or
only proves a library or a mock works adds run time and no signal. Extend an existing
scenario (a row in a table, a step on an existing fixture) before adding a new test. In a
repository with `docs/testing.md`, that policy and its `test-review` skill are binding.

For Paper/Bukkit plugins, use MockBukkit rather than a real server; a real server makes
tests flaky and slow. Use the MockBukkit artifact and package the project already depends
on (`org.mockbukkit.mockbukkit` in v4+, `be.seeseemelk.mockbukkit` in older versions).

Bad:
```java
public class ExampleTest {
    @Test
    public void testDoSomething() {
        Example example = new Example();
        example.doSomething();
        // No assertions, test does not verify behavior
    }
}
```

Good:
```java
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class ExampleTest {
    @Test
    public void testDoSomething() {
        Example example = new Example();
        String result = example.doSomething();
        assertEquals("Expected Result", result);
    }
}
```

Bad (a wiring check every other plugin test already proves, and a server boot per test):
```java
@BeforeEach
public void setUp() {
    server = MockBukkit.mock();
    plugin = MockBukkit.load(ExamplePlugin.class);
}

@Test
public void testPluginEnable() {
    assertTrue(plugin.isEnabled());
}
```

Good MockBukkit example (one boot for the class, each case a step with its own block,
asserting what the plugin did):
```java
import java.util.List;

import org.bukkit.Location;
import org.bukkit.Material;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class BlockLogListenerTest {
    private static ServerMock server;
    private static ExamplePlugin plugin;

    @BeforeAll
    public static void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.load(ExamplePlugin.class);
    }

    @AfterAll
    public static void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void breakingAndPlacingAreLoggedWithTheirActor() {
        PlayerMock alex = server.addPlayer("alex");
        alex.simulateBlockBreak(server.getWorld("world").getBlockAt(0, 64, 0));
        alex.simulateBlockPlace(Material.STONE, new Location(server.getWorld("world"), 1, 64, 0));
        assertEquals(List.of("break alex 0,64,0", "place alex 1,64,0"), plugin.log().lines());
    }
}
```

# Method and Class Visibility
Explicitly declare every production class and method `public`, `protected`, or `private`
according to its API boundary. Do not leave a class or method at default
(package-private) visibility. This makes the intended access level clear and prevents
accidental misuse. Interface methods are implicitly public and need no modifier.

Bad:
```java
class Example {
    void doSomething() {
        // Some implementation
    }
}
public class AnotherExample {
    void doSomethingElse() {
        // Some other implementation
    }
}
```

Good:
```java
public class Example {
    public void doSomething() {
        // Some implementation
    }
}
public class AnotherExample {
    private void doSomethingElse() {
        // Some other implementation
    }
}
public interface ExampleInterface {
    void performAction(); // implicitly public
}
```

# Writing Commands in Paper
For Paper plugins, use the Cloud command framework (v2) with its annotations module.
Avoid the legacy Bukkit `CommandExecutor` system. Use annotations to define commands,
subcommands, arguments, and permissions. Register command classes through the project's
existing mechanism: if it has a command marker interface or a registry that discovers
command beans, implement that; otherwise parse the instance with Cloud's
`AnnotationParser` at startup.

Bad:
```java
public class ExamplePlugin extends JavaPlugin {
    @Override
    public void onEnable() {
        this.getCommand("example").setExecutor(new ExampleCommand());
    }
}
public class ExampleCommand implements CommandExecutor {
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // Command implementation
        return true;
    }
}
```

Good:
```java
public class MyCommand {
    @Command("mycommand")
    @CommandDescription("My example command")
    @Permission("myplugin.mycommand")
    public void exampleMain(CommandSourceStack source) {
        // Command implementation
    }

    @Command("mycommand subcommand")
    @CommandDescription("My example subcommand")
    @Permission("myplugin.mycommand.subcommand")
    public void exampleSub(CommandSourceStack source) {
        // Command implementation
    }

    @Command("mycommand subcommandarg <arg>")
    @CommandDescription("My example command with an argument")
    @Permission("myplugin.mycommand.arg")
    public void exampleArg(
            CommandSourceStack source,
            @Argument("arg") String name
    ) {
        // Command implementation
    }
}

// Registration, when the project has no registry of its own:
annotationParser.parse(new MyCommand());
```

For tab completion, use an `@Suggestions` method that returns the suggestions for the
argument. Match with a case-insensitive `contains` rather than `startsWith`, so partial
input anywhere in the name matches.

Bad:
```java
@Suggestions("players")
public List<String> playerSuggestions(CommandContext<CommandSourceStack> context, String input) {
    return Bukkit.getOnlinePlayers().stream()
            .map(Player::getName)
            .filter(name -> name.startsWith(input))
            .toList();
}
```

Good:
```java
@Command("example <player>")
public void exampleCommand(
        CommandSourceStack source,
        @Argument(value = "player", suggestions = "players") String name
) {
    // Command implementation
}

@Suggestions("players")
public List<String> playerSuggestions(CommandContext<CommandSourceStack> context, String input) {
    String needle = input.toLowerCase(Locale.ROOT);
    return Bukkit.getOnlinePlayers().stream()
            .map(Player::getName)
            .filter(name -> name.toLowerCase(Locale.ROOT).contains(needle))
            .toList();
}
```

# Null Safety
Return `Optional` for values that may be absent instead of returning `null`. Use
`@NotNull` only when a value can never be null.

Annotate method parameters with `@NotNull` or `@Nullable` (the annotation library the
project already uses, such as JetBrains annotations or JSpecify) so null contracts are
explicit and checkable by static analysis. Do not use `Optional` for fields or
parameters.

Bad:
```java
public class Example {
    public String getValue() {
        return null; // Returning null is not safe
    }
    public void setValue(String value) {
        // No null contract, potential NullPointerException
    }
}
```

Good:
```java
import java.util.Optional;

import org.jetbrains.annotations.NotNull;

public class Example {
    public Optional<String> getValue() {
        return Optional.empty(); // Absence is explicit in the type
    }
    public void setValue(@NotNull String value) {
        // Null contract is stated by the annotation
    }
}
```

# Record Usage
Use records for immutable data carriers instead of hand-written classes with final
fields, constructors, and accessors.

Bad:
```java
public class Example {
    private final String name;
    public Example(String name) {
        this.name = name;
    }
    public String getName() {
        return name;
    }
}
```

Good:
```java
public record Example(@NotNull String name) {
}
```

# Thread Safety
Code must be thread-safe wherever it can run on more than one thread: servers, request
handlers, schedulers, and event-driven runtimes such as a game server. Shared mutable
state needs a clear owner thread, a concurrent collection, or explicit synchronization.
