# Reading the events of one compaction

[Back to the index](README.md)

Before is `28f74bb3` and after is `dc6c06ec`. Dataset `final-read`.

The result is faster or slower only when every round of one build is beyond every round of the other, with at least three of each and 5% between the medians.

## SQLite, light, 262,144 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 23.40 MiB | 23.40 MiB | 0% | 23.40 to 23.40 | 23.40 to 23.40 | 15/15 | same |
| read | 244.7 ms | **230.7 ms** | −5.7% | 240.6 to 253.3 | 227.4 to 239.3 | 15/15 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 262,144 | 262,144 | 15/15 | equal |

## SQLite, mixed, 262,144 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 38.20 MiB | 38.20 MiB | 0% | 38.20 to 38.20 | 38.20 to 38.20 | 15/15 | same |
| read | 270.8 ms | 257.9 ms | −4.8% | 265.8 to 276.5 | 252.6 to 262.3 | 15/15 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 262,144 | 262,144 | 15/15 | equal |

## SQLite, heavy, 12,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 48.90 MiB | 48.90 MiB | 0% | 48.90 to 48.90 | 48.90 to 48.90 | 15/15 | same |
| read | 61.50 ms | 60.30 ms | −2.0% | 46.50 to 89.10 | 48.50 to 73.90 | 15/15 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 8,399 | 8,399 | 15/15 | equal |

## SQLite, dense, 12,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 48.90 MiB | 48.90 MiB | 0% | 48.90 to 48.90 | 48.90 to 48.90 | 15/15 | same |
| read | 58.50 ms | 56.40 ms | −3.6% | 51.50 to 72.40 | 46.70 to 76.70 | 15/15 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 8,399 | 8,399 | 15/15 | equal |

## MySQL, light, 262,144 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 47.70 MiB | 49.60 MiB | +4.0% | 47.70 to 47.70 | 49.60 to 49.60 | 15/15 | same |
| read | 280.7 ms | 323.3 ms | +15% | 269.2 to 292.5 | 317.3 to 330 | 15/15 | slower |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 262,144 | 262,144 | 15/15 | equal |

## MySQL, mixed, 262,144 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 77.30 MiB | 84 MiB | +8.7% | 77.30 to 77.30 | 84 to 84 | 15/15 | larger |
| read | 312.2 ms | 375.8 ms | +20% | 298 to 398.7 | 364.6 to 381.2 | 15/15 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 262,144 | 262,144 | 15/15 | equal |

## MySQL, heavy, 12,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 118.5 MiB | **98 MiB** | −17% | 118.5 to 118.5 | 98 to 98 | 15/15 | smaller |
| read | 294.5 ms | 150.4 ms | −49% | 201.7 to 301.9 | 73.50 to 258.4 | 15/15 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 8,399 | 8,399 | 15/15 | equal |

## MySQL, dense, 12,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 118.5 MiB | **98 MiB** | −17% | 118.5 to 118.5 | 98 to 98 | 15/15 | smaller |
| read | 412.1 ms | 221.8 ms | −46% | 246.8 to 435.8 | 67.90 to 254.8 | 15/15 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 8,399 | 8,399 | 15/15 | equal |

## MariaDB, light, 262,144 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 47.70 MiB | 53.40 MiB | +12% | 47.70 to 47.70 | 53.40 to 53.40 | 15/15 | larger |
| read | 293.8 ms | 344.4 ms | +17% | 286.1 to 315.5 | 339.4 to 369.3 | 15/15 | slower |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 262,144 | 262,144 | 15/15 | equal |

## MariaDB, mixed, 262,144 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 77.30 MiB | 84 MiB | +8.7% | 77.30 to 77.30 | 84 to 84 | 15/15 | larger |
| read | 360.6 ms | 387.5 ms | +7.5% | 316.7 to 686.9 | 380.7 to 398.4 | 15/15 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 262,144 | 262,144 | 15/15 | equal |

## MariaDB, heavy, 12,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 118.5 MiB | **98 MiB** | −17% | 118.5 to 118.5 | 98 to 98 | 15/15 | smaller |
| read | 234.6 ms | 235 ms | +0.2% | 203.2 to 800.9 | 199.1 to 730.7 | 15/15 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 8,399 | 8,399 | 15/15 | equal |

## MariaDB, dense, 12,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 118.5 MiB | **98 MiB** | −17% | 118.5 to 118.5 | 98 to 98 | 15/15 | smaller |
| read | 234.2 ms | 233.3 ms | −0.4% | 205.4 to 781.7 | 195.7 to 653.9 | 15/15 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 8,399 | 8,399 | 15/15 | equal |

## PostgreSQL, light, 262,144 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 95.50 MiB | 103.1 MiB | +8.0% | 95.50 to 109.4 | 103.1 to 103.1 | 15/15 | no clear change |
| read | 352.2 ms | 353 ms | +0.2% | 314.6 to 415.6 | 329.9 to 478.4 | 15/15 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 262,144 | 262,144 | 15/15 | equal |

## PostgreSQL, mixed, 262,144 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 110.3 MiB | 119.1 MiB | +8.0% | 110.3 to 153.8 | 119.1 to 144.3 | 15/15 | no clear change |
| read | 464.5 ms | 502.8 ms | +8.2% | 421.9 to 606 | 460.8 to 593.8 | 15/15 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 262,144 | 262,144 | 15/15 | equal |

## PostgreSQL, heavy, 12,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 72.90 MiB | **52 MiB** | −29% | 72.90 to 190 | 52 to 57.40 | 15/15 | smaller |
| read | 519.4 ms | **394.2 ms** | −24% | 470.8 to 963.5 | 345.1 to 423.9 | 15/15 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 8,399 | 8,399 | 15/15 | equal |

## PostgreSQL, dense, 12,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the read | 72.90 MiB | **52 MiB** | −29% | 72.90 to 190 | 52 to 57.40 | 15/15 | smaller |
| read | 520.4 ms | **371.2 ms** | −29% | 478.3 to 958.4 | 330.3 to 392.9 | 15/15 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read | 8,399 | 8,399 | 15/15 | equal |
