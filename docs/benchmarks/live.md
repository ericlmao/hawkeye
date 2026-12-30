# Checks on real servers

[Back to the index](README.md)

Every number here is counted again from the logs, job tables and databases the servers left. Each line names the revisions it was measured with, because these checks were made while the work went on. A result is only called better or worse when every run of one build is beyond every run of the other.

Which build a server ran is told by the checksum of its plugin jar. The runs of one heading belong together. Those of different headings ran at other times, on a host that did other work too, so their times cannot be compared with each other.

## Against the build before

### Network jobs with Redis, Paper 1.21.1

Revisions 28f74bb to a33c3ba4. Ended 2026-12-29, 10:54 to 19:02.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| rollback on the server that asked | 50 ms (50 to 99) | 53 ms (41 to 340) | +6.0% | 3/5 | no clear change |
| restore on the server that asked | 50 ms (49 to 50) | 53 ms (49 to 156) | +6.0% | 3/5 | no clear change |
| rollback on the other server | 14,261 ms (1,711 to 14,573) | 37 ms (24 to 370) | −99.7% | 3/5 | better |
| restore on the other server | 7,310 ms (6,413 to 14,762) | 80 ms (39 to 140) | −99% | 3/5 | better |
| jobs that finished before | 12 of 12 |   |   | 12 | all |
| jobs that finished after, with one more pair after the subscribers were cut off |   | 24 of 24 |   | 24 | all |
| blocks looked at on both servers after |   | 26 of 26 as expected |   | 26 | all |

### Network jobs with Redis, Paper 26.4.1

Revisions 28f74bb to a33c3ba4. Ended 2026-12-29, 10:57 to 19:06.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| rollback on the server that asked | 52 ms (50 to 148) | 52 ms (51 to 129) | 0% | 3/5 | same |
| restore on the server that asked | 51 ms (50 to 89) | 52 ms (49 to 52) | +2.0% | 3/5 | same |
| rollback on the other server | 29 ms (29 to 125) | 68 ms (67 to 139) | +134% | 3/5 | no clear change |
| restore on the other server | 30 ms (29 to 32) | 68 ms (67 to 69) | +127% | 3/5 | worse |
| jobs that finished before | 12 of 12 |   |   | 12 | all |
| jobs that finished after, with one more pair after the subscribers were cut off |   | 24 of 24 |   | 24 | all |
| blocks looked at on both servers after |   | 26 of 26 as expected |   | 26 | all |

### Redis at startup

Revisions 28f74bb to a33c3ba4. Ended 2026-12-29, 10:54 to 19:21.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| Paper versions that connect | 7 of 16 | 16 of 16 |   | 16/16 | all |
| versions that did not connect | 1.21.1, 1.21.3, 1.21.4, 1.21.5, 1.21.6, 1.21.7, 1.21.8, 1.21.9, 1.21.10 | none |   |   |   |

### CoreProtect import, SQLite, Paper 1.21.1

Revisions 28f74bb to cc6ddb24. Ended 2026-12-29, 18:07 to 18:30.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| items, events imported | 19 | 19 |   | 1/1 | equal |
| items, imported again by a second run | 0 | 0 |   | 1/1 | none twice |
| items, stored segments and flags | 1 segment(s) | 1 segment(s) |   | 1/1 | equal in every byte |
| blocks and entities, events imported | 102 | 102 |   | 1/1 | equal |
| blocks and entities, imported again by a second run | 0 | 0 |   | 1/1 | none twice |
| blocks and entities, stored segments and flags | 1 segment(s) | 1 segment(s) |   | 1/1 | equal in every byte |

### CoreProtect import, DuckDB, Paper 26.3

Revisions 28f74bb to cc6ddb24. Ended 2026-12-29, 18:07 to 18:30.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| items, events imported | 19 | 19 |   | 1/1 | equal |
| items, imported again by a second run | 0 | 0 |   | 1/1 | none twice |
| items, stored segments and flags | 1 segment(s) | 1 segment(s) |   | 1/1 | equal in every byte |
| blocks and entities, events imported | 95 | 95 |   | 1/1 | equal |
| blocks and entities, imported again by a second run | 0 | 0 |   | 1/1 | none twice |
| blocks and entities, stored segments and flags | 1 segment(s) | 1 segment(s) |   | 1/1 | equal in every byte |

