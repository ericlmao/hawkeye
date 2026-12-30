# Query plans

[Back to the index](README.md)

Before is `28f74bb3` and after is `dc6c06ec`. Dataset `final-plans`.

Each operation ran once with each build and fresh caches on the same tables. Every statement it sent was explained with the values that were sent. Nothing is timed. Estimates of costs and rows are left out.

| Engine | Tables | Operations | Statements | Statements only one build sends | Same statement, other plan |
|---|---|---:|---:|---:|---:|
| SQLite | hot | 39 | 274 | 44 | 0 |
| SQLite | packed | 39 | 396 | 49 | 0 |
| SQLite | spread | 21 | 144 | 13 | 0 |
| MySQL | hot | 39 | 276 | 49 | 0 |
| MySQL | packed | 39 | 396 | 51 | 0 |
| MySQL | spread | 21 | 144 | 14 | 0 |
| MariaDB | hot | 39 | 276 | 47 | 0 |
| MariaDB | packed | 39 | 396 | 50 | 0 |
| MariaDB | spread | 21 | 144 | 14 | 0 |
| PostgreSQL | hot | 39 | 278 | 52 | 0 |
| PostgreSQL | packed | 39 | 398 | 54 | 0 |
| PostgreSQL | spread | 21 | 144 | 14 | 0 |

138 of 396 operations send the same statements as often, with the same plans.

## Operations that send other statements

Kinds are statements that differ in more than their values.

