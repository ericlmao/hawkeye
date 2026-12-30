# Every event on PostgreSQL, measured longer

[Back to the index](README.md)

Before is `28f74bb3` and after is `dc6c06ec`. Dataset `final-pgrows`.

Both builds ran in turn in one JVM, and again in a second JVM that loads them in the other order. The result is faster or slower only when both JVMs agree on more than 5% in at least 80% of the pairs.

Whole reads on PostgreSQL gave no steady result in the run of all queries, so these three were measured again with 21 more pairs in each JVM. 35 to 39 of 42 pairs were slower with the later build. Two of the three still count as the same, because one JVM is below the limit of 5% or of 80% of the pairs.

The change is the mean of the two JVMs' medians of pairs, so it can differ from the change of the two medians beside it. Runs 5 to 9, in the second part, are before PostgreSQL changes a prepared statement to a plan for any values. The other times are after that change.

## PostgreSQL, hot

| Work | Before | After | Change | Range before | Range after | Slower pairs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| everything: every event | 349.5 ms | 375.3 ms | +7.0% | 312.3 to 506.7 | 328.8 to 467.3 | 35 of 42 | same |
| block breaks: every event | 127.5 ms | 143.7 ms | +11% | 111.4 to 153.7 | 121.5 to 161.5 | 38 of 42 | slower |
| stone: every event | 61.57 ms | 66.42 ms | +8.6% | 56.17 to 76.32 | 58.56 to 78.30 | 39 of 42 | same |

## Each JVM, the first runs, the driver and memory

The same measures in more detail. The driver is the part of the time spent in the database and its driver. All times are in ms and memory is in MiB, before and after.

### PostgreSQL, hot, in detail

| Work | Change in each JVM | Runs 5 to 9 | In the driver | Allocated |
|---|---:|---:|---:|---:|
| everything: every event | +6.8%, +7.2% | 343.2 → 364.8 | 283.2 → 303.8 | 117.0 → 120.4 |
| block breaks: every event | +17%, +5.9% | 120.3 → 140.3 | 110.1 → 124.3 | 33.79 → 34.70 |
| stone: every event | +14%, +3.4% | 59.76 → 65.52 | 55.69 → 60.58 | 9.784 → 10.05 |
