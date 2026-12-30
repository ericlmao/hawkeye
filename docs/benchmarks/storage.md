# A month of a busy server


[Back to the index](README.md)

## Storing five million events

Benchmark `storage`. The load average before the runs was 1.38 to 12.3. A whole run took 951 seconds before and 821 after.

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| mob entity payload | 87,139,781 B | 87,139,781 B | 0% | 87,139,781 to 87,139,781 | 87,139,781 to 87,139,781 | 5/5 | same |
| insert | 48.50 s | 53.06 s | +9.4% | 45.03 to 63.68 | 43.95 to 69.31 | 5/5 | no clear change |
| archive | 823.3 s | 689.8 s | −16% | 737.8 to 1,067 | 528.3 to 917.8 | 5/5 | no clear change |
| total | 872.7 s | 743.1 s | −15% | 783.0 to 1,131 | 572.4 to 987.5 | 5/5 | no clear change |
| final archive | 1.137 s | 0.952 s | −16% | 0.919 to 1.491 | 0.862 to 1.221 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| events | 5,000,000 | 5,000,000 | 5/5 | equal |
| span days | 30 | 30 | 5/5 | equal |
| last event | 2026-09-22T10:15:00.130Z | 2026-09-22T10:15:00.130Z | 5/5 | equal |
| archived while running | 4,927,467 | 4,927,467 | 5/5 | equal |

### Hot sample

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| insert | 67.51 s | 73.39 s | +8.7% | 64.25 to 92.08 | 59.60 to 92.48 | 5/5 | no clear change |
| file, bytes | 543,125,504 B | 543,125,504 B | 0% | 543,125,504 to 543,125,504 | 543,125,504 to 543,125,504 | 5/5 | same |
| file, wal | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| tables, hawkeye_event | 313,569,280 B | 313,569,280 B | 0% | 313,569,280 to 313,569,280 | 313,569,280 to 313,569,280 | 5/5 | same |
| tables, hawkeye_event_pos | 136,093,696 B | 136,093,696 B | 0% | 136,093,696 to 136,093,696 | 136,093,696 to 136,093,696 | 5/5 | same |
| tables, hawkeye_event_actor | 91,516,928 B | 91,516,928 B | 0% | 91,516,928 to 91,516,928 | 91,516,928 to 91,516,928 | 5/5 | same |
| tables, hawkeye_actor | 417,792 B | 417,792 B | 0% | 417,792 to 417,792 | 417,792 to 417,792 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_actor_1 | 278,528 B | 278,528 B | 0% | 278,528 to 278,528 | 278,528 to 278,528 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_type_1 | 167,936 B | 167,936 B | 0% | 167,936 to 167,936 | 167,936 to 167,936 | 5/5 | same |
| tables, hawkeye_type | 143,360 B | 143,360 B | 0% | 143,360 to 143,360 | 143,360 to 143,360 | 5/5 | same |
| tables, hawkeye_actor_name | 135,168 B | 135,168 B | 0% | 135,168 to 135,168 | 135,168 to 135,168 | 5/5 | same |
| tables, sqlite_schema | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| tables, sqlite_sequence | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_world_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_setting_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_server_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_region_segment_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_lease_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_import_state_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_data_migration_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_block_segment_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_world | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_text_segment_newest | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_text_segment | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_setting | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_server | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_segment_last | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_segment_index | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_segment_flag | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_segment_first | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_segment | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_schema_version | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_region_segment_newest | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_region_segment | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_lease | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_job_target | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_job | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_import_state | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_data_migration | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_block_segment_newest | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_block_segment | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_actor_segment_newest | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_actor_segment | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| events | 5,000,000 | 5,000,000 | 5/5 | equal |
| file, page size | 4,096 | 4,096 | 5/5 | equal |
| file, pages | 132,599 | 132,599 | 5/5 | equal |
| file, free pages | 0 | 0 | 5/5 | equal |