### Rollback of generated events, Paper 26.4.1, a server just started

Revisions 28f74bb to 17681313. Ended 2026-12-29, 20:08 to 20:36.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| events made up on each server for it | 20,000 | 20,000 |   | 5/5 | equal |
| rollback, whole time | 11,628 ms (10,526 to 22,045) | 14,915 ms (13,514 to 19,974) | +28% | 5/5 | no clear change |
| rollback, 95th percentile of the last 100 ticks | 99.10 ms (80.50 to 217.3) | 31.80 ms (21 to 35.70) | −68% | 5/5 | better |
| rollback, 99th percentile of the last 100 ticks | 181.2 ms (111.8 to 421.5) | 53.10 ms (38.80 to 107.4) | −71% | 5/5 | better |
| rollback, what it changed | 11,599 events, 10,388 blocks, 0 item changes, 533 entities, 1,861 not applied | 11,599 events, 10,388 blocks, 0 item changes, 533 entities, 1,861 not applied |   | 5/5 | equal in every run |
| undo of it, whole time | 8,354 ms (8,253 to 8,503) | 8,404 ms (8,354 to 8,656) | +0.6% | 5/5 | same |
| undo of it, 95th percentile of the last 100 ticks | 20.10 ms (16.70 to 28.70) | 12.50 ms (8.700 to 15.50) | −38% | 5/5 | better |
| undo of it, 99th percentile of the last 100 ticks | 35.40 ms (29.60 to 67.20) | 20.20 ms (13.60 to 31) | −43% | 5/5 | no clear change |
| undo of it, what it changed | 11,025 events, 10,388 blocks, 3 item changes, 0 entities, 0 not applied | 11,025 events, 10,388 blocks, 3 item changes, 0 entities, 0 not applied |   | 5/5 | equal in every run |
| events still marked as rolled back after the undo | 574 | 574 |   | 5/5 | the same events in every run |

### Rollback of generated events, Paper 26.4.1, chunks generated before

Revisions 28f74bb to 17681313. Ended 2026-12-29, 20:11 to 20:39.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| events made up on each server for it | 20,000 | 20,000 |   | 5/5 | equal |
| rollback, whole time | 9,682 ms (9,120 to 9,975) | 10,716 ms (9,963 to 11,510) | +11% | 5/5 | no clear change |
| rollback, 95th percentile of the last 100 ticks | 86.90 ms (53.50 to 89) | 59.60 ms (55.30 to 73.80) | −31% | 5/5 | no clear change |
| rollback, 99th percentile of the last 100 ticks | 135.2 ms (74.20 to 194.6) | 104.1 ms (90.10 to 257.6) | −23% | 5/5 | no clear change |
| rollback, what it changed | 11,599 events, 10,388 blocks, 0 item changes, 533 entities, 1,861 not applied | 11,599 events, 10,388 blocks, 0 item changes, 533 entities, 1,861 not applied |   | 5/5 | equal in every run |
| undo of it, whole time | 8,293 ms (8,242 to 8,689) | 8,545 ms (8,393 to 8,752) | +3.0% | 5/5 | same |
| undo of it, 95th percentile of the last 100 ticks | 24.70 ms (15.30 to 43.20) | 23.50 ms (17.10 to 42.40) | −4.9% | 5/5 | same |
| undo of it, 99th percentile of the last 100 ticks | 33.50 ms (24.30 to 58.40) | 36.80 ms (32.20 to 161) | +9.9% | 5/5 | no clear change |
| undo of it, what it changed | 11,025 events, 10,388 blocks, 3 item changes, 0 entities, 0 not applied | 11,025 events, 10,388 blocks, 3 item changes, 0 entities, 0 not applied |   | 5/5 | equal in every run |
| events still marked as rolled back after the undo | 574 | 574 |   | 5/5 | the same events in every run |

### Rollback with unloaded chunks, Folia 26.3, in pairs, 4 region threads

Revisions 28f74bb to 5ebb4601 and 9b732657. Ended 2026-12-29, 15:11 to 15:21.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| whole time | 5,066 ms (4,886 to 7,972) | 6,527 ms (5,390 to 7,871) | +29% | 7/7 | no clear change, 1 of 7 pairs faster |
| ticks a second of the slowest region right after | 18.18 TPS (15.22 to 18.32) | 19.19 TPS (18.54 to 19.46) | +5.6% | 7/7 | better |
| rollback, what it changed | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied |   | 7/7 | equal in every run |

