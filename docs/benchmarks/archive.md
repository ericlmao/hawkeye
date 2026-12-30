# Reading the archive


[Back to the index](README.md)

- [Encoding and decoding a segment](#encoding-and-decoding-a-segment)
- [Lookups in the archive](#lookups-in-the-archive)
- [Planning a rollback](#planning-a-rollback)
- [Packing generated segments again](#packing-generated-segments-again)

## Encoding and decoding a segment

Benchmark `segment-codec`. The load average before the runs was 3.01 to 8.09. A whole run took 46 seconds before and 36 after.

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| number 262144 events | 65.79 ms | 50.16 ms | −24% | 42.58 to 77.86 | 48.13 to 79.97 | 5/5 | no clear change |
| encode 262144 rows, frames stored | 348.0 ms | 353.6 ms | +1.6% | 280.2 to 539.9 | 251.3 to 444.5 | 5/5 | same |
| encode 262144 rows on three nodes, frames stored | 344.3 ms | 329.4 ms | −4.3% | 299.0 to 538.1 | 271.8 to 515.3 | 5/5 | same |
| encode 262144 rows, zstd | 2,855 ms | 2,415 ms | −15% | 2,349 to 4,026 | 1,862 to 4,024 | 5/5 | no clear change |
| decode shared frames | 3.716 ms | 2.843 ms | −23% | 2.904 to 4.566 | 2.790 to 4.169 | 5/5 | no clear change |
| decode shared frames, three nodes | 6.777 ms | 5.465 ms | −19% | 5.598 to 7.937 | 4.643 to 8.204 | 5/5 | no clear change |
| decode every row | 198.4 ms | 189.8 ms | −4.3% | 173.9 to 221.3 | 119.9 to 277.8 | 5/5 | same |
| match and count: busiest block | 3.150 ms | 3.087 ms | −2.0% | 3.042 to 10.36 | 2.111 to 7.545 | 5/5 | same |
| match and build rows: busiest block | 2.623 ms | 2.374 ms | −9.5% | 2.388 to 4.432 | 2.119 to 4.432 | 5/5 | no clear change |
| match and count: chunks around the busiest block | 1.571 ms | 1.378 ms | −12% | 1.240 to 1.777 | 1.212 to 2.032 | 5/5 | no clear change |
| match and build rows: chunks around the busiest block | 3.117 ms | 2.567 ms | −18% | 2.530 to 3.508 | 2.542 to 3.883 | 5/5 | no clear change |
| match and count: busiest actor | 8.541 ms | 7.944 ms | −7.0% | 7.846 to 10.17 | 6.171 to 16.31 | 5/5 | no clear change |
| match and build rows: busiest actor | 20.18 ms | 17.64 ms | −13% | 18.08 to 30.99 | 16.26 to 23.74 | 5/5 | no clear change |
| match and count: block breaks | 9.151 ms | 7.320 ms | −20% | 7.579 to 10.35 | 6.845 to 11.68 | 5/5 | no clear change |
| match and build rows: block breaks | 32.55 ms | 24.02 ms | −26% | 24.71 to 51.81 | 23.13 to 40.36 | 5/5 | no clear change |
| match and count: everything | 7.983 ms | 7.620 ms | −4.5% | 7.952 to 11.48 | 6.660 to 11.78 | 5/5 | same |
| match and build rows: everything | 53.08 ms | 48.78 ms | −8.1% | 35.02 to 62.19 | 40.50 to 68.65 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest stored frames | 13691+10148928 bytes f321fc5bc3938580d399fbbfe7a3264e6ac12d916a2cc8adfffb9d5c90d38265 | 13691+10148928 bytes f321fc5bc3938580d399fbbfe7a3264e6ac12d916a2cc8adfffb9d5c90d38265 | 5/5 | equal |
| digest stored frames, three nodes | 13698+10673210 bytes 36bd1cfe6f666d1182c4ca2bec0ba714673758fda3a0dd7891fecda863e660da | 13698+10673210 bytes 36bd1cfe6f666d1182c4ca2bec0ba714673758fda3a0dd7891fecda863e660da | 5/5 | equal |
| digest zstd | 13685+7340376 bytes 7736733bcbb8737cb99bbca089d57953c83cdd9b5f6d714b64511461cc916d0d | 13685+7340376 bytes 7736733bcbb8737cb99bbca089d57953c83cdd9b5f6d714b64511461cc916d0d | 5/5 | equal |
| digest zstd, three nodes | 13691+7481253 bytes 824b5932943735dc573e0f7d629519a045825e03c96c9d1d2bb68c5e843f0b4c | 13691+7481253 bytes 824b5932943735dc573e0f7d629519a045825e03c96c9d1d2bb68c5e843f0b4c | 5/5 | equal |
| digest numbered stamps | 1d9e89b58701920a099715b4d8d4da0bd4cc46fa4bebf869ca188e3cc437031e | 1d9e89b58701920a099715b4d8d4da0bd4cc46fa4bebf869ca188e3cc437031e | 5/5 | equal |
| number 262144 events | result=4718592 | result=4718592 | 5/5 | equal |
| encode 262144 rows, frames stored | result=121787136 | result=121787136 | 5/5 | equal |
| encode 262144 rows on three nodes, frames stored | result=128078520 | result=128078520 | 5/5 | equal |
| encode 262144 rows, zstd | result=29361504 | result=29361504 | 5/5 | equal |
| decode shared frames | result=6815744 | result=6815744 | 5/5 | equal |
| decode shared frames, three nodes | result=6815744 | result=6815744 | 5/5 | equal |
| decode every row | result=2883584 | result=2883584 | 5/5 | equal |
| match and count: busiest block | result=270 | result=270 | 5/5 | equal |
| match and build rows: busiest block | result=270 | result=270 | 5/5 | equal |
| match and count: chunks around the busiest block | result=4428 | result=4428 | 5/5 | equal |
| match and build rows: chunks around the busiest block | result=4428 | result=4428 | 5/5 | equal |
| match and count: busiest actor | result=333126 | result=333126 | 5/5 | equal |
| match and build rows: busiest actor | result=333126 | result=333126 | 5/5 | equal |
| match and count: block breaks | result=1395414 | result=1395414 | 5/5 | equal |
| match and build rows: block breaks | result=1395414 | result=1395414 | 5/5 | equal |
| match and count: everything | result=4718592 | result=4718592 | 5/5 | equal |
| match and build rows: everything | result=4718592 | result=4718592 | 5/5 | equal |

## Lookups in the archive

Benchmark `archive-read`. The load average before the runs was 3.2 to 10.09. A whole run took 19 seconds before and 18 after.

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| busiest block: page of 10 | 8.209 ms | 8.837 ms | +7.7% | 8.138 to 8.952 | 7.888 to 10.46 | 5/5 | no clear change |
| busiest block: oldest 1000 | 18.90 ms | 19.50 ms | +3.2% | 17.08 to 21.62 | 18.20 to 21.35 | 5/5 | same |
| busiest block: count of 16 segments | 14.42 ms | 14.25 ms | −1.1% | 13.74 to 15.43 | 12.89 to 17.51 | 5/5 | same |
| busiest block: exact count | 14.05 ms | 14.56 ms | +3.6% | 13.35 to 15.72 | 12.78 to 17.70 | 5/5 | same |
| radius 5 at the busiest block: page of 10 | 6.307 ms | 5.923 ms | −6.1% | 5.384 to 7.574 | 5.245 to 8.147 | 5/5 | no clear change |
| radius 5 at the busiest block: oldest 1000 | 17.69 ms | 15.18 ms | −14% | 14.59 to 21.27 | 14.85 to 19.43 | 5/5 | no clear change |
| radius 5 at the busiest block: count of 16 segments | 14.03 ms | 14.78 ms | +5.4% | 12.30 to 18.26 | 12.64 to 16.05 | 5/5 | no clear change |
| radius 5 at the busiest block: exact count | 15.17 ms | 16.96 ms | +12% | 14.64 to 24.91 | 15.20 to 18.03 | 5/5 | no clear change |
| radius 40 at the busiest block: page of 10 | 7.124 ms | 7.446 ms | +4.5% | 6.460 to 9.751 | 6.608 to 8.812 | 5/5 | same |
| radius 40 at the busiest block: oldest 1000 | 22.67 ms | 24.93 ms | +10.0% | 21.73 to 30.66 | 21.29 to 28.59 | 5/5 | no clear change |
| radius 40 at the busiest block: count of 16 segments | 14.13 ms | 15.40 ms | +9.0% | 13.21 to 18.89 | 14.28 to 15.99 | 5/5 | no clear change |
| radius 40 at the busiest block: exact count | 13.88 ms | 15.54 ms | +12% | 13.21 to 19.51 | 13.38 to 16.29 | 5/5 | no clear change |
| busiest player: page of 10 | 8.250 ms | 8.254 ms | 0% | 8.010 to 10.40 | 7.688 to 9.709 | 5/5 | same |
| busiest player: oldest 1000 | 8.172 ms | 9.368 ms | +15% | 7.719 to 11.73 | 7.811 to 10.16 | 5/5 | no clear change |
| busiest player: count of 16 segments | 16.86 ms | 18.21 ms | +8.0% | 16.11 to 24.16 | 16.08 to 19.92 | 5/5 | no clear change |
| busiest player: exact count | 15.90 ms | 16.57 ms | +4.3% | 14.67 to 20.86 | 14.54 to 18.81 | 5/5 | same |
| block breaks: page of 10 | 0.458 ms | 0.408 ms | −11% | 0.353 to 0.691 | 0.309 to 0.531 | 5/5 | no clear change |
| block breaks: oldest 1000 | 31.41 ms | 27.87 ms | −11% | 25.74 to 41.82 | 25.89 to 36.65 | 5/5 | no clear change |
| block breaks: count of 16 segments | 132.5 ms | 133.7 ms | +0.9% | 105.8 to 136.5 | 104.4 to 141.3 | 5/5 | same |
| block breaks: exact count | 119.9 ms | 116.3 ms | −3.0% | 104.6 to 133.8 | 104.2 to 151.5 | 5/5 | same |
| everything: page of 10 | 0.453 ms | 0.388 ms | −14% | 0.412 to 0.462 | 0.281 to 0.529 | 5/5 | no clear change |
| everything: oldest 1000 | 31.42 ms | 30.58 ms | −2.7% | 26.23 to 39.19 | 26.11 to 39.20 | 5/5 | same |
| everything: count of 16 segments | 114.8 ms | **7.703 ms** | −93% | 91.94 to 121.9 | 5.759 to 8.861 | 5/5 | faster |
| everything: exact count | 101.5 ms | **6.981 ms** | −93% | 90.63 to 123.0 | 5.956 to 12.48 | 5/5 | faster |
| name search: page of 10 | 144.5 ms | 159.0 ms | +10% | 122.9 to 187.8 | 131.3 to 192.1 | 5/5 | no clear change |
| name search: oldest 1000 | 170.4 ms | 180.5 ms | +5.9% | 120.0 to 192.0 | 123.6 to 216.0 | 5/5 | no clear change |
| name search: count of 16 segments | 161.7 ms | 170.6 ms | +5.5% | 120.3 to 209.2 | 126.7 to 204.4 | 5/5 | no clear change |
| name search: exact count | 144.5 ms | 178.8 ms | +24% | 123.0 to 178.1 | 125.5 to 216.7 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| busiest block: rows | page 10, deep page 32, exact count 32, ids fa6fa37638e66361 / 5203cdfbf2b209e9 | page 10, deep page 32, exact count 32, ids fa6fa37638e66361 / 5203cdfbf2b209e9 | 5/5 | equal |
| busiest block: page of 10 | result=170 | result=170 | 5/5 | equal |
| busiest block: oldest 1000 | result=320 | result=320 | 5/5 | equal |
| busiest block: count of 16 segments | result=320 | result=320 | 5/5 | equal |
| busiest block: exact count | result=256 | result=256 | 5/5 | equal |
| radius 5 at the busiest block: rows | page 10, deep page 296, exact count 296, ids 39cb2e95940599d3 / 6d250273fd3124ee | page 10, deep page 296, exact count 296, ids 39cb2e95940599d3 / 6d250273fd3124ee | 5/5 | equal |
| radius 5 at the busiest block: page of 10 | result=170 | result=170 | 5/5 | equal |
| radius 5 at the busiest block: oldest 1000 | result=2960 | result=2960 | 5/5 | equal |
| radius 5 at the busiest block: count of 16 segments | result=2960 | result=2960 | 5/5 | equal |
| radius 5 at the busiest block: exact count | result=2368 | result=2368 | 5/5 | equal |
| radius 40 at the busiest block: rows | page 10, deep page 1000, exact count 1365, ids 7f36ac4aacc3cdf8 / 76bdec88854215f | page 10, deep page 1000, exact count 1365, ids 7f36ac4aacc3cdf8 / 76bdec88854215f | 5/5 | equal |
| radius 40 at the busiest block: page of 10 | result=170 | result=170 | 5/5 | equal |
| radius 40 at the busiest block: oldest 1000 | result=10000 | result=10000 | 5/5 | equal |
| radius 40 at the busiest block: count of 16 segments | result=13650 | result=13650 | 5/5 | equal |
| radius 40 at the busiest block: exact count | result=10920 | result=10920 | 5/5 | equal |
| busiest player: rows | page 10, deep page 1000, exact count 4218, ids 74ad3aa0117c0e4 / a50c6f8f2fed86a8 | page 10, deep page 1000, exact count 4218, ids 74ad3aa0117c0e4 / a50c6f8f2fed86a8 | 5/5 | equal |
| busiest player: page of 10 | result=170 | result=170 | 5/5 | equal |
| busiest player: oldest 1000 | result=10000 | result=10000 | 5/5 | equal |
| busiest player: count of 16 segments | result=42180 | result=42180 | 5/5 | equal |
| busiest player: exact count | result=33744 | result=33744 | 5/5 | equal |
| block breaks: rows | page 10, deep page 1000, exact count 653701, ids 60332a3644f35dca / cedd0d7b0a8d6f1a | page 10, deep page 1000, exact count 653701, ids 60332a3644f35dca / cedd0d7b0a8d6f1a | 5/5 | equal |
| block breaks: page of 10 | result=170 | result=170 | 5/5 | equal |
| block breaks: oldest 1000 | result=10000 | result=10000 | 5/5 | equal |
| block breaks: count of 16 segments | result=6537010 | result=6537010 | 5/5 | equal |
| block breaks: exact count | result=5229608 | result=5229608 | 5/5 | equal |
| everything: rows | page 10, deep page 1000, exact count 2197152, ids 5f755af6464d878c / 41e93547202c54cb | page 10, deep page 1000, exact count 2197152, ids 5f755af6464d878c / 41e93547202c54cb | 5/5 | equal |
| everything: page of 10 | result=170 | result=170 | 5/5 | equal |
| everything: oldest 1000 | result=10000 | result=10000 | 5/5 | equal |
| everything: count of 16 segments | result=21971520 | result=21971520 | 5/5 | equal |
| everything: exact count | result=17577216 | result=17577216 | 5/5 | equal |
| name search: rows | page 0, deep page 0, exact count 0, ids 1 / 1 | page 0, deep page 0, exact count 0, ids 1 / 1 | 5/5 | equal |
| name search: page of 10 | result=0 | result=0 | 5/5 | equal |
| name search: oldest 1000 | result=0 | result=0 | 5/5 | equal |
| name search: count of 16 segments | result=0 | result=0 | 5/5 | equal |
| name search: exact count | result=0 | result=0 | 5/5 | equal |

## Planning a rollback

Benchmark `rollback-plan`. The load average before the runs was 3.06 to 10.54. A whole run took 19 seconds before and 18 after.

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| plan: busiest player | 161.7 ms | 146.0 ms | −9.7% | 86.86 to 252.2 | 81.39 to 225.5 | 5/5 | no clear change |
| plan: radius 40 at the busiest block | 63.19 ms | 52.82 ms | −16% | 33.81 to 85.52 | 34.91 to 68.95 | 5/5 | no clear change |
| plan: two hours of the world | 1,432 ms | 964.9 ms | −33% | 804.4 to 1,510 | 770.1 to 1,220 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| plan: busiest player | 3358 events, 2598 blocks, ids e25235f98260350e | 3358 events, 2598 blocks, ids e25235f98260350e | 5/5 | equal |
| plan: busiest player | result=20148 | result=20148 | 5/5 | equal |
| plan: radius 40 at the busiest block | 898 events, 451 blocks, ids 20835c7c14d1ca64 | 898 events, 451 blocks, ids 20835c7c14d1ca64 | 5/5 | equal |
| plan: radius 40 at the busiest block | result=5388 | result=5388 | 5/5 | equal |
| plan: two hours of the world | 111658 events, 87642 blocks, ids 10fdb2061ec3fb98 | 111658 events, 87642 blocks, ids 10fdb2061ec3fb98 | 5/5 | equal |
| plan: two hours of the world | result=669948 | result=669948 | 5/5 | equal |

## Packing generated segments again

Benchmark `segment-repack`. The load average before the runs was 2.41 to 10.28. A whole run took 43 seconds before and 44 after.

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| kept bytes: header | 112,932 B | 112,932 B | 0% | 112,932 to 112,932 | 112,932 to 112,932 | 5/5 | same |
| kept bytes: time frame | 2,670,665 B | 2,670,665 B | 0% | 2,670,665 to 2,670,665 | 2,670,665 to 2,670,665 | 5/5 | same |
| kept bytes: node frame | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| kept bytes: rank frame | 213 B | 213 B | 0% | 213 to 213 | 213 to 213 | 5/5 | same |
| kept bytes: palette frame | 18,664 B | 18,664 B | 0% | 18,664 to 18,664 | 18,664 to 18,664 | 5/5 | same |
| kept bytes: unit scalars | 7,297,938 B | 7,297,938 B | 0% | 7,297,938 to 7,297,938 | 7,297,938 to 7,297,938 | 5/5 | same |
| kept bytes: unit payloads | 47,834,441 B | 47,834,441 B | 0% | 47,834,441 to 47,834,441 | 47,834,441 to 47,834,441 | 5/5 | same |
| kept bytes: body | 57,821,921 B | 57,821,921 B | 0% | 57,821,921 to 57,821,921 | 57,821,921 to 57,821,921 | 5/5 | same |
| kept bytes: total | 57,934,853 B | 57,934,853 B | 0% | 57,934,853 to 57,934,853 | 57,934,853 to 57,934,853 | 5/5 | same |
| kept ms: encode (one thread, zstd) | 23,258 ms | 25,151 ms | +8.1% | 16,257 to 25,562 | 16,000 to 27,269 | 5/5 | no clear change |
| kept ms: decode shared frames | 32.85 ms | 32.87 ms | +0.1% | 28.29 to 44.09 | 27.13 to 36.06 | 5/5 | same |
| kept ms: decode every row | 1,356 ms | 1,271 ms | −6.2% | 1,046 to 1,475 | 1,045 to 1,519 | 5/5 | no clear change |
| kept ms: match and count busiest block | 25.05 ms | 23.39 ms | −6.6% | 21.82 to 25.48 | 20.04 to 28.13 | 5/5 | no clear change |
| kept ms: match and count chunks around it | 16.63 ms | 17.13 ms | +3.0% | 14.92 to 25.29 | 13.26 to 17.91 | 5/5 | same |
| kept ms: match and count busiest actor | 67.20 ms | 70.28 ms | +4.6% | 58.52 to 74.48 | 55.06 to 85.58 | 5/5 | same |
| kept ms: match and count commonest action | 75.03 ms | 81.07 ms | +8.1% | 68.42 to 86.77 | 66.96 to 95.84 | 5/5 | no clear change |
| kept ms: match and count busiest actor and action | 69.43 ms | 65.40 ms | −5.8% | 56.87 to 83.50 | 55.97 to 76.68 | 5/5 | no clear change |
| kept ms: match and count rolled back | 63.57 ms | 64.81 ms | +2.0% | 51.65 to 85.45 | 53.15 to 71.89 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| kept events | 2097152 | 2097152 | 5/5 | equal |