### Generated

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| 0, payload | 12,369,283 B | 12,369,283 B | 0% | 12,369,283 to 12,369,283 | 12,369,283 to 12,369,283 | 5/5 | same |
| 1, payload | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| 2, payload | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| 3, payload | 261,736 B | 261,736 B | 0% | 261,736 to 261,736 | 261,736 to 261,736 | 5/5 | same |
| 4, payload | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| 5, payload | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| 6, payload | 2,593,625 B | 2,593,625 B | 0% | 2,593,625 to 2,593,625 | 2,593,625 to 2,593,625 | 5/5 | same |
| 7, payload | 2,599,294 B | 2,599,294 B | 0% | 2,599,294 to 2,599,294 | 2,599,294 to 2,599,294 | 5/5 | same |
| 8, payload | 1,131,404 B | 1,131,404 B | 0% | 1,131,404 to 1,131,404 | 1,131,404 to 1,131,404 | 5/5 | same |
| 9, payload | 1,537,662 B | 1,537,662 B | 0% | 1,537,662 to 1,537,662 | 1,537,662 to 1,537,662 | 5/5 | same |
| 10, payload | 620,381 B | 620,381 B | 0% | 620,381 to 620,381 | 620,381 to 620,381 | 5/5 | same |
| 11, payload | 694,276 B | 694,276 B | 0% | 694,276 to 694,276 | 694,276 to 694,276 | 5/5 | same |
| 12, payload | 583,146 B | 583,146 B | 0% | 583,146 to 583,146 | 583,146 to 583,146 | 5/5 | same |
| 13, payload | 460,118 B | 460,118 B | 0% | 460,118 to 460,118 | 460,118 to 460,118 | 5/5 | same |
| 14, payload | 87,375,565 B | 87,375,565 B | 0% | 87,375,565 to 87,375,565 | 87,375,565 to 87,375,565 | 5/5 | same |
| 15, payload | 211,395 B | 211,395 B | 0% | 211,395 to 211,395 | 211,395 to 211,395 | 5/5 | same |
| 16, payload | 3,222,035 B | 3,222,035 B | 0% | 3,222,035 to 3,222,035 | 3,222,035 to 3,222,035 | 5/5 | same |
| 17, payload | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| 18, payload | 7,108 B | 7,108 B | 0% | 7,108 to 7,108 | 7,108 to 7,108 | 5/5 | same |
| 19, payload | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| 20, payload | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| 21, payload | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| 22, payload | 9,783 B | 9,783 B | 0% | 9,783 to 9,783 | 9,783 to 9,783 | 5/5 | same |
| 23, payload | 5,686,248 B | 5,686,248 B | 0% | 5,686,248 to 5,686,248 | 5,686,248 to 5,686,248 | 5/5 | same |
| 24, payload | 1,237,798 B | 1,237,798 B | 0% | 1,237,798 to 1,237,798 | 1,237,798 to 1,237,798 | 5/5 | same |
| 25, payload | 834,901 B | 834,901 B | 0% | 834,901 to 834,901 | 834,901 to 834,901 | 5/5 | same |
| 26, payload | 28,063 B | 28,063 B | 0% | 28,063 to 28,063 | 28,063 to 28,063 | 5/5 | same |
| 27, payload | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| 28, payload | 13,291 B | 13,291 B | 0% | 13,291 to 13,291 | 13,291 to 13,291 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| 0, action | BLOCK_BREAK | BLOCK_BREAK | 5/5 | equal |
| 0, payloads | 12,776 | 12,776 | 5/5 | equal |
| 0, events | 1,481,880 | 1,481,880 | 5/5 | equal |
| 1, action | BLOCK_PLACE | BLOCK_PLACE | 5/5 | equal |
| 1, payloads | 0 | 0 | 5/5 | equal |
| 1, events | 1,372,952 | 1,372,952 | 5/5 | equal |
| 2, action | BLOCK_CHANGE | BLOCK_CHANGE | 5/5 | equal |
| 2, payloads | 0 | 0 | 5/5 | equal |
| 2, events | 225,574 | 225,574 | 5/5 | equal |
| 3, action | SIGN_EDIT | SIGN_EDIT | 5/5 | equal |
| 3, payloads | 7,465 | 7,465 | 5/5 | equal |
| 3, events | 7,465 | 7,465 | 5/5 | equal |
| 4, action | INTERACT | INTERACT | 5/5 | equal |
| 4, payloads | 0 | 0 | 5/5 | equal |
| 4, events | 250,413 | 250,413 | 5/5 | equal |
| 5, action | BLOCK_GROW | BLOCK_GROW | 5/5 | equal |
| 5, payloads | 0 | 0 | 5/5 | equal |
| 5, events | 351,326 | 351,326 | 5/5 | equal |
| 6, action | CONTAINER_DEPOSIT | CONTAINER_DEPOSIT | 5/5 | equal |
| 6, payloads | 13,995 | 13,995 | 5/5 | equal |
| 6, events | 249,884 | 249,884 | 5/5 | equal |
| 7, action | CONTAINER_WITHDRAW | CONTAINER_WITHDRAW | 5/5 | equal |
| 7, payloads | 14,094 | 14,094 | 5/5 | equal |
| 7, events | 250,039 | 250,039 | 5/5 | equal |
| 8, action | ITEM_DROP | ITEM_DROP | 5/5 | equal |
| 8, payloads | 6,183 | 6,183 | 5/5 | equal |
| 8, events | 110,206 | 110,206 | 5/5 | equal |
| 9, action | ITEM_PICKUP | ITEM_PICKUP | 5/5 | equal |
| 9, payloads | 8,411 | 8,411 | 5/5 | equal |
| 9, events | 151,096 | 151,096 | 5/5 | equal |
| 10, action | ITEM_CRAFT | ITEM_CRAFT | 5/5 | equal |
| 10, payloads | 3,365 | 3,365 | 5/5 | equal |
| 10, events | 59,934 | 59,934 | 5/5 | equal |
| 11, action | ITEM_THROW | ITEM_THROW | 5/5 | equal |
| 11, payloads | 4,329 | 4,329 | 5/5 | equal |
| 11, events | 50,184 | 50,184 | 5/5 | equal |
| 12, action | ITEM_BREAK | ITEM_BREAK | 5/5 | equal |
| 12, payloads | 4,010 | 4,010 | 5/5 | equal |
| 12, events | 4,010 | 4,010 | 5/5 | equal |
| 13, action | ITEM_TRADE | ITEM_TRADE | 5/5 | equal |
| 13, payloads | 2,866 | 2,866 | 5/5 | equal |
| 13, events | 14,990 | 14,990 | 5/5 | equal |
| 14, action | ENTITY_KILL | ENTITY_KILL | 5/5 | equal |
| 14, payloads | 147,652 | 147,652 | 5/5 | equal |
| 14, events | 150,413 | 150,413 | 5/5 | equal |
| 15, action | ENTITY_SPAWN | ENTITY_SPAWN | 5/5 | equal |
| 15, payloads | 12,435 | 12,435 | 5/5 | equal |
| 15, events | 12,435 | 12,435 | 5/5 | equal |
| 16, action | ENTITY_REMOVE | ENTITY_REMOVE | 5/5 | equal |
| 16, payloads | 7,588 | 7,588 | 5/5 | equal |
| 16, events | 7,588 | 7,588 | 5/5 | equal |
| 17, action | ENTITY_SHEAR | ENTITY_SHEAR | 5/5 | equal |
| 17, payloads | 0 | 0 | 5/5 | equal |
| 17, events | 3,032 | 3,032 | 5/5 | equal |
| 18, action | ENTITY_NAME | ENTITY_NAME | 5/5 | equal |
| 18, payloads | 990 | 990 | 5/5 | equal |
| 18, events | 990 | 990 | 5/5 | equal |
| 19, action | ENTITY_LEASH | ENTITY_LEASH | 5/5 | equal |
| 19, payloads | 0 | 0 | 5/5 | equal |
| 19, events | 2,022 | 2,022 | 5/5 | equal |
| 20, action | ENTITY_UNLEASH | ENTITY_UNLEASH | 5/5 | equal |
| 20, payloads | 0 | 0 | 5/5 | equal |
| 20, events | 2,025 | 2,025 | 5/5 | equal |
| 21, action | ENTITY_TAME | ENTITY_TAME | 5/5 | equal |
| 21, payloads | 0 | 0 | 5/5 | equal |
| 21, events | 1,476 | 1,476 | 5/5 | equal |
| 22, action | ENTITY_DYE | ENTITY_DYE | 5/5 | equal |
| 22, payloads | 1,506 | 1,506 | 5/5 | equal |
| 22, events | 1,506 | 1,506 | 5/5 | equal |
| 23, action | CHAT | CHAT | 5/5 | equal |
| 23, payloads | 125,676 | 125,676 | 5/5 | equal |
| 23, events | 125,676 | 125,676 | 5/5 | equal |
| 24, action | COMMAND | COMMAND | 5/5 | equal |
| 24, payloads | 90,333 | 90,333 | 5/5 | equal |
| 24, events | 90,333 | 90,333 | 5/5 | equal |
| 25, action | BOOK_EDIT | BOOK_EDIT | 5/5 | equal |
| 25, payloads | 1,017 | 1,017 | 5/5 | equal |
| 25, events | 1,017 | 1,017 | 5/5 | equal |
| 26, action | GAMEMODE_CHANGE | GAMEMODE_CHANGE | 5/5 | equal |
| 26, payloads | 1,475 | 1,475 | 5/5 | equal |
| 26, events | 1,475 | 1,475 | 5/5 | equal |
| 27, action | JOIN | JOIN | 5/5 | equal |
| 27, payloads | 0 | 0 | 5/5 | equal |
| 27, events | 10,105 | 10,105 | 5/5 | equal |
| 28, action | QUIT | QUIT | 5/5 | equal |
| 28, payloads | 315 | 315 | 5/5 | equal |
| 28, events | 10,024 | 10,024 | 5/5 | equal |