### Rollback with unloaded chunks, Folia 26.3, in pairs, 64 region threads

Revisions 28f74bb to 4ae8d15. Ended 2026-12-29, 16:08 to 16:20.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| whole time | 4,209 ms (3,495 to 7,236) | 5,043 ms (3,986 to 9,272) | +20% | 7/7 | no clear change, 2 of 7 pairs faster |
| ticks a second of the slowest region right after | 15.31 TPS (11.83 to 15.95) | 17.26 TPS (15.08 to 18.56) | +13% | 7/7 | no clear change |
| rollback, what it changed | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied |   | 7/7 | equal in every run |

### Rollback with unloaded chunks, Folia 26.3, in pairs, 4 region threads, measured again later

Revisions 28f74bb to 146e2d2b. Ended 2026-12-30, 00:11 to 00:22.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| whole time | 7,144 ms (5,356 to 8,922) | 7,144 ms (5,775 to 9,966) | 0% | 7/7 | same, 3 of 7 pairs faster |
| ticks a second of the slowest region right after | 15.75 TPS (13.16 to 17.71) | 18.94 TPS (17.74 to 19.26) | +20% | 7/7 | better |
| rollback, what it changed | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied |   | 7/7 | equal in every run |

### Reload on Folia 1.21.4

Revisions 146e2d2b. Ended 2026-12-29 at 23:50.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| reloads that were done, and refused for a wrong file |   | 2 and 0 |   |   | as expected |

### Reload on Folia 26.3

Revisions 146e2d2b. Ended 2026-12-29 at 23:51.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| reloads that were done, and refused for a wrong file |   | 2 and 0 |   |   | as expected |

### Reload over RCON on Paper 26.4.1

Revisions 146e2d2b. Ended 2026-12-29 at 23:48.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| reloads that were done, and refused for a wrong file |   | 3 and 1 |   |   | as expected |

## Earlier builds against the build before

These were steps on the way. Later builds changed what they show, so they are not results of the final one.

### Rollback of generated events, Paper 26.4.1, a server just started

Revisions 28f74bb to 8b18948. Ended 2026-12-29, 05:08 to 06:39.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| events made up on each server for it | 20,000 | 20,000 |   | 3/3 | equal |
| rollback, whole time | 18,412 ms (17,066 to 20,070) | 15,720 ms (14,612 to 19,472) | −15% | 3/3 | no clear change |
| rollback, 95th percentile of the last 100 ticks | 140.6 ms (135.2 to 167) | 30.10 ms (26 to 37.30) | −79% | 3/3 | better |
| rollback, 99th percentile of the last 100 ticks | 221.8 ms (171.7 to 695) | 43.50 ms (40.20 to 186.9) | −80% | 3/3 | no clear change |
| rollback, what it changed | 11,599 events, 10,388 blocks, 0 item changes, 533 entities, 1,861 not applied | 11,599 events, 10,388 blocks, 0 item changes, 533 entities, 1,861 not applied |   | 3/3 | equal in every run |
| undo of it, whole time | 8,457 ms (8,453 to 8,577) | 8,754 ms (8,554 to 9,102) | +3.5% | 3/3 | same |
| undo of it, 95th percentile of the last 100 ticks | 55.80 ms (19 to 87.40) | 15.60 ms (13.70 to 20.60) | −72% | 3/3 | no clear change |
| undo of it, 99th percentile of the last 100 ticks | 90.40 ms (46.80 to 131.4) | 24.50 ms (21.20 to 112) | −73% | 3/3 | no clear change |
| undo of it, what it changed | 11,025 events, 10,388 blocks, 3 item changes, 0 entities, 0 not applied | 11,025 events, 10,388 blocks, 3 item changes, 0 entities, 0 not applied |   | 3/3 | equal in every run |
| events still marked as rolled back after the undo | 574 | 574 |   | 3/3 | the same events in every run |

### Rollback of generated events, Paper 26.4.1, chunks generated before

