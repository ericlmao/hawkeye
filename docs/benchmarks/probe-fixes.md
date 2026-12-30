# Purges, imports and other operations

[Back to the index](README.md)

Before is `28f74bb3` and after is `dc6c06ec`. Dataset `final-fixes`.

Each value is the median of one JVM. The result is faster or slower only when every JVM of one build is beyond every JVM of the other, with at least three of each and 5% between the medians.

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| names of an import, an import of 400,000 rows | 8,534 ms | **4,577 ms** | −46% | 8,442 to 8,608 | 4,555 to 4,631 | 8,411 to 8,684 | 4,521 to 4,704 | 3/3 | faster |
| naming killed players on SQLite, hot table of 210,000 events | 458.1 ms | **169.9 ms** | −63% | 456.7 to 468.0 | 168.5 to 171.5 |   |   | 3/3 | faster |
| naming killed players on SQLite, hot table of 210,000 events, allocated | 110.8 MiB | **11.03 MiB** | −90% | 110.7 to 110.9 | 10.97 to 11.07 |   |   | 3/3 | smaller |
| naming killed players on SQLite, 1,000 segments without a kill | 111.2 ms | **63.43 ms** | −43% | 104.3 to 113.9 | 52.89 to 64.63 |   |   | 3/3 | faster |
| naming killed players on SQLite, 1,000 segments without a kill, allocated | 4.600 MiB | **2.496 MiB** | −46% | 4.599 to 4.602 | 2.495 to 2.497 |   |   | 3/3 | smaller |
| naming killed players on SQLite, 8 segments with kills and no death | 146.6 ms | **0.740 ms** | −99.5% | 144.2 to 192.9 | 0.677 to 0.812 |   |   | 3/3 | faster |
| naming killed players on SQLite, 8 segments with kills and no death, allocated | 109.3 MiB | **0.0618 MiB** | −99.9% | 109.3 to 109.3 | 0.0592 to 0.0618 |   |   | 3/3 | smaller |
| naming killed players on MySQL, hot table of 210,000 events | 2,821 ms | **366.9 ms** | −87% | 2,733 to 2,871 | 361.6 to 389.5 |   |   | 3/3 | faster |
| naming killed players on MySQL, hot table of 210,000 events, allocated | 200.8 MiB | **13.77 MiB** | −93% | 200.8 to 200.8 | 13.77 to 13.77 |   |   | 3/3 | smaller |
| naming killed players on MySQL, 1,000 segments without a kill | 2,139 ms | **203.8 ms** | −90% | 1,774 to 2,141 | 202.4 to 237.0 |   |   | 3/3 | faster |
| naming killed players on MySQL, 1,000 segments without a kill, allocated | 3.603 MiB | **2.615 MiB** | −27% | 3.603 to 3.604 | 2.615 to 2.616 |   |   | 3/3 | smaller |
| naming killed players on MySQL, 8 segments with kills and no death | 238.2 ms | **5.642 ms** | −98% | 187.7 to 263.0 | 4.607 to 9.164 |   |   | 3/3 | faster |
| naming killed players on MySQL, 8 segments with kills and no death, allocated | 111.2 MiB | **0.0653 MiB** | −99.9% | 111.2 to 111.2 | 0.0653 to 0.0653 |   |   | 3/3 | smaller |
| naming killed players on MariaDB, hot table of 210,000 events | 3,082 ms | **440.5 ms** | −86% | 3,074 to 3,102 | 399.4 to 451.9 |   |   | 3/3 | faster |
| naming killed players on MariaDB, hot table of 210,000 events, allocated | 200.8 MiB | **13.77 MiB** | −93% | 200.8 to 200.8 | 13.77 to 13.77 |   |   | 3/3 | smaller |
| naming killed players on MariaDB, 1,000 segments without a kill | 1,018 ms | **133.9 ms** | −87% | 1,015 to 1,042 | 123.5 to 137.6 |   |   | 3/3 | faster |
| naming killed players on MariaDB, 1,000 segments without a kill, allocated | 3.603 MiB | **2.616 MiB** | −27% | 3.603 to 3.603 | 2.616 to 2.616 |   |   | 3/3 | smaller |
| naming killed players on MariaDB, 8 segments with kills and no death | 168.5 ms | **3.163 ms** | −98% | 150.0 to 179.9 | 3.012 to 3.205 |   |   | 3/3 | faster |
| naming killed players on MariaDB, 8 segments with kills and no death, allocated | 111.2 MiB | **0.0653 MiB** | −99.9% | 111.2 to 111.2 | 0.0653 to 0.0653 |   |   | 3/3 | smaller |
| purge of one world on PostgreSQL, 100,000 of 500,000 events | 1,899 ms | **590.6 ms** | −69% | 1,892 to 1,900 | 571.0 to 641.9 |   |   | 3/3 | faster |
| purge of one world on SQLite, 100,000 of 500,000 events | 687.2 ms | **476.8 ms** | −31% | 673.1 to 765.7 | 474.9 to 480.0 |   |   | 3/3 | faster |
| item data of an import on SQLite, 128 MB of a CoreProtect table read | 72.30 ms | 73.45 ms | +1.6% | 72.25 to 73.84 | 72.34 to 75.93 | 65.96 to 79.58 | 66.38 to 85.28 | 3/3 | same |
| purge of one world on MySQL, 100,000 of 500,000 events | 2,544 ms | **1,386 ms** | −46% | 2,490 to 2,667 | 1,372 to 1,413 |   |   | 3/3 | faster |
| settings: fields of a section | 2.739 ms | **0.202 ms** | −93% | 2.593 to 2.939 | 0.189 to 0.246 |   |   | 3/3 | faster |
| settings: a poll that changes nothing | 1.671 ms | **0.0108 ms** | −99.4% | 1.670 to 1.721 | 0.0107 to 0.0158 |   |   | 3/3 | faster |
| reload of the files | 8.584 ms | 9.109 ms | +6.1% | 8.550 to 8.868 | 8.876 to 9.598 |   |   | 3/3 | slower |
| a page of 10 block breaks | 1.274 ms | 1.254 ms | −1.6% | 1.246 to 1.622 | 1.184 to 1.287 |   |   | 3/3 | same |
| a page of 10 breaks of chests with 41 stacks | 1.193 ms | 1.201 ms | +0.7% | 1.182 to 1.206 | 1.193 to 1.220 |   |   | 3/3 | same |
| a page of 10 items with a name and enchantments | 2.321 ms | 2.298 ms | −1.0% | 2.286 to 2.395 | 2.279 to 2.412 |   |   | 3/3 | same |
| a page of 10 inventories of 41 stacks | 6.929 ms | 6.824 ms | −1.5% | 6.777 to 7.151 | 6.522 to 6.842 |   |   | 3/3 | same |
| reading 410 stacks' materials | 0.675 ms | 0.659 ms | −2.4% | 0.663 to 0.694 | 0.656 to 0.678 |   |   | 3/3 | same |
| purge of one world on MariaDB, 100,000 of 500,000 events | 2,127 ms | **1,027 ms** | −52% | 2,097 to 2,228 | 1,024 to 1,275 |   |   | 3/3 | faster |
| purge of 128 segments behind 128 | 29.21 ms | **14.62 ms** | −50% | 28.40 to 30.13 | 14.31 to 15.43 | 24.40 to 35.73 | 12.98 to 18.77 | 3/3 | faster |
| naming killed players on PostgreSQL, hot table of 210,000 events | 1,532 ms | **348.7 ms** | −77% | 1,120 to 1,668 | 341.9 to 349.2 |   |   | 3/3 | faster |
| naming killed players on PostgreSQL, hot table of 210,000 events, allocated | 161.1 MiB | **14.51 MiB** | −91% | 161.1 to 161.1 | 14.51 to 14.53 |   |   | 3/3 | smaller |
| naming killed players on PostgreSQL, 1,000 segments without a kill | 791.0 ms | **131.5 ms** | −83% | 749.6 to 796.1 | 121.8 to 132.2 |   |   | 3/3 | faster |
| naming killed players on PostgreSQL, 1,000 segments without a kill, allocated | 3.333 MiB | **2.568 MiB** | −23% | 3.333 to 3.334 | 2.567 to 2.571 |   |   | 3/3 | smaller |
| naming killed players on PostgreSQL, 8 segments with kills and no death | 170.3 ms | **2.892 ms** | −98% | 167.6 to 211.1 | 2.707 to 2.940 |   |   | 3/3 | faster |
| naming killed players on PostgreSQL, 8 segments with kills and no death, allocated | 109.3 MiB | **0.0615 MiB** | −99.9% | 109.3 to 109.3 | 0.0615 to 0.0616 |   |   | 3/3 | smaller |
| item data of an import on MariaDB, 128 MB of a CoreProtect table read | 9,575 ms | **5,158 ms** | −46% | 9,115 to 9,761 | 5,019 to 5,174 | 9,003 to 9,800 | 4,979 to 5,204 | 3/3 | faster |
| item decoding of an import, 1 different in 4,000 rows | 28.92 µs | **0.0994 µs** | −99.7% | 28.26 to 30.24 | 0.0982 to 0.111 | 28.09 to 33.27 | 0.0904 to 0.559 | 3/3 | faster |
| item decoding of an import, 200 different in 4,000 rows | 28.71 µs | **1.607 µs** | −94% | 28.47 to 30.81 | 1.511 to 1.886 | 28.40 to 41.83 | 1.499 to 2.591 | 3/3 | faster |
| item decoding of an import, 4000 different in 4,000 rows | 28.82 µs | 31.92 µs | +11% | 28.39 to 29.05 | 30.16 to 32.60 | 27.97 to 31.94 | 29.34 to 42.98 | 3/3 | slower |
| item data of an import on MySQL, 128 MB of a CoreProtect table read | 7,555 ms | **4,506 ms** | −40% | 7,259 to 7,824 | 4,250 to 4,717 | 7,209 to 7,862 | 4,218 to 4,839 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| purge of one world on PostgreSQL, batches | 20 | 22 | 3/3 | changed |
| purge of one world on SQLite, batches | 20 | 22 | 3/3 | changed |
| item data of an import on SQLite, pages | 8 | 8 | 3/3 | equal |
| purge of one world on MySQL, batches | 20 | 22 | 3/3 | changed |
| purge of one world on MariaDB, batches | 20 | 22 | 3/3 | changed |
| purge of 128 segments behind 128, segments listed | 2,640 | 720 | 3/3 | changed |
| purge of 128 segments behind 128, batches | 16 | 21 | 3/3 | changed |
| item data of an import on MariaDB, pages | 8 | 8 | 3/3 | equal |
| item data of an import on MySQL, pages | 8 | 8 | 3/3 | equal |
