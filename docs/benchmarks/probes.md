# Area reads, flags and type filters


[Back to the index](README.md)

## Area reads, flags and type filters

Benchmark `probes`. The load average before the runs was 2.65 to 6.49. A whole run took 113 seconds before and 37 after.

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| every hot event within 25 | 10.16 ms | 13.24 ms | +30% | 9.849 to 13.00 | 10.86 to 32.30 | 8.485 to 15.09 | 9.672 to 41.18 | 5/5 | no clear change |
| every hot event within 100 | 210.0 ms | **133.2 ms** | −37% | 198.7 to 228.5 | 113.2 to 147.2 | 191.6 to 363.9 | 104.8 to 176.9 | 5/5 | faster |
| every hot event within 250 | 5,240 ms | **739.2 ms** | −86% | 5,021 to 5,807 | 643.3 to 846.0 | 4,809 to 7,488 | 603.6 to 1,064 | 5/5 | faster |
| scan 40 spool files of 80000 events | 103.7 ms | 129.1 ms | +25% | 101.4 to 134.3 | 103.4 to 136.3 | 79.56 to 322.9 | 87.95 to 364.7 | 5/5 | no clear change |
| flag 6144 events in 24 segments, cold caches | 28.19 ms | 29.34 ms | +4.1% | 26.43 to 31.60 | 27.11 to 32.79 | 20.22 to 76.51 | 24.20 to 44.28 | 5/5 | same |
| flag 6144 events in 24 segments, cold caches: another writer's longest wait | 33.63 ms | **8.434 ms** | −75% | 33.57 to 33.67 | 8.379 to 8.498 | 33.46 to 79.18 | 8.334 to 21.42 | 5/5 | faster |
| flag 6144 events in 24 segments, warm caches | 11.78 ms | 10.98 ms | −6.8% | 9.617 to 12.68 | 10.38 to 14.35 | 7.345 to 49.62 | 9.188 to 24.99 | 5/5 | no clear change |
| flag 6144 events in 24 segments, warm caches: another writer's longest wait | 18.49 ms | **8.449 ms** | −54% | 13.40 to 18.61 | 8.368 to 9.278 | 8.299 to 55.21 | 8.303 to 18.65 | 5/5 | faster |
| page of 10 among 12000 types: one type | 4.081 ms | **1.852 ms** | −55% | 4.000 to 4.147 | 1.812 to 2.165 | 3.914 to 5.267 | 1.720 to 3.058 | 5/5 | faster |
| page of 10 among 12000 types: ten types | 24.55 ms | **1.922 ms** | −92% | 23.94 to 24.67 | 1.863 to 2.100 | 23.67 to 34.15 | 1.817 to 2.618 | 5/5 | faster |
| page of 10 among 12000 types: all but one type | 2.412 ms | **0.193 ms** | −92% | 2.376 to 3.082 | 0.189 to 0.236 | 2.328 to 4.157 | 0.178 to 0.315 | 5/5 | faster |
| page of 10 among 12000 types: no filter | 140.5 µs | 142.2 µs | +1.2% | 133.8 to 151.7 | 137.3 to 153.1 | 132.1 to 243.7 | 133.2 to 211.3 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| every hot event within 25 | 1413 lines crc32 be6cf0ec | 1413 lines crc32 be6cf0ec | 5/5 | equal |
| every hot event within 100 | 22506 lines crc32 d8bdb29f | 22506 lines crc32 d8bdb29f | 5/5 | equal |
| every hot event within 250 | 139758 lines crc32 b2cce59d | 139758 lines crc32 b2cce59d | 5/5 | equal |
