# Replaying a generated history


[Back to the index](README.md)

## Replay and its lookups

Benchmark `replay`. The load average before the runs was 1.15 to 6.09. A whole run took 53 seconds before and 51 after.

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| total | 17.71 s | 17.05 s | −3.7% | 15.12 to 19.64 | 14.69 to 23.36 | 5/5 | same |
| store | 16.98 s | 16.30 s | −4.0% | 14.46 to 18.76 | 14.04 to 22.41 | 5/5 | same |
| header | 86,371 B | 86,371 B | 0% | 86,371 to 86,371 | 86,371 to 86,371 | 5/5 | same |
| body | 54,063,872 B | 54,063,872 B | 0% | 54,063,872 to 54,063,872 | 54,063,872 to 54,063,872 | 5/5 | same |
| vacuumed | 54,644,736 B | 54,644,736 B | 0% | 54,644,736 to 54,644,736 | 54,644,736 to 54,644,736 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| file bytes before | 54,657,024 | 54,657,024 | 5/5 | equal |
| events | 3,000,000 | 3,000,000 | 5/5 | equal |
| segments | 12 | 12 | 5/5 | equal |
| file bytes after | 54,657,024 | 54,657,024 | 5/5 | equal |
| mode | bulk | bulk | 5/5 | equal |
| first day | 20,600 | 20,600 | 5/5 | equal |
| last day | 20,602 | 20,602 | 5/5 | equal |
| days | 3 | 3 | 5/5 | equal |
| segment events | 262,144 | 262,144 | 5/5 | equal |
| events | 3,000,000 | 3,000,000 | 5/5 | equal |
| events this run | 3,000,000 | 3,000,000 | 5/5 | equal |
| rolled back rows not replayed | 21,233 | 21,233 | 5/5 | equal |
| last event | 2026-05-29T23:59:59Z | 2026-05-29T23:59:59Z | 5/5 | equal |
| segments | 12 | 12 | 5/5 | equal |
| hot events | 0 | 0 | 5/5 | equal |

### Lookup-report, place index catch up

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| millis | 6 ms | 7 ms | +17% | 5 to 8 | 5 to 10 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| segments indexed | 0 | 0 | 5/5 | equal |

### Lookup-report, place tables

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| hawkeye_region_segment, body | 67,500 B | 67,500 B | 0% | 67,500 to 67,500 | 67,500 to 67,500 | 5/5 | same |
| hawkeye_region_segment, dbstat | 98,304 B | 98,304 B | 0% | 98,304 to 98,304 | 98,304 to 98,304 | 5/5 | same |
| hawkeye_block_segment, body | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| hawkeye_block_segment, dbstat | 8,192 B | 8,192 B | 0% | 8,192 to 8,192 | 8,192 to 8,192 | 5/5 | same |
| hawkeye_actor_segment, body | 1,212 B | 1,212 B | 0% | 1,212 to 1,212 | 1,212 to 1,212 | 5/5 | same |
| hawkeye_actor_segment, dbstat | 16,384 B | 16,384 B | 0% | 16,384 to 16,384 | 16,384 to 16,384 | 5/5 | same |
| hawkeye_segment_index, dbstat | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| dbstat | 126,976 B | 126,976 B | 0% | 126,976 to 126,976 | 126,976 to 126,976 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| hawkeye_region_segment, rows | 422 | 422 | 5/5 | equal |
| hawkeye_block_segment, rows | 0 | 0 | 5/5 | equal |
| hawkeye_actor_segment, rows | 404 | 404 | 5/5 | equal |
| hawkeye_segment_index, rows | 2 | 2 | 5/5 | equal |

### Lookup-report, lookups

