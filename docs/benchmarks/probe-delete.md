# Deleting the packed events, three ways

[Back to the index](README.md)

Before is `28f74bb3` and after is `dc6c06ec`. Dataset `final-delete`.

The statements are fixed in the probe and the same for both builds. What it compares is three ways to delete the 65,536 events that one pass packed: 500 ids a statement, as builds up to the one before did, 5,000 ids a statement, and one range, as the builds after do. A build only brings its connection settings, so the lines that compare the builds show how much the host moves the numbers. No build deletes 5,000 ids a statement, which was tried and left out. Each value is the fastest of three tries on new tables, and each try is undone. This is one statement of a compaction and not a whole one.

## SQLite, delete 65,536 packed events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| one range instead of 500 ids a statement | 145.6 ms | **98.40 ms** | −32% | 144.1 to 178.9 | 98.10 to 99.60 | 10/10 | faster |
| 5,000 ids a statement instead of 500 ids a statement | 145.6 ms | 146.4 ms | +0.5% | 144.1 to 178.9 | 145.7 to 150.6 | 10/10 | same |
| both builds, 5,000 ids a statement | 146.7 ms | 146.3 ms | −0.3% | 145.7 to 150.6 | 146 to 149.7 | 5/5 | same |
| both builds, 500 ids a statement | 144.9 ms | 146.4 ms | +1.0% | 144.1 to 178.9 | 144.7 to 149.6 | 5/5 | same |
| both builds, one range | 98.40 ms | 98.40 ms | 0% | 98.20 to 99.60 | 98.10 to 99.10 | 5/5 | same |

## MySQL, delete 65,536 packed events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| one range instead of 500 ids a statement | 661.5 ms | **374.1 ms** | −43% | 649.6 to 681.4 | 368.4 to 388.2 | 10/10 | faster |
| 5,000 ids a statement instead of 500 ids a statement | 661.5 ms | 860.0 ms | +30% | 649.6 to 681.4 | 842 to 871.8 | 10/10 | slower |
| both builds, 5,000 ids a statement | 854.4 ms | 860.8 ms | +0.7% | 842 to 871.8 | 857.1 to 862.1 | 5/5 | same |
| both builds, 500 ids a statement | 663.9 ms | 656.5 ms | −1.1% | 659.2 to 681.4 | 649.6 to 671.1 | 5/5 | same |
| both builds, one range | 369.5 ms | 375.9 ms | +1.7% | 368.4 to 378.9 | 372.2 to 388.2 | 5/5 | same |

## MariaDB, delete 65,536 packed events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| one range instead of 500 ids a statement | 555.8 ms | **313.4 ms** | −44% | 545.4 to 574.3 | 309.5 to 328.3 | 10/10 | faster |
| 5,000 ids a statement instead of 500 ids a statement | 555.8 ms | 533.0 ms | −4.1% | 545.4 to 574.3 | 528.9 to 557.6 | 10/10 | same |
| both builds, 5,000 ids a statement | 532.6 ms | 537.3 ms | +0.9% | 528.9 to 545.9 | 531 to 557.6 | 5/5 | same |
| both builds, 500 ids a statement | 549.6 ms | 561.9 ms | +2.2% | 545.4 to 567.6 | 553.4 to 574.3 | 5/5 | same |
| both builds, one range | 313.8 ms | 312.9 ms | −0.3% | 311.7 to 324.5 | 309.5 to 328.3 | 5/5 | same |

## PostgreSQL, delete 65,536 packed events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| one range instead of 500 ids a statement | 568.5 ms | **36 ms** | −94% | 196.8 to 572.3 | 35.10 to 36.60 | 10/10 | faster |
| 5,000 ids a statement instead of 500 ids a statement | 568.5 ms | **148.6 ms** | −74% | 196.8 to 572.3 | 146 to 155.1 | 10/10 | faster |
| both builds, 5,000 ids a statement | 148.3 ms | 149.1 ms | +0.5% | 146 to 150.6 | 148.5 to 155.1 | 5/5 | same |
| both builds, 500 ids a statement | 571 ms | 563.2 ms | −1.4% | 564.4 to 571.9 | 196.8 to 572.3 | 5/5 | same |
| both builds, one range | 35.90 ms | 36.10 ms | +0.6% | 35.10 to 36.60 | 35.90 to 36.60 | 5/5 | same |
