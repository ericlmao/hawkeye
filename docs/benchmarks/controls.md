# Single findings measured again for longer

[Back to the index](README.md)

The main benchmarks stay as they were measured. These runs of the same two builds ask one question each. Every run had a JVM of its own and the builds took turns. The rule for the result is the same.

## Events of listeners after a longer warm-up

In the main runs `drop an item` took 1.124 µs before and 2.626 µs after. That benchmark warms up for a short time, and the code can still be running before Java has compiled it well. Here each JVM did 60 rounds that do not count and then 35 that do. No difference is left that counts. The events recorded are the same.

7 runs of each build. The load average before the runs was 4.25 to 6.17.

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| place a block | 1.507 µs | 1.639 µs | +8.7% | 1.142 to 1.910 | 1.409 to 1.889 | 1.054 to 7.328 | 1.082 to 4.169 | 7/7 | no clear change |
| water flowing into air | 2.058 µs | 1.978 µs | −3.9% | 1.448 to 2.099 | 1.378 to 2.119 | 1.322 to 6.446 | 1.335 to 10.56 | 7/7 | same |
| drop an item | 1.025 µs | 1.056 µs | +3.0% | 0.746 to 1.160 | 0.765 to 1.189 | 0.677 to 9.058 | 0.732 to 15.11 | 7/7 | same |
| pick up an item | 1.390 µs | 1.472 µs | +5.9% | 1.193 to 1.729 | 1.255 to 1.802 | 1.046 to 7.887 | 1.017 to 6.828 | 7/7 | no clear change |
| open a chest, change two stacks and close it | 7.874 µs | 7.607 µs | −3.4% | 7.022 to 10.61 | 7.387 to 11.17 | 6.723 to 28.75 | 7.044 to 30.37 | 7/7 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| place a block | 4096 events recorded by 4096 | 4096 events recorded by 4096 | 7/7 | equal |
| water flowing into air | 4096 events recorded by 4096 | 4096 events recorded by 4096 | 7/7 | equal |
| drop an item | 2000 events recorded by 2000 | 2000 events recorded by 2000 | 7/7 | equal |
| pick up an item | 2000 events recorded by 2000 | 2000 events recorded by 2000 | 7/7 | equal |
| open a chest, change two stacks and close it | 1000 events recorded by 500 | 1000 events recorded by 500 | 7/7 | equal |

## Writing a batch to the spool, step by step

In the main runs a batch of 2,000 events took 10.57 ms before and 12.55 ms after to get to the disk. The code of this path differs in two things only. Repeated texts are found in a map, and files get names that cannot be used twice. Here the same 2,000 events are encoded without a disk after 2,000 rounds of warm-up. They are also written to the disk by the plugin and, with the same bytes, by the benchmark itself. Decoding and `the disk alone` run the same code in both builds, so they show how much the host moves the numbers. An edit of 50,000 blocks is what the map was made for: the plugin writes so many events into one file when it stops. The files are the same in every byte.

7 runs of each build. The load average before the runs was 1.23 to 2.31.

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| encode a batch of 2000 | 0.423 ms | 0.492 ms | +16% | 0.415 to 0.434 | 0.477 to 0.520 | 0.398 to 3.168 | 0.457 to 2.200 | 7/7 | slower |
| encode a batch of 2000, allocated | 1,541,200 B | **1,229,320 B** | −20% | 1,541,200 to 1,541,200 | 1,229,320 to 1,229,320 | 1,541,200 to 1,541,200 | 1,229,320 to 1,229,320 | 7/7 | smaller |
| decode a batch of 2000 | 0.344 ms | 0.337 ms | −2.2% | 0.316 to 0.361 | 0.315 to 0.362 | 0.311 to 1.948 | 0.312 to 0.733 | 7/7 | same |
| spool a batch of 2000 to disk | 4.853 ms | 4.849 ms | −0.1% | 4.778 to 4.929 | 4.802 to 5.062 | 4.576 to 24.58 | 4.630 to 16.57 | 7/7 | same |
| the disk alone, same bytes | 4.338 ms | 4.260 ms | −1.8% | 4.260 to 4.430 | 4.213 to 4.407 | 4.070 to 17.54 | 4.076 to 10.91 | 7/7 | same |
| the disk alone, write and sync the file | 2.773 ms | 2.741 ms | −1.1% | 2.744 to 2.836 | 2.712 to 2.825 | 2.623 to 11.26 | 2.622 to 8.122 | 7/7 | same |
| the disk alone, sync the folder | 1.529 ms | 1.487 ms | −2.7% | 1.482 to 1.544 | 1.473 to 1.544 | 1.401 to 12.10 | 1.402 to 7.077 | 7/7 | same |
| encode an edit of 50000 | 7.769 ms | 8.071 ms | +3.9% | 7.689 to 8.000 | 7.558 to 8.661 | 7.572 to 13.71 | 7.466 to 14.58 | 7/7 | same |
| encode an edit of 50000, allocated | 23,781,408 B | **14,932,384 B** | −37% | 23,781,408 to 23,781,408 | 14,932,384 to 14,932,384 | 23,781,408 to 23,781,560 | 14,932,384 to 14,932,536 | 7/7 | smaller |
| decode an edit of 50000 | 7.435 ms | 7.469 ms | +0.5% | 7.080 to 7.748 | 7.088 to 7.951 | 6.970 to 11.55 | 7.015 to 11.73 | 7/7 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| encode a batch of 2000 | 2000 events, 282849 bytes, crc32 2ec9746f | 2000 events, 282849 bytes, crc32 2ec9746f | 7/7 | equal |
| encode an edit of 50000 | 50000 events, 5331257 bytes, crc32 30b39b2a | 50000 events, 5331257 bytes, crc32 30b39b2a | 7/7 | equal |
