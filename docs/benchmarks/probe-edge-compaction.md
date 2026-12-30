# Compaction of 32,000 events on MariaDB

[Back to the index](README.md)

Before is `28f74bb3` and after is `dc6c06ec`. Dataset `final-edge`.

Every event is read back and compared after each round. The result is faster or slower only when every round of one build is beyond every round of the other, with at least three of each and 5% between the medians. The phases come from further rounds that time every statement, which costs a little, so they are not parts of the whole times above them. On SQLite the events are read while Java steps through them, so reading counts as Java there.

## MariaDB, light, 32,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 53.20 MiB | **48.10 MiB** | −9.6% | 53.20 to 53.40 | 48.10 to 48.40 | 3/3 | smaller |
| whole compaction | 1,007 ms | 993.6 ms | −1.3% | 984.4 to 1,072 | 948.1 to 993.6 | 3/3 | same |
| other writer alone, median | 1.953 ms | **1.849 ms** | −5.3% | 1.910 to 2.050 | 1.788 to 1.886 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | e31ed1d01a9b4e93 | e31ed1d01a9b4e93 | 3/3 | equal |
| passes | 1 | 1 | 3/3 | equal |

## MariaDB, edge, 32,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 1,429 MiB | 1,464 MiB | +2.4% | 1,429 to 1,430 | 1,463 to 1,464 | 3/3 | same |
| whole compaction | 18,798 ms | 18,973 ms | +0.9% | 18,716 to 19,144 | 18,557 to 19,069 | 3/3 | same |
| other writer alone, median | 1.877 ms | 2.158 ms | +15% | 1.875 to 1.985 | 1.981 to 2.167 | 3/3 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | a7f0ff8cda2668eb | a7f0ff8cda2668eb | 3/3 | equal |
| passes | 4 | 8 | 3/3 | changed |
