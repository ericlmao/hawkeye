# Storing 100 events with known names

[Back to the index](README.md)

Before is `28f74bb3` and after is `dc6c06ec`. Dataset `final-writer`.

The result is faster or slower only when every round of one build is beyond every round of the other, with at least three of each and 5% between the medians.

## SQLite, write 100 events with known names

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| median batch | 2.905 ms | 2.886 ms | −0.7% | 2.716 to 2.979 | 2.706 to 3.092 | 15/15 | same |
| 95th percentile batch | 3.509 ms | 3.369 ms | −4.0% | 3.027 to 7.735 | 3.071 to 7.526 | 15/15 | same |

## MySQL, write 100 events with known names

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| median batch | 3.151 ms | 3.028 ms | −3.9% | 3.017 to 3.384 | 2.865 to 3.473 | 15/15 | same |
| 95th percentile batch | 3.772 ms | 3.636 ms | −3.6% | 3.358 to 5.250 | 3.371 to 6.083 | 15/15 | same |

## MariaDB, write 100 events with known names

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| median batch | 1.908 ms | 1.770 ms | −7.2% | 1.722 to 1.987 | 1.689 to 1.890 | 15/15 | no clear change |
| 95th percentile batch | 2.138 ms | 2.215 ms | +3.6% | 1.897 to 3.849 | 1.771 to 3.104 | 15/15 | same |

## PostgreSQL, write 100 events with known names

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| median batch | 3.720 ms | 3.718 ms | −0.1% | 3.666 to 3.856 | 3.642 to 3.877 | 15/15 | same |
| 95th percentile batch | 4.105 ms | 4.005 ms | −2.4% | 3.889 to 5.252 | 3.838 to 5.779 | 15/15 | same |
