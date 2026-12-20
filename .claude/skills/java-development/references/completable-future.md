# CompletableFuture Patterns & Rules

## CompletableFuture Usage
Use `CompletableFuture` for asynchronous work instead of creating threads by hand. This
gives control over execution, composition, and error handling.

Always pass an executor you control. Do not run long-running or blocking work on the
default `ForkJoinPool.commonPool()`; it causes thread starvation. Inject the executor (or
own it in a component with a lifecycle) and shut it down when the application or plugin
stops. Handle failures with `exceptionally`/`handle`/`whenComplete` so errors are logged
rather than lost.

Bad:
```java
public class Example {
    public void performAsyncOperation() {
        new Thread(() -> {
            // Some long-running operation
        }).start();

        CompletableFuture.supplyAsync(this::loadData); // runs on the common pool
    }
}
```

Good:
```java
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Slf4j
@RequiredArgsConstructor
public class Example {
    private final Executor ioExecutor; // bounded pool owned and shut down elsewhere

    public CompletableFuture<Data> performAsyncOperation() {
        return CompletableFuture.supplyAsync(this::loadData, ioExecutor)
                .whenComplete((data, error) -> {
                    if (error != null) {
                        log.error("Failed to load data", error);
                    }
                });
    }
}
```

# Result-Driven Development
Define the possible outcomes of an operation first, then build the implementation
around them. Sealed interfaces with record implementations make each result explicit,
type-safe, and exhaustively handled by `switch`. Prefer this over `boolean` returns,
magic values, or exceptions for expected outcomes.

Bad:
```java
public class PurchaseService {
    public boolean buyItem(int balance, int price) {
        return balance >= price;
    }
}

// Caller cannot tell why it failed
if (service.buyItem(100, 150)) {
    log.info("Purchase complete");
} else {
    log.warn("Something went wrong");
}
```

Good:
```java
public sealed interface PurchaseResult {
    record Success(int remainingBalance) implements PurchaseResult {}
    record InsufficientFunds(int missing) implements PurchaseResult {}
}

public class PurchaseService {
    public PurchaseResult buyItem(int balance, int price) {
        if (balance < price) {
            return new PurchaseResult.InsufficientFunds(price - balance);
        }
        return new PurchaseResult.Success(balance - price);
    }
}

// Caller handles every outcome; the compiler flags a missing case
String message = switch (service.buyItem(100, 50)) {
    case PurchaseResult.Success success -> "Purchase complete, " + success.remainingBalance() + " left";
    case PurchaseResult.InsufficientFunds failure -> "You need " + failure.missing() + " more";
};
```

# Maintainable and Readable Code
Code should be easy to read, understand, and maintain. Avoid large methods that perform
several unrelated tasks. Prefer small, single-purpose methods and extract reusable logic
into utility classes where appropriate.

Bad:
```java
public class RewardService {
    public void processAccount(Account account) {
        if (account == null) {
            return;
        }

        String name = account.getName().trim().toLowerCase();
        System.out.println("Processing account: " + name);

        if (account.getBalance() < 0) {
            account.setBalance(0);
        }

        int reward = account.getLevel() * 100;
        if (reward > 1000) {
            reward = 1000;
        }

        account.deposit(reward);
        System.out.println("Gave " + reward + " coins to " + name);
    }
}
```

Good:
```java
@Slf4j
public class RewardService {
    public void processAccount(@NotNull Account account) {
        clearNegativeBalance(account);

        int reward = RewardUtils.calculateReward(account.getLevel());
        account.deposit(reward);

        log.info("Gave {} coins to {}", reward, account.getName());
    }

    private void clearNegativeBalance(Account account) {
        if (account.getBalance() < 0) {
            account.setBalance(0);
        }
    }
}

public final class RewardUtils {
    private RewardUtils() {
    }

    public static int calculateReward(int level) {
        return Math.min(level * 100, 1000);
    }
}
```

# No God Classes
A class approaching 1000 lines should be reviewed and split into smaller, focused
classes. When a facade is useful, keep it thin and have it hand out the focused services
rather than implementing everything itself.

Bad:
```java
public class MyService {
    public void serviceMethodOne() { /* ... */ }
    public void serviceMethodTwo() { /* ... */ }
    public void serviceMethodThree() { /* ... */ }
    // ...hundreds more lines of unrelated responsibilities
}
```