| Work | Before | After | Change | Range before | Range after | Runs | Result | Note |
|---|---:|---:|---:|---:|---:|---:|---|---|
| inspect a busy block, newest 10, first | 214.2 ms | 239.7 ms | +12% | 191.5 to 289.6 | 192.9 to 281.1 | 5/5 | no clear change |   |
| inspect a busy block, newest 10, again | 6.041 ms | 7.601 ms | +26% | 5.545 to 8.071 | 5.966 to 8.604 | 5/5 | no clear change |   |
| the next page of it, first | 7.655 ms | 8.163 ms | +6.6% | 6.781 to 7.743 | 6.379 to 21.78 | 5/5 | no clear change |   |
| the next page of it, again | 4.647 ms | 4.808 ms | +3.5% | 4.336 to 5.774 | 4.481 to 6.141 | 5/5 | same |   |
| inspect a block touched once in a quiet chunk, whole history, first | 17.69 ms | 18.02 ms | +1.9% | 16.79 to 20.06 | 17.53 to 20.56 | 5/5 | same |   |
| inspect a block touched once in a quiet chunk, whole history, again | 4.420 ms | 4.646 ms | +5.1% | 4.166 to 5.272 | 4.550 to 4.909 | 5/5 | no clear change |   |
| inspect a block touched once in the busiest chunk, whole history, first | 58.81 ms | 58.24 ms | −1.0% | 56.58 to 60.20 | 56.34 to 67.23 | 5/5 | same |   |
| inspect a block touched once in the busiest chunk, whole history, again | 31.77 ms | 30.15 ms | −5.1% | 29.78 to 33.93 | 29.90 to 37.17 | 5/5 | no clear change |   |
| inspect a block never touched in the busiest chunk, whole history, first | 32.39 ms | 29.17 ms | −9.9% | 28.38 to 33.82 | 28.56 to 31.93 | 5/5 | no clear change |   |
| inspect a block never touched in the busiest chunk, whole history, again | 28.99 ms | 30.56 ms | +5.4% | 28.09 to 30.81 | 28.50 to 38.35 | 5/5 | no clear change |   |
| radius 5 around the busy block, newest 10, first | 4.893 ms | 5.506 ms | +13% | 4.797 to 5.236 | 4.953 to 6.318 | 5/5 | no clear change |   |
| radius 5 around the busy block, newest 10, again | 3.487 ms | 3.670 ms | +5.2% | 3.045 to 4.371 | 3.490 to 4.780 | 5/5 | no clear change |   |
| a player's newest 10 events, first | 7.969 ms | 8.008 ms | +0.5% | 7.481 to 9.638 | 6.734 to 11.07 | 5/5 | same |   |
| a player's newest 10 events, again | 3.629 ms | 4.068 ms | +12% | 3.587 to 4.392 | 3.418 to 5.488 | 5/5 | no clear change |   |
| everything in the last hour, newest 10, first | 14.28 ms | 16.30 ms | +14% | 13.37 to 17.34 | 14.20 to 18.94 | 5/5 | no clear change |   |
| everything in the last hour, newest 10, again | 8.676 ms | 9.262 ms | +6.8% | 8.415 to 10.20 | 8.468 to 11.69 | 5/5 | no clear change |   |
| count the busy block's last day, first | 15.24 ms | 14.86 ms | −2.5% | 14.06 to 15.97 | 14.52 to 15.93 | 5/5 | same |   |
| count the busy block's last day, again | 12.15 ms | 13.70 ms | +13% | 11.74 to 13.14 | 11.73 to 14.28 | 5/5 | no clear change |   |
| open the busy block, open, first | 31.39 ms | 35.44 ms | +13% | 30.28 to 41.66 | 30.36 to 43.36 | 5/5 | no clear change |   |
| open the busy block, open, again | 32.29 ms | 32.66 ms | +1.1% | 30.95 to 33.19 | 31.05 to 39.92 | 5/5 | same |   |
| open the busy block, page, first | 3.021 ms | 2.929 ms | −3.0% | 2.751 to 3.727 | 2.856 to 2.970 | 5/5 | same |   |
| open the busy block, page, again | 2.621 ms | 2.568 ms | −2.0% | 2.522 to 2.756 | 2.437 to 2.824 | 5/5 | same |   |
| open the busy block, bounded count, first | 28.92 ms | 28.52 ms | −1.4% | 27.61 to 33.28 | 27.55 to 32.25 | 5/5 | same |   |
| open the busy block, bounded count, again | 30.31 ms | 28.17 ms | −7.1% | 27.58 to 31.35 | 27.80 to 33.82 | 5/5 | no clear change |   |
| open the busy block, exact count, first | 28.07 ms | 27.86 ms | −0.7% | 27.55 to 35.64 | 27.81 to 32.47 | 5/5 | same |   |
| open the busy block, exact count, again | 30.95 ms | 28.48 ms | −8.0% | 27.92 to 34.55 | 27.79 to 34.25 | 5/5 | no clear change |   |
| open a block touched once in a quiet chunk, open, first | 7.319 ms | 8.865 ms | +21% | 6.530 to 8.383 | 6.807 to 10.84 | 5/5 | no clear change |   |
| open a block touched once in a quiet chunk, open, again | 6.321 ms | 6.975 ms | +10% | 5.948 to 8.367 | 6.086 to 8.832 | 5/5 | no clear change |   |
| open a block touched once in a quiet chunk, page, first | 3.222 ms | 3.557 ms | +10% | 3.063 to 4.108 | 3.015 to 4.726 | 5/5 | no clear change |   |
| open a block touched once in a quiet chunk, page, again | 3.194 ms | 3.340 ms | +4.6% | 3.027 to 3.635 | 3.072 to 4.282 | 5/5 | same |   |
| open a block touched once in a quiet chunk, bounded count, first | 2.661 ms | 3.074 ms | +16% | 2.587 to 2.949 | 2.633 to 3.362 | 5/5 | no clear change |   |
| open a block touched once in a quiet chunk, bounded count, again | 2.632 ms | 2.771 ms | +5.3% | 2.576 to 2.714 | 2.689 to 3.243 | 5/5 | no clear change |   |
| open a block touched once in a quiet chunk, exact count, first | 2.660 ms | 3.056 ms | +15% | 2.546 to 2.766 | 2.840 to 4.207 | 5/5 | slower | One more statement: after the count it asks for the newest segment, so that events packed meanwhile are counted once. |
| open a block touched once in a quiet chunk, exact count, again | 2.607 ms | 2.746 ms | +5.3% | 2.584 to 2.693 | 2.618 to 3.586 | 5/5 | no clear change |   |
| open a block touched once in the busiest chunk, open, first | 56.43 ms | 59.94 ms | +6.2% | 55.02 to 59.63 | 55.15 to 81.59 | 5/5 | no clear change |   |
| open a block touched once in the busiest chunk, open, again | 58.27 ms | 57.78 ms | −0.8% | 55.12 to 64.42 | 55.34 to 78.66 | 5/5 | same |   |
| open a block touched once in the busiest chunk, page, first | 28.52 ms | 28.72 ms | +0.7% | 27.87 to 31.38 | 28.06 to 39.94 | 5/5 | same |   |
| open a block touched once in the busiest chunk, page, again | 28.80 ms | 28.54 ms | −0.9% | 27.73 to 30.81 | 27.71 to 33.39 | 5/5 | same |   |
| open a block touched once in the busiest chunk, bounded count, first | 29.12 ms | 28.11 ms | −3.5% | 27.27 to 29.48 | 27.41 to 35.65 | 5/5 | same |   |
| open a block touched once in the busiest chunk, bounded count, again | 29.38 ms | 29.15 ms | −0.8% | 27.27 to 29.84 | 27.38 to 33.77 | 5/5 | same |   |
| open a block touched once in the busiest chunk, exact count, first | 27.30 ms | 28.81 ms | +5.5% | 27.03 to 34.17 | 27.25 to 33.60 | 5/5 | no clear change |   |
| open a block touched once in the busiest chunk, exact count, again | 28.01 ms | 28.41 ms | +1.4% | 27.23 to 34.41 | 27.57 to 36.26 | 5/5 | same |   |
| open a block never touched in the busiest chunk, open, first | 55.56 ms | 55.54 ms | 0% | 54.64 to 71.72 | 54.73 to 71.09 | 5/5 | same |   |
| open a block never touched in the busiest chunk, open, again | 56.55 ms | 56.87 ms | +0.6% | 54.42 to 64.66 | 55.04 to 72.60 | 5/5 | same |   |
| open a block never touched in the busiest chunk, page, first | 28.30 ms | 32.78 ms | +16% | 27.13 to 30.74 | 27.00 to 39.52 | 5/5 | no clear change |   |
| open a block never touched in the busiest chunk, page, again | 28.35 ms | 32.92 ms | +16% | 27.04 to 34.75 | 27.20 to 35.26 | 5/5 | no clear change |   |
| open a block never touched in the busiest chunk, bounded count, first | 28.70 ms | 29.98 ms | +4.5% | 28.29 to 38.37 | 27.99 to 35.83 | 5/5 | same |   |
| open a block never touched in the busiest chunk, bounded count, again | 28.05 ms | 28.08 ms | +0.1% | 26.92 to 33.03 | 26.95 to 33.43 | 5/5 | same |   |
| open a block never touched in the busiest chunk, exact count, first | 27.48 ms | 32.33 ms | +18% | 26.97 to 29.22 | 26.89 to 34.06 | 5/5 | no clear change |   |
| open a block never touched in the busiest chunk, exact count, again | 30.80 ms | 29.52 ms | −4.2% | 27.02 to 33.14 | 27.49 to 34.25 | 5/5 | same |   |
| open radius 5 around the busy block, open, first | 37.38 ms | 40.99 ms | +9.6% | 34.88 to 56.87 | 37.84 to 53.24 | 5/5 | no clear change |   |
| open radius 5 around the busy block, open, again | 32.90 ms | 33.27 ms | +1.1% | 30.33 to 36.11 | 30.57 to 41.55 | 5/5 | same |   |
| open radius 5 around the busy block, page, first | 2.739 ms | 2.636 ms | −3.8% | 2.603 to 3.283 | 2.604 to 2.964 | 5/5 | same |   |
| open radius 5 around the busy block, page, again | 2.334 ms | 2.297 ms | −1.6% | 2.187 to 3.404 | 2.156 to 2.528 | 5/5 | same |   |
| open radius 5 around the busy block, bounded count, first | 27.80 ms | 29.40 ms | +5.8% | 27.47 to 29.65 | 27.80 to 34.11 | 5/5 | no clear change |   |
| open radius 5 around the busy block, bounded count, again | 28.70 ms | 30.74 ms | +7.1% | 27.61 to 30.39 | 28.18 to 33.82 | 5/5 | no clear change |   |
| open radius 5 around the busy block, exact count, first | 28.66 ms | 30.51 ms | +6.5% | 27.79 to 32.77 | 28.23 to 34.34 | 5/5 | no clear change |   |
| open radius 5 around the busy block, exact count, again | 28.68 ms | 29.68 ms | +3.5% | 28.01 to 30.52 | 28.36 to 37.03 | 5/5 | same |   |
| open the lookup of player Synthetic0000 (in 12 segments), open, first | 39.16 ms | 42.88 ms | +9.5% | 36.51 to 44.39 | 37.33 to 59.09 | 5/5 | no clear change |   |
| open the lookup of player Synthetic0000 (in 12 segments), open, again | 34.70 ms | 35.86 ms | +3.3% | 33.51 to 38.98 | 34.01 to 40.66 | 5/5 | same |   |
| open the lookup of player Synthetic0000 (in 12 segments), page, first | 2.897 ms | 2.898 ms | 0% | 2.746 to 2.973 | 2.774 to 3.306 | 5/5 | same |   |
| open the lookup of player Synthetic0000 (in 12 segments), page, again | 2.387 ms | 2.460 ms | +3.1% | 2.324 to 2.614 | 2.286 to 3.173 | 5/5 | same |   |
| open the lookup of player Synthetic0000 (in 12 segments), bounded count, first | 31.16 ms | 34.60 ms | +11% | 30.51 to 33.62 | 31.02 to 39.57 | 5/5 | no clear change |   |
| open the lookup of player Synthetic0000 (in 12 segments), bounded count, again | 32.50 ms | 34.08 ms | +4.9% | 30.84 to 36.28 | 31.29 to 35.09 | 5/5 | same |   |
| open the lookup of player Synthetic0000 (in 12 segments), exact count, first | 32.10 ms | 33.70 ms | +5.0% | 30.74 to 39.06 | 31.64 to 36.41 | 5/5 | same |   |
| open the lookup of player Synthetic0000 (in 12 segments), exact count, again | 31.68 ms | 33.58 ms | +6.0% | 30.81 to 33.18 | 31.22 to 34.95 | 5/5 | no clear change |   |
| open the lookup of player Synthetic0200 (in 12 segments), open, first | 27.04 ms | 29.60 ms | +9.5% | 26.05 to 28.56 | 26.68 to 31.99 | 5/5 | no clear change |   |
| open the lookup of player Synthetic0200 (in 12 segments), open, again | 26.32 ms | 28.83 ms | +9.6% | 25.53 to 28.29 | 25.63 to 35.85 | 5/5 | no clear change |   |
| open the lookup of player Synthetic0200 (in 12 segments), page, first | 2.240 ms | 2.270 ms | +1.3% | 2.193 to 2.989 | 2.124 to 3.035 | 5/5 | same |   |
| open the lookup of player Synthetic0200 (in 12 segments), page, again | 1.852 ms | 2.053 ms | +11% | 1.783 to 2.921 | 1.743 to 2.911 | 5/5 | no clear change |   |
| open the lookup of player Synthetic0200 (in 12 segments), bounded count, first | 24.77 ms | 26.55 ms | +7.2% | 23.43 to 37.65 | 23.78 to 49.23 | 5/5 | no clear change |   |
| open the lookup of player Synthetic0200 (in 12 segments), bounded count, again | 24.50 ms | 26.33 ms | +7.4% | 23.65 to 28.17 | 23.75 to 34.65 | 5/5 | no clear change |   |
| open the lookup of player Synthetic0200 (in 12 segments), exact count, first | 24.22 ms | 30.33 ms | +25% | 23.43 to 27.48 | 23.93 to 35.25 | 5/5 | no clear change |   |
| open the lookup of player Synthetic0200 (in 12 segments), exact count, again | 25.24 ms | 25.98 ms | +2.9% | 23.64 to 27.41 | 23.66 to 32.84 | 5/5 | same |   |
| open the lookup of player Synthetic0399 (in 12 segments), open, first | 29.92 ms | 27.48 ms | −8.1% | 27.05 to 37.70 | 27.31 to 35.12 | 5/5 | no clear change |   |
| open the lookup of player Synthetic0399 (in 12 segments), open, again | 27.97 ms | 29.55 ms | +5.6% | 26.64 to 31.19 | 26.70 to 38.31 | 5/5 | no clear change |   |
| open the lookup of player Synthetic0399 (in 12 segments), page, first | 2.648 ms | 2.693 ms | +1.7% | 2.636 to 2.660 | 2.610 to 3.805 | 5/5 | same |   |
| open the lookup of player Synthetic0399 (in 12 segments), page, again | 2.283 ms | 2.373 ms | +3.9% | 2.205 to 2.519 | 2.170 to 3.745 | 5/5 | same |   |
| open the lookup of player Synthetic0399 (in 12 segments), bounded count, first | 24.95 ms | 25.74 ms | +3.2% | 24.30 to 30.37 | 24.36 to 37.36 | 5/5 | same |   |
| open the lookup of player Synthetic0399 (in 12 segments), bounded count, again | 26.16 ms | 27.73 ms | +6.0% | 24.12 to 29.59 | 24.35 to 32.19 | 5/5 | no clear change |   |
| open the lookup of player Synthetic0399 (in 12 segments), exact count, first | 26.88 ms | 26.51 ms | −1.3% | 24.07 to 30.77 | 24.29 to 28.54 | 5/5 | same |   |
| open the lookup of player Synthetic0399 (in 12 segments), exact count, again | 26.07 ms | 26.27 ms | +0.8% | 24.17 to 29.76 | 24.28 to 27.48 | 5/5 | same |   |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| busy block | world -2292 71 -56 (1764 of the first 5000000 events) | world -2292 71 -56 (1764 of the first 5000000 events) | 5/5 | equal |
| inspect a busy block, newest 10, rows | 10 | 10 | 5/5 | equal |
| the next page of it, rows | 10 | 10 | 5/5 | equal |
| inspect a block touched once in a quiet chunk, whole history, rows | 1 | 1 | 5/5 | equal |
| inspect a block touched once in the busiest chunk, whole history, rows | 1 | 1 | 5/5 | equal |
| inspect a block never touched in the busiest chunk, whole history, rows | 0 | 0 | 5/5 | equal |
| radius 5 around the busy block, newest 10, rows | 10 | 10 | 5/5 | equal |
| a player's newest 10 events, rows | 10 | 10 | 5/5 | equal |
| everything in the last hour, newest 10, rows | 10 | 10 | 5/5 | equal |
| count the busy block's last day, rows | 611 | 611 | 5/5 | equal |
| open the busy block, open, rows | 10 | 10 | 5/5 | equal |
| open the busy block, open total | 1,764 | 1,764 | 5/5 | equal |
| open the busy block, open exact | True | True | 5/5 | equal |
| open the busy block, page, rows | 10 | 10 | 5/5 | equal |
| open the busy block, bounded count, rows | 1,764 | 1,764 | 5/5 | equal |
| open the busy block, exact count, rows | 1,764 | 1,764 | 5/5 | equal |
| open the busy block, exact total | 1,764 | 1,764 | 5/5 | equal |
| open a block touched once in a quiet chunk, open, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in a quiet chunk, open total | 1 | 1 | 5/5 | equal |
| open a block touched once in a quiet chunk, open exact | True | True | 5/5 | equal |
| open a block touched once in a quiet chunk, page, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in a quiet chunk, bounded count, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in a quiet chunk, exact count, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in a quiet chunk, exact total | 1 | 1 | 5/5 | equal |
| open a block touched once in the busiest chunk, open, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in the busiest chunk, open total | 1 | 1 | 5/5 | equal |
| open a block touched once in the busiest chunk, open exact | True | True | 5/5 | equal |
| open a block touched once in the busiest chunk, page, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in the busiest chunk, bounded count, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in the busiest chunk, exact count, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in the busiest chunk, exact total | 1 | 1 | 5/5 | equal |
| open a block never touched in the busiest chunk, open, rows | 0 | 0 | 5/5 | equal |
| open a block never touched in the busiest chunk, open total | 0 | 0 | 5/5 | equal |
| open a block never touched in the busiest chunk, open exact | True | True | 5/5 | equal |
| open a block never touched in the busiest chunk, page, rows | 0 | 0 | 5/5 | equal |
| open a block never touched in the busiest chunk, bounded count, rows | 0 | 0 | 5/5 | equal |
| open a block never touched in the busiest chunk, exact count, rows | 0 | 0 | 5/5 | equal |
| open a block never touched in the busiest chunk, exact total | 0 | 0 | 5/5 | equal |
| open radius 5 around the busy block, open, rows | 10 | 10 | 5/5 | equal |
| open radius 5 around the busy block, open total | 9,947 | 9,947 | 5/5 | equal |
| open radius 5 around the busy block, open exact | True | True | 5/5 | equal |
| open radius 5 around the busy block, page, rows | 10 | 10 | 5/5 | equal |
| open radius 5 around the busy block, bounded count, rows | 9,947 | 9,947 | 5/5 | equal |
| open radius 5 around the busy block, exact count, rows | 9,947 | 9,947 | 5/5 | equal |
| open radius 5 around the busy block, exact total | 9,947 | 9,947 | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), open, rows | 10 | 10 | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), open total | 104,678 | 104,678 | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), open exact | True | True | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), page, rows | 10 | 10 | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), bounded count, rows | 104,678 | 104,678 | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), exact count, rows | 104,678 | 104,678 | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), exact total | 104,678 | 104,678 | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), open, rows | 10 | 10 | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), open total | 3,673 | 3,673 | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), open exact | True | True | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), page, rows | 10 | 10 | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), bounded count, rows | 3,673 | 3,673 | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), exact count, rows | 3,673 | 3,673 | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), exact total | 3,673 | 3,673 | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), open, rows | 10 | 10 | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), open total | 1,824 | 1,824 | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), open exact | True | True | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), page, rows | 10 | 10 | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), bounded count, rows | 1,824 | 1,824 | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), exact count, rows | 1,824 | 1,824 | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), exact total | 1,824 | 1,824 | 5/5 | equal |