Revisions 28f74bb to 8b18948. Ended 2026-12-29, 05:10 to 06:41.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| events made up on each server for it | 20,000 | 20,000 |   | 3/3 | equal |
| rollback, whole time | 14,633 ms (14,596 to 16,412) | 12,156 ms (10,665 to 19,195) | −17% | 3/3 | no clear change |
| rollback, 95th percentile of the last 100 ticks | 195.1 ms (149.2 to 203) | 81.30 ms (69 to 89.20) | −58% | 3/3 | better |
| rollback, 99th percentile of the last 100 ticks | 263.7 ms (197.1 to 314.9) | 124.4 ms (102.6 to 148.1) | −53% | 3/3 | better |
| rollback, what it changed | 11,599 events, 10,388 blocks, 0 item changes, 533 entities, 1,861 not applied | 11,599 events, 10,388 blocks, 0 item changes, 533 entities, 1,861 not applied |   | 3/3 | equal in every run |
| undo of it, whole time | 8,686 ms (8,572 to 9,106) | 8,555 ms (8,540 to 8,747) | −1.5% | 3/3 | same |
| undo of it, 95th percentile of the last 100 ticks | 66 ms (47.70 to 169.6) | 27.70 ms (24.40 to 36.10) | −58% | 3/3 | better |
| undo of it, 99th percentile of the last 100 ticks | 155.2 ms (135.8 to 330.1) | 41.20 ms (36.70 to 81) | −73% | 3/3 | better |
| undo of it, what it changed | 11,025 events, 10,388 blocks, 3 item changes, 0 entities, 0 not applied | 11,025 events, 10,388 blocks, 3 item changes, 0 entities, 0 not applied |   | 3/3 | equal in every run |
| events still marked as rolled back after the undo | 574 | 574 |   | 3/3 | the same events in every run |

### Rollback of generated events, Folia 26.3, as it is delivered

Revisions 28f74bb to beb70fa. Ended 2026-12-29, 06:47 to 06:57.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| events made up on each server for it | 5,000 | 5,000 |   | 3/3 | equal |
| rollback, whole time | 4,267 ms (4,062 to 4,697) | 5,135 ms (4,849 to 6,160) | +20% | 3/3 | worse |
| rollback, what it changed | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied |   | 3/3 | equal in every run |

### Rollback of generated events, Folia 26.3, 64 region threads

Revisions 28f74bb to b06e3e9. Ended 2026-12-29, 09:21 to 10:31.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| events made up on each server for it | 5,000 | 5,000 |   | 3/3 | equal |
| rollback, whole time | 2,807 ms (2,556 to 3,327) | 5,548 ms (2,704 to 5,903) | +98% | 3/3 | no clear change |
| rollback, what it changed | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied |   | 3/3 | equal in every run |

### Rollback of generated events, Folia 26.3, chunks not loaded, 4 region threads

Revisions 28f74bb to 48454ff. Ended 2026-12-29, 10:41 to 14:25.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| events made up on each server for it | 5,000 | 5,000 |   | 5/5 | equal |
| rollback, whole time | 5,684 ms (4,640 to 10,303) | 9,576 ms (7,433 to 14,222) | +68% | 5/5 | no clear change |
| rollback, what it changed | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied |   | 5/5 | equal in every run |
| ticks a second of the slowest region right after | 17.21 TPS (11.30 to 18.54) | 19.07 TPS (17.74 to 19.41) | +11% | 5/5 | no clear change |

### Rollback of generated events, Folia 26.3, chunks not loaded, 64 region threads

Revisions 28f74bb to 48454ff. Ended 2026-12-29, 10:44 to 14:29.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| events made up on each server for it | 5,000 | 5,000 |   | 5/5 | equal |
| rollback, whole time | 4,816 ms (3,029 to 11,703) | 4,366 ms (3,944 to 8,313) | −9.3% | 5/5 | no clear change |
| rollback, what it changed | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied |   | 5/5 | equal in every run |
| ticks a second of the slowest region right after | 14.82 TPS (5.580 to 16.94) | 17.81 TPS (13.02 to 18.47) | +20% | 5/5 | no clear change |

### Rollback of generated events, Folia 26.3, chunks loaded, 4 region threads

Revisions 28f74bb to 48454ff. Ended 2026-12-29, 10:39 to 14:36.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| events made up on each server for it | 5,000 | 5,000 |   | 5/5 | equal |
| rollback, whole time | 4,535 ms (3,995 to 11,830) | 5,698 ms (5,044 to 13,460) | +26% | 5/5 | no clear change |
| rollback, what it changed | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied |   | 5/5 | equal in every run |
| ticks a second of the slowest region right after | 18.74 TPS (9.510 to 19.27) | 18.47 TPS (11.68 to 19.07) | −1.4% | 5/5 | same |