### Steady

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| file, bytes | 158,416,896 B | **153,600,000 B** | −3.0% | 158,416,896 to 158,416,896 | 153,600,000 to 153,600,000 | 5/5 | smaller |
| file, wal | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| tables, hawkeye_segment | 137,830,400 B | 137,830,400 B | 0% | 137,830,400 to 137,830,400 | 137,830,400 to 137,830,400 | 5/5 | same |
| tables, hawkeye_event | 4,530,176 B | 4,530,176 B | 0% | 4,530,176 to 4,530,176 | 4,530,176 to 4,530,176 | 5/5 | same |
| tables, hawkeye_event_pos | 1,929,216 B | 1,929,216 B | 0% | 1,929,216 to 1,929,216 | 1,929,216 to 1,929,216 | 5/5 | same |
| tables, hawkeye_event_actor | 1,339,392 B | 1,339,392 B | 0% | 1,339,392 to 1,339,392 | 1,339,392 to 1,339,392 | 5/5 | same |
| tables, hawkeye_region_segment | 487,424 B | 487,424 B | 0% | 487,424 to 487,424 | 487,424 to 487,424 | 5/5 | same |
| tables, hawkeye_actor | 417,792 B | 417,792 B | 0% | 417,792 to 417,792 | 417,792 to 417,792 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_actor_1 | 278,528 B | 278,528 B | 0% | 278,528 to 278,528 | 278,528 to 278,528 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_type_1 | 167,936 B | 167,936 B | 0% | 167,936 to 167,936 | 167,936 to 167,936 | 5/5 | same |
| tables, hawkeye_type | 143,360 B | 143,360 B | 0% | 143,360 to 143,360 | 143,360 to 143,360 | 5/5 | same |
| tables, hawkeye_actor_name | 135,168 B | 135,168 B | 0% | 135,168 to 135,168 | 135,168 to 135,168 | 5/5 | same |
| tables, hawkeye_actor_segment | 102,400 B | 102,400 B | 0% | 102,400 to 102,400 | 102,400 to 102,400 | 5/5 | same |
| tables, hawkeye_actor_segment_newest | 86,016 B | 86,016 B | 0% | 86,016 to 86,016 | 86,016 to 86,016 | 5/5 | same |
| tables, sqlite_schema | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_region_segment_1 | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| tables, hawkeye_region_segment_newest | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| tables, sqlite_sequence | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_world_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_setting_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_server_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_lease_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_import_state_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_data_migration_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_block_segment_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_world | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_text_segment_newest | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_text_segment | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_setting | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_server | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_segment_last | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_segment_index | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_segment_flag | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_segment_first | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_schema_version | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_lease | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_job_target | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_job | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_import_state | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_data_migration | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_block_segment_newest | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_block_segment | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| vacuumed | 147,177,472 B | 147,177,472 B | 0% | 147,177,472 to 147,177,472 | 147,177,472 to 147,177,472 | 5/5 | same |
| vacuum | 0.315 s | 0.318 s | +0.8% | 0.299 to 0.419 | 0.299 to 0.340 | 5/5 | same |

