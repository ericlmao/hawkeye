# Small measurements behind single changes

[Back to the index](README.md)

These small measurements belong to single changes. Each one timed one statement or one method alone, in one process, while other work ran on the same host. They tell why a change was made or left out. They are not whole operations, and nothing here says how much faster a purge or a rollback gets. The pages of the benchmarks and of the probes have those.

## Batches of a purge

Change `be5be661`. One statement at a time, on MySQL 8.4, MariaDB 11.4 and PostgreSQL, over a table of 500,000 events. A batch is 10,000 events.

A purge of one world first looks for the id its batch ends at and then deletes up to it. On PostgreSQL the ids to delete came from a subquery that was joined with a scan of the whole table. As an array they are looked up in the primary key, which was kept. For MySQL and MariaDB a search within a window of the primary key was tried. It is faster on MySQL where most events are of the purged world. It is slower where fewer are, on MariaDB everywhere, and it has to search twice when the window holds too few. It was left out.

### PostgreSQL, one event in five is purged, single batches

| Work | Before | After | Change | Longest before | Longest after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look for the end of a batch, ids as an array, kept | 12.80 ms | 11.10 ms | −13% | 14 ms | 13 ms | 3/3 | not judged |
| delete a batch, ids as an array, kept | 106.6 ms | 39.80 ms | −63% | 141 ms | 56 ms | 3/3 | not judged |
| look for the end of a batch, subquery and a range of ids, left out | 12.80 ms | 13.50 ms | +5.5% | 14 ms | 15 ms | 3/4 | not judged |
| delete a batch, subquery and a range of ids, left out | 106.6 ms | 45.40 ms | −57% | 141 ms | 55 ms | 3/4 | not judged |

### PostgreSQL, four events in five are purged, single batches

| Work | Before | After | Change | Longest before | Longest after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look for the end of a batch, ids as an array, kept | 4.100 ms | 3.300 ms | −20% | 15 ms | 6 ms | 8/8 | not judged |
| delete a batch, ids as an array, kept | 86.80 ms | 34 ms | −61% | 131 ms | 48 ms | 8/8 | not judged |
| look for the end of a batch, subquery and a range of ids, left out | 4.100 ms | 3.500 ms | −15% | 15 ms | 6 ms | 8/8 | not judged |
| delete a batch, subquery and a range of ids, left out | 86.80 ms | 26.20 ms | −70% | 131 ms | 43 ms | 8/8 | not judged |

### PostgreSQL, every event is purged, single batches

| Work | Before | After | Change | Longest before | Longest after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| delete a batch, ids as an array, kept | 90.50 ms | 35.70 ms | −61% | 110 ms | 81 ms | 12/12 | not judged |

### PostgreSQL, one event in five is purged, whole series

| Work | Before | After | Change | Range before | Range after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look and delete 100,000 events, subquery and a range of ids, left out | 1,138 ms | 531.5 ms | −53% | 968 to 1,308 | 508 to 555 | 2/2 | no clear change |
| look and delete 100,000 events, search within a window, left out | 1,138 ms | 950.5 ms | −16% | 968 to 1,308 | 738 to 1,163 | 2/2 | no clear change |
| look and delete 100,000 events, search within a window and a range of ids, left out | 1,138 ms | 723.5 ms | −36% | 968 to 1,308 | 659 to 788 | 2/2 | no clear change |

### PostgreSQL, four events in five are purged, whole series

| Work | Before | After | Change | Range before | Range after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look and delete 100,000 events, subquery and a range of ids, left out | 525 ms | 400.5 ms | −24% | 509 to 541 | 315 to 486 | 2/2 | no clear change |
| look and delete 100,000 events, search within a window, left out | 525 ms | 560.5 ms | +6.8% | 509 to 541 | 543 to 578 | 2/2 | no clear change |
| look and delete 100,000 events, search within a window and a range of ids, left out | 525 ms | 341 ms | −35% | 509 to 541 | 335 to 347 | 2/2 | no clear change |

### PostgreSQL, one event in fifty is purged, whole series

| Work | Before | After | Change | Range before | Range after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look and delete 10,000 events, subquery and a range of ids, left out | 293 ms | 306 ms | +4.4% | 247 to 339 | 286 to 326 | 2/2 | same |
| look and delete 10,000 events, search within a window, left out | 293 ms | 223.5 ms | −24% | 247 to 339 | 216 to 231 | 2/2 | no clear change |
| look and delete 10,000 events, search within a window and a range of ids, left out | 293 ms | 331.5 ms | +13% | 247 to 339 | 294 to 369 | 2/2 | no clear change |

### MySQL, one event in five is purged, single batches

| Work | Before | After | Change | Longest before | Longest after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look for the end of a batch, search within a window of the primary key, left out | 17 ms | 35.40 ms | +108% | 36 ms | 55 ms | 5/5 | not judged |
| delete a batch, search within a window of the primary key, left out | 162.3 ms | 174.6 ms | +7.6% | 297 ms | 231 ms | 5/5 | not judged |

### MySQL, four events in five are purged, single batches

| Work | Before | After | Change | Longest before | Longest after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look for the end of a batch, search within a window of the primary key, left out | 163.3 ms | 36.80 ms | −77% | 226 ms | 51 ms | 12/12 | not judged |
| delete a batch, search within a window of the primary key, left out | 138.4 ms | 139.4 ms | +0.7% | 240 ms | 158 ms | 12/12 | not judged |

### MySQL, one event in twenty is purged, single batches

| Work | Before | After | Change | Longest before | Longest after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look for the end of a batch, the same window when it holds too few, left out | 6.800 ms | 67.10 ms | +887% | 7 ms | 67 ms | 1/1 | not judged |
| delete a batch, the same window when it holds too few, left out | 104.2 ms | 308.1 ms | +196% | 104 ms | 308 ms | 1/1 | not judged |

