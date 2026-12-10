---
name: test-review
description: >
  Hawkeye's gate for tests: decides whether a test may be added, kept, merged or removed,
  and how to prove a removal loses no signal. Use it before writing any new test, when
  reviewing a diff that adds or changes tests, and before deleting, merging or shrinking a
  test. Load it together with java-development.
---

# Test review

`docs/testing.md` is the policy; `AGENTS.md` "Tests" holds the binding rules. This skill is the procedure.

## 1. Before writing a test

Answer these in order. Stop at the first "no" and don't write the test.

1. **Which plausible bug would make it fail?** Name it in one sentence (a wrong branch, an off-by-one at a
   boundary, a lost row, a changed stored byte, a missing permission). "It checks the method works" is not an answer.
2. **Does any existing test already fail on that bug?** Search the mirrored test package and the tests of the
   layers above and below (service test, command or listener test, round trip, `EventStoreTest`, `ArchiveTest`). If
   one does, stop: you need nothing, or at most one more assertion in that test.
3. **Is it Hawkeye's logic?** Not a library, MockBukkit, the JDK, Lombok or a record.
4. **Does it assert an outcome?** A stored event, a reply, a returned value, bytes, or the absence of a change, not
   that a mock was called or that a constant equals itself.

Then write it as cheaply as the bug allows:

- add a row to an existing table or `@ParameterizedTest`, or a step to an existing scenario that already holds the
  fixture (plugin boot, packed database);
- if a new method is needed, put it in the class that already boots what it needs; in a listener or command class, a
  new case is a step at its own position or with its own actor, not a new boot;
- no fixed sleeps: wait on a condition (`AwaitReplies.quiet`/`settled`, a tick loop with a timeout);
- use the smallest data that still crosses the boundary under test, and assert that it does;
- a bug fix's regression test must fail on the commit before the fix: run it there once.

## 2. Reviewing a diff that adds tests

For each new or changed test method, write one line: `<method>: <the bug it catches>`. Flag any method:

| Code | Flag when the test... |
|---|---|
| R1 | tests accessors, constructors, records, Lombok, `equals`/`hashCode`/`toString`, enum lists, a one-line wrapper |
| R2 | calls no Hawkeye code, or tests Cloud, ConfigLib, MockBukkit, sqlite-jdbc or the JDK |
| R3 | restates a default, constant, message text, SQL text, naming scheme or cache detail |
| R4 | repeats a branch another test asserts (name that test) |
| R5 | only checks that a mock was called or returned its stub |
| R6 | checks pure delegation, a forwarding switch arm, or "the plugin enables" |
| R7 | checks colour, whitespace or ordering of text with no contract behind it |
| SLOW | boots the plugin or packs a database that a neighbouring test already has, sleeps for a fixed time, or uses more data than its boundary needs |

A flagged test is removed or folded into its neighbour before the change is done.

## 3. Removing, merging or shrinking a test

The change must not lose signal. Prove it:

1. Read the code the test covers and the test that is supposed to cover it instead. Check that the other test asserts
   the same outcome, not only that it runs the same lines.
2. Coverage, before and after (both commits, same command):
   `./gradlew -I scripts/tests/jacoco.init.gradle.kts test --rerun`, keep a copy of
   `build/reports/jacoco/test/jacocoTestReport.xml`, then
   `python3 scripts/tests/coverage_diff.py before.xml after.xml`.
   Restore every lost line unless it is a trivial accessor, a guard against programmer error, or timing-dependent
   coverage; write down why.
3. Mutants, for the classes those tests covered, on both commits:
   `scripts/tests/pit.sh <dir> '<classes glob>' 'gg.moonrise.hawkeye.*'`, then compare the `KILLED` rows of the two
   `mutations.csv` files by class, method, line and mutator. A mutant killed before and alive after needs its
   assertion back.
4. Record each removal in the commit message with its code (R1-R7) and the covering test.

On this shared build host, wrap Gradle and `pit.sh` in `rtk proxy t3-build`.
