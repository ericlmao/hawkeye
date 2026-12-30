# Before and after, 28f74bb against dc6c06ec

## In short

The work was about how long the server thread is held, how many events a query or a job has to read, and how much memory that takes. Those are the tables below. Most other measures did not move, and some small queries got slower.

Of 1,678 measures in the main benchmarks 55 got better and 7 got worse. 912 show no clear change. Of the checks beside them, 687 are equal, 3 results differ on purpose and 14 counts changed or vary. In 380 paired queries 34 got faster, 293 are the same and 53 got slower. 44 of those 53 lost less than 1 ms and 48 less than 2.5 ms. The other five lost 2.6 to 49 ms, or 6 to 35%.

Every measure is in the pages linked below, and [everything that got slower](#everything-that-got-slower-or-larger-and-why) is in one list with what is known about it.

## What got better

### The server thread

A mocked server, whose world is slower than a real one. The numbers compare the builds and are not what a real server needs.

| Work | Before | After |
|---|---:|---:|
| Hopper move into a chest that 10 players look at, `logging.hoppers` off, 0 recorded | 114.5 µs | **3.220 µs** |
| Hopper move of an item with metadata, `logging.hoppers` on and recorded, no clear difference | 3.579 µs | 3.216 µs |
| Preview of 20,000 blocks, longest tick | 11.74 ms | **2.326 ms** |
| The same while another preview is shown | 20.33 ms | **2.144 ms** |
| Blocks shown wrongly after that | 20,000 blocks | **0 blocks** |
| Cancelling that preview | 14.46 ms | **1.828 ms** |
| Rollback of 20,000 events beside a broken container, longest tick | 130.3 ms | **16.62 ms** |
| `/hawkeye reload` | 15.34 ms | **0.324 ms** |
| `/hawkeye reload` while the disk hangs for 100 ms | 109.0 ms | **0.283 ms** |
| `/hawkeye reload` of an invalid file | 10.52 ms | **0.324 ms** |

A preview sends at most 2,000 changes a tick now, so 20,000 blocks take ten ticks.

### Lookups and counts

Each database has the same events in both builds. The first two rows go through the command. The others are the queries alone, measured in 22 pairs, apart from the last one, which is of the main benchmarks.

| Work | Before | After |
|---|---:|---:|
| Lookup of everything | 46.32 ms | **23.64 ms** |
| `#count` of everything | 43.95 ms | **20.20 ms** |
| Count of all packed events, SQLite | 7.974 ms | **0.466 ms** |
| The same on MySQL | 10.81 ms | **1.166 ms** |
| The same on MariaDB | 11.50 ms | **1.115 ms** |
| The same on PostgreSQL | 27.34 ms | **1.264 ms** |
| Every event within 250 blocks, SQLite | 4,556 ms | **518.1 ms** |
| Every event within 100 blocks, MySQL | 267.2 ms | **125.1 ms** |
| The same on MariaDB | 156.9 ms | **97.26 ms** |
| The same on PostgreSQL | 113.8 ms | **71.32 ms** |
| Count within 250 blocks, PostgreSQL | 182.8 ms | **65.54 ms** |
| Count of all events not packed yet, PostgreSQL | 62.81 ms | **25.77 ms** |
| Page of chat with a word, MySQL | 23.48 ms | **8.609 ms** |
| Page of ten types among 12,000, SQLite | 24.55 ms | **1.922 ms** |

### Jobs in the background

| Work | Before | After |
|---|---:|---:|
| Purge of one world, 100,000 of 500,000 events, SQLite | 687.2 ms | **476.8 ms** |
| The same on MySQL | 2,544 ms | **1,386 ms** |
| The same on MariaDB | 2,127 ms | **1,027 ms** |
| The same on PostgreSQL | 1,899 ms | **590.6 ms** |
| Names of a CoreProtect import of 400,000 rows | 8,534 ms | **4,577 ms** |
| Item data of an import, 128 MB from MySQL | 7,555 ms | **4,506 ms** |
| Naming killed players in 210,000 events, MySQL | 2,821 ms | **366.9 ms** |
| Size of the archive for the status, 270 MiB on MySQL | 3,386 ms | **26.13 ms** |
| Planning a rollback of one place with 20,000 container events and a minecart | 2,082 ms | **61 ms** |
| Longest wait of the writer while a rollback marks packed events | 33.63 ms | **8.434 ms** |
| Packing 65,536 events, MySQL | 2,012 ms | **1,844 ms** |
| The same on MariaDB | 1,835 ms | **1,665 ms** |
| The same on PostgreSQL | 1,525 ms | **1,406 ms** |
| The same on SQLite, no clear difference | 1,421 ms | 1,455 ms |

### Memory

| Work | Before | After |
|---|---:|---:|
| Reading 96 MiB of waiting payloads under a limit of 4 MiB, MySQL | 136.8 MiB | **8 MiB** |
| The same on MariaDB | 137.8 MiB | **8 MiB** |
| The same on PostgreSQL | 234.4 MiB | **5 MiB** |
| Allocated to name killed players in 210,000 events, MySQL | 200.8 MiB | **13.77 MiB** |
| Allocated to encode an edit of 50,000 blocks | 23,781,408 B | **14,932,384 B** |

## What it costs

Most of this is the price of a change that was made on purpose, to keep a count or a list right or to keep the memory within its limit.

### Queries and other prices

The first four queries and the purge lost the most time of the 380 that were measured in pairs. The four are reads of every event, as a rollback does.

| Work | Before | After | Change | Result |
|---|---:|---:|---:|---|
| Every event within 250 blocks, MariaDB | 439.0 ms | 488.4 ms | +11% | slower |
| Every event not packed yet, MariaDB | 337.8 ms | 364.1 ms | +9.1% | slower |
| Every block break not packed yet, SQLite | 93.03 ms | 102.0 ms | +8.6% | slower |
| Every event of stone not packed yet, PostgreSQL | 61.39 ms | 64.46 ms | +5.6% | slower |
| Every event of the busiest block, PostgreSQL | 0.713 ms | 1.120 ms | +54% | slower |
| Every event of the busiest player, MariaDB | 9.915 ms | 11.72 ms | +14% | slower |
| Count within 5 blocks, PostgreSQL | 1.293 ms | 1.902 ms | +46% | slower |
| Purge of everything, first 10,000 packed events, PostgreSQL | 6.759 ms | 9.317 ms | +35% | slower |
| Every block break not packed yet, PostgreSQL | 127.5 ms | 143.7 ms | +11% | slower |
| `/hawkeye reload`, until the reply | 15.35 ms | 22.86 ms | +49% | slower |
| Longest wait of the writer while events are packed, MariaDB | 17.24 ms | 121.1 ms | +602% | slower |
| Decoding an item of an import when no item comes twice | 28.82 µs | 31.92 µs | +11% | slower |
| Suggestions for an exclusion, 22 names instead of 15 | 190.0 µs | 223.9 µs | +18% | slower |

- **Reading every event** asks for the size of each payload in the statement, so that one page of the event table never returns more than 16 MiB of payloads. It also looks once more for events that were stored or packed meanwhile, so that none is missing or there twice.
- **Every event within 250 blocks on MariaDB** lost the most, 49 ms. The time in the driver did not grow, so the rest is in Java. It was not looked into further.
- **An exact count** asks for the newest segment after it counted. Events that are packed during the count are counted once. On a small area this one statement is up to a third of the time.
- **A purge of packed events** deletes each segment by itself, in the order in which a rollback locks them. The two could end in a deadlock before.
- **A reload** reads the files on another thread. The reply comes 7.5 ms later, and the server thread is held for 0.3 instead of 15 ms.
- **Packing on MariaDB** deletes a whole range with one statement. A batch of the writer can wait for it, for about 0.12 s here. The writer has a thread of its own, and its median wait is the same.

## On real servers

These checks were made while the work went on. Each names its builds in [the page of the real servers](live.md), and most are not of the final one.

- **Rollback of 20,000 generated events on Paper 26.4.1.** The 95th percentile of the ticks went from 99 to 32 ms on a server that had just started. The whole rollback took 14.9 instead of 11.6 s. The runs overlap, so that is no clear change, but it was not faster. The build was `17681313`.
- **Rollback with unloaded chunks on Folia 26.3.** The whole time was 29% and 20% longer in two comparisons and the same in the last one, with `146e2d2b`. All three overlap. The slowest region had more ticks a second in all of them.
- **Network jobs with Redis.** On Paper 1.21.1 a rollback reached the other server after 37 ms instead of 14 s. On Paper 26.4.1, where Redis had worked before, a restore on the other server took 68 instead of 30 ms, and it is not known why. The build was `a33c3ba4`.
- **An item that came back twice.** After a crash at the wrong moment, repeated rollbacks gave one diamond back three times. With the final build they give it back once.
- **An edit of 4,194,304 blocks during a stop.** With one second to stop, the build before kept 609,824 events in the run that was compared and the final build kept all. Two earlier runs of the build before kept 193,840 and all, so it depends on the moment.
- **An edit of 2,097,152 blocks with WorldEdit** still overflows a queue of 1,000,000 events. 703,936 events were dropped before and 671,168 after, which is no clear change. A larger `writer.queue-capacity` or FastAsyncWorldEdit dropped none.
- **Large segments on MariaDB.** The build before could not store 4 of 8 rounds because the statement was [larger than the server takes](packets.md). The final build stored 24 of 24, with limits of 4, 16 and 24 MiB.

## How it was measured

- **Runs.** 25 benchmarks ran five times with each build, so 250 runs in all, each in a JVM of its own. The order was before, after, after, before, and so on. All of them finished, and none is missing.
- **Same work.** Both builds ran the same benchmark sources on the same inputs. The sources are the tests of `28f74bb` with one repair, which starts a mocked server around a benchmark that needs one, and 12 benchmarks made for this comparison. All inputs are made up, and none come from a real server.
- **Host.** A virtual machine with six cores of an AMD EPYC 7282 and 23 GiB of memory, which did other work too. MySQL 8.4, MariaDB 11.4, PostgreSQL 16 and Redis 7 ran in containers on the same host, so there is hardly any network between them and the plugin. MySQL and MariaDB had a buffer pool of 96 MiB. The plugin ran on Java 25.
- **Three pairs, then five.** The results of the first three pairs were known when two more were added. That was done for every benchmark.
- **Two benchmarks measured again.** A report was being made while the commands and the start and stop were measured. All five pairs of both were replaced, whatever they had shown.
- **A restart of the host.** The first storage run of the build before was made ahead of it. The other nine storage runs came after it, so four of the five pairs are wholly after it. One storage run that was cut off had no result and was started again.
- **An earlier comparison is not used.** It was of an older build, and the host ran short of memory during it.
- **Controls.** Two findings of the main benchmarks were [measured again for longer](controls.md). The first results stay in the tables.
- **Queries.** Both builds ran in turn on the same tables, 11 times in each of two JVMs. Three reads on PostgreSQL that gave no steady result had 21 more pairs in each. The [query plans](probe-plans.md) of 396 operations with 3,266 kinds of statement were compared. 451 of them are sent by one build only, and none that both send had another plan.

## What these numbers do not show

- **No clear change is not proof of no change.** Small differences disappear in the noise of a shared host.
- **Some differences are chance.** 974 measures of the main benchmarks were compared by their five runs. Chance alone would separate the runs of about eight of them.
- **The server is mocked** in the benchmarks of listeners, commands, previews and rollbacks.
- **Real servers ran builds in between,** apart from the item that came back twice, the large edits and the stops. The edits and stops are one to three runs for each line, and the item is one.
- **The histories are generated.** Sizes and ratios can be compared between the two builds, and not with those of a real server or of earlier tables.
- **The large segments of the build before** are one round each, from another day. Whether they were stored can be compared, and their times cannot.
- **Small measurements of single statements and methods** are on [a page of their own](experiments.md) and say nothing about a whole operation.

## Everything that got slower or larger, and why

8 rows of the main benchmarks and their controls, and 88 of the further measurements. Every one of them is here, with what is known about it.

### Main benchmarks and their controls

| Work | Before | After | Change | Range before | Range after | Runs, or slower pairs | What is known |
|---|---:|---:|---:|---:|---:|---:|---|
| Events through the listeners, drop an item | 1.124 µs | 2.626 µs | +134% | 0.735 to 1.353 | 1.828 to 4.227 | 5/5 | A short run, likely before Java had compiled this code well. Seven longer pairs show 1.025 and 1.056 µs, which counts as the same. They are in the controls. |
| Queries on each engine, MySQL, hot table, radius 40 at the busiest block: every event | 8.174 ms | 10.58 ms | +29% | 7.944 to 8.434 | 8.814 to 12.35 | 5/5 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one more statement looks for what was packed meanwhile. Measured in pairs it is 9.7%, or 0.9 ms. |
| Queries on each engine, MySQL, hot table, radius 40 at the busiest block: exact count | 2.071 ms | 2.499 ms | +21% | 2.008 to 2.182 | 2.267 to 4.052 | 5/5 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| Queue, spool, archiver and purge, spool a batch of 2000 to disk | 10.57 ms | 12.55 ms | +19% | 10.42 to 10.77 | 11.02 to 14.20 | 5/5 | Only finding repeated texts and the name of the file changed. That costs 0.07 ms in seven longer pairs, and the whole write takes 4.853 and 4.849 ms there. What else slowed this short run is not known. |
| Commands, suggest exclusions | 190.0 µs | 223.9 µs | +18% | 188.2 to 199.0 | 217.9 to 296.3 | 5/5 | 22 names are offered instead of 15. That fits the extra 34 µs but does not prove it: `suggest materials` offers as many more and shows no clear change. |
| Writing a batch to the spool, step by step, control, encode a batch of 2000 | 0.423 ms | 0.492 ms | +16% | 0.415 to 0.434 | 0.477 to 0.520 | 7/7 | Repeated texts are found in a map now. That costs 0.07 ms for 2,000 events and saves 20% of the memory. It is not visible in the whole write to disk. |
| Replay and its lookups, lookup-report, lookups, open a block touched once in a quiet chunk, exact count, first | 2.660 ms | 3.056 ms | +15% | 2.546 to 2.766 | 2.840 to 4.207 | 5/5 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| Queries on each engine, SQLite, hot table, stone: every event | 54.30 ms | 58.19 ms | +7.2% | 53.19 to 55.87 | 55.90 to 64.31 | 5/5 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads. Measured in pairs it is 3.8%, too little to count. |

### Commands on a mocked server, 1 row

| Work | Before | After | Change | Range before | Range after | Runs, or slower pairs | What is known |
|---|---:|---:|---:|---:|---:|---:|---|
| reload, to the reply | 15.35 ms | 22.86 ms | +49% | 14.45 to 18.43 | 18.43 to 26.70 | 7/7 | The files are read on another thread and applied afterwards, so the reply comes later. The server thread is held for 0.3 instead of 15 ms. |

### Compactions with another writer, 26 rows

| Work | Before | After | Change | Range before | Range after | Runs, or slower pairs | What is known |
|---|---:|---:|---:|---:|---:|---:|---|
| MariaDB, mixed, 65,536 events, phase, commit | 0.600 ms | 4.700 ms | +683% | 0.500 to 0.700 | 3.600 to 5 | 3/3 | At most 5 ms, after one statement deleted everything. The cause was not looked into. |
| MariaDB, light, 65,536 events, other writer meanwhile, longest | 17.24 ms | 121.1 ms | +602% | 9.690 to 77.21 | 109.2 to 126.2 | 3/3 | One statement deletes the whole range, and a batch of the other writer waits for it on its own thread. The median of that writer is the same. |
| MariaDB, light, 65,536 events, phase, commit | 0.700 ms | 2.300 ms | +229% | 0.600 to 0.700 | 1.800 to 3 | 3/3 | At most 5 ms, after one statement deleted everything. The cause was not looked into. |
| MariaDB, heavy, 12,000 events, phase, commit | 1.300 ms | 3.100 ms | +138% | 1.300 to 1.500 | 2 to 3.800 | 3/3 | At most 5 ms, after one statement deleted everything. The cause was not looked into. |
| SQLite, mixed, 65,536 events, phase, store the segment | 1.400 ms | 3 ms | +114% | 1.400 to 1.500 | 2.900 to 3.700 | 3/3 | The segment is stored after the delete now and was stored before it. In the same rounds the delete got shorter by 31, 28 and 8 ms for light, mixed and heavy events. The whole compaction counts as the same. |
| SQLite, heavy, 12,000 events, phase, store the segment | 12.50 ms | 24 ms | +92% | 12.40 to 12.70 | 23.90 to 24.40 | 3/3 | The segment is stored after the delete now and was stored before it. In the same rounds the delete got shorter by 31, 28 and 8 ms for light, mixed and heavy events. The whole compaction counts as the same. |
| MariaDB, mixed, 65,536 events, phase, store its index rows | 1.800 ms | 2.400 ms | +33% | 1.800 to 1.900 | 2.200 to 2.400 | 3/3 | At most 2 ms. The cause was not looked into. |
| SQLite, light, 65,536 events, phase, store the segment | 0.700 ms | 0.900 ms | +29% | 0.700 to 0.700 | 0.900 to 0.900 | 3/3 | The segment is stored after the delete now and was stored before it. In the same rounds the delete got shorter by 31, 28 and 8 ms for light, mixed and heavy events. The whole compaction counts as the same. |
| MySQL, mixed, 65,536 events, phase, read the events | 55.10 ms | 69.10 ms | +25% | 54.60 to 56.30 | 63 to 70.70 | 3/3 | The size of each payload is checked for every row, so that a pass receives no more than it packs. |
| MariaDB, light, 65,536 events, phase, store its index rows | 2 ms | 2.400 ms | +20% | 1.900 to 2 | 2.200 to 2.400 | 3/3 | At most 2 ms. The cause was not looked into. |
| MySQL, light, 65,536 events, phase, read the events | 53.20 ms | 62.90 ms | +18% | 53 to 53.70 | 58.50 to 75.70 | 3/3 | The size of each payload is checked for every row, so that a pass receives no more than it packs. |
| MariaDB, mixed, 65,536 events, phase, read the events | 57.20 ms | 66.80 ms | +17% | 57.20 to 57.30 | 66.70 to 68.80 | 3/3 | The size of each payload is checked for every row, so that a pass receives no more than it packs. |
| MariaDB, light, 65,536 events, phase, read the events | 56.30 ms | 65.40 ms | +16% | 55.40 to 56.80 | 64.40 to 65.70 | 3/3 | The size of each payload is checked for every row, so that a pass receives no more than it packs. |
| PostgreSQL, mixed, 65,536 events, phase, read the events | 123.2 ms | 143.1 ms | +16% | 121.7 to 130.3 | 135.6 to 149.2 | 3/3 | The size of each payload is checked for every row, so that a pass receives no more than it packs. |
| MariaDB, heavy, 12,000 events, phase, check them in the transaction | 536 ms | 616.3 ms | +15% | 524.3 to 560.5 | 591.8 to 708.9 | 3/3 | The locking read also tells whether other events are in the range, so that one statement can delete all of it. With large payloads on MariaDB the delete did not get shorter in return. The whole compaction counts as the same. |
| PostgreSQL, mixed, 65,536 events, phase, check them in the transaction | 65.60 ms | 72.50 ms | +11% | 64.20 to 66.20 | 71.80 to 76.10 | 3/3 | The locking read also tells whether other events are in the range, so that one statement can delete all of it. The delete got shorter by much more in the same rounds. |
| MariaDB, mixed, 65,536 events, phase, check them in the transaction | 49.10 ms | 53.70 ms | +9.4% | 48.50 to 49.60 | 52.50 to 53.80 | 3/3 | The locking read also tells whether other events are in the range, so that one statement can delete all of it. The delete got shorter by much more in the same rounds. |
| MariaDB, light, 65,536 events, phase, check them in the transaction | 49.10 ms | 52.80 ms | +7.5% | 49 to 51.30 | 52.30 to 54.40 | 3/3 | The locking read also tells whether other events are in the range, so that one statement can delete all of it. The delete got shorter by much more in the same rounds. |
| MySQL, light, 65,536 events, phase, store its index rows | 2.800 ms | 3 ms | +7.1% | 2.600 to 2.800 | 2.900 to 3.500 | 3/3 | At most 2 ms. The cause was not looked into. |
| SQLite, heavy, 12,000 events, phase, store its index rows | 27.70 ms | 29.40 ms | +6.1% | 27.50 to 27.70 | 28.90 to 32.70 | 3/3 | At most 2 ms. The cause was not looked into. |
| PostgreSQL, mixed, 65,536 events, other writer alone, median | 3.744 ms | 3.944 ms | +5.3% | 3.744 to 3.777 | 3.841 to 3.991 | 3/3 | Nothing is packed meanwhile. It is 0.2 ms, and the other two tables of PostgreSQL do not show it. The cause is not known. |
| MySQL, light, 65,536 events, phase, check them in the transaction | 48.40 ms | 50.90 ms | +5.2% | 47.80 to 48.60 | 49.50 to 52 | 3/3 | The locking read also tells whether other events are in the range, so that one statement can delete all of it. The delete got shorter by much more in the same rounds. |
| MariaDB, mixed, 65,536 events, phase, look whether there is enough to pack | 3.900 ms | 4.100 ms | +5.1% | 3.900 to 3.900 | 4 to 4.300 | 3/3 | 0.2 ms. The cause was not looked into. |
| PostgreSQL, light, 65,536 events, phase, session settings | not sent | 0.200 ms |   |   | 0.200 to 0.300 | 3/3 | New on PostgreSQL: the isolation and the time limit of the transaction are set, so that other defaults of the server do no harm. |
| PostgreSQL, mixed, 65,536 events, phase, session settings | not sent | 0.200 ms |   |   | 0.200 to 0.300 | 3/3 | New on PostgreSQL: the isolation and the time limit of the transaction are set, so that other defaults of the server do no harm. |
| PostgreSQL, heavy, 12,000 events, phase, session settings | not sent | 0.500 ms |   |   | 0.400 to 0.600 | 3/3 | New on PostgreSQL: the isolation and the time limit of the transaction are set, so that other defaults of the server do no harm. |

### Purges, imports and other operations, 2 rows

| Work | Before | After | Change | Range before | Range after | Runs, or slower pairs | What is known |
|---|---:|---:|---:|---:|---:|---:|---|
| item decoding of an import, 4000 different in 4,000 rows | 28.82 µs | 31.92 µs | +11% | 28.39 to 29.05 | 30.16 to 32.60 | 3/3 | Decoded items are remembered, which costs 3 µs a row when no item comes twice. Rows that repeat an item take 1.6 or 0.1 instead of 29 µs. |
| reload of the files | 8.584 ms | 9.109 ms | +6.1% | 8.550 to 8.868 | 8.876 to 9.598 | 3/3 | 0.5 ms more to read the three files, which happens away from the server thread now. The cause was not looked into. |

### Every event on PostgreSQL, measured longer, 1 row

| Work | Before | After | Change | Range before | Range after | Runs, or slower pairs | What is known |
|---|---:|---:|---:|---:|---:|---:|---|
| PostgreSQL, hot, block breaks: every event | 127.5 ms | 143.7 ms | +11% | 111.4 to 153.7 | 121.5 to 161.5 | 38 of 42 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |

### Queries, two builds on the same tables, 53 rows

| Work | Before | After | Change | Range before | Range after | Runs, or slower pairs | What is known |
|---|---:|---:|---:|---:|---:|---:|---|
| PostgreSQL, hot, busiest block: every event | 0.713 ms | 1.120 ms | +54% | 0.674 to 0.760 | 1.008 to 1.157 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| PostgreSQL, spread, radius 5 in the last tenth: exact count | 0.881 ms | 1.304 ms | +50% | 0.854 to 0.926 | 1.263 to 1.405 | 22 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| MariaDB, hot, busiest block: every event | 1.121 ms | 1.603 ms | +46% | 0.977 to 1.252 | 1.435 to 1.864 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| PostgreSQL, spread, radius 5: exact count | 1.293 ms | 1.902 ms | +46% | 1.258 to 1.533 | 1.778 to 2.099 | 22 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| PostgreSQL, hot, busiest block: exact count | 0.724 ms | 1.038 ms | +45% | 0.653 to 0.801 | 0.884 to 1.182 | 22 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| MySQL, hot, busiest block: every event | 1.019 ms | 1.477 ms | +44% | 0.978 to 1.248 | 1.308 to 1.650 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| PostgreSQL, packed, purge of everything, first 10000 | 6.759 ms | 9.317 ms | +35% | 6.272 to 7.231 | 8.293 to 9.975 | 22 of 22 | Each of the 7 segments and its marks are deleted by statements of their own, 14 instead of 2, in the order in which a rollback locks them. The two could end in a deadlock before. |
| SQLite, hot, busiest block: every event | 0.281 ms | 0.378 ms | +34% | 0.260 to 0.353 | 0.347 to 0.459 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MariaDB, spread, radius 5: every event | 1.298 ms | 1.747 ms | +33% | 1.223 to 1.369 | 1.632 to 2.025 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MySQL, hot, busiest block: exact count | 0.859 ms | 1.113 ms | +31% | 0.775 to 0.922 | 1.059 to 1.162 | 22 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| PostgreSQL, spread, radius 5: every event | 1.518 ms | 2.106 ms | +29% | 1.385 to 2.069 | 1.732 to 2.377 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MySQL, spread, radius 5: every event | 1.441 ms | 1.744 ms | +25% | 1.287 to 1.540 | 1.647 to 1.953 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MariaDB, packed, purge of everything, first 10000 | 8.550 ms | 10.75 ms | +24% | 8.212 to 8.936 | 10.09 to 11.36 | 22 of 22 | Each of the 7 segments and its marks are deleted by statements of their own, 14 instead of 2, in the order in which a rollback locks them. The two could end in a deadlock before. |
| PostgreSQL, spread, radius 100: page of 10 | 0.831 ms | 0.954 ms | +24% | 0.775 to 0.965 | 0.809 to 1.144 | 20 of 22 | Both builds send the same statements with the same plans, and the difference is below 0.2 ms. The cause is not known. |
| MariaDB, spread, radius 5 in the last tenth: exact count | 0.991 ms | 1.228 ms | +23% | 0.974 to 1.069 | 1.137 to 1.341 | 22 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| MySQL, spread, radius 5: exact count | 1.180 ms | 1.494 ms | +22% | 1.153 to 1.256 | 1.208 to 1.588 | 21 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| PostgreSQL, hot, radius 40: exact count | 3.416 ms | 3.996 ms | +21% | 2.648 to 4.495 | 3.459 to 5.068 | 22 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| MariaDB, hot, busiest block: exact count | 1.058 ms | 1.297 ms | +21% | 0.879 to 1.163 | 1.054 to 1.574 | 22 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| SQLite, spread, radius 5: every event | 0.546 ms | 0.641 ms | +19% | 0.514 to 0.672 | 0.613 to 0.711 | 21 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| PostgreSQL, hot, everything: a page in the middle | 0.536 ms | 0.634 ms | +17% | 0.498 to 0.602 | 0.525 to 0.690 | 21 of 22 | Both builds send the same statements with the same plans, and the difference is below 0.2 ms. The cause is not known. |
| MariaDB, spread, radius 5: exact count | 1.196 ms | 1.323 ms | +16% | 1.038 to 1.374 | 1.200 to 1.708 | 22 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| MySQL, spread, radius 5 in the last tenth: exact count | 1.075 ms | 1.191 ms | +15% | 0.971 to 1.127 | 1.108 to 1.281 | 22 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| MySQL, packed, purge of everything, first 10000 | 15.67 ms | 17.79 ms | +15% | 14.95 to 16.88 | 17.16 to 32.41 | 22 of 22 | Each of the 7 segments and its marks are deleted by statements of their own, 14 instead of 2, in the order in which a rollback locks them. The two could end in a deadlock before. |
| MariaDB, hot, busiest player: every event | 9.915 ms | 11.72 ms | +14% | 9.171 to 12.07 | 10.29 to 12.62 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MariaDB, spread, radius 25 in the last tenth: exact count | 1.441 ms | 1.626 ms | +14% | 1.334 to 1.594 | 1.495 to 1.808 | 22 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| MariaDB, hot, radius 40: exact count | 1.768 ms | 2.046 ms | +12% | 1.721 to 1.901 | 1.912 to 2.303 | 22 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| MariaDB, packed, chat with a word in radius 250: every event | 3.925 ms | 4.659 ms | +12% | 3.536 to 4.633 | 4.041 to 5.207 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MariaDB, spread, radius 25: every event | 5.071 ms | 5.753 ms | +12% | 4.739 to 6.725 | 5.304 to 7.273 | 21 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| PostgreSQL, hot, radius 40: every event | 5.327 ms | 5.931 ms | +12% | 4.677 to 7.282 | 5.569 to 8.588 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MySQL, packed, chat with a word: exact count | 5.655 ms | 6.168 ms | +11% | 5.128 to 6.220 | 5.371 to 7.098 | 21 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and two more statements look for what was stored or packed meanwhile. |
| MySQL, spread, radius 25: every event | 6.703 ms | 7.425 ms | +11% | 6.431 to 7.977 | 7.019 to 9.957 | 20 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MariaDB, spread, radius 250: every event | 439.0 ms | 488.4 ms | +11% | 425.6 to 457.4 | 463.9 to 504.3 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads. The time in the driver did not grow, so the rest is in Java. Not looked into further. |
| MySQL, packed, busiest block: exact count | 5.342 ms | 5.781 ms | +11% | 4.801 to 5.770 | 5.274 to 11.02 | 21 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| MariaDB, hot, radius 40: every event | 5.791 ms | 6.438 ms | +10% | 5.377 to 8.926 | 6.002 to 6.891 | 21 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MySQL, packed, chat with a word in radius 250: every event | 3.856 ms | 4.216 ms | +9.9% | 3.560 to 4.204 | 3.970 to 4.685 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MySQL, hot, radius 40: every event | 7.848 ms | 8.698 ms | +9.7% | 7.514 to 10.52 | 8.114 to 10.56 | 21 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MySQL, spread, radius 250 in the last tenth: page of 10 | 1.498 ms | 1.687 ms | +9.5% | 1.367 to 1.642 | 1.467 to 1.773 | 21 of 22 | Both builds send the same statements with the same plans, and the difference is below 0.2 ms. The cause is not known. |
| MariaDB, hot, everything: every event | 337.8 ms | 364.1 ms | +9.1% | 321.0 to 385.5 | 348.6 to 400.4 | 21 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| PostgreSQL, packed, chat with a word in radius 250: every event | 4.473 ms | 4.762 ms | +9.1% | 3.790 to 5.906 | 4.135 to 5.299 | 18 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MariaDB, packed, chat with a word: every event | 5.854 ms | 6.450 ms | +9.0% | 5.692 to 6.936 | 6.089 to 6.784 | 21 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| SQLite, hot, block breaks: every event | 93.03 ms | 102.0 ms | +8.6% | 89.72 to 105.6 | 94.87 to 112.9 | 20 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MariaDB, spread, radius 25: exact count | 1.969 ms | 2.100 ms | +8.5% | 1.761 to 2.307 | 1.908 to 2.663 | 21 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| MySQL, packed, chat with a word: every event | 6.030 ms | 6.342 ms | +8.1% | 5.435 to 6.356 | 6.014 to 6.972 | 20 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MySQL, spread, radius 5: page of 10 | 1.196 ms | 1.285 ms | +8.1% | 1.156 to 1.298 | 1.239 to 1.420 | 22 of 22 | Both builds send the same statements with the same plans, and the difference is below 0.2 ms. The cause is not known. |
| MySQL, hot, busiest player: every event | 14.01 ms | 14.89 ms | +7.3% | 12.93 to 21.28 | 13.88 to 23.14 | 21 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MySQL, hot, chat with a word in radius 250: every event | 7.322 ms | 7.775 ms | +7.1% | 7.128 to 7.857 | 7.544 to 8.262 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MariaDB, hot, chat with a word in radius 250: every event | 6.807 ms | 7.229 ms | +6.9% | 6.605 to 7.096 | 7.106 to 7.823 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| MariaDB, packed, chat with a word: exact count | 5.418 ms | 5.797 ms | +6.8% | 5.075 to 5.743 | 5.474 to 6.997 | 21 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and two more statements look for what was stored or packed meanwhile. |
| PostgreSQL, packed, radius 40: exact count | 9.533 ms | 10.15 ms | +6.8% | 9.111 to 11.15 | 9.629 to 17.90 | 22 of 22 | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| MariaDB, packed, radius 40: every event | 8.186 ms | 8.689 ms | +6.6% | 7.026 to 10.07 | 7.545 to 18.56 | 18 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| PostgreSQL, packed, chat with a word: every event | 5.969 ms | 6.419 ms | +6.0% | 5.580 to 6.484 | 6.105 to 6.812 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |
| PostgreSQL, hot, chat with a word: exact count | 43.18 ms | 45.53 ms | +5.7% | 41.14 to 43.73 | 43.60 to 49.38 | 22 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and two more statements look for what was stored or packed meanwhile. |
| PostgreSQL, hot, stone: every event | 61.39 ms | 64.46 ms | +5.6% | 57.74 to 64.17 | 58.73 to 67.35 | 20 of 22 | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one to three more statements look for what was stored or packed meanwhile. |

### Reading the events of one compaction, 5 rows

| Work | Before | After | Change | Range before | Range after | Runs, or slower pairs | What is known |
|---|---:|---:|---:|---:|---:|---:|---|
| MariaDB, light, 262,144 events, read | 293.8 ms | 344.4 ms | +17% | 286.1 to 315.5 | 339.4 to 369.3 | 15/15 | The size of each payload is checked for every row, so that a pass receives no more than it packs. It costs time where payloads are small and saves it where they are large. |
| MySQL, light, 262,144 events, read | 280.7 ms | 323.3 ms | +15% | 269.2 to 292.5 | 317.3 to 330 | 15/15 | The size of each payload is checked for every row, so that a pass receives no more than it packs. It costs time where payloads are small and saves it where they are large. |
| MariaDB, light, 262,144 events, allocated by the read | 47.70 MiB | 53.40 MiB | +12% | 47.70 to 47.70 | 53.40 to 53.40 | 15/15 | The size of each payload comes with every row, so that a pass receives no more than it packs. Larger payloads need less memory for the same reason. |
| MySQL, mixed, 262,144 events, allocated by the read | 77.30 MiB | 84 MiB | +8.7% | 77.30 to 77.30 | 84 to 84 | 15/15 | The size of each payload comes with every row, so that a pass receives no more than it packs. Larger payloads need less memory for the same reason. |
| MariaDB, mixed, 262,144 events, allocated by the read | 77.30 MiB | 84 MiB | +8.7% | 77.30 to 77.30 | 84 to 84 | 15/15 | The size of each payload comes with every row, so that a pass receives no more than it packs. Larger payloads need less memory for the same reason. |

## Every benchmark

Before is `28f74bb` and after is `dc6c06ec`. Before and after are the medians of the runs of each build, and each run has a JVM of its own. The ranges are the lowest and the highest run. A result is only called faster, slower, smaller or larger when every run of one build is beyond every run of the other and the medians are at least 5% apart. Sizes that never vary count at any difference. Chance alone would separate the runs of about one measure in ten with three runs of each build and of one in 126 with five, so the size of a difference matters more than the word beside it.

| Benchmark | Measures | Better | Worse | No clear change | Equal checks | Different results | Counts that changed or vary | Not comparable |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| [Starting, stopping and reloading](server.md#starting-stopping-and-reloading) | 13 | 0 | 0 | 12 | 1 | 0 | 0 | 0 |
| [Commands](server.md#commands) | 50 | 2 | 1 | 23 | 21 | 3 | 0 | 0 |
| [Previews, rollbacks and restores](server.md#previews-rollbacks-and-restores) | 12 | 1 | 0 | 10 | 1 | 0 | 0 | 0 |
| [Block changes a preview sends in one tick](server.md#block-changes-a-preview-sends-in-one-tick) | 18 | 11 | 0 | 1 | 3 | 0 | 3 | 0 |
| [Events through the listeners](capture.md#events-through-the-listeners) | 16 | 3 | 1 | 4 | 8 | 0 | 0 | 0 |
| [Recording one event](capture.md#recording-one-event) | 10 | 0 | 0 | 8 | 2 | 0 | 0 | 0 |
| [Queue, spool, archiver and purge](writer.md#queue-spool-archiver-and-purge) | 9 | 0 | 1 | 8 | 0 | 0 | 0 | 0 |
| [Jobs for another server](writer.md#jobs-for-another-server) | 2 | 0 | 0 | 2 | 0 | 0 | 0 | 0 |
| [Writer without a database](writer.md#writer-without-a-database) | 5 | 1 | 0 | 3 | 1 | 0 | 0 | 0 |
| [Redis messages](engines.md#redis-messages) | 2 | 1 | 0 | 1 | 0 | 0 | 0 | 0 |
| [Queries on each engine](engines.md#queries-on-each-engine) | 232 | 12 | 3 | 173 | 44 | 0 | 0 | 0 |
| [Reading 96 MiB with a 4 MiB limit](engines.md#reading-96-mib-with-a-4-mib-limit) | 16 | 9 | 0 | 3 | 4 | 0 | 0 | 0 |
| [Area reads, flags and type filters](probes.md) | 15 | 7 | 0 | 5 | 3 | 0 | 0 | 0 |
| [Encoding and decoding a segment](archive.md#encoding-and-decoding-a-segment) | 39 | 0 | 0 | 17 | 22 | 0 | 0 | 0 |
| [Lookups in the archive](archive.md#lookups-in-the-archive) | 63 | 2 | 0 | 26 | 35 | 0 | 0 | 0 |
| [Planning a rollback](archive.md#planning-a-rollback) | 9 | 0 | 0 | 3 | 6 | 0 | 0 | 0 |
| [Packing generated segments again](archive.md#packing-generated-segments-again) | 19 | 0 | 0 | 18 | 1 | 0 | 0 | 0 |
| [Writing an archive, then lookups](archive-write.md) | 72 | 2 | 0 | 27 | 43 | 0 | 0 | 0 |
| [Item text index](items.md#item-text-index) | 142 | 2 | 0 | 53 | 87 | 0 | 0 | 0 |
| [Item searches](items.md#item-searches) | 30 | 0 | 0 | 12 | 18 | 0 | 0 | 0 |
| [Other writes while the archive works](locks.md#other-writes-while-the-archive-works) | 18 | 0 | 0 | 12 | 3 | 0 | 3 | 0 |
| [Packing the text index](locks.md#packing-the-text-index) | 49 | 0 | 0 | 32 | 13 | 0 | 4 | 0 |
| [Storing five million events](storage.md) | 272 | 2 | 0 | 163 | 103 | 0 | 4 | 0 |
| [Replay and its lookups](replay.md) | 440 | 0 | 1 | 250 | 189 | 0 | 0 | 0 |
| [Import](import.md) | 125 | 0 | 0 | 46 | 79 | 0 | 0 | 0 |
| All | 1678 | 55 | 7 | 912 | 687 | 3 | 14 | 0 |

## One measure of each benchmark

These were picked by name before the final runs, whatever they would show.

| Work | Before | After | Change | Result |
|---|---:|---:|---:|---|
| Start with a filled database | 93.91 ms | 109.0 ms | +16% | no clear change |
| Look up everything | 46.32 ms | **23.64 ms** | −49% | faster |
| Roll back 20,000 blocks | 264.7 ms | 269.8 ms | +1.9% | same |
| Longest tick of a 20,000 block preview | 11.74 ms | **2.326 ms** | −80% | faster |
| Hopper move, 10 players watching, `logging.hoppers` off, 0 recorded | 114.5 µs | **3.220 µs** | −97% | faster |
| Record a broken block | 2.275 µs | 1.988 µs | −13% | no clear change |
| Record and store 100,000 breaks | 651.8 ms | 704.3 ms | +8.0% | no clear change |
| Send a job to another server | 0.566 ms | 0.595 ms | +5.1% | no clear change |
| Redis message in a burst | 35.73 µs | 34.74 µs | −2.8% | same |
| Writer CPU without a database | 1.900 ms/s | **0.400 ms/s** | −79% | faster |
| First page from the archive, MySQL | 4.859 ms | 6.868 ms | +41% | no clear change |
| First page of a player, PostgreSQL | 8.431 ms | 8.694 ms | +3.1% | same |
| Memory to read 96 MiB, PostgreSQL | 234.4 MiB | **5 MiB** | −98% | smaller |
| Every event within 100 blocks | 210.0 ms | **133.2 ms** | −37% | faster |
| Pack 262,144 events | 2,855 ms | 2,415 ms | −15% | no clear change |
| First page of the busiest player | 8.250 ms | 8.254 ms | 0% | same |
| Plan a rollback of two hours | 1,432 ms | 964.9 ms | −33% | no clear change |
| Bytes of packed segments | 57,934,853 B | 57,934,853 B | 0% | same |
| Write an archive | 21 s | 25.50 s | +21% | no clear change |
| Open a search for a rare item name | 398.5 ms | 617.8 ms | +55% | no clear change |
| First page of a common item name | 3.829 ms | 1.717 ms | −55% | no clear change |
| Longest write during a purge | 378.3 ms | 335.2 ms | −11% | no clear change |
| Text index transaction | 1,749 ms | 1,688 ms | −3.5% | same |
| Store and pack five million events | 872.7 s | 743.1 s | −15% | no clear change |
| Replay a generated history | 16.98 s | 16.30 s | −4.0% | same |
| Import CoreProtect history | 19.95 s | 21.80 s | +9.3% | no clear change |

## Results that differ

| Checked | Before | After | Runs | Why |
|---|---|---|---:|---|
| Commands, suggest materials | 15 lines crc32 edea3081 | 22 lines crc32 d90b809e | 5/5 | Names with the typed text in the middle are offered too. |
| Commands, suggest exclusions | 15 lines crc32 71e86a35 | 22 lines crc32 e080113d | 5/5 | Names with the typed text in the middle are offered too. |
| Commands, suggest a material found in more than 50 names | 0 lines crc32 0 | 50 lines crc32 30347f24 | 5/5 | With more than 50 matches nothing was offered. Now the first 50 are, with the exact name among them. |

## Counts that changed

| Counted | Before | After | Runs | Why |
|---|---:|---:|---:|---|
| Block changes a preview sends in one tick, preview of 20000 blocks: ticks that sent changes | 1 | 10 | 5/5 | Spread over several ticks on purpose, at most 2,000 changes in each. |
| Block changes a preview sends in one tick, revert of 20000 blocks: ticks that sent changes | 1 | 10 | 5/5 | Spread over several ticks on purpose, at most 2,000 changes in each. |
| Block changes a preview sends in one tick, preview of 20000 blocks replacing another: ticks that sent changes | 2 | 10 | 5/5 | Spread over several ticks on purpose, at most 2,000 changes in each. |
| Storing five million events, steady, file, pages | 38,676 | 37,500 | 5/5 | The SQLite file is smaller, because packed events are deleted before their segment is stored. |
| Storing five million events, steady, file, free pages | 2,596 | 1,422 | 5/5 | The SQLite file is smaller, because packed events are deleted before their segment is stored. |
| Storing five million events, all archived, file, pages | 38,676 | 37,500 | 5/5 | The SQLite file is smaller, because packed events are deleted before their segment is stored. |
| Storing five million events, all archived, file, free pages | 4,003 | 2,829 | 5/5 | The SQLite file is smaller, because packed events are deleted before their segment is stored. |

## Checks of single findings

- [Events of listeners after a longer warm-up](controls.md#events-of-listeners-after-a-longer-warm-up): 10 measures, 7 runs of each build
- [Writing a batch to the spool, step by step](controls.md#writing-a-batch-to-the-spool-step-by-step): 12 measures, 7 runs of each build
- [Segments near the largest statement](packets.md): before, 4 of 8 rounds were stored, after, 24 of 24

## Further measurements of the same builds

| Measured | Before | After | Rows | Better | Worse | No clear change | Equal checks | Different results | Counts that changed or vary | Failures |
|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| [Commands on a mocked server, final-commands](probe-commands.md) | 28f74bb3 | dc6c06ec | 56 | 3 | 1 | 52 | 0 | 0 | 0 | 0 |
| [Compactions with another writer, final-compaction](probe-compaction.md) | 28f74bb3 | dc6c06ec | 201 | 42 | 26 | 97 | 24 | 0 | 12 | 0 |
| [Deleting the packed events, three ways, final-delete](probe-delete.md) | 28f74bb3 | dc6c06ec | 20 | 4 | 0 | 0 | 0 | 0 | 0 | 0 |
| [Compaction of 32,000 events on MariaDB, final-edge](probe-edge-compaction.md) | 28f74bb3 | dc6c06ec | 10 | 2 | 0 | 4 | 3 | 0 | 1 | 0 |
| [Purges, imports and other operations, final-fixes](probe-fixes.md) | 28f74bb3 | dc6c06ec | 53 | 36 | 2 | 6 | 3 | 0 | 6 | 0 |
| [Counting items without room, final-overflow](probe-overflow.md) | 28f74bb3 | dc6c06ec | 12 | 6 | 0 | 0 | 6 | 0 | 0 | 0 |
| [Every event on PostgreSQL, measured longer, final-pgrows](probe-pgrows-queries.md) | 28f74bb3 | dc6c06ec | 3 | 0 | 1 | 2 | 0 | 0 | 0 | 0 |
| [Query plans, final-plans](probe-plans.md) | 28f74bb3 | dc6c06ec | 408 | 0 | 0 | 0 | 196 | 0 | 212 | 0 |
| [Queries, two builds on the same tables, final-queries](probe-queries.md) | 28f74bb3 | dc6c06ec | 380 | 34 | 53 | 293 | 0 | 0 | 0 | 0 |
| [Reading the events of one compaction, final-read](probe-read.md) | 28f74bb3 | dc6c06ec | 48 | 9 | 5 | 18 | 16 | 0 | 0 | 0 |
| [Size of the archive, final-status](probe-status-fixes.md) | 28f74bb3 | dc6c06ec | 6 | 2 | 0 | 0 | 0 | 0 | 4 | 0 |
| [Storing 100 events with known names, final-writer](probe-writer.md) | 28f74bb3 | dc6c06ec | 8 | 0 | 0 | 8 | 0 | 0 | 0 | 0 |
| [Planning and applying rollbacks, unit-dc6c06ec](probe-unit-dc6c06ec.md) | 28f74bb3 | dc6c06ec | 22 | 9 | 0 | 2 | 11 | 0 | 0 | 0 |

The deletes also have 16 rows that are in no column, because they compare no two builds. Of the plans, a changed count is an operation that sends another number of statements.

## Checks on real servers

[Every check with its revisions](live.md), and [how many acceptance checks passed](live.md#how-many-acceptance-checks-passed).

## Small measurements behind single changes

[Statements and methods timed alone](experiments.md). They are not whole operations.
