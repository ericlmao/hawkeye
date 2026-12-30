# Writer, maintenance and network jobs


[Back to the index](README.md)

- [Queue, spool, archiver and purge](#queue-spool-archiver-and-purge)
- [Jobs for another server](#jobs-for-another-server)
- [Writer without a database](#writer-without-a-database)

## Queue, spool, archiver and purge

Benchmark `maintenance`. The load average before the runs was 2.22 to 3.97. A whole run took 34 seconds before and 37 after.

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result | Note |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| archiver run over 65536 settled events | 1,073 ms | 1,034 ms | −3.6% | 1,031 to 1,165 | 1,014 to 1,140 | 980.1 to 1,310 | 922.7 to 1,394 | 5/5 | same |   |
| status without storage figures | 361.0 ns | 355.8 ns | −1.4% | 354.3 to 396.1 | 333.2 to 371.0 | 330.5 to 574.8 | 315.4 to 471.4 | 5/5 | same |   |
| offer an event | 22.08 ns | 22.04 ns | −0.2% | 22.00 to 22.16 | 21.86 to 22.10 | 21.35 to 88.40 | 21.64 to 91.15 | 5/5 | same |   |
| drain an event in batches of 2000 | 21.55 ns | 21.56 ns | +0.1% | 21.53 to 21.64 | 21.30 to 21.64 | 20.73 to 83.65 | 20.57 to 23.01 | 5/5 | same |   |
| spool a batch of 2000 to disk | 10.57 ms | 12.55 ms | +19% | 10.42 to 10.77 | 11.02 to 14.20 | 7.840 to 19.44 | 7.952 to 24.56 | 5/5 | slower | Only finding repeated texts and the name of the file changed. That costs 0.07 ms in seven longer pairs, and the whole write takes 4.853 and 4.849 ms there. What else slowed this short run is not known. |
| read a spooled batch of 2000 | 1.779 ms | 1.900 ms | +6.8% | 1.727 to 2.437 | 1.656 to 3.293 | 1.622 to 11.56 | 1.622 to 9.050 | 5/5 | no clear change |   |
| automatic purge of 40000 hot events | 83.36 ms | 81.01 ms | −2.8% | 77.73 to 94.00 | 78.04 to 92.95 | 76.16 to 213.4 | 75.57 to 329.1 | 5/5 | same |   |
| record a block break | 454.9 ns | 467.9 ns | +2.8% | 399.5 to 507.5 | 429.1 to 493.8 | 354.4 to 1,428 | 352.4 to 1,035 | 5/5 | same |   |
| record 100000 breaks and store them | 651.8 ms | 704.3 ms | +8.0% | 624.3 to 795.9 | 625.9 to 826.3 | 375.6 to 1,059 | 391.4 to 876.9 | 5/5 | no clear change |   |

## Jobs for another server

Benchmark `network`. The load average before the runs was 2.42 to 5.05. A whole run took 5 seconds before and 5 after.

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| dispatch a job to another server | 0.566 ms | 0.595 ms | +5.1% | 0.543 to 1.019 | 0.545 to 0.648 | 0.437 to 3.350 | 0.412 to 3.652 | 5/5 | no clear change |
| poll and report another server's result | 0.494 ms | 0.539 ms | +9.1% | 0.400 to 0.679 | 0.521 to 0.630 | 0.218 to 3.079 | 0.386 to 10.78 | 5/5 | no clear change |

## Writer without a database

Benchmark `writer-outage`. The load average before the runs was 1.92 to 5.32. A whole run took 42 seconds before and 38 after.

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| not ready CPU | 1.900 ms/s | **0.400 ms/s** | −79% | 1.700 to 1.900 | 0.400 to 0.500 | 5/5 | faster |
| not ready offer | 23.20 ns | 24.20 ns | +4.3% | 22.90 to 25.20 | 23.60 to 68.30 | 5/5 | same |
| failing CPU | 2.700 ms/s | 6 ms/s | +122% | 2.300 to 2.800 | 2.400 to 6.400 | 5/5 | no clear change |
| failing offer | 31.30 ns | 26.50 ns | −15% | 25.30 to 43.60 | 25.90 to 37.30 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| failing attempts | 0.5 | 0.5 | 5/5 | equal |