### Lookup-report, place profile

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| busy block, plan, first | 0.489 ms | 0.487 ms | −0.4% | 0.458 to 0.635 | 0.449 to 0.621 | 5/5 | same |
| busy block, plan, again | 0.0681 ms | 0.0749 ms | +9.9% | 0.0671 to 0.131 | 0.0668 to 0.110 | 5/5 | no clear change |
| busy block, find, first | 3.046 ms | 2.586 ms | −15% | 2.102 to 3.494 | 2.318 to 3.278 | 5/5 | no clear change |
| busy block, find, again | 2.399 ms | 2.375 ms | −1.0% | 2.046 to 3.013 | 2.078 to 3.182 | 5/5 | same |
| touched once, quiet chunk, plan, first | 0.101 ms | 0.0984 ms | −3.0% | 0.0764 to 0.139 | 0.0765 to 0.135 | 5/5 | same |
| touched once, quiet chunk, plan, again | 0.0483 ms | 0.0483 ms | 0% | 0.0476 to 0.0606 | 0.0474 to 0.0696 | 5/5 | same |
| touched once, quiet chunk, find, first | 3.090 ms | 3.692 ms | +19% | 3.010 to 3.187 | 2.916 to 4.162 | 5/5 | no clear change |
| touched once, quiet chunk, find, again | 2.817 ms | 3.168 ms | +12% | 2.788 to 2.871 | 2.786 to 4.226 | 5/5 | no clear change |
| touched once, busiest chunk, plan, first | 0.113 ms | 0.158 ms | +40% | 0.106 to 0.123 | 0.106 to 0.212 | 5/5 | no clear change |
| touched once, busiest chunk, plan, again | 0.0703 ms | 0.0876 ms | +25% | 0.0694 to 0.0736 | 0.0724 to 0.122 | 5/5 | no clear change |
| touched once, busiest chunk, find, first | 29.05 ms | 31.29 ms | +7.7% | 26.98 to 34.81 | 27.17 to 37.86 | 5/5 | no clear change |
| touched once, busiest chunk, find, again | 28.95 ms | 29.79 ms | +2.9% | 27.18 to 32.60 | 27.36 to 31.96 | 5/5 | same |
| never touched, busiest chunk, plan, first | 0.155 ms | 0.170 ms | +9.1% | 0.147 to 0.245 | 0.147 to 0.208 | 5/5 | no clear change |
| never touched, busiest chunk, plan, again | 0.0686 ms | 0.0690 ms | +0.6% | 0.0666 to 0.115 | 0.0654 to 0.114 | 5/5 | same |
| never touched, busiest chunk, find, first | 28.44 ms | 30.02 ms | +5.6% | 26.93 to 34.10 | 27.07 to 32.26 | 5/5 | no clear change |
| never touched, busiest chunk, find, again | 27.76 ms | 30.20 ms | +8.8% | 27.04 to 29.48 | 26.97 to 32.91 | 5/5 | no clear change |
| radius 5, plan, first | 0.173 ms | 0.157 ms | −9.3% | 0.163 to 0.200 | 0.149 to 0.179 | 5/5 | no clear change |
| radius 5, plan, again | 0.0749 ms | 0.0735 ms | −1.9% | 0.0696 to 0.0899 | 0.0718 to 0.0771 | 5/5 | same |
| radius 5, find, first | 2.203 ms | 2.162 ms | −1.8% | 2.111 to 2.577 | 2.109 to 3.032 | 5/5 | same |
| radius 5, find, again | 2.168 ms | 2.161 ms | −0.3% | 2.094 to 2.362 | 2.094 to 3.255 | 5/5 | same |
| player Synthetic0000 (in 12 segments), plan, first | 0.0718 ms | 0.0813 ms | +13% | 0.0688 to 0.123 | 0.0727 to 0.131 | 5/5 | no clear change |
| player Synthetic0000 (in 12 segments), plan, again | 0.0302 ms | 0.0301 ms | −0.4% | 0.0276 to 0.0306 | 0.0283 to 0.0378 | 5/5 | same |
| player Synthetic0000 (in 12 segments), find, first | 2.302 ms | 2.288 ms | −0.6% | 2.262 to 2.864 | 2.241 to 3.273 | 5/5 | same |
| player Synthetic0000 (in 12 segments), find, again | 2.339 ms | 2.268 ms | −3.0% | 2.241 to 3.268 | 2.203 to 3.687 | 5/5 | same |
| player Synthetic0200 (in 12 segments), plan, first | 0.0650 ms | 0.0923 ms | +42% | 0.0504 to 0.0765 | 0.0506 to 0.135 | 5/5 | no clear change |
| player Synthetic0200 (in 12 segments), plan, again | 0.0290 ms | 0.0294 ms | +1.1% | 0.0275 to 0.0297 | 0.0273 to 0.0560 | 5/5 | same |
| player Synthetic0200 (in 12 segments), find, first | 1.705 ms | 1.694 ms | −0.6% | 1.686 to 2.123 | 1.670 to 2.957 | 5/5 | same |
| player Synthetic0200 (in 12 segments), find, again | 1.749 ms | 1.734 ms | −0.8% | 1.704 to 1.873 | 1.692 to 2.836 | 5/5 | same |
| player Synthetic0399 (in 12 segments), plan, first | 0.0543 ms | 0.0830 ms | +53% | 0.0522 to 0.0840 | 0.0489 to 0.116 | 5/5 | no clear change |
| player Synthetic0399 (in 12 segments), plan, again | 0.0314 ms | 0.0341 ms | +8.7% | 0.0286 to 0.0499 | 0.0299 to 0.0548 | 5/5 | no clear change |
| player Synthetic0399 (in 12 segments), find, first | 2.308 ms | 2.144 ms | −7.1% | 2.226 to 2.350 | 2.121 to 3.469 | 5/5 | no clear change |
| player Synthetic0399 (in 12 segments), find, again | 2.175 ms | 2.155 ms | −0.9% | 2.120 to 2.492 | 2.073 to 3.310 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| busy block, plan, rows | 12 | 12 | 5/5 | equal |
| busy block, candidate runs | 1 | 1 | 5/5 | equal |
| busy block, body reads per find | 1 | 1 | 5/5 | equal |
| busy block, find, rows | 10 | 10 | 5/5 | equal |
| touched once, quiet chunk, plan, rows | 1 | 1 | 5/5 | equal |
| touched once, quiet chunk, candidate runs | 1 | 1 | 5/5 | equal |
| touched once, quiet chunk, body reads per find | 1 | 1 | 5/5 | equal |
| touched once, quiet chunk, find, rows | 1 | 1 | 5/5 | equal |
| touched once, busiest chunk, plan, rows | 12 | 12 | 5/5 | equal |
| touched once, busiest chunk, candidate runs | 1 | 1 | 5/5 | equal |
| touched once, busiest chunk, body reads per find | 12 | 12 | 5/5 | equal |
| touched once, busiest chunk, find, rows | 1 | 1 | 5/5 | equal |
| never touched, busiest chunk, plan, rows | 12 | 12 | 5/5 | equal |
| never touched, busiest chunk, candidate runs | 1 | 1 | 5/5 | equal |
| never touched, busiest chunk, body reads per find | 12 | 12 | 5/5 | equal |
| never touched, busiest chunk, find, rows | 0 | 0 | 5/5 | equal |
| radius 5, plan, rows | 12 | 12 | 5/5 | equal |
| radius 5, candidate runs | 1 | 1 | 5/5 | equal |
| radius 5, body reads per find | 1 | 1 | 5/5 | equal |
| radius 5, find, rows | 10 | 10 | 5/5 | equal |
| player Synthetic0000 (in 12 segments), plan, rows | 12 | 12 | 5/5 | equal |
| player Synthetic0000 (in 12 segments), candidate runs | 1 | 1 | 5/5 | equal |
| player Synthetic0000 (in 12 segments), body reads per find | 1 | 1 | 5/5 | equal |
| player Synthetic0000 (in 12 segments), find, rows | 10 | 10 | 5/5 | equal |
| player Synthetic0200 (in 12 segments), plan, rows | 12 | 12 | 5/5 | equal |
| player Synthetic0200 (in 12 segments), candidate runs | 1 | 1 | 5/5 | equal |
| player Synthetic0200 (in 12 segments), body reads per find | 1 | 1 | 5/5 | equal |
| player Synthetic0200 (in 12 segments), find, rows | 10 | 10 | 5/5 | equal |
| player Synthetic0399 (in 12 segments), plan, rows | 12 | 12 | 5/5 | equal |
| player Synthetic0399 (in 12 segments), candidate runs | 1 | 1 | 5/5 | equal |
| player Synthetic0399 (in 12 segments), body reads per find | 1 | 1 | 5/5 | equal |
| player Synthetic0399 (in 12 segments), find, rows | 10 | 10 | 5/5 | equal |