| Tables | Operation | Statements before | Statements after | Kinds only before | Kinds only after | Kinds with another plan |
|---|---|---:|---:|---:|---:|---:|
| SQLite, hot | everything: exact count | 3 | 4 | 0 | 1 | 0 |
| SQLite, hot | everything: every event | 48 | 51 | 1 | 4 | 0 |
| SQLite, hot | block breaks: exact count | 3 | 4 | 0 | 1 | 0 |
| SQLite, hot | block breaks: every event | 19 | 22 | 1 | 4 | 0 |
| SQLite, hot | busiest player: exact count | 5 | 6 | 0 | 1 | 0 |
| SQLite, hot | busiest player: every event | 9 | 11 | 1 | 3 | 0 |
| SQLite, hot | busiest block: exact count | 4 | 5 | 0 | 1 | 0 |
| SQLite, hot | busiest block: every event | 8 | 9 | 1 | 2 | 0 |
| SQLite, hot | radius 40: exact count | 4 | 5 | 0 | 1 | 0 |
| SQLite, hot | radius 40: every event | 8 | 9 | 1 | 2 | 0 |
| SQLite, hot | stone: page of 10 | 7 | 7 | 1 | 1 | 0 |
| SQLite, hot | stone: oldest 1000 | 7 | 7 | 1 | 1 | 0 |
| SQLite, hot | stone: exact count | 4 | 5 | 1 | 2 | 0 |
| SQLite, hot | stone: every event | 11 | 14 | 2 | 5 | 0 |
| SQLite, hot | chat with a word: page of 10 | 5 | 6 | 1 | 1 | 0 |
| SQLite, hot | chat with a word: oldest 1000 | 10 | 10 | 1 | 1 | 0 |
| SQLite, hot | chat with a word: exact count | 8 | 10 | 1 | 3 | 0 |
| SQLite, hot | chat with a word: every event | 10 | 13 | 1 | 4 | 0 |
| SQLite, hot | chat with a word in radius 250: page of 10 | 6 | 6 | 1 | 1 | 0 |
| SQLite, hot | chat with a word in radius 250: oldest 1000 | 6 | 6 | 1 | 1 | 0 |
| SQLite, hot | chat with a word in radius 250: exact count | 4 | 5 | 1 | 2 | 0 |
| SQLite, hot | chat with a word in radius 250: every event | 7 | 8 | 1 | 2 | 0 |
| SQLite, hot | flag 10000 events | 20 | 21 | 0 | 1 | 0 |
| SQLite, hot | pack 32768 events | 81 | 16 | 2 | 2 | 0 |
| SQLite, hot | network jobs | 6 | 6 | 5 | 5 | 0 |
| SQLite, packed | everything: exact count | 10 | 4 | 1 | 1 | 0 |
| SQLite, packed | everything: every event | 22 | 25 | 1 | 4 | 0 |
| SQLite, packed | block breaks: exact count | 10 | 11 | 0 | 1 | 0 |
| SQLite, packed | block breaks: every event | 22 | 25 | 1 | 4 | 0 |
| SQLite, packed | busiest player: exact count | 13 | 14 | 0 | 1 | 0 |
| SQLite, packed | busiest player: every event | 22 | 24 | 1 | 3 | 0 |
| SQLite, packed | busiest block: exact count | 10 | 11 | 0 | 1 | 0 |
| SQLite, packed | busiest block: every event | 18 | 19 | 1 | 2 | 0 |
| SQLite, packed | radius 40: exact count | 10 | 11 | 0 | 1 | 0 |
| SQLite, packed | radius 40: every event | 18 | 19 | 1 | 2 | 0 |
| SQLite, packed | stone: page of 10 | 9 | 9 | 1 | 1 | 0 |
| SQLite, packed | stone: oldest 1000 | 9 | 9 | 1 | 1 | 0 |
| SQLite, packed | stone: exact count | 11 | 12 | 1 | 2 | 0 |
| SQLite, packed | stone: every event | 22 | 25 | 2 | 5 | 0 |
| SQLite, packed | chat with a word: page of 10 | 9 | 9 | 1 | 1 | 0 |
| SQLite, packed | chat with a word: oldest 1000 | 19 | 19 | 1 | 1 | 0 |
| SQLite, packed | chat with a word: exact count | 10 | 12 | 1 | 3 | 0 |
| SQLite, packed | chat with a word: every event | 19 | 22 | 1 | 4 | 0 |
| SQLite, packed | chat with a word in radius 250: page of 10 | 15 | 15 | 1 | 1 | 0 |
| SQLite, packed | chat with a word in radius 250: oldest 1000 | 15 | 15 | 1 | 1 | 0 |
| SQLite, packed | chat with a word in radius 250: exact count | 10 | 11 | 1 | 2 | 0 |
| SQLite, packed | chat with a word in radius 250: every event | 16 | 17 | 1 | 2 | 0 |
| SQLite, packed | flag 10000 events | 49 | 51 | 1 | 2 | 0 |
| SQLite, packed | purge of everything, first 10000 | 10 | 22 | 2 | 2 | 0 |
| SQLite, packed | purge of the nether, first 10000 | 142 | 142 | 2 | 2 | 0 |
| SQLite, packed | network jobs | 6 | 6 | 5 | 5 | 0 |
| SQLite, spread | radius 5: every event | 7 | 9 | 1 | 3 | 0 |
| SQLite, spread | radius 5: exact count | 4 | 5 | 0 | 1 | 0 |
| SQLite, spread | radius 5 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| SQLite, spread | radius 25: every event | 7 | 9 | 1 | 3 | 0 |
| SQLite, spread | radius 25: exact count | 4 | 5 | 0 | 1 | 0 |
| SQLite, spread | radius 25 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| SQLite, spread | radius 100: every event | 11 | 23 | 1 | 5 | 0 |
| SQLite, spread | radius 100: exact count | 4 | 5 | 0 | 1 | 0 |
| SQLite, spread | radius 100 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| SQLite, spread | radius 250: every event | 34 | 41 | 1 | 5 | 0 |
| SQLite, spread | radius 250: exact count | 4 | 5 | 0 | 1 | 0 |
| SQLite, spread | radius 250 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| SQLite, spread | the last tenth: exact count | 3 | 4 | 0 | 1 | 0 |
| MySQL, hot | everything: exact count | 3 | 4 | 0 | 1 | 0 |
| MySQL, hot | everything: every event | 48 | 51 | 1 | 4 | 0 |
| MySQL, hot | block breaks: exact count | 3 | 4 | 0 | 1 | 0 |
| MySQL, hot | block breaks: every event | 19 | 22 | 1 | 4 | 0 |
| MySQL, hot | busiest player: exact count | 5 | 6 | 0 | 1 | 0 |
| MySQL, hot | busiest player: every event | 9 | 11 | 1 | 3 | 0 |
| MySQL, hot | busiest block: exact count | 4 | 5 | 0 | 1 | 0 |
| MySQL, hot | busiest block: every event | 8 | 9 | 1 | 2 | 0 |
| MySQL, hot | radius 40: exact count | 4 | 5 | 0 | 1 | 0 |
| MySQL, hot | radius 40: every event | 8 | 9 | 1 | 2 | 0 |
| MySQL, hot | stone: page of 10 | 7 | 7 | 1 | 1 | 0 |
| MySQL, hot | stone: oldest 1000 | 7 | 7 | 1 | 1 | 0 |
| MySQL, hot | stone: exact count | 4 | 5 | 1 | 2 | 0 |
| MySQL, hot | stone: every event | 11 | 14 | 2 | 5 | 0 |
| MySQL, hot | chat with a word: page of 10 | 5 | 6 | 1 | 1 | 0 |
| MySQL, hot | chat with a word: oldest 1000 | 10 | 10 | 1 | 1 | 0 |
| MySQL, hot | chat with a word: exact count | 8 | 10 | 1 | 3 | 0 |
| MySQL, hot | chat with a word: every event | 10 | 13 | 1 | 4 | 0 |
| MySQL, hot | chat with a word in radius 250: page of 10 | 6 | 6 | 1 | 1 | 0 |
| MySQL, hot | chat with a word in radius 250: oldest 1000 | 6 | 6 | 1 | 1 | 0 |
| MySQL, hot | chat with a word in radius 250: exact count | 4 | 5 | 1 | 2 | 0 |
| MySQL, hot | chat with a word in radius 250: every event | 7 | 8 | 1 | 2 | 0 |
| MySQL, hot | flag 10000 events | 20 | 21 | 0 | 1 | 0 |
| MySQL, hot | pack 32768 events | 81 | 20 | 3 | 4 | 0 |
| MySQL, hot | network jobs | 6 | 6 | 5 | 5 | 0 |
| MySQL, packed | everything: exact count | 10 | 4 | 1 | 1 | 0 |
| MySQL, packed | everything: every event | 22 | 25 | 1 | 4 | 0 |
| MySQL, packed | block breaks: exact count | 10 | 11 | 0 | 1 | 0 |
| MySQL, packed | block breaks: every event | 22 | 25 | 1 | 4 | 0 |
| MySQL, packed | busiest player: exact count | 13 | 14 | 0 | 1 | 0 |
| MySQL, packed | busiest player: every event | 22 | 24 | 1 | 3 | 0 |
| MySQL, packed | busiest block: exact count | 10 | 11 | 0 | 1 | 0 |
| MySQL, packed | busiest block: every event | 18 | 19 | 1 | 2 | 0 |
| MySQL, packed | radius 40: exact count | 10 | 11 | 0 | 1 | 0 |
| MySQL, packed | radius 40: every event | 18 | 19 | 1 | 2 | 0 |
| MySQL, packed | stone: page of 10 | 9 | 9 | 1 | 1 | 0 |
| MySQL, packed | stone: oldest 1000 | 9 | 9 | 1 | 1 | 0 |
| MySQL, packed | stone: exact count | 11 | 12 | 1 | 2 | 0 |
| MySQL, packed | stone: every event | 22 | 25 | 2 | 5 | 0 |
| MySQL, packed | chat with a word: page of 10 | 9 | 9 | 1 | 1 | 0 |
| MySQL, packed | chat with a word: oldest 1000 | 19 | 19 | 1 | 1 | 0 |
| MySQL, packed | chat with a word: exact count | 10 | 12 | 1 | 3 | 0 |
| MySQL, packed | chat with a word: every event | 19 | 22 | 1 | 4 | 0 |
| MySQL, packed | chat with a word in radius 250: page of 10 | 15 | 15 | 1 | 1 | 0 |
| MySQL, packed | chat with a word in radius 250: oldest 1000 | 15 | 15 | 1 | 1 | 0 |
| MySQL, packed | chat with a word in radius 250: exact count | 10 | 11 | 1 | 2 | 0 |
| MySQL, packed | chat with a word in radius 250: every event | 16 | 17 | 1 | 2 | 0 |
| MySQL, packed | flag 10000 events | 49 | 51 | 1 | 2 | 0 |
| MySQL, packed | purge of everything, first 10000 | 10 | 22 | 2 | 2 | 0 |
| MySQL, packed | purge of the nether, first 10000 | 142 | 142 | 2 | 2 | 0 |
| MySQL, packed | network jobs | 6 | 6 | 5 | 5 | 0 |
| MySQL, spread | radius 5: every event | 7 | 9 | 1 | 3 | 0 |
| MySQL, spread | radius 5: exact count | 4 | 5 | 0 | 1 | 0 |
| MySQL, spread | radius 5 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| MySQL, spread | radius 25: every event | 7 | 9 | 1 | 3 | 0 |
| MySQL, spread | radius 25: exact count | 4 | 5 | 0 | 1 | 0 |
| MySQL, spread | radius 25 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| MySQL, spread | radius 100: every event | 11 | 23 | 1 | 5 | 0 |
| MySQL, spread | radius 100: exact count | 4 | 5 | 0 | 1 | 0 |
| MySQL, spread | radius 100 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| MySQL, spread | radius 250: every event | 34 | 41 | 1 | 5 | 0 |
| MySQL, spread | radius 250: exact count | 4 | 5 | 0 | 1 | 0 |
| MySQL, spread | radius 250 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| MySQL, spread | the last tenth: exact count | 3 | 4 | 0 | 1 | 0 |
| MariaDB, hot | everything: exact count | 3 | 4 | 0 | 1 | 0 |
| MariaDB, hot | everything: every event | 48 | 51 | 1 | 4 | 0 |
| MariaDB, hot | block breaks: exact count | 3 | 4 | 0 | 1 | 0 |
| MariaDB, hot | block breaks: every event | 19 | 22 | 1 | 4 | 0 |
| MariaDB, hot | busiest player: exact count | 5 | 6 | 0 | 1 | 0 |
| MariaDB, hot | busiest player: every event | 9 | 11 | 1 | 3 | 0 |
| MariaDB, hot | busiest block: exact count | 4 | 5 | 0 | 1 | 0 |
| MariaDB, hot | busiest block: every event | 8 | 9 | 1 | 2 | 0 |
| MariaDB, hot | radius 40: exact count | 4 | 5 | 0 | 1 | 0 |
| MariaDB, hot | radius 40: every event | 8 | 9 | 1 | 2 | 0 |
| MariaDB, hot | stone: page of 10 | 7 | 7 | 1 | 1 | 0 |
| MariaDB, hot | stone: oldest 1000 | 7 | 7 | 1 | 1 | 0 |
| MariaDB, hot | stone: exact count | 4 | 5 | 1 | 2 | 0 |
| MariaDB, hot | stone: every event | 11 | 14 | 2 | 5 | 0 |
| MariaDB, hot | chat with a word: page of 10 | 5 | 6 | 1 | 1 | 0 |
| MariaDB, hot | chat with a word: oldest 1000 | 10 | 10 | 1 | 1 | 0 |
| MariaDB, hot | chat with a word: exact count | 8 | 10 | 1 | 3 | 0 |
| MariaDB, hot | chat with a word: every event | 10 | 13 | 1 | 4 | 0 |
| MariaDB, hot | chat with a word in radius 250: page of 10 | 6 | 6 | 1 | 1 | 0 |
| MariaDB, hot | chat with a word in radius 250: oldest 1000 | 6 | 6 | 1 | 1 | 0 |
| MariaDB, hot | chat with a word in radius 250: exact count | 4 | 5 | 1 | 2 | 0 |
| MariaDB, hot | chat with a word in radius 250: every event | 7 | 8 | 1 | 2 | 0 |
| MariaDB, hot | flag 10000 events | 20 | 21 | 0 | 1 | 0 |
| MariaDB, hot | pack 32768 events | 81 | 20 | 3 | 4 | 0 |
| MariaDB, hot | network jobs | 6 | 6 | 5 | 5 | 0 |
| MariaDB, packed | everything: exact count | 10 | 4 | 1 | 1 | 0 |
| MariaDB, packed | everything: every event | 22 | 25 | 1 | 4 | 0 |
| MariaDB, packed | block breaks: exact count | 10 | 11 | 0 | 1 | 0 |
| MariaDB, packed | block breaks: every event | 22 | 25 | 1 | 4 | 0 |
| MariaDB, packed | busiest player: exact count | 13 | 14 | 0 | 1 | 0 |
| MariaDB, packed | busiest player: every event | 22 | 24 | 1 | 3 | 0 |
| MariaDB, packed | busiest block: exact count | 10 | 11 | 0 | 1 | 0 |
| MariaDB, packed | busiest block: every event | 18 | 19 | 1 | 2 | 0 |
| MariaDB, packed | radius 40: exact count | 10 | 11 | 0 | 1 | 0 |
| MariaDB, packed | radius 40: every event | 18 | 19 | 1 | 2 | 0 |
| MariaDB, packed | stone: page of 10 | 9 | 9 | 1 | 1 | 0 |
| MariaDB, packed | stone: oldest 1000 | 9 | 9 | 1 | 1 | 0 |
| MariaDB, packed | stone: exact count | 11 | 12 | 1 | 2 | 0 |
| MariaDB, packed | stone: every event | 22 | 25 | 2 | 5 | 0 |
| MariaDB, packed | chat with a word: page of 10 | 9 | 9 | 1 | 1 | 0 |
| MariaDB, packed | chat with a word: oldest 1000 | 19 | 19 | 1 | 1 | 0 |
| MariaDB, packed | chat with a word: exact count | 10 | 12 | 1 | 3 | 0 |
| MariaDB, packed | chat with a word: every event | 19 | 22 | 1 | 4 | 0 |
| MariaDB, packed | chat with a word in radius 250: page of 10 | 15 | 15 | 1 | 1 | 0 |
| MariaDB, packed | chat with a word in radius 250: oldest 1000 | 15 | 15 | 1 | 1 | 0 |
| MariaDB, packed | chat with a word in radius 250: exact count | 10 | 11 | 1 | 2 | 0 |
| MariaDB, packed | chat with a word in radius 250: every event | 16 | 17 | 1 | 2 | 0 |
| MariaDB, packed | flag 10000 events | 49 | 51 | 1 | 2 | 0 |
| MariaDB, packed | purge of everything, first 10000 | 10 | 22 | 2 | 2 | 0 |
| MariaDB, packed | purge of the nether, first 10000 | 142 | 142 | 2 | 2 | 0 |
| MariaDB, packed | network jobs | 6 | 6 | 5 | 5 | 0 |
| MariaDB, spread | radius 5: every event | 7 | 9 | 1 | 3 | 0 |
| MariaDB, spread | radius 5: exact count | 4 | 5 | 0 | 1 | 0 |
| MariaDB, spread | radius 5 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| MariaDB, spread | radius 25: every event | 7 | 9 | 1 | 3 | 0 |
| MariaDB, spread | radius 25: exact count | 4 | 5 | 0 | 1 | 0 |
| MariaDB, spread | radius 25 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| MariaDB, spread | radius 100: every event | 11 | 23 | 1 | 5 | 0 |
| MariaDB, spread | radius 100: exact count | 4 | 5 | 0 | 1 | 0 |
| MariaDB, spread | radius 100 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| MariaDB, spread | radius 250: every event | 34 | 41 | 1 | 5 | 0 |
| MariaDB, spread | radius 250: exact count | 4 | 5 | 0 | 1 | 0 |
| MariaDB, spread | radius 250 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| MariaDB, spread | the last tenth: exact count | 3 | 4 | 0 | 1 | 0 |
| PostgreSQL, hot | everything: exact count | 3 | 4 | 0 | 1 | 0 |
| PostgreSQL, hot | everything: every event | 48 | 51 | 1 | 4 | 0 |
| PostgreSQL, hot | block breaks: exact count | 3 | 4 | 0 | 1 | 0 |
| PostgreSQL, hot | block breaks: every event | 19 | 22 | 1 | 4 | 0 |
| PostgreSQL, hot | busiest player: exact count | 5 | 6 | 0 | 1 | 0 |
| PostgreSQL, hot | busiest player: every event | 9 | 11 | 1 | 3 | 0 |
| PostgreSQL, hot | busiest block: exact count | 4 | 5 | 0 | 1 | 0 |
| PostgreSQL, hot | busiest block: every event | 8 | 9 | 1 | 2 | 0 |
| PostgreSQL, hot | radius 40: exact count | 4 | 5 | 0 | 1 | 0 |
| PostgreSQL, hot | radius 40: every event | 8 | 9 | 1 | 2 | 0 |
| PostgreSQL, hot | stone: page of 10 | 7 | 7 | 1 | 1 | 0 |
| PostgreSQL, hot | stone: oldest 1000 | 7 | 7 | 1 | 1 | 0 |
| PostgreSQL, hot | stone: exact count | 4 | 5 | 1 | 2 | 0 |
| PostgreSQL, hot | stone: every event | 11 | 14 | 2 | 5 | 0 |
| PostgreSQL, hot | chat with a word: page of 10 | 5 | 6 | 1 | 1 | 0 |
| PostgreSQL, hot | chat with a word: oldest 1000 | 10 | 10 | 1 | 1 | 0 |
| PostgreSQL, hot | chat with a word: exact count | 8 | 10 | 1 | 3 | 0 |
| PostgreSQL, hot | chat with a word: every event | 10 | 13 | 1 | 4 | 0 |
| PostgreSQL, hot | chat with a word in radius 250: page of 10 | 6 | 6 | 1 | 1 | 0 |
| PostgreSQL, hot | chat with a word in radius 250: oldest 1000 | 6 | 6 | 1 | 1 | 0 |
| PostgreSQL, hot | chat with a word in radius 250: exact count | 4 | 5 | 1 | 2 | 0 |
| PostgreSQL, hot | chat with a word in radius 250: every event | 7 | 8 | 1 | 2 | 0 |
| PostgreSQL, hot | flag 10000 events | 20 | 21 | 0 | 1 | 0 |
| PostgreSQL, hot | purge of everything, first 10000 | 1 | 1 | 1 | 1 | 0 |
| PostgreSQL, hot | purge of the nether, first 10000 | 2 | 2 | 1 | 1 | 0 |
| PostgreSQL, hot | pack 32768 events | 81 | 20 | 3 | 4 | 0 |
| PostgreSQL, hot | network jobs | 6 | 6 | 5 | 5 | 0 |
| PostgreSQL, packed | everything: exact count | 10 | 4 | 1 | 1 | 0 |
| PostgreSQL, packed | everything: every event | 22 | 25 | 1 | 4 | 0 |
| PostgreSQL, packed | block breaks: exact count | 10 | 11 | 0 | 1 | 0 |
| PostgreSQL, packed | block breaks: every event | 22 | 25 | 1 | 4 | 0 |
| PostgreSQL, packed | busiest player: exact count | 13 | 14 | 0 | 1 | 0 |
| PostgreSQL, packed | busiest player: every event | 22 | 24 | 1 | 3 | 0 |
| PostgreSQL, packed | busiest block: exact count | 10 | 11 | 0 | 1 | 0 |
| PostgreSQL, packed | busiest block: every event | 18 | 19 | 1 | 2 | 0 |
| PostgreSQL, packed | radius 40: exact count | 10 | 11 | 0 | 1 | 0 |
| PostgreSQL, packed | radius 40: every event | 18 | 19 | 1 | 2 | 0 |
| PostgreSQL, packed | stone: page of 10 | 9 | 9 | 1 | 1 | 0 |
| PostgreSQL, packed | stone: oldest 1000 | 9 | 9 | 1 | 1 | 0 |
| PostgreSQL, packed | stone: exact count | 11 | 12 | 1 | 2 | 0 |
| PostgreSQL, packed | stone: every event | 22 | 25 | 2 | 5 | 0 |
| PostgreSQL, packed | chat with a word: page of 10 | 9 | 9 | 1 | 1 | 0 |
| PostgreSQL, packed | chat with a word: oldest 1000 | 19 | 19 | 1 | 1 | 0 |
| PostgreSQL, packed | chat with a word: exact count | 10 | 12 | 1 | 3 | 0 |
| PostgreSQL, packed | chat with a word: every event | 19 | 22 | 1 | 4 | 0 |
| PostgreSQL, packed | chat with a word in radius 250: page of 10 | 15 | 15 | 1 | 1 | 0 |
| PostgreSQL, packed | chat with a word in radius 250: oldest 1000 | 15 | 15 | 1 | 1 | 0 |
| PostgreSQL, packed | chat with a word in radius 250: exact count | 10 | 11 | 1 | 2 | 0 |
| PostgreSQL, packed | chat with a word in radius 250: every event | 16 | 17 | 1 | 2 | 0 |
| PostgreSQL, packed | flag 10000 events | 49 | 51 | 1 | 2 | 0 |
| PostgreSQL, packed | purge of everything, first 10000 | 10 | 22 | 3 | 3 | 0 |
| PostgreSQL, packed | purge of the nether, first 10000 | 142 | 142 | 3 | 3 | 0 |
| PostgreSQL, packed | network jobs | 6 | 6 | 5 | 5 | 0 |
| PostgreSQL, spread | radius 5: every event | 7 | 9 | 1 | 3 | 0 |
| PostgreSQL, spread | radius 5: exact count | 4 | 5 | 0 | 1 | 0 |
| PostgreSQL, spread | radius 5 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| PostgreSQL, spread | radius 25: every event | 7 | 9 | 1 | 3 | 0 |
| PostgreSQL, spread | radius 25: exact count | 4 | 5 | 0 | 1 | 0 |
| PostgreSQL, spread | radius 25 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| PostgreSQL, spread | radius 100: every event | 11 | 23 | 1 | 5 | 0 |
| PostgreSQL, spread | radius 100: exact count | 4 | 5 | 0 | 1 | 0 |
| PostgreSQL, spread | radius 100 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| PostgreSQL, spread | radius 250: every event | 34 | 41 | 1 | 5 | 0 |
| PostgreSQL, spread | radius 250: exact count | 4 | 5 | 0 | 1 | 0 |
| PostgreSQL, spread | radius 250 in the last tenth: exact count | 4 | 5 | 0 | 1 | 0 |
| PostgreSQL, spread | the last tenth: exact count | 3 | 4 | 0 | 1 | 0 |