### Rollback of generated events, Folia 26.3, chunks loaded, 64 region threads

Revisions 28f74bb to 48454ff. Ended 2026-12-29, 10:42 to 14:32.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| events made up on each server for it | 5,000 | 5,000 |   | 5/5 | equal |
| rollback, whole time | 3,815 ms (2,055 to 8,597) | 5,029 ms (2,299 to 6,361) | +32% | 5/5 | no clear change |
| rollback, what it changed | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied |   | 5/5 | equal in every run |
| ticks a second of the slowest region right after | 15.75 TPS (5.990 to 18.21) | 16.01 TPS (12.96 to 18.47) | +1.7% | 5/5 | same |

## Trials of one change against another

Neither side is the build before. They decided how many chunks a rollback asks for ahead, and say nothing about the whole change.

### Rollback with unloaded chunks, Folia 26.3, in pairs, 4 region threads, asking for chunks ahead

Revisions 5ebb4601 to 5ebb4601 and 9b732657. Ended 2026-12-29, 14:59 to 15:09.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| whole time | 9,418 ms (7,482 to 12,285) | 6,039 ms (5,247 to 6,812) | −36% | 7/7 | better, 7 of 7 pairs faster |
| ticks a second of the slowest region right after | 19.07 TPS (18.07 to 19.40) | 19.33 TPS (18.87 to 19.39) | +1.4% | 7/7 | same |
| rollback, what it changed | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied |   | 7/7 | equal in every run |

### Rollback with unloaded chunks, Folia 26.3, in pairs, 4 region threads, asking for three times as many chunks ahead, which was left out

Revisions 5ebb4601 and 9b732657 to 5ebb4601 and 9b732657, asking for three times as many chunks ahead. Ended 2026-12-29, 16:22 to 16:32.

| Checked | Before | After | Change | Runs | Result |
|---|---:|---:|---:|---:|---|
| whole time | 7,143 ms (5,517 to 9,215) | 7,005 ms (5,204 to 10,919) | −1.9% | 7/7 | same, 3 of 7 pairs faster |
| ticks a second of the slowest region right after | 19.07 TPS (18.80 to 19.27) | 19 TPS (17.54 to 19.40) | −0.4% | 7/7 | same |
| rollback, what it changed | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied | 3,239 events, 2,893 blocks, 0 item changes, 170 entities, 469 not applied |   | 7/7 | equal in every run |

## An item that came back more than once

A hopper took one diamond out of a chest. Its event went through the spool, was stored and was packed into the archive. Then the server started with that spool file still there, as after a crash between the two. A chest that holds more than one diamond has some that never existed. It is one run on one server, so it shows what happened and not how often. `stale_spool.py` among the tools of this report does all of it.

|  | Before, no stale file | Before, stale file | After, stale file |
|---|---:|---:|---:|
| Build | 28f74bb | 28f74bb | dc6c06ec |
| Server | Paper 26.4.1 | Paper 26.4.1 | Paper 26.4.1 |
| Copies of the event in the archive | 1 | 1 | 1 |
| Copies in the event table after the start | 0 | 1 | 0 |
| Diamonds in the chest after: rollback | 1 | 1 | 1 |
| Diamonds in the chest after: the same rollback again | 1 | 2 | 1 |
| Diamonds in the chest after: and once more | 1 | 3 | 1 |
| Diamonds in the chest after: restore | 0 | 2 | 0 |
| Diamonds in the chest after: the same restore again | 0 | 2 | 0 |
| Diamonds in the chest after: rollback after the restore | 1 | 3 | 1 |
| Diamonds in the chest after: undo of that rollback | 0 | 2 | 0 |
| Marked as rolled back in the archive, at the end | 0 | 0 | 0 |
| Marked in the event table, at the end | 0 | 0 | 0 |
| Errors in the log | 0 | 0 | 0 |

## Large edits while the server went on

Every line is one run on Paper 1.21.1 with SQLite. The queue has a limit on purpose, because a database that cannot keep up must not fill the memory. The setting is writer.queue-capacity, 1,000,000 events unless it is changed. The edits of 524,288 blocks had 100,000, so that they overflow it, and two runs had 2,200,000, so that one edit fits. WorldEdit changes blocks on the server thread, which the plugin never holds up, so what does not fit is dropped and counted. FastAsyncWorldEdit waits for room on its own threads. Stored is counted in the database at the end, only events of #worldedit. With what the queue dropped it has to give the blocks that were changed.

