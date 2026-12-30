# Size of the archive

[Back to the index](README.md)

Before is `28f74bb3` and after is `dc6c06ec`. Dataset `final-status`.

Each value is the median of one JVM. The result is faster or slower only when every JVM of one build is beyond every JVM of the other, with at least three of each and 5% between the medians.

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| size of the archive on MySQL, 40 segments of 6910 KiB | 3,386 ms | **26.13 ms** | −99.2% | 3,341 to 3,401 | 25.70 to 26.73 | 3/3 | faster |
| size of the archive on MariaDB, 40 segments of 6910 KiB | 3,757 ms | **26.24 ms** | −99.3% | 3,682 to 3,777 | 25.59 to 26.86 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| size of the archive on MySQL, 40 segments of 6910 KiB, pages requested | 17,532 (17,531 to 17,583) | 67 | 3/3 | changed |
| size of the archive on MySQL, 40 segments of 6910 KiB, pages read from disk | 13,600 (13,600 to 13,606) | 0 | 3/3 | changed |
| size of the archive on MariaDB, 40 segments of 6910 KiB, pages requested | 17,372 | 24 | 3/3 | changed |
| size of the archive on MariaDB, 40 segments of 6910 KiB, pages read from disk | 14,563 (14,552 to 14,565) | 0 | 3/3 | changed |