### MySQL, one event in five is purged, whole series

| Work | Before | After | Change | Range before | Range after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look and delete 100,000 events, search within a window, left out | 2,146 ms | 3,102 ms | +45% | 2,140 to 2,151 | 2,853 to 3,350 | 2/2 | no clear change |

### MySQL, four events in five are purged, whole series

| Work | Before | After | Change | Range before | Range after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look and delete 100,000 events, search within a window, left out | 2,854 ms | 2,754 ms | −3.5% | 2,779 to 2,929 | 2,727 to 2,780 | 2/2 | same |

### MySQL, one event in fifty is purged, whole series

| Work | Before | After | Change | Range before | Range after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look and delete 10,000 events, search within a window, left out | 258.5 ms | 175.5 ms | −32% | 194 to 323 | 165 to 186 | 2/2 | no clear change |

### MariaDB, one event in five is purged, single batches

| Work | Before | After | Change | Longest before | Longest after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look for the end of a batch, search within a window of the primary key, left out | 17.70 ms | 46.10 ms | +160% | 18 ms | 53 ms | 5/5 | not judged |
| delete a batch, search within a window of the primary key, left out | 138.2 ms | 150.1 ms | +8.6% | 166 ms | 240 ms | 5/5 | not judged |

### MariaDB, four events in five are purged, single batches

| Work | Before | After | Change | Longest before | Longest after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look for the end of a batch, search within a window of the primary key, left out | 6.300 ms | 34.70 ms | +451% | 9 ms | 74 ms | 12/12 | not judged |
| delete a batch, search within a window of the primary key, left out | 137.1 ms | 151.9 ms | +11% | 192 ms | 179 ms | 12/12 | not judged |

### MariaDB, one event in twenty is purged, single batches

| Work | Before | After | Change | Longest before | Longest after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look for the end of a batch, the same window when it holds too few, left out | 5.900 ms | 129.4 ms | 22× | 6 ms | 129 ms | 1/1 | not judged |
| delete a batch, the same window when it holds too few, left out | 119.8 ms | 177.7 ms | +48% | 120 ms | 178 ms | 1/1 | not judged |

### MariaDB, one event in five is purged, whole series

| Work | Before | After | Change | Range before | Range after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look and delete 100,000 events, search within a window, left out | 1,248 ms | 1,577 ms | +26% | 1,234 to 1,263 | 1,507 to 1,647 | 2/2 | no clear change |

### MariaDB, four events in five are purged, whole series

| Work | Before | After | Change | Range before | Range after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look and delete 100,000 events, search within a window, left out | 1,101 ms | 1,469 ms | +33% | 953 to 1,249 | 1,453 to 1,485 | 2/2 | no clear change |

### MariaDB, one event in fifty is purged, whole series

| Work | Before | After | Change | Range before | Range after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look and delete 10,000 events, search within a window, left out | 120 ms | 123.5 ms | +2.9% | 119 to 121 | 121 to 126 | 2/2 | same |

### MariaDB, one event in 5,000 is purged, whole series

| Work | Before | After | Change | Range before | Range after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| look and delete 100 events, search within a window, left out | 3 ms | 7 ms | +133% | 3 to 3 | 3 to 11 | 2/2 | no clear change |

The program is `experiments/Purge.java` among the tools of this report.

## Sorting the events of a preview and of a finished rollback

Change `2982e242`. One method at a time, over a million changes in memory. Medians of nine runs after five that do not count.

A preview sorted its ids as objects and then again as plain numbers. Now it sorts them once. A write of flags that was still due when a rollback ended sorted all of them again, which no longer happens, so that time is saved and has no value after.

| Work | Before | After | Change | Range before | Range after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| Sort the ids of a preview of a million events | 610.5 ms | 104.7 ms | −83% | 566.5 to 836.5 | 104.1 to 112.1 | 9/9 | faster |
| Sort the ids of a preview of a million events, allocated | 117.3 MiB | 7.600 MiB | −94% |   |   | 1/1 | not judged |
| Sort the ids of a finished rollback a second time | 91 ms | not measured |   | 89.70 to 97.20 |   | 9/0 | not comparable |
| Sort the ids of a finished rollback a second time, allocated | 15.30 MiB | not measured |   |   |   | 1/0 | not comparable |

The program is `experiments/Probe99.java` among the tools of this report.

## Changes for a world that is not loaded

Change `0c597eb7`. One method at a time, over a million changes in memory. Medians of nine runs after five that do not count.

Every change was described although a report shows five places. They are counted together now, and only the places that are shown are described. That this happens on another thread than the one of a region is a property of the code and has a test. It was not timed on a server.

| Work | Before | After | Change | Range before | Range after | Measured | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| Count a million changes for a world that is not loaded | 44.50 ms | 7.800 ms | −82% | 43.20 to 129.2 | 7.500 to 9.300 | 9/9 | faster |
| Count a million changes for a world that is not loaded, allocated | 106.8 MiB | 0 MiB | −100.0% |   |   | 1/1 | not judged |

The program is `experiments/Probe99.java` among the tools of this report.

## Weight of a cached archive header

Change `2ed7fe02`. Counted from the lengths of the arrays in the source. Nothing was timed and no heap was measured.

The cache of headers is bounded by their weight, which left out several arrays.

| What | Before | After |
|---|---:|---:|
| Weight of the header of 16,384 sessions, whose arrays take 320 KiB | 640 B | 320 KiB |

## Network jobs of one issuer

Change `1c5ab491`. Behaviour only. Nothing was measured.

The second of two jobs of one issuer failed at once with a message that another one was running. It waits for the first now. Tests cover the order, and there is no number to compare.