| Build | Editor | Ended | Edits of blocks | Events the queue holds | Blocks changed | Stored for #worldedit | Dropped by the queue | Not accounted for |
|---|---|---|---:|---:|---:|---:|---:|---:|
| 28f74bb | WorldEdit | 2026-12-29 at 08:54 | 1 of 2,097,152 | 1,000,000 | 2,097,152 | 1,458,752 | 638,400 | none |
| 28f74bb | WorldEdit | 2026-12-30 at 04:52 | 1 of 2,097,152 | 1,000,000 | 2,097,152 | 1,393,216 | 703,936 | none |
| 28f74bb | WorldEdit | 2026-12-30 at 04:53 | 1 of 2,097,152 | 1,000,000 | 2,097,152 | 1,363,623 | 733,529 | none |
| dc6c06ec | WorldEdit | 2026-12-30 at 04:43 | 1 of 2,097,152 | 1,000,000 | 2,097,152 | 1,405,584 | 691,568 | none |
| dc6c06ec | WorldEdit | 2026-12-30 at 04:50 | 1 of 2,097,152 | 1,000,000 | 2,097,152 | 1,425,984 | 671,168 | none |
| dc6c06ec | WorldEdit | 2026-12-30 at 04:55 | 1 of 2,097,152 | 1,000,000 | 2,097,152 | 1,425,984 | 671,168 | none |
| 28f74bb | WorldEdit | 2026-12-30 at 04:57 | 1 of 2,097,152 | 2,200,000 | 2,097,152 | 2,097,152 | 0 | none |
| dc6c06ec | WorldEdit | 2026-12-30 at 04:58 | 1 of 2,097,152 | 2,200,000 | 2,097,152 | 2,097,152 | 0 | none |
| 28f74bb | WorldEdit | 2026-12-29 at 08:51 | 3 of 524,288 | 100,000 | 1,572,864 | 562,648 | 1,010,216 | none |
| dc6c06ec | WorldEdit | 2026-12-30 at 04:47 | 3 of 524,288 | 100,000 | 1,572,864 | 562,142 | 1,010,722 | none |
| 28f74bb | FastAsyncWorldEdit | 2026-12-29 at 08:56 | 1 of 2,097,152 | 1,000,000 | 2,097,152 | 2,097,152 | 0 | none |
| dc6c06ec | FastAsyncWorldEdit | 2026-12-30 at 04:45 | 1 of 2,097,152 | 1,000,000 | 2,097,152 | 2,097,152 | 0 | none |
| 28f74bb | FastAsyncWorldEdit | 2026-12-29 at 08:49 | 3 of 524,288 | 100,000 | 1,572,864 | 1,572,864 | 0 | none |
| dc6c06ec | FastAsyncWorldEdit | 2026-12-30 at 04:48 | 3 of 524,288 | 100,000 | 1,572,864 | 1,572,864 | 0 | none |

## What the queue dropped in those edits

The median, and the lowest and highest run where there is more than one. No drop in these runs does not mean that an edit can never lose events: a larger one, a slower database or an edit that may not wait can still go over the limit.

| Editor | Edits of blocks | Events the queue holds | Dropped before | Dropped after | Runs | Result |
|---|---:|---:|---:|---:|---:|---|
| WorldEdit | 1 of 2,097,152 | 1,000,000 | 703,936 (638,400 to 733,529) | 671,168 (671,168 to 691,568) | 3/3 | no clear change |
| WorldEdit | 1 of 2,097,152 | 2,200,000 | 0 | 0 | 1/1 | none dropped |
| WorldEdit | 3 of 524,288 | 100,000 | 1,010,216 | 1,010,722 | 1/1 | one run each, too few to compare |
| FastAsyncWorldEdit | 1 of 2,097,152 | 1,000,000 | 0 | 0 | 1/1 | none dropped |
| FastAsyncWorldEdit | 3 of 524,288 | 100,000 | 0 | 0 | 1/1 | none dropped |

## A large edit that was still being recorded when the server stopped