### Reference

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows | 3,000,000 | 3,000,000 | 5/5 | equal |
| segment bytes | 0 | 0 | 5/5 | equal |

### File

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| bytes | 54,657,024 B | 54,657,024 B | 0% | 54,657,024 to 54,657,024 | 54,657,024 to 54,657,024 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| page size | 4,096 | 4,096 | 5/5 | equal |
| pages | 13,344 | 13,344 | 5/5 | equal |
| free pages | 0 | 0 | 5/5 | equal |

### Tables

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| hawkeye_segment | 54,214,656 B | 54,214,656 B | 0% | 54,214,656 to 54,214,656 | 54,214,656 to 54,214,656 | 5/5 | same |
| hawkeye_region_segment | 94,208 B | 94,208 B | 0% | 94,208 to 94,208 | 94,208 to 94,208 | 5/5 | same |
| hawkeye_actor | 36,864 B | 36,864 B | 0% | 36,864 to 36,864 | 36,864 to 36,864 | 5/5 | same |
| sqlite_autoindex_hawkeye_actor_1 | 24,576 B | 24,576 B | 0% | 24,576 to 24,576 | 24,576 to 24,576 | 5/5 | same |
| hawkeye_actor_name | 16,384 B | 16,384 B | 0% | 16,384 to 16,384 | 16,384 to 16,384 | 5/5 | same |
| sqlite_schema | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| sqlite_autoindex_hawkeye_type_1 | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| sqlite_autoindex_hawkeye_region_segment_1 | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| hawkeye_type | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| hawkeye_text_segment_newest | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| hawkeye_text_segment | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| hawkeye_actor_segment | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| sqlite_sequence | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| sqlite_autoindex_hawkeye_world_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| sqlite_autoindex_hawkeye_setting_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| sqlite_autoindex_hawkeye_server_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| sqlite_autoindex_hawkeye_lease_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| sqlite_autoindex_hawkeye_import_state_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| sqlite_autoindex_hawkeye_data_migration_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| sqlite_autoindex_hawkeye_block_segment_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_world | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_setting | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_server | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_segment_last | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_segment_index | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_segment_flag | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_segment_first | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_schema_version | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_region_segment_newest | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_lease | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_job_target | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_job | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_import_state | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_event_pos | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_event_actor | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_event | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_data_migration | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_block_segment_newest | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_block_segment | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| hawkeye_actor_segment_newest | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |

### Lookups

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| inspect a busy block, newest 10, first | 50.79 ms | 52.26 ms | +2.9% | 49.63 to 67.37 | 47.78 to 198.2 | 5/5 | same |
| inspect a busy block, newest 10, again | 4.587 ms | 4.535 ms | −1.1% | 3.648 to 5.971 | 3.516 to 5.478 | 5/5 | same |
| the next page of it, first | 4.471 ms | 4.630 ms | +3.6% | 4.015 to 8.376 | 4.030 to 6.072 | 5/5 | same |
| the next page of it, again | 3.360 ms | 3.559 ms | +5.9% | 3.243 to 5.086 | 3.060 to 4.702 | 5/5 | no clear change |
| inspect a block touched once in a quiet chunk, whole history, first | 34.18 ms | 13.27 ms | −61% | 12.55 to 42.30 | 12.53 to 16.56 | 5/5 | no clear change |
| inspect a block touched once in a quiet chunk, whole history, again | 4.032 ms | 3.691 ms | −8.5% | 3.443 to 4.891 | 3.248 to 5.120 | 5/5 | no clear change |
| inspect a block touched once in the busiest chunk, whole history, first | 54.12 ms | 50.43 ms | −6.8% | 49.52 to 72.29 | 49.98 to 65.04 | 5/5 | no clear change |
| inspect a block touched once in the busiest chunk, whole history, again | 29.72 ms | 30.48 ms | +2.6% | 29.11 to 33.99 | 28.68 to 34.34 | 5/5 | same |
| inspect a block never touched in the busiest chunk, whole history, first | 29.00 ms | 30.08 ms | +3.7% | 28.52 to 31.54 | 28.07 to 41.49 | 5/5 | same |
| inspect a block never touched in the busiest chunk, whole history, again | 29.04 ms | 29.05 ms | 0% | 27.93 to 30.36 | 27.98 to 44.51 | 5/5 | same |
| radius 5 around the busy block, newest 10, first | 4.656 ms | 4.956 ms | +6.5% | 4.579 to 8.925 | 4.397 to 10.30 | 5/5 | no clear change |
| radius 5 around the busy block, newest 10, again | 2.995 ms | 3.433 ms | +15% | 2.620 to 4.195 | 2.645 to 5.271 | 5/5 | no clear change |
| a player's newest 10 events, first | 6.661 ms | 7.820 ms | +17% | 6.606 to 8.222 | 6.295 to 9.718 | 5/5 | no clear change |
| a player's newest 10 events, again | 3.438 ms | 4.423 ms | +29% | 3.326 to 4.111 | 3.304 to 5.288 | 5/5 | no clear change |
| everything in the last hour, newest 10, first | 13.85 ms | 14.99 ms | +8.2% | 11.13 to 21.26 | 12.32 to 18.66 | 5/5 | no clear change |
| everything in the last hour, newest 10, again | 8.140 ms | 7.849 ms | −3.6% | 7.363 to 9.924 | 7.415 to 10.24 | 5/5 | same |
| count the busy block's last day, first | 13.40 ms | 17.24 ms | +29% | 12.93 to 16.33 | 13.22 to 18.97 | 5/5 | no clear change |
| count the busy block's last day, again | 12.19 ms | 12.17 ms | −0.2% | 11.40 to 12.58 | 11.41 to 15.02 | 5/5 | same |
| open the busy block, open, first | 30.69 ms | 32.43 ms | +5.7% | 30.30 to 35.04 | 30.01 to 88.82 | 5/5 | no clear change |
| open the busy block, open, again | 31.34 ms | 32.62 ms | +4.1% | 30.51 to 32.31 | 30.53 to 33.30 | 5/5 | same |
| open the busy block, page, first | 2.754 ms | 2.773 ms | +0.7% | 2.688 to 2.843 | 2.751 to 3.243 | 5/5 | same |
| open the busy block, page, again | 2.590 ms | 2.527 ms | −2.5% | 2.308 to 2.795 | 2.409 to 3.478 | 5/5 | same |
| open the busy block, bounded count, first | 28.49 ms | 28.25 ms | −0.8% | 27.20 to 32.91 | 27.96 to 34.22 | 5/5 | same |
| open the busy block, bounded count, again | 29.36 ms | 28.56 ms | −2.7% | 27.45 to 30.61 | 28.36 to 36.45 | 5/5 | same |
| open the busy block, exact count, first | 28.52 ms | 29.33 ms | +2.8% | 27.43 to 36.31 | 28.38 to 32.22 | 5/5 | same |
| open the busy block, exact count, again | 28.48 ms | 28.96 ms | +1.7% | 27.34 to 31.01 | 28.53 to 30.03 | 5/5 | same |
| open a block touched once in a quiet chunk, open, first | 6.237 ms | 6.498 ms | +4.2% | 5.961 to 6.441 | 6.195 to 7.814 | 5/5 | same |
| open a block touched once in a quiet chunk, open, again | 5.996 ms | 6.025 ms | +0.5% | 5.689 to 7.409 | 5.915 to 6.738 | 5/5 | same |
| open a block touched once in a quiet chunk, page, first | 3.046 ms | 3.280 ms | +7.7% | 2.990 to 4.639 | 3.096 to 3.737 | 5/5 | no clear change |
| open a block touched once in a quiet chunk, page, again | 3.054 ms | 2.996 ms | −1.9% | 2.885 to 4.083 | 2.958 to 3.355 | 5/5 | same |
| open a block touched once in a quiet chunk, bounded count, first | 2.616 ms | 2.648 ms | +1.2% | 2.506 to 3.646 | 2.574 to 2.916 | 5/5 | same |
| open a block touched once in a quiet chunk, bounded count, again | 2.564 ms | 2.650 ms | +3.4% | 2.504 to 3.276 | 2.585 to 2.752 | 5/5 | same |
| open a block touched once in a quiet chunk, exact count, first | 2.614 ms | 2.628 ms | +0.5% | 2.471 to 3.735 | 2.525 to 3.139 | 5/5 | same |
| open a block touched once in a quiet chunk, exact count, again | 2.561 ms | 2.560 ms | 0% | 2.455 to 3.228 | 2.514 to 3.281 | 5/5 | same |
| open a block touched once in the busiest chunk, open, first | 55.91 ms | 56.20 ms | +0.5% | 54.69 to 72.87 | 55.14 to 62.10 | 5/5 | same |
| open a block touched once in the busiest chunk, open, again | 56.17 ms | 56.78 ms | +1.1% | 54.89 to 62.77 | 54.60 to 73.78 | 5/5 | same |
| open a block touched once in the busiest chunk, page, first | 28.75 ms | 28.19 ms | −2.0% | 27.78 to 29.90 | 27.37 to 37.61 | 5/5 | same |
| open a block touched once in the busiest chunk, page, again | 28.65 ms | 27.99 ms | −2.3% | 27.56 to 31.13 | 27.39 to 29.80 | 5/5 | same |
| open a block touched once in the busiest chunk, bounded count, first | 28.36 ms | 27.87 ms | −1.7% | 27.50 to 36.91 | 26.90 to 30.52 | 5/5 | same |
| open a block touched once in the busiest chunk, bounded count, again | 28.04 ms | 27.72 ms | −1.1% | 26.94 to 29.91 | 26.99 to 32.88 | 5/5 | same |
| open a block touched once in the busiest chunk, exact count, first | 27.63 ms | 27.64 ms | 0% | 27.04 to 29.23 | 26.97 to 28.12 | 5/5 | same |
| open a block touched once in the busiest chunk, exact count, again | 28.79 ms | 27.76 ms | −3.6% | 27.15 to 29.40 | 27.18 to 28.46 | 5/5 | same |
| open a block never touched in the busiest chunk, open, first | 58.25 ms | 60.21 ms | +3.4% | 54.42 to 71.89 | 54.80 to 90.68 | 5/5 | same |
| open a block never touched in the busiest chunk, open, again | 56.36 ms | 56.32 ms | −0.1% | 54.38 to 60.61 | 53.90 to 69.68 | 5/5 | same |
| open a block never touched in the busiest chunk, page, first | 28.39 ms | 27.72 ms | −2.4% | 27.48 to 29.49 | 26.81 to 35.08 | 5/5 | same |
| open a block never touched in the busiest chunk, page, again | 28.19 ms | 27.96 ms | −0.8% | 26.96 to 33.99 | 26.83 to 32.90 | 5/5 | same |
| open a block never touched in the busiest chunk, bounded count, first | 28.15 ms | 27.72 ms | −1.5% | 27.03 to 41.66 | 26.76 to 31.63 | 5/5 | same |
| open a block never touched in the busiest chunk, bounded count, again | 29.73 ms | 28.07 ms | −5.6% | 27.29 to 35.84 | 27.61 to 38.42 | 5/5 | no clear change |
| open a block never touched in the busiest chunk, exact count, first | 36.73 ms | 28.14 ms | −23% | 30.31 to 61.94 | 27.13 to 46.52 | 5/5 | no clear change |
| open a block never touched in the busiest chunk, exact count, again | 32.72 ms | 27.41 ms | −16% | 29.72 to 60.41 | 26.79 to 34.56 | 5/5 | no clear change |
| open radius 5 around the busy block, open, first | 46.95 ms | 37.45 ms | −20% | 38.15 to 67.48 | 32.80 to 46.99 | 5/5 | no clear change |
| open radius 5 around the busy block, open, again | 32.19 ms | 30.55 ms | −5.1% | 30.44 to 64.11 | 30.08 to 39.49 | 5/5 | no clear change |
| open radius 5 around the busy block, page, first | 2.630 ms | 2.567 ms | −2.4% | 2.579 to 2.932 | 2.444 to 2.951 | 5/5 | same |
| open radius 5 around the busy block, page, again | 2.234 ms | 2.161 ms | −3.3% | 2.148 to 3.245 | 2.132 to 2.934 | 5/5 | same |
| open radius 5 around the busy block, bounded count, first | 31.66 ms | 27.61 ms | −13% | 27.83 to 61.18 | 27.55 to 37.29 | 5/5 | no clear change |
| open radius 5 around the busy block, bounded count, again | 29.22 ms | 27.84 ms | −4.7% | 28.04 to 61.42 | 27.70 to 36.84 | 5/5 | same |
| open radius 5 around the busy block, exact count, first | 28.99 ms | 28.21 ms | −2.7% | 28.12 to 61.94 | 27.85 to 39.62 | 5/5 | same |
| open radius 5 around the busy block, exact count, again | 28.77 ms | 28.07 ms | −2.5% | 27.90 to 61.42 | 27.87 to 38.59 | 5/5 | same |
| open the lookup of player Synthetic0000 (in 12 segments), open, first | 40.12 ms | 36.12 ms | −10.0% | 35.61 to 70.34 | 35.53 to 48.99 | 5/5 | no clear change |
| open the lookup of player Synthetic0000 (in 12 segments), open, again | 35.01 ms | 33.75 ms | −3.6% | 33.34 to 67.00 | 33.60 to 41.39 | 5/5 | same |
| open the lookup of player Synthetic0000 (in 12 segments), page, first | 2.840 ms | 2.755 ms | −3.0% | 2.696 to 2.924 | 2.678 to 4.698 | 5/5 | same |
| open the lookup of player Synthetic0000 (in 12 segments), page, again | 2.379 ms | 2.385 ms | +0.3% | 2.284 to 2.638 | 2.228 to 3.324 | 5/5 | same |
| open the lookup of player Synthetic0000 (in 12 segments), bounded count, first | 35.69 ms | 33.52 ms | −6.1% | 30.44 to 64.58 | 30.76 to 39.46 | 5/5 | no clear change |
| open the lookup of player Synthetic0000 (in 12 segments), bounded count, again | 32.87 ms | 31.92 ms | −2.9% | 30.71 to 64.79 | 30.92 to 35.79 | 5/5 | same |
| open the lookup of player Synthetic0000 (in 12 segments), exact count, first | 32.80 ms | 31.08 ms | −5.3% | 30.64 to 64.05 | 30.78 to 32.57 | 5/5 | no clear change |
| open the lookup of player Synthetic0000 (in 12 segments), exact count, again | 34.22 ms | 31.05 ms | −9.3% | 30.65 to 64.58 | 30.85 to 35.82 | 5/5 | no clear change |
| open the lookup of player Synthetic0200 (in 12 segments), open, first | 31.83 ms | 25.90 ms | −19% | 25.52 to 59.27 | 25.70 to 35.47 | 5/5 | no clear change |
| open the lookup of player Synthetic0200 (in 12 segments), open, again | 26.54 ms | 27.38 ms | +3.2% | 25.53 to 59.16 | 25.67 to 29.60 | 5/5 | same |
| open the lookup of player Synthetic0200 (in 12 segments), page, first | 2.187 ms | 2.106 ms | −3.7% | 2.099 to 2.294 | 2.061 to 2.255 | 5/5 | same |
| open the lookup of player Synthetic0200 (in 12 segments), page, again | 1.792 ms | 1.752 ms | −2.2% | 1.763 to 2.075 | 1.731 to 1.856 | 5/5 | same |
| open the lookup of player Synthetic0200 (in 12 segments), bounded count, first | 26.18 ms | 23.67 ms | −9.6% | 23.19 to 57.01 | 23.34 to 24.93 | 5/5 | no clear change |
| open the lookup of player Synthetic0200 (in 12 segments), bounded count, again | 24.33 ms | 23.76 ms | −2.4% | 23.61 to 57.48 | 23.50 to 28.49 | 5/5 | same |
| open the lookup of player Synthetic0200 (in 12 segments), exact count, first | 28.68 ms | 24.17 ms | −16% | 23.54 to 57.87 | 23.57 to 29.42 | 5/5 | no clear change |
| open the lookup of player Synthetic0200 (in 12 segments), exact count, again | 25.38 ms | 23.95 ms | −5.6% | 23.63 to 57.57 | 23.52 to 26.40 | 5/5 | no clear change |
| open the lookup of player Synthetic0399 (in 12 segments), open, first | 29.73 ms | 27.49 ms | −7.5% | 27.05 to 60.70 | 26.44 to 28.84 | 5/5 | no clear change |
| open the lookup of player Synthetic0399 (in 12 segments), open, again | 28.67 ms | 26.67 ms | −7.0% | 26.45 to 60.30 | 26.61 to 30.53 | 5/5 | no clear change |
| open the lookup of player Synthetic0399 (in 12 segments), page, first | 2.759 ms | 2.691 ms | −2.5% | 2.609 to 2.789 | 2.617 to 3.060 | 5/5 | same |
| open the lookup of player Synthetic0399 (in 12 segments), page, again | 2.187 ms | 2.225 ms | +1.7% | 2.129 to 2.279 | 2.089 to 2.448 | 5/5 | same |
| open the lookup of player Synthetic0399 (in 12 segments), bounded count, first | 26.15 ms | 24.34 ms | −6.9% | 24.52 to 57.78 | 24.19 to 29.69 | 5/5 | no clear change |
| open the lookup of player Synthetic0399 (in 12 segments), bounded count, again | 28.48 ms | 24.33 ms | −15% | 24.07 to 57.69 | 24.19 to 27.45 | 5/5 | no clear change |
| open the lookup of player Synthetic0399 (in 12 segments), exact count, first | 30.58 ms | 24.71 ms | −19% | 24.20 to 62.37 | 24.18 to 34.50 | 5/5 | no clear change |
| open the lookup of player Synthetic0399 (in 12 segments), exact count, again | 24.83 ms | 24.20 ms | −2.5% | 23.99 to 57.74 | 24.08 to 31.10 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| busy block | world -2292 71 -56 (1764 of the first 5000000 events) | world -2292 71 -56 (1764 of the first 5000000 events) | 5/5 | equal |
| inspect a busy block, newest 10, rows | 10 | 10 | 5/5 | equal |
| the next page of it, rows | 10 | 10 | 5/5 | equal |
| inspect a block touched once in a quiet chunk, whole history, rows | 1 | 1 | 5/5 | equal |
| inspect a block touched once in the busiest chunk, whole history, rows | 1 | 1 | 5/5 | equal |
| inspect a block never touched in the busiest chunk, whole history, rows | 0 | 0 | 5/5 | equal |
| radius 5 around the busy block, newest 10, rows | 10 | 10 | 5/5 | equal |
| a player's newest 10 events, rows | 10 | 10 | 5/5 | equal |
| everything in the last hour, newest 10, rows | 10 | 10 | 5/5 | equal |
| count the busy block's last day, rows | 611 | 611 | 5/5 | equal |
| open the busy block, open, rows | 10 | 10 | 5/5 | equal |
| open the busy block, open total | 1,764 | 1,764 | 5/5 | equal |
| open the busy block, open exact | True | True | 5/5 | equal |
| open the busy block, page, rows | 10 | 10 | 5/5 | equal |
| open the busy block, bounded count, rows | 1,764 | 1,764 | 5/5 | equal |
| open the busy block, exact count, rows | 1,764 | 1,764 | 5/5 | equal |
| open the busy block, exact total | 1,764 | 1,764 | 5/5 | equal |
| open a block touched once in a quiet chunk, open, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in a quiet chunk, open total | 1 | 1 | 5/5 | equal |
| open a block touched once in a quiet chunk, open exact | True | True | 5/5 | equal |
| open a block touched once in a quiet chunk, page, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in a quiet chunk, bounded count, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in a quiet chunk, exact count, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in a quiet chunk, exact total | 1 | 1 | 5/5 | equal |
| open a block touched once in the busiest chunk, open, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in the busiest chunk, open total | 1 | 1 | 5/5 | equal |
| open a block touched once in the busiest chunk, open exact | True | True | 5/5 | equal |
| open a block touched once in the busiest chunk, page, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in the busiest chunk, bounded count, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in the busiest chunk, exact count, rows | 1 | 1 | 5/5 | equal |
| open a block touched once in the busiest chunk, exact total | 1 | 1 | 5/5 | equal |
| open a block never touched in the busiest chunk, open, rows | 0 | 0 | 5/5 | equal |
| open a block never touched in the busiest chunk, open total | 0 | 0 | 5/5 | equal |
| open a block never touched in the busiest chunk, open exact | True | True | 5/5 | equal |
| open a block never touched in the busiest chunk, page, rows | 0 | 0 | 5/5 | equal |
| open a block never touched in the busiest chunk, bounded count, rows | 0 | 0 | 5/5 | equal |
| open a block never touched in the busiest chunk, exact count, rows | 0 | 0 | 5/5 | equal |
| open a block never touched in the busiest chunk, exact total | 0 | 0 | 5/5 | equal |
| open radius 5 around the busy block, open, rows | 10 | 10 | 5/5 | equal |
| open radius 5 around the busy block, open total | 9,947 | 9,947 | 5/5 | equal |
| open radius 5 around the busy block, open exact | True | True | 5/5 | equal |
| open radius 5 around the busy block, page, rows | 10 | 10 | 5/5 | equal |
| open radius 5 around the busy block, bounded count, rows | 9,947 | 9,947 | 5/5 | equal |
| open radius 5 around the busy block, exact count, rows | 9,947 | 9,947 | 5/5 | equal |
| open radius 5 around the busy block, exact total | 9,947 | 9,947 | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), open, rows | 10 | 10 | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), open total | 104,678 | 104,678 | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), open exact | True | True | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), page, rows | 10 | 10 | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), bounded count, rows | 104,678 | 104,678 | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), exact count, rows | 104,678 | 104,678 | 5/5 | equal |
| open the lookup of player Synthetic0000 (in 12 segments), exact total | 104,678 | 104,678 | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), open, rows | 10 | 10 | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), open total | 3,673 | 3,673 | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), open exact | True | True | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), page, rows | 10 | 10 | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), bounded count, rows | 3,673 | 3,673 | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), exact count, rows | 3,673 | 3,673 | 5/5 | equal |
| open the lookup of player Synthetic0200 (in 12 segments), exact total | 3,673 | 3,673 | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), open, rows | 10 | 10 | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), open total | 1,824 | 1,824 | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), open exact | True | True | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), page, rows | 10 | 10 | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), bounded count, rows | 1,824 | 1,824 | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), exact count, rows | 1,824 | 1,824 | 5/5 | equal |
| open the lookup of player Synthetic0399 (in 12 segments), exact total | 1,824 | 1,824 | 5/5 | equal |