Good:
```java
@RequiredArgsConstructor
public class MyService {
    private final OneService oneService;
    private final TwoService twoService;
    private final ThreeService threeService;

    public OneService one() {
        return this.oneService;
    }

    public TwoService two() {
        return this.twoService;
    }

    public ThreeService three() {
        return this.threeService;
    }
}
```

Each focused service can grow on its own without making any one file hard to navigate.

# Layered Architecture
Organise packages by layer, and let each layer use only the layers below it. Code in a
lower layer never imports code from a higher one. Use plain package names; do not name
packages `presentation`, `application`, `domain` or `infrastructure`.

| Layer (top to bottom) | Packages | Holds |
|---|---|---|
| Loader | `loader` | Bootstrap code such as the Paper plugin loader |
| Player-facing | `command`, `listener`, `ui`, `type`, `indicator`, `integration.<plugin>` | Entry points and output: commands, Bukkit listeners, menus, goal/quest-type handlers, boss bars and chat output, third-party plugin hooks that react to events |
| Service | `core.service` (split into feature subpackages such as `core.service.quest`) | Business logic and use cases |
| Backend | `core.repository`, `core.sql`, `core.time`, `currency` | Repositories and SQL, clocks, adapters for outside systems |
| Bottom | `entity`, `config`, `util` | Data model, config model, pure helpers |

The plugin's main class stays in the root package and may use any layer.

Rules:
- **Services never run SQL.** All `Connection`, `PreparedStatement` and transaction code
  lives in a repository in `core.repository`. The service calls the repository and keeps
  the business rules.
- **Services never touch menus, commands or listeners.** When a service must drive
  something player-facing, put an interface in the service layer and the implementation in
  the player-facing package, then inject it (for example a `QuestProgressIndicator`
  interface in `core.service.indicator`, implemented in `indicator`).
- **Player-facing code never touches the backend directly.** A command that needs a
  reload, a database call or a currency calls a service; it does not use `SqlProvider` or a
  repository.
- **Repositories return entities, not their own nested types.** A result type that a
  service or menu needs belongs in `entity`, not inside the repository class.
- **Event listeners are entry points.** A Bukkit listener, including one for a third-party
  plugin's events, belongs in the player-facing layer even when it is an "integration".
- **Split large packages by concern.** No package should be a flat dump of dozens of
  classes. Split `config` into `config.file`, `config.menu`, `config.message`,
  `config.quest` and so on, and split `core.service` by feature.
- **Tests mirror the package** of the class they test. Shared test helpers live next to
  the code they set up (SQL harnesses in `core.sql`).

Bad:
```java
package gg.example.core.service;

import gg.example.ui.StreakMenuUI;          // service depends on a menu (upward)

@RequiredArgsConstructor
public class StreakService {
    private final SqlProvider sqlProvider;

    public CompletableFuture<StreakState> load(UUID playerId) {
        return sqlProvider.supplyAsync(playerId, () -> {
            try (Connection connection = sqlProvider.getConnection();
                 PreparedStatement statement = connection.prepareStatement("SELECT ...")) {
                // SQL inside a service
            }
        });
    }

    public void open(Player player) {
        new StreakMenuUI(this).open(player);
    }
}
```

Good:
```java
package gg.example.core.repository;

@RequiredArgsConstructor
public class StreakRepository {
    private final SqlProvider sqlProvider;

    public CompletableFuture<Optional<StreakState>> load(UUID playerId) {
        return sqlProvider.supplyAsync(playerId, () -> readState(playerId));
    }
}

package gg.example.core.service.streak;

@RequiredArgsConstructor
public class StreakService {
    private final StreakRepository streakRepository;

    public CompletableFuture<StreakState> load(UUID playerId) {
        return streakRepository.load(playerId)
                .thenApply(state -> state.orElseGet(() -> StreakState.empty(playerId)));
    }
}

package gg.example.ui;

@RequiredArgsConstructor
public class StreakMenuUI {
    private final StreakService streakService;   // menus call down into services
}
```

When the project already has ArchUnit, or a refactor touches package structure, add a
`layeredArchitecture()` test that encodes these rules. Also add a rule that every plugin
class sits in a layer, because the layer rule ignores classes outside all layers. That way
a new top-level package cannot slip past the check.
