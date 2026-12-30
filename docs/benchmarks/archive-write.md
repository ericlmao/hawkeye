# Writing the archive


[Back to the index](README.md)

## Writing an archive, then lookups

Benchmark `archive-write`. The load average before the runs was 2.39 to 9.28. A whole run took 39 seconds before and 44 after.

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| write 8 segments and the hot rows | 21 s | 25.50 s | +21% | 17 to 29.40 | 17.40 to 33 | 5/5 | no clear change |
| busiest block: page of 10 | 8.634 ms | 8.610 ms | −0.3% | 6.508 to 16.74 | 7.302 to 11.68 | 5/5 | same |
| busiest block: oldest 1000 | 20.14 ms | 21.14 ms | +4.9% | 14.92 to 40.72 | 17.79 to 24.20 | 5/5 | same |
| busiest block: count of 16 segments | 15.29 ms | 18.55 ms | +21% | 12.96 to 33.68 | 15.61 to 31.53 | 5/5 | no clear change |
| busiest block: exact count | 16.09 ms | 18.65 ms | +16% | 12.94 to 41.91 | 16.02 to 20.51 | 5/5 | no clear change |
| radius 5 at the busiest block: page of 10 | 7.421 ms | 7.758 ms | +4.5% | 5.170 to 13.83 | 5.469 to 8.824 | 5/5 | same |
| radius 5 at the busiest block: oldest 1000 | 22.27 ms | 20.95 ms | −5.9% | 15.57 to 45.36 | 15.95 to 26.14 | 5/5 | no clear change |
| radius 5 at the busiest block: count of 16 segments | 18.66 ms | 18.11 ms | −2.9% | 13.67 to 38.52 | 13.67 to 26.41 | 5/5 | same |
| radius 5 at the busiest block: exact count | 15.72 ms | 15.56 ms | −1.0% | 13.24 to 31.65 | 12.36 to 20.68 | 5/5 | same |
| radius 40 at the busiest block: page of 10 | 8.856 ms | 7.299 ms | −18% | 6.176 to 13.02 | 6.553 to 11.23 | 5/5 | no clear change |
| radius 40 at the busiest block: oldest 1000 | 25.49 ms | 29.53 ms | +16% | 21.04 to 44.93 | 23.60 to 32.18 | 5/5 | no clear change |
| radius 40 at the busiest block: count of 16 segments | 16.53 ms | 17.40 ms | +5.3% | 13.97 to 44.87 | 15.65 to 21.13 | 5/5 | no clear change |
| radius 40 at the busiest block: exact count | 18.90 ms | 17.25 ms | −8.7% | 13.30 to 45.38 | 14.81 to 19.76 | 5/5 | no clear change |
| busiest player: page of 10 | 9.814 ms | 7.990 ms | −19% | 7.086 to 18.65 | 7.034 to 9.795 | 5/5 | no clear change |
| busiest player: oldest 1000 | 11.45 ms | 9.548 ms | −17% | 7.789 to 18.11 | 7.931 to 12.78 | 5/5 | no clear change |
| busiest player: count of 16 segments | 18.12 ms | 18.21 ms | +0.5% | 15.19 to 41.77 | 15.36 to 20.44 | 5/5 | same |
| busiest player: exact count | 17.99 ms | 16.05 ms | −11% | 14.91 to 42.03 | 15.00 to 20.76 | 5/5 | no clear change |
| block breaks: page of 10 | 0.341 ms | 0.361 ms | +5.9% | 0.316 to 0.530 | 0.289 to 0.428 | 5/5 | no clear change |
| block breaks: oldest 1000 | 29.73 ms | 27.04 ms | −9.0% | 24.65 to 34.09 | 25.32 to 40.41 | 5/5 | no clear change |
| block breaks: count of 16 segments | 118.9 ms | 128.8 ms | +8.3% | 104.6 to 199.3 | 105.7 to 150.7 | 5/5 | no clear change |
| block breaks: exact count | 116.5 ms | 121.7 ms | +4.5% | 105.2 to 196.6 | 106.4 to 206.2 | 5/5 | same |
| everything: page of 10 | 0.310 ms | 0.356 ms | +15% | 0.281 to 0.430 | 0.274 to 0.396 | 5/5 | no clear change |
| everything: oldest 1000 | 38.44 ms | 34.38 ms | −11% | 26.02 to 42.20 | 27.83 to 40.66 | 5/5 | no clear change |
| everything: count of 16 segments | 114.8 ms | **8.392 ms** | −93% | 103.3 to 205.2 | 6.625 to 12.61 | 5/5 | faster |
| everything: exact count | 104.2 ms | **8.797 ms** | −92% | 91.31 to 181.1 | 6.114 to 12.38 | 5/5 | faster |
| name search: page of 10 | 130.6 ms | 168.9 ms | +29% | 122.5 to 180.4 | 140.6 to 229.0 | 5/5 | no clear change |
| name search: oldest 1000 | 137.7 ms | 162.9 ms | +18% | 124.0 to 177.8 | 134.5 to 199.3 | 5/5 | no clear change |
| name search: count of 16 segments | 134.1 ms | 165.9 ms | +24% | 126.5 to 191.5 | 129.7 to 197.0 | 5/5 | no clear change |
| name search: exact count | 173.8 ms | 162.2 ms | −6.7% | 120.5 to 203.3 | 127.0 to 222.7 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest hawkeye_segment | 8 rows a57fe25370cc899e6fb1fcbcce3cda807fcbed695697a403c81ba12c4a4ca009 | 8 rows a57fe25370cc899e6fb1fcbcce3cda807fcbed695697a403c81ba12c4a4ca009 | 5/5 | equal |
| digest hawkeye_segment_flag | 0 rows e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855 | 0 rows e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855 | 5/5 | equal |
| digest hawkeye_region_segment | 606 rows 0e14e69605cd4f7f90a52397e7b16416c097b7531993d7dc343253de6c4a524f | 606 rows 0e14e69605cd4f7f90a52397e7b16416c097b7531993d7dc343253de6c4a524f | 5/5 | equal |
| digest hawkeye_block_segment | 0 rows e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855 | 0 rows e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855 | 5/5 | equal |
| digest hawkeye_actor_segment | 3349 rows b42c530eb9fb27840af0715ec9fa7677a034b18a0f7db855c1215c765512edf9 | 3349 rows b42c530eb9fb27840af0715ec9fa7677a034b18a0f7db855c1215c765512edf9 | 5/5 | equal |
| digest hawkeye_text_segment | 0 rows e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855 | 0 rows e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855 | 5/5 | equal |
| digest hawkeye_segment_index | 2 rows c8402c3c108b34e7834f1ade2612e71741d8e2492d35ac00134112eb25c292d5 | 2 rows c8402c3c108b34e7834f1ade2612e71741d8e2492d35ac00134112eb25c292d5 | 5/5 | equal |
| digest hawkeye_event | 100000 rows c67671604a7eb1394fc436e94edc5ece1d939c3c9c55691814d88d897a122291 | 100000 rows c67671604a7eb1394fc436e94edc5ece1d939c3c9c55691814d88d897a122291 | 5/5 | equal |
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
