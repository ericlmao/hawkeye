# Segments near the largest statement a server takes

[Back to the index](README.md)

MariaDB ends the connection when a statement is larger than `max_allowed_packet`, which is 16 MiB unless it is changed. A segment is stored with one statement. The build before could not store one that was larger and tried again each minute. The build after asks for the limit and packs fewer events at a time. After each round every event was read back and compared with what was stored, and all runs of a kind gave the same events. The two builds were measured on different days, so their times are only a rough guide. The rounds that failed are those of the build before, and it was known that they would.

Altogether, before, 4 of 8 rounds were stored, after, 24 of 24.

| Largest statement | Events | Stored before | Stored after | Time before | Time after | Passes before | Passes after |
|---|---|---|---|---:|---:|---:|---:|
| 4 MiB | 12,000 events, 300 bytes on 5% of them | 1 of 1 | 3 of 3 | 762.2 ms | 386.7 ms | 1 | 1 |
| 4 MiB | 12,000 events of 5 to 7 KB, which compress by 75% | **0 of 1**, SQLException: Connection is closed | 3 of 3 |   | 9,835 ms |   | 6 |
| 4 MiB | 12,000 events of 5 to 7 KB, which compress by 50% | **0 of 1**, SQLException: Connection is closed | 3 of 3 |   | 18,627 ms |   | 12 |
| 16 MiB, the default | 12,000 events, 300 bytes on 5% of them | 1 of 1 | 3 of 3 | 578.6 ms | 406.2 ms | 1 | 1 |
| 16 MiB, the default | 12,000 events of 5 to 7 KB, which compress by 50% | **0 of 1**, SQLException: Connection is closed | 3 of 3 |   | 15,850 ms |   | 3 |
| 24 MiB | 12,000 events, 300 bytes on 5% of them | 1 of 1 | 3 of 3 | 1,003 ms | 406.7 ms | 1 | 1 |
| 24 MiB | 12,000 events of 5 to 7 KB, which compress by 75% | 1 of 1 | 3 of 3 | 11,999 ms | 6,538 ms | 2 | 2 |
| 24 MiB | 12,000 events of 5 to 7 KB, which compress by 50% | **0 of 1**, SQLException: Connection is closed | 3 of 3 |   | 15,728 ms |   | 3 |

## An event that comes late

Before the rounds, an event is written into the range of a segment while it is packed, once for each kind of event. It has to stay in the event table. The numbers are the events of the first segment that was stored after that, which is smaller where the statement would have been too large.

| Largest statement | Events | First segment before | First segment after |
|---|---|---:|---:|
| 4 MiB | events, 300 bytes on 5% of them | 5,000 | 5,000 |
| 4 MiB | events of 5 to 7 KB, which compress by 75% | **failed**, SQLException: Connection is closed | 1,250 |
| 4 MiB | events of 5 to 7 KB, which compress by 50% | **failed**, SQLException: Connection is closed | 625 |
| 16 MiB, the default | events, 300 bytes on 5% of them | 5,000 | 5,000 |
| 16 MiB, the default | events of 5 to 7 KB, which compress by 50% | 5,000 | 2,500 |
| 24 MiB | events, 300 bytes on 5% of them | 5,000 | 5,000 |
| 24 MiB | events of 5 to 7 KB, which compress by 75% | 5,000 | 5,000 |
| 24 MiB | events of 5 to 7 KB, which compress by 50% | 5,000 | 5,000 |

## The runs

| Run | Largest statement | Build | Rounds stored | Failed |
|---|---|---|---:|---:|
| 28f74bb-packet4 | 4 MiB | 28f74bb3 | 1 | 4 |
| dc6c06ec-packet4 | 4 MiB | dc6c06ec | 9 | 0 |
| dense-before-normal | 16 MiB, the default | 28f74bb3 | 1 | 1 |
| dc6c06ec-packet16 | 16 MiB, the default | dc6c06ec | 6 | 0 |
| 28f74bb-packet24 | 24 MiB | 28f74bb3 | 2 | 1 |
| dc6c06ec-packet24 | 24 MiB | dc6c06ec | 9 | 0 |