Every line is one run, so it tells what happened once and not how often. FastAsyncWorldEdit 2.16.3 changed blocks to stone on Paper 1.21.1, and the server was stopped while the events of that edit were still being recorded. Time to stop is the setting shutdown-timeout-seconds. Found is counted in the database of the server at the end, only events of #worldedit. Lost is the blocks changed less those. What was kept in the spool was stored when the server was started again, and holds a few events that are not of the edit. A run that kept nothing there was not started again. The configuration was the same but for the time to stop.

| Build | What was special | Stopped | Time to stop | Blocks changed | Kept in the spool | Found of the edit | At different places | Lost | What the console said |
|---|---|---|---:|---:|---:|---:|---:|---:|---|
| 28f74bb | a day before the others, not started again | 2026-12-29 at 10:03 | 1 s | 4,194,304 | none | 609,824 | 609,824 | 3,584,480 | 458,752 not logged, queued events may be lost |
| dc6c06ec |   | 2026-12-30 at 05:00 | 1 s | 4,194,304 | 3,604,482 | 4,194,304 | 4,194,304 | none | nothing lost |
| 28f74bb |   | 2026-12-30 at 05:05 | 15 s | 4,194,304 | 209,378 | 4,194,304 | 4,194,304 | none | nothing lost |
| dc6c06ec |   | 2026-12-30 at 05:03 | 15 s | 4,194,304 | 262,146 | 4,194,304 | 4,194,304 | none | nothing lost |

## Earlier runs of an edit during a stop

Every line is one run, so it tells what happened once and not how often. FastAsyncWorldEdit 2.16.3 changed blocks to stone on Paper 1.21.1, and the server was stopped while the events of that edit were still being recorded. Time to stop is the setting shutdown-timeout-seconds. Found is counted in the database of the server at the end, only events of #worldedit. Lost is the blocks changed less those. These were steps on the way, and the builds after are not the final one.

| Build | What was special | Stopped | Time to stop | Blocks changed | Kept in the spool | Found of the edit | At different places | Lost | What the console said |
|---|---|---|---:|---:|---:|---:|---:|---:|---|
| 28f74bb | half the blocks | 2026-12-29 at 08:58 | 1 s | 2,097,152 | 1,280,722 | 2,097,152 | 2,097,152 | none | nothing lost |
| 28f74bb |   | 2026-12-29 at 09:02 | 1 s | 4,194,304 | none | 193,840 | 193,840 | 4,000,464 | queued events may be lost |
| 28f74bb | named a profiled run | 2026-12-29 at 09:10 | 1 s | 4,194,304 | 350,450 | 4,194,304 | 4,194,304 | none | nothing lost |
| 28f74bb |   | 2026-12-29 at 09:05 | 15 s | 4,194,304 | 2,601,442 | 4,194,304 | 4,194,304 | none | queued events may be lost |
| 650f979 |   | 2026-12-29 at 09:53 | 1 s | 4,194,304 | 3,012,850 | 3,612,672 | 3,612,672 | 581,632 | 581,632 not logged |
| 71d864a | named a profiled run | 2026-12-29 at 09:57 | 1 s | 4,194,304 | 3,148,498 | 4,194,304 | 4,194,304 | none | nothing lost |
| 71d864a | a second run, named a profiled run | 2026-12-29 at 10:05 | 1 s | 4,194,304 | 3,266,802 | 4,194,304 | 4,194,304 | none | nothing lost |
| 71d864a | named a profiled run | 2026-12-29 at 10:00 | 15 s | 4,194,304 | none | 4,194,304 | 4,194,304 | none | nothing lost |
| 73d4fee |   | 2026-12-29 at 10:11 | 1 s | 4,194,304 | 3,682,786 | 4,194,304 | 4,194,304 | none | nothing lost |
| 73d4fee |   | 2026-12-29 at 10:18 | 15 s | 4,194,304 | 491,522 | 4,194,304 | 4,194,304 | none | nothing lost |
| 73d4fee | the spool folder could not be written to | 2026-12-29 at 10:15 | 1 s | 4,194,304 | none | 3,516,176 | 3,516,176 | 678,128 | 678,130 lost, the disk refused them |
| 73d4fee | the same again | 2026-12-29 at 10:16 | 1 s | 4,194,304 | none | 870,896 | 870,896 | 3,323,408 | 3,323,410 lost, the disk refused them |

## How many acceptance checks passed

