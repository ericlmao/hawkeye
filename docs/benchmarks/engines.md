# SQL engines and Redis


[Back to the index](README.md)

- [Redis messages](#redis-messages)
- [Queries on each engine](#queries-on-each-engine)
- [Reading 96 MiB with a 4 MiB limit](#reading-96-mib-with-a-4-mib-limit)

## Redis messages

Benchmark `network-redis`. The load average before the runs was 2.38 to 8.04. A whole run took 10 seconds before and 9 after.

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| Redis: publish to handler, one message | 487.1 µs | **455.6 µs** | −6.5% | 475.3 to 503.2 | 453.3 to 463.6 | 259.7 to 11,839 | 254.6 to 6,985 | 5/5 | faster |
| Redis: publish to handler, burst of 2000 | 35.73 µs | 34.74 µs | −2.8% | 31.33 to 39.81 | 28.18 to 37.47 | 15.49 to 76.10 | 18.96 to 64.51 | 5/5 | same |

## Queries on each engine

Benchmark `sql`. The load average before the runs was 2.76 to 8.28. A whole run took 140 seconds before and 138 after.

### SQLite

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| write a batch of 2000 | 16.88 ms | 17.45 ms | +3.4% | 15.54 to 21.53 | 16.19 to 21.84 | 13.47 to 258.6 | 13.71 to 153.5 | 5/5 | same |
| open a page with cold dictionaries | 0.762 ms | 0.744 ms | −2.3% | 0.631 to 0.791 | 0.632 to 1.033 | 0.552 to 2.791 | 0.567 to 3.462 | 5/5 | same |
| pack 32768 events | 655.6 ms | 551.1 ms | −16% | 533.6 to 724.7 | 471.1 to 722.9 | 499.3 to 1,139 | 414.4 to 1,018 | 5/5 | no clear change |
| index every segment again | 345.5 ms | 355.6 ms | +2.9% | 317.9 to 361.2 | 332.4 to 375.9 | 293.5 to 405.5 | 310.5 to 457.6 | 5/5 | same |
| purge everything, all batches | 8.667 ms | 11.43 ms | +32% | 6.503 to 12.14 | 8.236 to 11.68 | 6.503 to 12.14 | 8.236 to 11.68 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| segments packed | 7 | 7 | 5/5 | equal |

### SQLite, hot table

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result | Note |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| everything: page of 10 | 0.420 ms | 0.393 ms | −6.3% | 0.345 to 0.494 | 0.345 to 0.513 | 0.295 to 0.641 | 0.294 to 0.586 | 5/5 | no clear change |   |
| everything: oldest 1000 | 5.356 ms | 4.436 ms | −17% | 3.615 to 5.410 | 3.700 to 6.177 | 3.198 to 8.415 | 3.127 to 8.781 | 5/5 | no clear change |   |
| everything: exact count | 33.13 ms | 32.98 ms | −0.5% | 32.15 to 39.50 | 32.09 to 44.06 | 31.77 to 50.25 | 31.41 to 55.51 | 5/5 | same |   |
| everything: every event | 307.5 ms | 292.0 ms | −5.0% | 246.4 to 393.1 | 287.2 to 357.6 | 227.6 to 522.7 | 244.7 to 459.2 | 5/5 | no clear change |   |
| block breaks: page of 10 | 0.307 ms | 0.381 ms | +24% | 0.282 to 0.400 | 0.284 to 0.413 | 0.252 to 1.282 | 0.259 to 0.492 | 5/5 | no clear change |   |
| block breaks: oldest 1000 | 1.861 ms | 1.849 ms | −0.6% | 1.677 to 3.134 | 1.798 to 2.682 | 1.603 to 41.66 | 1.742 to 3.157 | 5/5 | same |   |
| block breaks: exact count | 37.55 ms | 37.73 ms | +0.5% | 36.62 to 45.60 | 37.20 to 52.05 | 36.29 to 58.09 | 36.47 to 73.26 | 5/5 | same |   |
| block breaks: every event | 99.01 ms | 128.9 ms | +30% | 91.57 to 116.1 | 101.0 to 161.6 | 90.59 to 145.7 | 96.42 to 179.5 | 5/5 | no clear change |   |
| busiest player: page of 10 | 0.407 ms | 0.346 ms | −15% | 0.335 to 0.456 | 0.318 to 0.477 | 0.297 to 0.600 | 0.302 to 0.869 | 5/5 | no clear change |   |
| busiest player: oldest 1000 | 2.187 ms | 2.699 ms | +23% | 2.011 to 4.013 | 2.098 to 4.121 | 1.859 to 5.581 | 1.953 to 7.704 | 5/5 | no clear change |   |
| busiest player: exact count | 2.183 ms | 2.225 ms | +1.9% | 2.100 to 4.226 | 2.144 to 5.491 | 1.925 to 4.972 | 1.952 to 13.56 | 5/5 | same |   |
| busiest player: every event | 5.495 ms | 7.804 ms | +42% | 5.203 to 6.027 | 5.841 to 11.28 | 5.114 to 9.037 | 5.676 to 12.75 | 5/5 | no clear change |   |
| radius 40 at the busiest block: page of 10 | 1.621 ms | 1.805 ms | +11% | 1.560 to 2.080 | 1.565 to 2.678 | 1.476 to 2.597 | 1.495 to 3.459 | 5/5 | no clear change |   |
| radius 40 at the busiest block: oldest 1000 | 4.815 ms | 4.901 ms | +1.8% | 4.714 to 5.207 | 4.754 to 8.005 | 4.517 to 7.412 | 4.545 to 11.26 | 5/5 | same |   |
| radius 40 at the busiest block: exact count | 1.098 ms | 1.472 ms | +34% | 1.058 to 1.433 | 1.109 to 1.851 | 0.985 to 1.733 | 1.028 to 2.355 | 5/5 | no clear change |   |
| radius 40 at the busiest block: every event | 5.342 ms | 6.642 ms | +24% | 5.154 to 6.181 | 5.676 to 8.060 | 4.959 to 6.888 | 5.416 to 10.50 | 5/5 | no clear change |   |
| stone: page of 10 | 0.448 ms | **0.310 ms** | −31% | 0.436 to 0.480 | 0.278 to 0.384 | 0.409 to 0.685 | 0.262 to 1.251 | 5/5 | faster |   |
| stone: oldest 1000 | 3.081 ms | 2.981 ms | −3.2% | 2.987 to 3.582 | 2.916 to 4.590 | 2.916 to 4.529 | 2.818 to 7.246 | 5/5 | same |   |
| stone: exact count | 38.33 ms | 38.41 ms | +0.2% | 37.37 to 39.22 | 37.71 to 52.97 | 36.81 to 53.97 | 36.99 to 60.26 | 5/5 | same |   |
| stone: every event | 54.30 ms | 58.19 ms | +7.2% | 53.19 to 55.87 | 55.90 to 64.31 | 52.61 to 63.34 | 54.44 to 70.36 | 5/5 | slower | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads. Measured in pairs it is 3.8%, too little to count. |
| flag 10000 events | 52.19 ms | 55.01 ms | +5.4% | 49.14 to 66.65 | 51.32 to 64.79 | 43.58 to 295.4 | 44.77 to 274.8 | 5/5 | no clear change |   |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| everything: rows | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | 5/5 | equal |
| block breaks: rows | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | 5/5 | equal |
| busiest player: rows | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | 5/5 | equal |
| radius 40 at the busiest block: rows | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | 5/5 | equal |
| stone: rows | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | 5/5 | equal |

### SQLite, archive

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 2.117 ms | 2.334 ms | +10% | 1.310 to 3.606 | 1.633 to 2.764 | 1.070 to 18.14 | 1.111 to 3.164 | 5/5 | no clear change |
| everything: oldest 1000 | 8.319 ms | 9.776 ms | +18% | 7.734 to 10.03 | 8.810 to 12.85 | 6.566 to 13.03 | 7.027 to 35.52 | 5/5 | no clear change |
| everything: exact count | 11.08 ms | **0.511 ms** | −95% | 9.260 to 11.76 | 0.490 to 0.696 | 7.897 to 23.11 | 0.335 to 1.766 | 5/5 | faster |
| everything: every event | 172.1 ms | 187.9 ms | +9.2% | 152.3 to 244.7 | 185.8 to 225.6 | 130.3 to 323.1 | 143.0 to 344.0 | 5/5 | no clear change |
| block breaks: page of 10 | 0.667 ms | 0.692 ms | +3.7% | 0.628 to 0.845 | 0.622 to 0.925 | 0.593 to 1.174 | 0.590 to 1.020 | 5/5 | same |
| block breaks: oldest 1000 | 4.531 ms | 4.866 ms | +7.4% | 4.146 to 6.516 | 4.409 to 5.478 | 3.728 to 26.17 | 3.793 to 23.91 | 5/5 | no clear change |
| block breaks: exact count | 10.18 ms | **8.695 ms** | −15% | 9.434 to 11.37 | 7.982 to 8.884 | 8.659 to 25.36 | 7.700 to 29.56 | 5/5 | faster |
| block breaks: every event | 47.67 ms | 55.86 ms | +17% | 47.05 to 64.06 | 45.51 to 56.53 | 43.52 to 130.3 | 42.40 to 87.40 | 5/5 | no clear change |
| busiest player: page of 10 | 4.237 ms | 4.109 ms | −3.0% | 3.312 to 4.468 | 3.138 to 4.888 | 2.901 to 6.519 | 2.781 to 12.11 | 5/5 | same |
| busiest player: oldest 1000 | 9.333 ms | 8.827 ms | −5.4% | 8.104 to 10.76 | 8.077 to 12.37 | 7.683 to 18.16 | 7.539 to 29.80 | 5/5 | no clear change |
| busiest player: exact count | 7.137 ms | 6.799 ms | −4.7% | 6.732 to 8.702 | 6.200 to 9.921 | 6.478 to 12.77 | 5.959 to 40.30 | 5/5 | same |
| busiest player: every event | 15.86 ms | 15.46 ms | −2.5% | 14.86 to 18.99 | 14.14 to 19.44 | 13.93 to 29.46 | 13.65 to 34.77 | 5/5 | same |
| radius 40 at the busiest block: page of 10 | 1.116 ms | 1.184 ms | +6.1% | 1.079 to 1.465 | 1.022 to 1.340 | 0.966 to 1.702 | 0.983 to 1.730 | 5/5 | no clear change |
| radius 40 at the busiest block: oldest 1000 | 4.841 ms | 5.401 ms | +12% | 4.705 to 7.008 | 4.960 to 6.546 | 4.041 to 16.17 | 3.782 to 8.139 | 5/5 | no clear change |
| radius 40 at the busiest block: exact count | 4.048 ms | 3.755 ms | −7.2% | 3.771 to 5.028 | 3.418 to 4.844 | 3.437 to 7.462 | 3.174 to 7.025 | 5/5 | no clear change |
| radius 40 at the busiest block: every event | 6.479 ms | 5.925 ms | −8.6% | 6.115 to 7.242 | 5.772 to 6.533 | 5.723 to 10.62 | 5.490 to 8.633 | 5/5 | no clear change |
| stone: page of 10 | 1.092 ms | 0.760 ms | −30% | 0.801 to 1.201 | 0.655 to 0.899 | 0.756 to 31.04 | 0.583 to 4.392 | 5/5 | no clear change |
| stone: oldest 1000 | 3.747 ms | 4.303 ms | +15% | 3.708 to 5.663 | 3.303 to 5.281 | 3.459 to 9.873 | 3.161 to 8.685 | 5/5 | no clear change |
| stone: exact count | 10.17 ms | **9.136 ms** | −10% | 9.912 to 13.40 | 8.912 to 9.197 | 9.319 to 29.99 | 8.589 to 15.18 | 5/5 | faster |
| stone: every event | 25.62 ms | 25.75 ms | +0.5% | 24.49 to 29.72 | 23.74 to 27.99 | 23.31 to 55.43 | 23.31 to 66.55 | 5/5 | same |
| flag 10000 events | 14.46 ms | **10.91 ms** | −25% | 14.32 to 20.51 | 10.68 to 11.86 | 8.531 to 43.88 | 8.676 to 16.61 | 5/5 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| everything: rows | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | 5/5 | equal |
| block breaks: rows | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | 5/5 | equal |
| busiest player: rows | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | 5/5 | equal |
| radius 40 at the busiest block: rows | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | 5/5 | equal |
| stone: rows | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | 5/5 | equal |

### MySQL

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| write a batch of 2000 | 34.70 ms | 34.76 ms | +0.2% | 33.92 to 42.57 | 33.09 to 45.75 | 29.93 to 149.4 | 29.05 to 133.0 | 5/5 | same |
| open a page with cold dictionaries | 1.909 ms | 1.808 ms | −5.3% | 1.739 to 2.126 | 1.749 to 2.151 | 1.562 to 3.246 | 1.591 to 2.926 | 5/5 | no clear change |
| pack 32768 events | 873.9 ms | 754.0 ms | −14% | 765.0 to 1,008 | 719.0 to 895.4 | 693.0 to 1,156 | 670.0 to 1,126 | 5/5 | no clear change |
| index every segment again | 352.1 ms | 383.3 ms | +8.9% | 342.1 to 411.2 | 357.5 to 411.9 | 320.1 to 574.7 | 330.1 to 509.4 | 5/5 | no clear change |
| purge everything, all batches | 46.13 ms | 57.57 ms | +25% | 29.90 to 64.71 | 45.83 to 63.78 | 29.90 to 64.71 | 45.83 to 63.78 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| segments packed | 7 | 7 | 5/5 | equal |

### MySQL, hot table

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result | Note |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| everything: page of 10 | 1.064 ms | 1.028 ms | −3.4% | 0.948 to 1.264 | 0.905 to 1.204 | 0.839 to 5.882 | 0.839 to 5.219 | 5/5 | same |   |
| everything: oldest 1000 | 3.547 ms | 3.494 ms | −1.5% | 2.579 to 6.029 | 3.175 to 4.997 | 2.101 to 9.032 | 2.450 to 7.119 | 5/5 | same |   |
| everything: exact count | 53.52 ms | 55.97 ms | +4.6% | 52.56 to 83.64 | 53.11 to 59.32 | 52.09 to 151.3 | 52.20 to 84.64 | 5/5 | same |   |
| everything: every event | 326.8 ms | 360.8 ms | +10% | 303.4 to 519.6 | 335.7 to 423.4 | 291.5 to 1,112 | 318.8 to 882.8 | 5/5 | no clear change |   |
| block breaks: page of 10 | 0.929 ms | 0.820 ms | −12% | 0.831 to 0.984 | 0.786 to 0.954 | 0.745 to 1.496 | 0.714 to 2.651 | 5/5 | no clear change |   |
| block breaks: oldest 1000 | 3.357 ms | 3.446 ms | +2.7% | 3.218 to 5.047 | 3.210 to 3.517 | 3.068 to 6.354 | 3.125 to 4.599 | 5/5 | same |   |
| block breaks: exact count | 51.49 ms | 51.78 ms | +0.6% | 50.89 to 60.82 | 50.47 to 54.20 | 49.77 to 91.06 | 49.48 to 89.17 | 5/5 | same |   |
| block breaks: every event | 161.7 ms | 175.9 ms | +8.8% | 158.9 to 199.2 | 173.5 to 191.8 | 154.6 to 255.5 | 163.5 to 252.9 | 5/5 | no clear change |   |
| busiest player: page of 10 | 1.283 ms | 1.330 ms | +3.6% | 1.230 to 1.787 | 1.164 to 1.431 | 1.108 to 3.018 | 1.078 to 2.349 | 5/5 | same |   |
| busiest player: oldest 1000 | 5.030 ms | 4.028 ms | −20% | 3.692 to 7.042 | 3.587 to 4.594 | 3.392 to 15.02 | 3.323 to 7.274 | 5/5 | no clear change |   |
| busiest player: exact count | 7.071 ms | 7.737 ms | +9.4% | 6.372 to 10.73 | 6.781 to 10.21 | 5.550 to 13.89 | 5.889 to 20.41 | 5/5 | no clear change |   |
| busiest player: every event | 10.28 ms | 11.81 ms | +15% | 10.14 to 13.99 | 11.64 to 12.38 | 9.129 to 23.54 | 10.22 to 18.73 | 5/5 | no clear change |   |
| radius 40 at the busiest block: page of 10 | 2.416 ms | 2.493 ms | +3.2% | 2.359 to 2.451 | 2.348 to 3.420 | 2.147 to 3.839 | 2.226 to 4.443 | 5/5 | same |   |
| radius 40 at the busiest block: oldest 1000 | 6.891 ms | 7.497 ms | +8.8% | 6.794 to 7.492 | 6.851 to 12.14 | 6.456 to 11.32 | 6.581 to 17.31 | 5/5 | no clear change |   |
| radius 40 at the busiest block: exact count | 2.071 ms | 2.499 ms | +21% | 2.008 to 2.182 | 2.267 to 4.052 | 1.977 to 3.159 | 2.127 to 6.822 | 5/5 | slower | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| radius 40 at the busiest block: every event | 8.174 ms | 10.58 ms | +29% | 7.944 to 8.434 | 8.814 to 12.35 | 7.552 to 17.75 | 8.379 to 28.57 | 5/5 | slower | The size of each payload is checked in the statement, so that a page of the event table never returns more than 16 MiB of payloads, and one more statement looks for what was packed meanwhile. Measured in pairs it is 9.7%, or 0.9 ms. |
| stone: page of 10 | 1.100 ms | 1.212 ms | +10% | 1.060 to 1.221 | 1.014 to 1.482 | 0.984 to 1.491 | 0.943 to 6.749 | 5/5 | no clear change |   |
| stone: oldest 1000 | 7.137 ms | 7.242 ms | +1.5% | 6.860 to 7.220 | 7.016 to 8.872 | 6.752 to 11.85 | 6.742 to 12.69 | 5/5 | same |   |
| stone: exact count | 51.73 ms | 51.22 ms | −1.0% | 50.29 to 62.31 | 51.02 to 81.40 | 49.64 to 79.67 | 49.88 to 120.6 | 5/5 | same |   |
| stone: every event | 126.6 ms | 132.1 ms | +4.3% | 123.2 to 133.1 | 124.9 to 148.2 | 118.9 to 156.3 | 122.8 to 234.3 | 5/5 | same |   |
| flag 10000 events | 94.07 ms | 97.72 ms | +3.9% | 90.26 to 106.5 | 93.20 to 106.1 | 87.86 to 134.6 | 89.86 to 162.1 | 5/5 | same |   |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| everything: rows | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | 5/5 | equal |
| block breaks: rows | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | 5/5 | equal |
| busiest player: rows | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | 5/5 | equal |
| radius 40 at the busiest block: rows | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | 5/5 | equal |
| stone: rows | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | 5/5 | equal |

### MySQL, archive

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 4.859 ms | 6.868 ms | +41% | 4.265 to 6.271 | 5.330 to 7.723 | 3.670 to 11.42 | 4.723 to 21.14 | 5/5 | no clear change |
| everything: oldest 1000 | 7.101 ms | 7.508 ms | +5.7% | 6.059 to 7.289 | 6.847 to 9.549 | 5.425 to 11.27 | 5.750 to 38.67 | 5/5 | no clear change |
| everything: exact count | 13.39 ms | **1.280 ms** | −90% | 11.54 to 14.51 | 1.083 to 1.575 | 10.98 to 30.84 | 0.997 to 8.264 | 5/5 | faster |
| everything: every event | 183.2 ms | 177.5 ms | −3.1% | 169.7 to 223.4 | 166.8 to 206.9 | 148.1 to 326.6 | 150.4 to 250.1 | 5/5 | same |
| block breaks: page of 10 | 1.549 ms | 1.587 ms | +2.5% | 1.390 to 1.702 | 1.347 to 1.653 | 1.266 to 24.93 | 1.297 to 5.896 | 5/5 | same |
| block breaks: oldest 1000 | 5.094 ms | 6.564 ms | +29% | 4.694 to 8.393 | 5.958 to 7.109 | 4.385 to 28.10 | 4.335 to 27.39 | 5/5 | no clear change |
| block breaks: exact count | 14.60 ms | 14.20 ms | −2.8% | 12.72 to 20.97 | 12.93 to 16.27 | 11.68 to 50.99 | 11.98 to 45.56 | 5/5 | same |
| block breaks: every event | 52.50 ms | 67.11 ms | +28% | 49.96 to 66.66 | 50.84 to 81.52 | 46.14 to 87.79 | 47.84 to 103.9 | 5/5 | no clear change |
| busiest player: page of 10 | 4.718 ms | 5.197 ms | +10% | 4.535 to 5.928 | 4.533 to 6.529 | 4.120 to 7.549 | 4.317 to 9.748 | 5/5 | no clear change |
| busiest player: oldest 1000 | 12.26 ms | 11.60 ms | −5.3% | 9.915 to 14.47 | 10.40 to 14.58 | 9.534 to 28.02 | 9.828 to 27.82 | 5/5 | no clear change |
| busiest player: exact count | 11.79 ms | 11.35 ms | −3.8% | 10.10 to 13.93 | 10.81 to 16.27 | 9.446 to 21.87 | 10.25 to 37.25 | 5/5 | same |
| busiest player: every event | 21.20 ms | 20.40 ms | −3.8% | 17.23 to 24.73 | 18.66 to 29.08 | 16.55 to 34.33 | 18.09 to 34.79 | 5/5 | same |
| radius 40 at the busiest block: page of 10 | 2.747 ms | 2.438 ms | −11% | 1.988 to 3.003 | 2.252 to 3.018 | 1.861 to 6.197 | 2.018 to 10.03 | 5/5 | no clear change |
| radius 40 at the busiest block: oldest 1000 | 7.000 ms | 6.366 ms | −9.1% | 5.658 to 8.304 | 5.732 to 8.278 | 5.134 to 13.58 | 5.428 to 20.16 | 5/5 | no clear change |
| radius 40 at the busiest block: exact count | 6.997 ms | 6.908 ms | −1.3% | 5.751 to 8.208 | 6.384 to 7.783 | 5.332 to 15.30 | 5.714 to 9.701 | 5/5 | same |
| radius 40 at the busiest block: every event | 9.144 ms | 9.900 ms | +8.3% | 8.629 to 10.78 | 8.729 to 13.19 | 7.299 to 14.73 | 8.259 to 52.48 | 5/5 | no clear change |
| stone: page of 10 | 1.789 ms | 1.669 ms | −6.7% | 1.504 to 2.308 | 1.615 to 2.095 | 1.343 to 11.02 | 1.432 to 6.781 | 5/5 | no clear change |
| stone: oldest 1000 | 5.191 ms | 5.053 ms | −2.7% | 4.644 to 6.465 | 4.803 to 5.771 | 4.423 to 7.772 | 4.487 to 7.846 | 5/5 | same |
| stone: exact count | 15.31 ms | 13.72 ms | −10% | 12.76 to 24.01 | 13.43 to 16.50 | 12.06 to 32.62 | 12.63 to 27.87 | 5/5 | no clear change |
| stone: every event | 32.17 ms | 31.05 ms | −3.5% | 27.21 to 44.27 | 30.15 to 36.37 | 26.87 to 57.83 | 28.29 to 63.77 | 5/5 | same |
| flag 10000 events | 36.55 ms | 35.26 ms | −3.5% | 32.75 to 52.49 | 32.90 to 35.54 | 29.19 to 97.05 | 30.07 to 88.38 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| everything: rows | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | 5/5 | equal |
| block breaks: rows | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | 5/5 | equal |
| busiest player: rows | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | 5/5 | equal |
| radius 40 at the busiest block: rows | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | 5/5 | equal |
| stone: rows | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | 5/5 | equal |

### MariaDB

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| write a batch of 2000 | 26.02 ms | 25.71 ms | −1.2% | 23.54 to 36.38 | 25.41 to 31.94 | 21.89 to 99.55 | 22.59 to 89.28 | 5/5 | same |
| open a page with cold dictionaries | 1.755 ms | 1.802 ms | +2.7% | 1.575 to 1.872 | 1.683 to 2.607 | 1.430 to 5.011 | 1.528 to 4.195 | 5/5 | same |
| pack 32768 events | 886.4 ms | 673.4 ms | −24% | 729.4 to 1,102 | 659.0 to 873.1 | 661.2 to 1,155 | 616.5 to 876.2 | 5/5 | no clear change |
| index every segment again | 357.7 ms | 357.2 ms | −0.1% | 338.9 to 452.5 | 331.3 to 467.4 | 324.2 to 564.8 | 318.2 to 651.5 | 5/5 | same |
| purge everything, all batches | 9.233 ms | 11.07 ms | +20% | 7.054 to 19.08 | 10.20 to 12.77 | 7.054 to 19.08 | 10.20 to 12.77 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| segments packed | 7 | 7 | 5/5 | equal |

### MariaDB, hot table

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 0.948 ms | 0.839 ms | −12% | 0.832 to 1.011 | 0.804 to 1.035 | 0.793 to 1.485 | 0.724 to 1.140 | 5/5 | no clear change |
| everything: oldest 1000 | 2.768 ms | 2.725 ms | −1.5% | 2.226 to 3.118 | 2.317 to 3.417 | 2.121 to 3.439 | 2.210 to 6.662 | 5/5 | same |
| everything: exact count | 44.67 ms | 47.99 ms | +7.4% | 43.63 to 55.87 | 46.80 to 52.12 | 42.96 to 69.17 | 44.18 to 106.8 | 5/5 | no clear change |
| everything: every event | 345.5 ms | 372.2 ms | +7.7% | 311.8 to 392.2 | 357.1 to 451.1 | 293.9 to 504.7 | 344.2 to 557.1 | 5/5 | no clear change |
| block breaks: page of 10 | 0.941 ms | 0.968 ms | +2.9% | 0.834 to 1.037 | 0.795 to 1.057 | 0.692 to 7.939 | 0.703 to 1.897 | 5/5 | same |
| block breaks: oldest 1000 | 3.776 ms | 3.217 ms | −15% | 3.000 to 4.169 | 3.116 to 5.132 | 2.919 to 6.207 | 3.031 to 5.845 | 5/5 | no clear change |
| block breaks: exact count | 46.75 ms | 44.09 ms | −5.7% | 42.81 to 51.91 | 43.71 to 53.30 | 42.31 to 66.48 | 42.79 to 68.34 | 5/5 | no clear change |
| block breaks: every event | 154.6 ms | 169.3 ms | +9.5% | 142.6 to 223.9 | 160.2 to 208.4 | 141.4 to 279.2 | 157.1 to 259.0 | 5/5 | no clear change |
| busiest player: page of 10 | 1.354 ms | 1.443 ms | +6.6% | 1.079 to 1.462 | 1.230 to 1.618 | 1.029 to 1.583 | 1.097 to 2.092 | 5/5 | no clear change |
| busiest player: oldest 1000 | 4.080 ms | 5.111 ms | +25% | 3.778 to 4.824 | 3.935 to 6.409 | 3.601 to 6.157 | 3.677 to 8.243 | 5/5 | no clear change |
| busiest player: exact count | 7.680 ms | 6.783 ms | −12% | 6.299 to 8.674 | 5.860 to 10.14 | 5.292 to 11.22 | 5.504 to 14.79 | 5/5 | no clear change |
| busiest player: every event | 11.96 ms | 12.72 ms | +6.4% | 10.89 to 12.62 | 12.43 to 14.24 | 9.912 to 15.83 | 10.73 to 17.22 | 5/5 | no clear change |
| radius 40 at the busiest block: page of 10 | 2.297 ms | 2.443 ms | +6.3% | 2.172 to 2.785 | 2.116 to 3.200 | 2.085 to 3.594 | 2.036 to 7.051 | 5/5 | no clear change |
| radius 40 at the busiest block: oldest 1000 | 5.053 ms | 4.877 ms | −3.5% | 4.549 to 7.052 | 4.484 to 7.335 | 4.280 to 7.562 | 4.301 to 12.16 | 5/5 | same |
| radius 40 at the busiest block: exact count | 2.001 ms | 2.266 ms | +13% | 1.842 to 2.256 | 2.089 to 3.330 | 1.787 to 4.808 | 1.967 to 4.458 | 5/5 | no clear change |
| radius 40 at the busiest block: every event | 7.029 ms | 8.147 ms | +16% | 5.572 to 7.777 | 6.851 to 10.47 | 5.510 to 10.71 | 6.323 to 14.12 | 5/5 | no clear change |
| stone: page of 10 | 1.087 ms | 1.118 ms | +2.8% | 1.077 to 1.304 | 1.028 to 1.333 | 0.945 to 1.458 | 0.983 to 1.953 | 5/5 | same |
| stone: oldest 1000 | 6.658 ms | 6.287 ms | −5.6% | 5.923 to 8.287 | 6.119 to 8.957 | 5.817 to 13.36 | 6.002 to 23.48 | 5/5 | no clear change |
| stone: exact count | 41.21 ms | 41.74 ms | +1.3% | 38.98 to 49.92 | 40.81 to 43.80 | 38.65 to 61.94 | 39.51 to 58.79 | 5/5 | same |
| stone: every event | 108.8 ms | 115.3 ms | +6.0% | 100.3 to 128.5 | 108.3 to 159.5 | 99.28 to 154.3 | 106.1 to 217.5 | 5/5 | no clear change |
| flag 10000 events | 70.00 ms | 77.86 ms | +11% | 66.49 to 91.51 | 72.31 to 80.75 | 65.74 to 108.6 | 68.60 to 126.2 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| everything: rows | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | 5/5 | equal |
| block breaks: rows | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | 5/5 | equal |
| busiest player: rows | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | 5/5 | equal |
| radius 40 at the busiest block: rows | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | 5/5 | equal |
| stone: rows | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | 5/5 | equal |

### MariaDB, archive

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 8.052 ms | 7.622 ms | −5.3% | 4.147 to 10.10 | 4.753 to 11.18 | 3.817 to 13.19 | 4.130 to 14.53 | 5/5 | no clear change |
| everything: oldest 1000 | 9.214 ms | 7.147 ms | −22% | 6.562 to 9.905 | 5.879 to 9.786 | 6.056 to 17.82 | 5.306 to 11.64 | 5/5 | no clear change |
| everything: exact count | 16.00 ms | **2.029 ms** | −87% | 11.63 to 19.43 | 1.334 to 4.336 | 10.56 to 123.9 | 1.197 to 6.223 | 5/5 | faster |
| everything: every event | 191.2 ms | 177.7 ms | −7.0% | 163.6 to 227.8 | 175.3 to 225.2 | 128.9 to 337.8 | 144.4 to 314.3 | 5/5 | no clear change |
| block breaks: page of 10 | 1.625 ms | 1.424 ms | −12% | 1.356 to 1.801 | 1.295 to 1.929 | 1.234 to 16.03 | 1.200 to 17.13 | 5/5 | no clear change |
| block breaks: oldest 1000 | 5.443 ms | 5.552 ms | +2.0% | 5.106 to 7.677 | 5.063 to 6.876 | 4.609 to 16.85 | 4.322 to 22.54 | 5/5 | same |
| block breaks: exact count | 14.49 ms | 12.79 ms | −12% | 12.33 to 19.07 | 12.55 to 18.27 | 11.58 to 78.95 | 11.41 to 46.25 | 5/5 | no clear change |
| block breaks: every event | 53.97 ms | 55.07 ms | +2.0% | 47.03 to 79.19 | 49.72 to 65.35 | 45.24 to 151.4 | 48.23 to 92.59 | 5/5 | same |
| busiest player: page of 10 | 5.031 ms | 4.482 ms | −11% | 3.920 to 6.793 | 4.172 to 5.289 | 3.792 to 7.977 | 3.869 to 7.200 | 5/5 | no clear change |
| busiest player: oldest 1000 | 12.84 ms | 10.95 ms | −15% | 9.378 to 17.26 | 9.764 to 13.45 | 9.050 to 41.04 | 9.503 to 23.44 | 5/5 | no clear change |
| busiest player: exact count | 13.24 ms | 11.12 ms | −16% | 10.51 to 16.15 | 10.35 to 12.73 | 10.01 to 27.14 | 9.832 to 20.21 | 5/5 | no clear change |
| busiest player: every event | 19.96 ms | 22.47 ms | +13% | 17.89 to 21.50 | 18.82 to 25.18 | 17.34 to 31.51 | 17.61 to 29.20 | 5/5 | no clear change |
| radius 40 at the busiest block: page of 10 | 2.490 ms | 2.242 ms | −10.0% | 2.112 to 3.199 | 2.078 to 3.368 | 1.926 to 7.822 | 1.955 to 6.761 | 5/5 | no clear change |
| radius 40 at the busiest block: oldest 1000 | 6.151 ms | 5.666 ms | −7.9% | 5.293 to 12.99 | 5.572 to 9.048 | 4.984 to 55.64 | 5.237 to 24.07 | 5/5 | no clear change |
| radius 40 at the busiest block: exact count | 6.025 ms | 7.478 ms | +24% | 5.364 to 6.953 | 5.991 to 8.262 | 5.060 to 14.22 | 5.608 to 14.97 | 5/5 | no clear change |
| radius 40 at the busiest block: every event | 10.05 ms | 8.863 ms | −12% | 8.110 to 10.69 | 8.611 to 12.58 | 7.441 to 16.46 | 8.055 to 25.93 | 5/5 | no clear change |
| stone: page of 10 | 1.828 ms | 1.855 ms | +1.5% | 1.587 to 2.191 | 1.570 to 2.058 | 1.520 to 7.392 | 1.441 to 5.621 | 5/5 | same |
| stone: oldest 1000 | 5.273 ms | 6.146 ms | +17% | 4.941 to 6.479 | 4.926 to 6.887 | 4.485 to 9.491 | 4.637 to 10.36 | 5/5 | no clear change |
| stone: exact count | 15.03 ms | 15.88 ms | +5.6% | 13.10 to 17.16 | 13.42 to 21.32 | 12.50 to 32.61 | 12.35 to 53.97 | 5/5 | no clear change |
| stone: every event | 29.74 ms | 33.84 ms | +14% | 27.23 to 43.41 | 30.27 to 41.96 | 26.39 to 58.41 | 28.57 to 63.60 | 5/5 | no clear change |
| flag 10000 events | 35.77 ms | 33.58 ms | −6.1% | 31.56 to 47.06 | 33.18 to 39.02 | 27.79 to 78.47 | 31.73 to 50.43 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| everything: rows | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | 5/5 | equal |
| block breaks: rows | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | 5/5 | equal |
| busiest player: rows | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | 5/5 | equal |
| radius 40 at the busiest block: rows | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | 5/5 | equal |
| stone: rows | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | 5/5 | equal |

### PostgreSQL

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| write a batch of 2000 | 69.56 ms | 70.00 ms | +0.6% | 67.90 to 84.27 | 66.62 to 81.18 | 61.55 to 142.4 | 60.86 to 123.4 | 5/5 | same |
| open a page with cold dictionaries | 2.008 ms | 1.895 ms | −5.6% | 1.686 to 2.143 | 1.779 to 2.017 | 1.497 to 4.153 | 1.653 to 2.412 | 5/5 | no clear change |
| pack 32768 events | 638.9 ms | 574.6 ms | −10% | 557.5 to 691.9 | 474.5 to 611.2 | 513.8 to 1,068 | 456.0 to 881.9 | 5/5 | no clear change |
| index every segment again | 409.9 ms | 439.7 ms | +7.3% | 393.0 to 515.4 | 394.2 to 474.6 | 369.8 to 684.4 | 375.0 to 586.6 | 5/5 | no clear change |
| purge everything, all batches | 19.91 ms | 14.63 ms | −27% | 9.599 to 24.29 | 13.88 to 31.00 | 9.599 to 24.29 | 13.88 to 31.00 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| segments packed | 7 | 7 | 5/5 | equal |

### PostgreSQL, hot table

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 0.904 ms | 0.986 ms | +9.0% | 0.822 to 1.011 | 0.878 to 1.056 | 0.713 to 76.09 | 0.666 to 72.25 | 5/5 | no clear change |
| everything: oldest 1000 | 3.191 ms | 3.261 ms | +2.2% | 3.059 to 4.298 | 2.657 to 4.250 | 2.307 to 75.18 | 2.190 to 68.03 | 5/5 | same |
| everything: exact count | 63.00 ms | **41.35 ms** | −34% | 59.95 to 66.95 | 30.89 to 43.76 | 34.91 to 87.18 | 25.60 to 61.13 | 5/5 | faster |
| everything: every event | 397.4 ms | 420.2 ms | +5.8% | 377.4 to 473.5 | 389.7 to 495.0 | 354.8 to 580.9 | 367.6 to 556.3 | 5/5 | no clear change |
| block breaks: page of 10 | 48.93 ms | 49.16 ms | +0.5% | 0.942 to 50.11 | 0.896 to 61.09 | 0.848 to 64.04 | 0.713 to 76.47 | 5/5 | same |
| block breaks: oldest 1000 | 47.84 ms | 47.69 ms | −0.3% | 5.348 to 51.00 | 3.985 to 49.29 | 3.555 to 59.33 | 3.239 to 63.73 | 5/5 | same |
| block breaks: exact count | 46.21 ms | **36.01 ms** | −22% | 42.73 to 49.22 | 25.16 to 41.51 | 27.81 to 64.95 | 23.51 to 50.34 | 5/5 | faster |
| block breaks: every event | 400.5 ms | 512.1 ms | +28% | 158.8 to 423.6 | 185.3 to 515.2 | 137.6 to 485.2 | 173.8 to 578.0 | 5/5 | no clear change |
| busiest player: page of 10 | 3.754 ms | 3.838 ms | +2.2% | 1.439 to 5.647 | 3.104 to 5.264 | 1.292 to 6.772 | 2.012 to 12.47 | 5/5 | same |
| busiest player: oldest 1000 | 6.695 ms | 5.970 ms | −11% | 6.473 to 6.916 | 5.535 to 6.676 | 4.482 to 12.88 | 4.732 to 10.37 | 5/5 | no clear change |
| busiest player: exact count | 4.015 ms | 3.585 ms | −11% | 3.358 to 5.754 | 3.489 to 4.144 | 2.910 to 7.906 | 3.094 to 6.272 | 5/5 | no clear change |
| busiest player: every event | 9.904 ms | 11.03 ms | +11% | 9.130 to 21.49 | 10.44 to 13.42 | 7.644 to 31.46 | 9.133 to 15.02 | 5/5 | no clear change |
| radius 40 at the busiest block: page of 10 | 3.773 ms | 3.744 ms | −0.8% | 2.997 to 13.73 | 2.962 to 4.281 | 2.793 to 68.94 | 2.735 to 21.73 | 5/5 | same |
| radius 40 at the busiest block: oldest 1000 | 6.719 ms | 5.730 ms | −15% | 4.592 to 12.36 | 4.750 to 7.708 | 4.172 to 27.26 | 4.149 to 10.71 | 5/5 | no clear change |
| radius 40 at the busiest block: exact count | 4.170 ms | 3.140 ms | −25% | 2.748 to 6.976 | 3.086 to 4.398 | 2.582 to 12.19 | 2.874 to 8.693 | 5/5 | no clear change |
| radius 40 at the busiest block: every event | 7.807 ms | 7.193 ms | −7.9% | 5.358 to 9.440 | 6.794 to 12.16 | 4.962 to 35.55 | 6.038 to 18.02 | 5/5 | no clear change |
| stone: page of 10 | 38.19 ms | 38.61 ms | +1.1% | 1.563 to 39.54 | 1.298 to 39.33 | 1.242 to 46.71 | 1.176 to 49.13 | 5/5 | same |
| stone: oldest 1000 | 38.98 ms | 39.30 ms | +0.8% | 5.017 to 44.63 | 5.530 to 42.45 | 4.340 to 62.27 | 4.657 to 48.71 | 5/5 | same |
| stone: exact count | 41.23 ms | **33.24 ms** | −19% | 36.19 to 57.66 | 24.64 to 33.61 | 26.25 to 70.44 | 22.12 to 48.13 | 5/5 | faster |
| stone: every event | 113.6 ms | 122.4 ms | +7.7% | 77.39 to 119.0 | 83.41 to 133.0 | 68.34 to 128.6 | 73.81 to 154.0 | 5/5 | no clear change |
| flag 10000 events | 237.1 ms | 222.4 ms | −6.2% | 209.1 to 243.0 | 214.7 to 243.0 | 182.7 to 293.7 | 185.3 to 308.6 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| everything: rows | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | 5/5 | equal |
| block breaks: rows | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | 5/5 | equal |
| busiest player: rows | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | 5/5 | equal |
| radius 40 at the busiest block: rows | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | 5/5 | equal |
| stone: rows | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | 5/5 | equal |

### PostgreSQL, archive

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 2.684 ms | 2.470 ms | −7.9% | 2.330 to 3.517 | 2.406 to 3.420 | 2.169 to 5.354 | 2.271 to 4.281 | 5/5 | no clear change |
| everything: oldest 1000 | 10.64 ms | 9.482 ms | −11% | 9.483 to 12.38 | 9.172 to 10.33 | 8.686 to 16.75 | 8.870 to 12.65 | 5/5 | no clear change |
| everything: exact count | 35.62 ms | **1.872 ms** | −95% | 31.17 to 37.19 | 1.853 to 13.83 | 29.41 to 50.64 | 1.679 to 15.12 | 5/5 | faster |
| everything: every event | 198.7 ms | 206.6 ms | +4.0% | 182.5 to 233.1 | 196.0 to 219.5 | 153.6 to 286.7 | 164.0 to 468.0 | 5/5 | same |
| block breaks: page of 10 | 2.382 ms | 2.620 ms | +10.0% | 2.298 to 3.629 | 1.849 to 3.977 | 2.126 to 6.017 | 1.782 to 6.873 | 5/5 | no clear change |
| block breaks: oldest 1000 | 10.32 ms | 9.209 ms | −11% | 8.580 to 12.42 | 8.221 to 11.31 | 7.864 to 34.47 | 7.286 to 23.37 | 5/5 | no clear change |
| block breaks: exact count | 32.55 ms | 36.62 ms | +13% | 30.20 to 37.02 | 30.96 to 47.72 | 29.14 to 52.08 | 29.48 to 76.98 | 5/5 | no clear change |
| block breaks: every event | 77.10 ms | 71.15 ms | −7.7% | 66.38 to 83.96 | 68.74 to 81.29 | 64.54 to 103.5 | 65.39 to 113.4 | 5/5 | no clear change |
| busiest player: page of 10 | 8.431 ms | 8.694 ms | +3.1% | 7.429 to 10.62 | 8.312 to 10.60 | 6.835 to 12.24 | 7.189 to 13.41 | 5/5 | same |
| busiest player: oldest 1000 | 20.73 ms | 20.20 ms | −2.5% | 17.98 to 23.07 | 17.70 to 21.58 | 16.70 to 46.40 | 16.69 to 39.99 | 5/5 | same |
| busiest player: exact count | 27.54 ms | 27.18 ms | −1.3% | 23.70 to 28.39 | 25.14 to 28.09 | 22.25 to 39.14 | 23.71 to 39.48 | 5/5 | same |
| busiest player: every event | 34.09 ms | 33.31 ms | −2.3% | 31.33 to 39.72 | 32.42 to 35.27 | 29.76 to 47.47 | 30.71 to 54.26 | 5/5 | same |
| radius 40 at the busiest block: page of 10 | 6.592 ms | 5.211 ms | −21% | 4.703 to 8.457 | 2.493 to 6.412 | 3.956 to 31.57 | 2.336 to 7.618 | 5/5 | no clear change |
| radius 40 at the busiest block: oldest 1000 | 13.01 ms | 12.84 ms | −1.3% | 11.61 to 14.71 | 8.566 to 15.91 | 10.23 to 31.19 | 8.151 to 20.54 | 5/5 | same |
| radius 40 at the busiest block: exact count | 13.88 ms | 14.19 ms | +2.2% | 12.24 to 15.42 | 11.65 to 17.01 | 11.38 to 17.08 | 10.67 to 27.25 | 5/5 | same |
| radius 40 at the busiest block: every event | 16.29 ms | 15.00 ms | −7.9% | 14.77 to 17.48 | 14.01 to 23.02 | 13.73 to 21.65 | 12.90 to 26.38 | 5/5 | no clear change |
| stone: page of 10 | 2.888 ms | **2.501 ms** | −13% | 2.726 to 4.444 | 2.046 to 2.607 | 2.487 to 13.58 | 1.824 to 3.772 | 5/5 | faster |
| stone: oldest 1000 | 9.349 ms | 9.708 ms | +3.8% | 9.177 to 10.89 | 8.325 to 10.09 | 8.378 to 17.86 | 7.716 to 20.72 | 5/5 | same |
| stone: exact count | 32.80 ms | 34.01 ms | +3.7% | 32.38 to 42.24 | 32.12 to 50.63 | 30.64 to 65.87 | 30.95 to 65.57 | 5/5 | same |
| stone: every event | 47.95 ms | 49.45 ms | +3.1% | 46.42 to 53.98 | 46.86 to 55.49 | 44.82 to 72.28 | 45.91 to 76.04 | 5/5 | same |
| flag 10000 events | 35.85 ms | 36.76 ms | +2.5% | 24.52 to 44.34 | 23.11 to 40.00 | 21.17 to 69.16 | 21.91 to 61.71 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| everything: rows | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | count 200000, page 10 lines crc32 7af188ea, oldest 1000 lines crc32 f21aa41f | 5/5 | equal |
| block breaks: rows | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | count 59145, page 10 lines crc32 349cac95, oldest 1000 lines crc32 14d5d89 | 5/5 | equal |
| busiest player: rows | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | count 3114, page 10 lines crc32 503cc203, oldest 1000 lines crc32 a5ccac56 | 5/5 | equal |
| radius 40 at the busiest block: rows | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | count 1563, page 10 lines crc32 fc2aeb61, oldest 1000 lines crc32 fe8e94c5 | 5/5 | equal |
| stone: rows | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | count 17588, page 10 lines crc32 29b379f4, oldest 1000 lines crc32 fda62355 | 5/5 | equal |

## Reading 96 MiB with a 4 MiB limit

Benchmark `sql-budget`. The load average before the runs was 2.94 to 6.51. A whole run took 32 seconds before and 16 after.

### SQLite

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| archive read of 96 MiB waiting under a 4 MiB budget | 6.214 ms | 5.098 ms | −18% | 5.483 to 6.871 | 4.774 to 6.220 | 4.585 to 8.451 | 4.472 to 8.235 | 5/5 | no clear change |
| archive read of 96 MiB waiting under a 4 MiB budget, allocated by the reading thread | 4.361 MiB | 4.361 MiB | 0% | 4.361 to 4.361 | 4.361 to 4.361 | 4.361 to 4.457 | 4.361 to 4.507 | 5/5 | same |
| archive read of 96 MiB waiting under a 4 MiB budget, heap peak above the start | 4 MiB | 4 MiB | 0% | 4 to 4 | 4 to 4 | 4 to 4 | 4 to 4 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read under a 4 MiB budget | 1023 | 1023 | 5/5 | equal |

### MySQL

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| archive read of 96 MiB waiting under a 4 MiB budget | 462.3 ms | **18.16 ms** | −96% | 265.7 to 497.1 | 17.13 to 31.00 | 244.7 to 607.9 | 16.17 to 37.36 | 5/5 | faster |
| archive read of 96 MiB waiting under a 4 MiB budget, allocated by the reading thread | 102.3 MiB | **8.598 MiB** | −92% | 102.3 to 102.3 | 8.598 to 8.598 | 102.3 to 102.3 | 8.598 to 8.731 | 5/5 | smaller |
| archive read of 96 MiB waiting under a 4 MiB budget, heap peak above the start | 136.8 MiB | **8 MiB** | −94% | 118.3 to 142.1 | 8 to 8 | 85.23 to 151.4 | 8 to 8 | 5/5 | smaller |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read under a 4 MiB budget | 1023 | 1023 | 5/5 | equal |

### MariaDB

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| archive read of 96 MiB waiting under a 4 MiB budget | 475.9 ms | **14.97 ms** | −97% | 347.8 to 907.4 | 13.35 to 18.38 | 294.4 to 1,222 | 13.04 to 174.5 | 5/5 | faster |
| archive read of 96 MiB waiting under a 4 MiB budget, allocated by the reading thread | 102.3 MiB | **8.598 MiB** | −92% | 102.3 to 102.3 | 8.598 to 8.598 | 102.3 to 102.3 | 8.598 to 8.731 | 5/5 | smaller |
| archive read of 96 MiB waiting under a 4 MiB budget, heap peak above the start | 137.8 MiB | **8 MiB** | −94% | 120.2 to 148.4 | 8 to 8 | 86.54 to 152.0 | 8 to 8 | 5/5 | smaller |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read under a 4 MiB budget | 1023 | 1023 | 5/5 | equal |

### PostgreSQL

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| archive read of 96 MiB waiting under a 4 MiB budget | 1,512 ms | **72.46 ms** | −95% | 1,276 to 1,750 | 70.04 to 75.70 | 945.0 to 1,863 | 61.06 to 115.1 | 5/5 | faster |
| archive read of 96 MiB waiting under a 4 MiB budget, allocated by the reading thread | 204.2 MiB | **5.138 MiB** | −97% | 204.2 to 204.2 | 5.138 to 5.138 | 103.6 to 204.2 | 4.930 to 13.00 | 5/5 | smaller |
| archive read of 96 MiB waiting under a 4 MiB budget, heap peak above the start | 234.4 MiB | **5 MiB** | −98% | 214.5 to 259.0 | 4 to 5 | 127.0 to 272.4 | 3 to 13 | 5/5 | smaller |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows read under a 4 MiB budget | 1023 | 1023 | 5/5 | equal |