| Checked | Before | After | Runs | Result | Note |
|---|---|---|---:|---|---|
| file, page size | 4,096 | 4,096 | 5/5 | equal |   |
| file, pages | 38,676 | 37,500 | 5/5 | changed | The SQLite file is smaller, because packed events are deleted before their segment is stored. |
| file, free pages | 2,596 | 1,422 | 5/5 | changed | The SQLite file is smaller, because packed events are deleted before their segment is stored. |
| hot events | 72,533 | 72,533 | 5/5 | equal |   |
| segments | 29 | 29 | 5/5 | equal |   |
| archived events | 4,927,467 | 4,927,467 | 5/5 | equal |   |

### All archived

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| file, bytes | 158,416,896 B | **153,600,000 B** | −3.0% | 158,416,896 to 158,416,896 | 153,600,000 to 153,600,000 | 5/5 | smaller |
| file, wal | 0 B | 0 B |   | 0 to 0 | 0 to 0 | 5/5 | same |
| tables, hawkeye_segment | 139,845,632 B | 139,845,632 B | 0% | 139,845,632 to 139,845,632 | 139,845,632 to 139,845,632 | 5/5 | same |
| tables, hawkeye_region_segment | 491,520 B | 491,520 B | 0% | 491,520 to 491,520 | 491,520 to 491,520 | 5/5 | same |
| tables, hawkeye_actor | 417,792 B | 417,792 B | 0% | 417,792 to 417,792 | 417,792 to 417,792 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_actor_1 | 278,528 B | 278,528 B | 0% | 278,528 to 278,528 | 278,528 to 278,528 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_type_1 | 167,936 B | 167,936 B | 0% | 167,936 to 167,936 | 167,936 to 167,936 | 5/5 | same |
| tables, hawkeye_type | 143,360 B | 143,360 B | 0% | 143,360 to 143,360 | 143,360 to 143,360 | 5/5 | same |
| tables, hawkeye_actor_name | 135,168 B | 135,168 B | 0% | 135,168 to 135,168 | 135,168 to 135,168 | 5/5 | same |
| tables, hawkeye_actor_segment | 102,400 B | 102,400 B | 0% | 102,400 to 102,400 | 102,400 to 102,400 | 5/5 | same |
| tables, hawkeye_actor_segment_newest | 90,112 B | 90,112 B | 0% | 90,112 to 90,112 | 90,112 to 90,112 | 5/5 | same |
| tables, sqlite_schema | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_region_segment_1 | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| tables, hawkeye_region_segment_newest | 12,288 B | 12,288 B | 0% | 12,288 to 12,288 | 12,288 to 12,288 | 5/5 | same |
| tables, sqlite_sequence | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_world_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_setting_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_server_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_lease_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_import_state_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_data_migration_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, sqlite_autoindex_hawkeye_block_segment_1 | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_world | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_text_segment_newest | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_text_segment | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_setting | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_server | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_segment_last | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_segment_index | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_segment_flag | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_segment_first | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_schema_version | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_lease | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_job_target | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_job | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_import_state | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_event_pos | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_event_actor | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_event | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_data_migration | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_block_segment_newest | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| tables, hawkeye_block_segment | 4,096 B | 4,096 B | 0% | 4,096 to 4,096 | 4,096 to 4,096 | 5/5 | same |
| vacuumed | 141,848,576 B | 141,848,576 B | 0% | 141,848,576 to 141,848,576 | 141,848,576 to 141,848,576 | 5/5 | same |
| vacuum | 0.281 s | 0.270 s | −4.0% | 0.262 to 0.300 | 0.262 to 0.307 | 5/5 | same |

| Checked | Before | After | Runs | Result | Note |
|---|---|---|---:|---|---|
| file, page size | 4,096 | 4,096 | 5/5 | equal |   |
| file, pages | 38,676 | 37,500 | 5/5 | changed | The SQLite file is smaller, because packed events are deleted before their segment is stored. |
| file, free pages | 4,003 | 2,829 | 5/5 | changed | The SQLite file is smaller, because packed events are deleted before their segment is stored. |
| hot events | 0 | 0 | 5/5 | equal |   |
| segments | 30 | 30 | 5/5 | equal |   |
| archived events | 5,000,000 | 5,000,000 | 5/5 | equal |   |