Each run is on its own: the numbers do not add up to one test, and the builds are those of the day, not the final one. A console scenario counts the texts that had to be in the reply to a command, read again here from its log with the scenario of the same build. A run with a player counts the checks its client printed.

| Checked | Build | Server | Ended | Passed | Failed | What failed, and how it was run |
|---|---|---|---|---:|---:|---|
| Lookup filters, a player | 28f74bb | Paper 1.21.1 | 2026-12-29 at 04:10 | 34 | 0 | a player |
| Lookup filters, a player | beb70fa | Paper 1.21.1 | 2026-12-29 at 07:04 | 34 | 0 | a player |
| Give an item back from a lookup | 28f74bb | Paper 1.21.1 | 2026-12-29 at 04:28 | 15 | 0 | a player |
| Give an item back from a lookup | beb70fa | Paper 1.21.1 | 2026-12-29 at 07:04 | 15 | 0 | a player |
| Preview, apply and undo as a client sees it | 28f74bb | Paper 1.21.1 | 2026-12-29 at 04:16 | 32 | 4 | a player; preview: every block once, spread over ticks; cancel: every block once, spread over ticks; an overlapping preview replaces it, and the rest is real again; one that replaces a half-sent overlapping one shows completely |
| Preview, apply and undo as a client sees it | 798085f | Paper 1.21.1 | 2026-12-29 at 04:18 | 36 | 0 | a player |
| Preview, apply and undo as a client sees it | b06e3e9 | Paper 1.21.1 | 2026-12-29 at 09:26 | 36 | 0 | a player |
| Preview, apply and undo on Folia | 798085f | Folia 1.21.4 | 2026-12-29 at 04:21 | 1 | 1 | a player; the scenario ran to its end |
| Preview, apply and undo on Folia | 4c5557e | Folia 1.21.4 | 2026-12-29 at 04:51 | 21 | 0 | a player |
| Preview, apply and undo on Folia | beb70fa | Folia 1.21.4 | 2026-12-29 at 06:45 | 1 | 1 | a player; the scenario ran to its end |
| Preview, apply and undo on Folia | beb70fa | Folia 1.21.4 | 2026-12-29 at 06:58 | 21 | 0 | a player |
| Preview, apply and undo on Folia | b06e3e9 | Folia 1.21.4 | 2026-12-29 at 09:27 | 21 | 0 | a player |
| World filter, TNT in two worlds | 28f74bb | Paper 26.4.1 | 2026-12-29 at 05:03 | 24 | 0 | 30 console commands |
| World filter, TNT in two worlds | 370b5a4 | Paper 26.4.1 | 2026-12-29 at 17:00 | 24 | 0 | 30 console commands |
| World filter, TNT in two worlds | cc6ddb24 | Paper 26.4.1 | 2026-12-29 at 18:44 | 24 | 0 | 30 console commands |
| World filter, TNT in two worlds | bbe0834e | Paper 26.4.1 | 2026-12-29 at 20:44 | 24 | 0 | 30 console commands |
| WorldEdit, blocks with data | b06e3e9 | Paper 1.21.1 | 2026-12-29 at 09:52 | 143 | 0 | 200 console commands |
| Killed creatures and what they held | 4ae8d15 | Paper 26.4.1 | 2026-12-29 at 16:00 | 58 | 0 | 106 console commands |
| Blocks with data, TNT | 4ae8d15 | Paper 26.4.1 | 2026-12-29 at 16:03 | 22 | 0 | 34 console commands |
| Growth, physics and dispensers | 4ae8d15 | Paper 26.4.1 | 2026-12-29 at 16:05 | 7 | 0 | 19 console commands |
| TNT, rollback, restore and undo | 4ae8d15 | Paper 26.4.1 | 2026-12-29 at 16:06 | 15 | 0 | 18 console commands |
| TNT, rollback, restore and undo | 146e2d2b | Paper 26.4.1 | 2026-12-29 at 23:43 | 15 | 0 | 18 console commands |
| Generated events, rollback and cancel | 370b5a4 | Paper 26.4.1 | 2026-12-29 at 17:03 | 21 | 0 | 25 console commands |

## Seen by the person who ran them

These were watched during the runs and cannot be counted from the files.

- The checks of the blocks after all network jobs matched on both servers, and no subscriber was left over at the end.
- Each RCON reload was answered at once and no late answer followed.
