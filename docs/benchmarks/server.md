# Commands, rollbacks and startup


[Back to the index](README.md)

- [Starting, stopping and reloading](#starting-stopping-and-reloading)
- [Commands](#commands)
- [Previews, rollbacks and restores](#previews-rollbacks-and-restores)
- [Block changes a preview sends in one tick](#block-changes-a-preview-sends-in-one-tick)

## Starting, stopping and reloading

Benchmark `lifecycle`. The load average before the runs was 5.02 to 7.7. A whole run took 19 seconds before and 19 after.

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| enable, first in the JVM | 3,136 ms | 2,878 ms | −8.2% | 2,715 to 3,649 | 2,165 to 3,814 | 2,715 to 3,649 | 2,165 to 3,814 | 5/5 | no clear change |
| storage ready after enable, first in the JVM | 0.590 ms | 0.730 ms | +24% | 0.531 to 14.85 | 0.553 to 14.10 | 0.531 to 14.85 | 0.553 to 14.10 | 5/5 | no clear change |
| enable, empty database | 135.4 ms | 159.4 ms | +18% | 120.1 to 160.7 | 145.4 to 187.7 | 96.58 to 507.1 | 105.8 to 442.5 | 5/5 | no clear change |
| storage ready after enable, empty database | 5.604 ms | 7.456 ms | +33% | 4.328 to 10.12 | 1.846 to 12.40 | 0.0292 to 38.60 | 0.0270 to 68.07 | 5/5 | no clear change |
| first page of 10 after start, empty database | 0.301 ms | 0.276 ms | −8.3% | 0.201 to 0.373 | 0.218 to 0.302 | 0.119 to 4.620 | 0.138 to 2.733 | 5/5 | no clear change |
| disable, empty database | 20.89 ms | 20.26 ms | −3.0% | 17.73 to 22.23 | 18.85 to 24.32 | 14.37 to 58.27 | 12.87 to 45.49 | 5/5 | same |
| enable, seeded database | 93.91 ms | 109.0 ms | +16% | 85.69 to 114.0 | 97.28 to 111.7 | 64.70 to 301.9 | 76.91 to 436.1 | 5/5 | no clear change |
| storage ready after enable, seeded database | 0.0317 ms | 0.0319 ms | +0.6% | 0.0309 to 0.0330 | 0.0311 to 0.0331 | 0.0237 to 4.029 | 0.0244 to 4.885 | 5/5 | same |
| first page of 10 after start, seeded database | 2.467 ms | 3.112 ms | +26% | 2.103 to 2.899 | 2.538 to 4.009 | 1.433 to 21.09 | 1.377 to 18.05 | 5/5 | no clear change |
| disable, seeded database | 66.90 ms | 67.91 ms | +1.5% | 64.58 to 73.92 | 64.95 to 69.09 | 60.40 to 108.2 | 60.74 to 88.78 | 5/5 | same |
| /hawkeye reload | 12.60 ms | 13.66 ms | +8.4% | 8.735 to 13.71 | 12.19 to 15.79 | 7.989 to 67.05 | 9.638 to 89.28 | 5/5 | no clear change |
| disable with 50000 events just recorded | 206.7 ms | 220.8 ms | +6.8% | 166.8 to 242.8 | 199.9 to 229.5 | 163.4 to 335.5 | 173.5 to 498.1 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| first page after start, seeded database | 10 lines crc32 bed928ff | 10 lines crc32 bed928ff | 5/5 | equal |

## Commands

Benchmark `commands`. The load average before the runs was 5.73 to 6.76. A whole run took 26 seconds before and 27 after.

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result | Note |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| suggest command names | 125.5 µs | 144.1 µs | +15% | 91.64 to 180.8 | 125.1 to 163.3 | 72.60 to 286.3 | 68.29 to 533.8 | 5/5 | no clear change |   |
| suggest parameter names | 198.4 µs | 205.9 µs | +3.8% | 171.9 to 208.7 | 176.1 to 326.9 | 121.2 to 421.9 | 100.9 to 1,588 | 5/5 | same |   |
| suggest player names (101 online) | 210.9 µs | 215.1 µs | +2.0% | 149.5 to 226.8 | 202.3 to 244.3 | 135.0 to 337.9 | 134.8 to 685.3 | 5/5 | same |   |
| suggest materials | 229.3 µs | 263.3 µs | +15% | 177.2 to 267.8 | 177.5 to 503.1 | 167.7 to 367.3 | 135.7 to 2,033 | 5/5 | no clear change |   |
| suggest actions | 176.4 µs | 173.7 µs | −1.5% | 160.6 to 251.9 | 147.3 to 261.3 | 148.8 to 444.0 | 145.4 to 551.0 | 5/5 | same |   |
| suggest exclusions | 190.0 µs | 223.9 µs | +18% | 188.2 to 199.0 | 217.9 to 296.3 | 182.1 to 448.7 | 166.8 to 657.0 | 5/5 | slower | 22 names are offered instead of 15. That fits the extra 34 µs but does not prove it: `suggest materials` offers as many more and shows no clear change. |
| suggest a material found in more than 50 names | 177.6 µs | 179.7 µs | +1.2% | 172.1 to 261.8 | 152.1 to 241.1 | 166.0 to 748.1 | 146.6 to 304.0 | 5/5 | same |   |
| parse a full parameter list | 9.124 µs | 9.048 µs | −0.8% | 8.246 to 14.18 | 8.048 to 12.31 | 7.915 to 25.87 | 7.800 to 19.75 | 5/5 | same |   |
| an unknown parameter | 1.082 ms | 0.896 ms | −17% | 0.884 to 1.508 | 0.649 to 1.827 | 0.549 to 3.995 | 0.542 to 7.154 | 5/5 | no clear change |   |
| help | 2.060 ms | 2.921 ms | +42% | 1.530 to 3.125 | 1.530 to 5.653 | 1.065 to 7.392 | 1.206 to 9.949 | 5/5 | no clear change |   |
| status | 3.652 ms | 3.466 ms | −5.1% | 2.106 to 4.686 | 2.499 to 6.797 | 1.800 to 15.98 | 2.025 to 22.55 | 5/5 | no clear change |   |
| page 2 after a lookup | 4.130 ms | 4.400 ms | +6.5% | 3.436 to 6.104 | 3.609 to 6.133 | 2.658 to 15.26 | 2.496 to 37.04 | 5/5 | no clear change |   |
| page 3 after page 2 | 4.221 ms | 5.099 ms | +21% | 2.873 to 5.075 | 3.722 to 5.413 | 2.328 to 55.31 | 2.245 to 17.05 | 5/5 | no clear change |   |
| page 100 after page 3 | 6.090 ms | 6.891 ms | +13% | 4.258 to 6.396 | 5.186 to 7.537 | 3.390 to 55.34 | 3.182 to 50.14 | 5/5 | no clear change |   |
| page 1000 after page 100 | 26.81 ms | 24.27 ms | −9.5% | 20.30 to 32.80 | 18.23 to 30.22 | 16.92 to 187.3 | 14.89 to 104.4 | 5/5 | no clear change |   |
| page 500 after page 1000 | 4.135 ms | 4.623 ms | +12% | 2.704 to 4.315 | 3.219 to 5.048 | 2.255 to 30.22 | 2.382 to 11.97 | 5/5 | no clear change |   |
| page 2000 after page 500 | 33.01 ms | 27.45 ms | −17% | 24.37 to 38.23 | 18.01 to 30.86 | 20.68 to 75.63 | 15.16 to 68.08 | 5/5 | no clear change |   |
| lookup everything | 46.32 ms | **23.64 ms** | −49% | 43.28 to 56.37 | 22.27 to 26.73 | 38.76 to 79.45 | 19.50 to 97.58 | 5/5 | faster |   |
| lookup the busiest player | 14.86 ms | 19.81 ms | +33% | 13.84 to 20.04 | 15.26 to 23.37 | 12.53 to 41.13 | 12.58 to 42.20 | 5/5 | no clear change |   |
| lookup breaks of stone | 57.33 ms | 61.44 ms | +7.2% | 50.61 to 60.85 | 56.01 to 64.07 | 46.87 to 72.34 | 48.07 to 131.4 | 5/5 | no clear change |   |
| lookup breaks except stone and deepslate | 57.75 ms | 54.16 ms | −6.2% | 52.20 to 66.46 | 51.70 to 67.81 | 48.83 to 101.4 | 48.19 to 85.63 | 5/5 | no clear change |   |
| lookup chat containing a word | 46.45 ms | 42.80 ms | −7.9% | 36.23 to 57.32 | 37.43 to 50.64 | 33.72 to 99.98 | 33.22 to 66.47 | 5/5 | no clear change |   |
| lookup within 20 blocks | 12.12 ms | 10.51 ms | −13% | 8.156 to 13.04 | 8.555 to 14.15 | 7.064 to 29.99 | 7.513 to 52.24 | 5/5 | no clear change |   |
| near 5 | 10.02 ms | 9.576 ms | −4.4% | 7.692 to 10.65 | 8.746 to 12.60 | 6.872 to 22.41 | 7.187 to 24.69 | 5/5 | same |   |
| #count of everything | 43.95 ms | **20.20 ms** | −54% | 41.40 to 52.14 | 16.72 to 21.25 | 38.56 to 64.18 | 16.34 to 33.68 | 5/5 | faster |   |
| #count of the busiest player | 12.50 ms | 11.25 ms | −9.9% | 11.02 to 13.48 | 10.48 to 12.59 | 10.16 to 16.94 | 10.14 to 30.58 | 5/5 | no clear change |   |

| Checked | Before | After | Runs | Result | Note |
|---|---|---|---:|---|---|
| suggest command names | 25 lines crc32 ef1d2ad4 | 25 lines crc32 ef1d2ad4 | 5/5 | equal |   |
| suggest parameter names | 22 lines crc32 b81f056 | 22 lines crc32 b81f056 | 5/5 | equal |   |
| suggest player names (101 online) | 50 lines crc32 7f4585e2 | 50 lines crc32 7f4585e2 | 5/5 | equal |   |
| suggest materials | 15 lines crc32 edea3081 | 22 lines crc32 d90b809e | 5/5 | results differ | Names with the typed text in the middle are offered too. |
| suggest actions | 50 lines crc32 4a256d68 | 50 lines crc32 4a256d68 | 5/5 | equal |   |
| suggest exclusions | 15 lines crc32 71e86a35 | 22 lines crc32 e080113d | 5/5 | results differ | Names with the typed text in the middle are offered too. |
| suggest a material found in more than 50 names | 0 lines crc32 0 | 50 lines crc32 30347f24 | 5/5 | results differ | With more than 50 matches nothing was offered. Now the first 50 are, with the exact name among them. |
| an unknown parameter | 1 lines crc32 b4b15445 | 1 lines crc32 b4b15445 | 5/5 | equal |   |
| help | 12 lines crc32 8446257 | 12 lines crc32 8446257 | 5/5 | equal |   |
| page 2 after a lookup | 8 lines crc32 8fb160b | 8 lines crc32 8fb160b | 5/5 | equal |   |
| page 3 after page 2 | 8 lines crc32 22afa29f | 8 lines crc32 22afa29f | 5/5 | equal |   |
| page 100 after page 3 | 8 lines crc32 aa66029b | 8 lines crc32 aa66029b | 5/5 | equal |   |
| page 1000 after page 100 | 8 lines crc32 3f2668e1 | 8 lines crc32 3f2668e1 | 5/5 | equal |   |
| page 500 after page 1000 | 8 lines crc32 ae41c147 | 8 lines crc32 ae41c147 | 5/5 | equal |   |
| page 2000 after page 500 | 8 lines crc32 a2ab91ec | 8 lines crc32 a2ab91ec | 5/5 | equal |   |
| lookup everything | 8 lines crc32 b389e4ab | 8 lines crc32 b389e4ab | 5/5 | equal |   |
| lookup the busiest player | 8 lines crc32 c13f665 | 8 lines crc32 c13f665 | 5/5 | equal |   |
| lookup breaks of stone | 8 lines crc32 bb3cfc2a | 8 lines crc32 bb3cfc2a | 5/5 | equal |   |
| lookup breaks except stone and deepslate | 8 lines crc32 7e1336c | 8 lines crc32 7e1336c | 5/5 | equal |   |
| lookup chat containing a word | 8 lines crc32 7070504a | 8 lines crc32 7070504a | 5/5 | equal |   |
| lookup within 20 blocks | 8 lines crc32 58c684f0 | 8 lines crc32 58c684f0 | 5/5 | equal |   |
| near 5 | 8 lines crc32 28d6ce31 | 8 lines crc32 28d6ce31 | 5/5 | equal |   |
| #count of everything | 1 lines crc32 c0963a50 | 1 lines crc32 c0963a50 | 5/5 | equal |   |
| #count of the busiest player | 1 lines crc32 e5468d1e | 1 lines crc32 e5468d1e | 5/5 | equal |   |

## Previews, rollbacks and restores

Benchmark `rollback`. The load average before the runs was 4.85 to 6.91. A whole run took 32 seconds before and 32 after.

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| preview of 20000 blocks | 196.3 ms | 203.0 ms | +3.5% | 182.0 to 255.4 | 189.5 to 249.2 | 160.5 to 426.2 | 158.6 to 367.8 | 5/5 | same |
| cancel a preview of 20000 blocks | 14.46 ms | **1.828 ms** | −87% | 14.04 to 19.92 | 1.557 to 2.001 | 8.077 to 27.94 | 1.089 to 2.816 | 5/5 | faster |
| preview again of 20000 blocks | 225.9 ms | 212.8 ms | −5.8% | 187.7 to 271.3 | 198.3 to 229.0 | 159.0 to 523.7 | 167.0 to 596.8 | 5/5 | no clear change |
| apply a preview of 20000 blocks | 266.9 ms | 264.3 ms | −0.9% | 243.3 to 331.7 | 238.7 to 290.1 | 200.8 to 661.8 | 213.0 to 380.3 | 5/5 | same |
| undo of 20000 blocks | 273.8 ms | 250.6 ms | −8.5% | 239.3 to 333.5 | 240.3 to 312.3 | 206.9 to 555.0 | 212.2 to 559.0 | 5/5 | no clear change |
| rollback of 20000 blocks | 264.7 ms | 269.8 ms | +1.9% | 236.7 to 340.4 | 258.9 to 284.4 | 219.8 to 417.9 | 228.2 to 600.5 | 5/5 | same |
| restore of 20000 blocks | 258.2 ms | 284.2 ms | +10% | 246.3 to 323.3 | 259.6 to 320.8 | 214.4 to 426.5 | 235.8 to 508.1 | 5/5 | no clear change |
| rollback of 200 barrels (1000 withdrawals) | 33.25 ms | 33.49 ms | +0.7% | 29.22 to 34.55 | 32.11 to 35.35 | 21.14 to 88.25 | 23.66 to 63.99 | 5/5 | same |
| undo of 200 barrels (1000 withdrawals) | 32.23 ms | 32.70 ms | +1.4% | 28.20 to 35.78 | 30.24 to 33.40 | 21.33 to 73.51 | 22.47 to 58.00 | 5/5 | same |
| rollback again of 200 barrels (1000 withdrawals) | 31.41 ms | 35.34 ms | +13% | 28.56 to 37.03 | 29.85 to 39.33 | 21.10 to 93.58 | 24.65 to 152.2 | 5/5 | no clear change |
| restore of 200 barrels (1000 withdrawals) | 34.00 ms | 32.55 ms | −4.3% | 23.53 to 36.57 | 31.89 to 37.95 | 21.91 to 60.56 | 24.38 to 93.20 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| block changes sent for the previews of one cycle | 60000 | 60000 | 5/5 | equal |

## Block changes a preview sends in one tick

Benchmark `preview-ticks`. The load average before the runs was 4.19 to 7.4. A whole run took 14 seconds before and 14 after.

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| preview of 20000 blocks: most changes in one tick | 20,000 changes | **2,000 changes** | −90% | 20,000 to 20,000 | 2,000 to 2,000 | 20,000 to 20,000 | 2,000 to 2,000 | 5/5 | fewer |
| preview of 20000 blocks: longest tick | 11.74 ms | **2.326 ms** | −80% | 10.79 to 17.76 | 2.061 to 2.824 | 10.10 to 28.87 | 1.765 to 8.434 | 5/5 | faster |
| revert of 20000 blocks: most changes in one tick | 20,000 changes | **2,000 changes** | −90% | 20,000 to 20,000 | 2,000 to 2,000 | 20,000 to 20,000 | 2,000 to 2,000 | 5/5 | fewer |
| revert of 20000 blocks: longest tick | 8.372 ms | **1.812 ms** | −78% | 7.068 to 21.22 | 1.532 to 2.072 | 6.471 to 37.46 | 1.278 to 4.262 | 5/5 | faster |
| preview of 20000 blocks replacing another: most changes in one tick | 20,000 changes | **2,000 changes** | −90% | 20,000 to 20,000 | 2,000 to 2,000 | 20,000 to 20,000 | 2,000 to 2,000 | 5/5 | fewer |
| preview of 20000 blocks replacing another: longest tick | 20.33 ms | **2.144 ms** | −89% | 18.21 to 28.57 | 1.967 to 2.529 | 16.63 to 36.73 | 1.839 to 7.081 | 5/5 | faster |
| preview of 20000 blocks replacing another: changes sent | 40,000 changes | **20,000 changes** | −50% | 40,000 to 40,000 | 20,000 to 20,000 | 40,000 to 40,000 | 20,000 to 20,000 | 5/5 | fewer |
| preview of 20000 blocks replacing another: blocks the client sees wrongly afterwards | 20,000 blocks | **0 blocks** | −100.0% | 20,000 to 20,000 | 0 to 0 | 20,000 to 20,000 | 0 to 0 | 5/5 | fewer |
| preview of 20000 blocks cancelled at its reply: most changes in one tick | 20,000 changes | **2,000 changes** | −90% | 20,000 to 20,000 | 2,000 to 2,000 | 20,000 to 20,000 | 2,000 to 2,000 | 5/5 | fewer |
| preview of 20000 blocks cancelled at its reply: longest tick | 14.71 ms | **1.996 ms** | −86% | 10.86 to 21.12 | 1.957 to 2.089 | 10.12 to 24.25 | 1.695 to 2.938 | 5/5 | faster |
| preview of 20000 blocks cancelled at its reply: changes sent | 40,000 changes | **4,000 changes** | −90% | 40,000 to 40,000 | 4,000 to 4,000 | 40,000 to 40,000 | 4,000 to 4,000 | 5/5 | fewer |
| preview of 20000 blocks cancelled at its reply: blocks the client sees wrongly afterwards | 0 blocks | 0 blocks |   | 0 to 0 | 0 to 0 | 0 to 0 | 0 to 0 | 5/5 | same |

| Checked | Before | After | Runs | Result | Note |
|---|---|---|---:|---|---|
| preview of 20000 blocks: ticks that sent changes | 1 | 10 | 5/5 | changed | Spread over several ticks on purpose, at most 2,000 changes in each. |
| preview of 20000 blocks: changes sent | 20000 | 20000 | 5/5 | equal |   |
| revert of 20000 blocks: ticks that sent changes | 1 | 10 | 5/5 | changed | Spread over several ticks on purpose, at most 2,000 changes in each. |
| revert of 20000 blocks: changes sent | 20000 | 20000 | 5/5 | equal |   |
| preview of 20000 blocks replacing another: ticks that sent changes | 2 | 10 | 5/5 | changed | Spread over several ticks on purpose, at most 2,000 changes in each. |
| preview of 20000 blocks cancelled at its reply: ticks that sent changes | 2 | 2 | 5/5 | equal |   |
