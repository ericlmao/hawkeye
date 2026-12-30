# Compactions with another writer

[Back to the index](README.md)

Before is `28f74bb3` and after is `dc6c06ec`. Dataset `final-compaction`.

Every event is read back and compared after each round. The result is faster or slower only when every round of one build is beyond every round of the other, with at least three of each and 5% between the medians. The phases come from further rounds that time every statement, which costs a little, so they are not parts of the whole times above them. On SQLite the events are read while Java steps through them, so reading counts as Java there.

## SQLite, light, 65,536 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 74.50 MiB | **69.70 MiB** | −6.4% | 74.40 to 74.70 | 69.50 to 69.70 | 3/3 | smaller |
| whole compaction | 1,421 ms | 1,455 ms | +2.4% | 1,404 to 1,588 | 1,353 to 1,511 | 3/3 | same |
| other writer alone, median | 2.683 ms | 2.661 ms | −0.8% | 2.662 to 2.705 | 2.657 to 2.700 | 3/3 | same |
| other writer meanwhile, longest | 331.8 ms | 331.9 ms | 0% | 232.7 to 334.3 | 231.7 to 332.5 | 3/3 | same |
| other writer meanwhile, median | 3.098 ms | 3.336 ms | +7.7% | 3.031 to 3.428 | 3.209 to 3.449 | 3/3 | no clear change |

| Phase | Before | After | Change | Share before | Share after | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything in Java, mostly the encoding | 1,237 ms | 1,243 ms | +0.5% | 87.5% | 91.5% | 1,215 to 1,251 | 1,220 to 1,357 | 3/3 | same |
| delete the events | 135.3 ms | **104.1 ms** | −23% | 9.6% | 7.7% | 133.7 to 135.8 | 103.8 to 108.6 | 3/3 | faster |
| store its index rows | 40 ms | **9.700 ms** | −76% | 2.8% | 0.7% | 39.90 to 58.50 | 7.900 to 33.80 | 3/3 | faster |
| store the segment | 0.700 ms | 0.900 ms | +29% | 0.0% | 0.1% | 0.700 to 0.700 | 0.900 to 0.900 | 3/3 | slower |
| look whether there is enough to pack | 0.500 ms | 0.200 ms | −60% | 0.0% | 0.0% | 0.200 to 0.500 | 0.1000 to 0.400 | 3/3 | no clear change |
| read the events | 0 ms | 0 ms |   | 0.0% | 0.0% | 0 to 0 | 0 to 0 | 3/3 | same |
| all of them | 1,414 ms | 1,359 ms | −3.9% | 100.0% | 100.0% | 1,390 to 1,446 | 1,358 to 1,475 | 3/3 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | ff135ca755b0af3b | ff135ca755b0af3b | 3/3 | equal |
| passes | 1 | 1 | 3/3 | equal |
| batches the other writer stored meanwhile | 45 (44 to 45) | 44 (44 to 47) | 3/3 | changed |

## SQLite, mixed, 65,536 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 91.90 MiB | **87 MiB** | −5.3% | 91.90 to 91.90 | 87 to 87 | 3/3 | smaller |
| whole compaction | 1,406 ms | 1,401 ms | −0.4% | 1,379 to 1,429 | 1,370 to 1,419 | 3/3 | same |
| other writer alone, median | 2.746 ms | 2.660 ms | −3.1% | 2.693 to 2.755 | 2.650 to 2.715 | 3/3 | same |
| other writer meanwhile, longest | 332.0 ms | **231.5 ms** | −30% | 331.8 to 332.2 | 231.5 to 231.6 | 3/3 | faster |
| other writer meanwhile, median | 3.192 ms | 3.252 ms | +1.9% | 3.021 to 3.197 | 3.052 to 3.664 | 3/3 | same |

| Phase | Before | After | Change | Share before | Share after | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything in Java, mostly the encoding | 1,261 ms | 1,263 ms | +0.1% | 89.3% | 87.0% | 1,248 to 1,265 | 1,228 to 1,356 | 3/3 | same |
| delete the events | 139.4 ms | **111.3 ms** | −20% | 9.9% | 7.7% | 138.3 to 142.3 | 109.4 to 118.4 | 3/3 | faster |
| store its index rows | 10.80 ms | 12.50 ms | +16% | 0.8% | 0.9% | 10.70 to 19.40 | 9.300 to 110.9 | 3/3 | no clear change |
| store the segment | 1.400 ms | 3 ms | +114% | 0.1% | 0.2% | 1.400 to 1.500 | 2.900 to 3.700 | 3/3 | slower |
| look whether there is enough to pack | 0.200 ms | 0.200 ms | 0% | 0.0% | 0.0% | 0.1000 to 0.200 | 0.1000 to 0.600 | 3/3 | same |
| read the events | 0 ms | 0 ms |   | 0.0% | 0.0% | 0 to 0 | 0 to 0 | 3/3 | same |
| all of them | 1,412 ms | 1,452 ms | +2.8% | 100.0% | 100.0% | 1,400 to 1,428 | 1,387 to 1,491 | 3/3 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | 9819387c2a1228ed | 9819387c2a1228ed | 3/3 | equal |
| passes | 1 | 1 | 3/3 | equal |
| batches the other writer stored meanwhile | 43 (42 to 45) | 46 | 3/3 | changed |

## SQLite, heavy, 12,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 323.1 MiB | 322.2 MiB | −0.3% | 323.1 to 323.1 | 322.2 to 322.2 | 3/3 | same |
| whole compaction | 3,872 ms | 3,783 ms | −2.3% | 3,745 to 3,987 | 3,767 to 3,878 | 3/3 | same |
| other writer alone, median | 2.041 ms | 2.087 ms | +2.3% | 2.035 to 2.079 | 2.079 to 2.102 | 3/3 | same |
| other writer meanwhile, longest | 153.4 ms | **142.6 ms** | −7.0% | 150.1 to 158.2 | 141.3 to 147.2 | 3/3 | faster |
| other writer meanwhile, median | 2.674 ms | 2.616 ms | −2.2% | 2.625 to 2.675 | 2.600 to 2.661 | 3/3 | same |

| Phase | Before | After | Change | Share before | Share after | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything in Java, mostly the encoding | 3,733 ms | 3,726 ms | −0.2% | 97.5% | 97.4% | 3,666 to 3,869 | 3,723 to 3,860 | 3/3 | same |
| delete the events | 53.80 ms | **45.50 ms** | −15% | 1.4% | 1.2% | 53.50 to 54.10 | 45.10 to 45.60 | 3/3 | faster |
| store its index rows | 27.70 ms | 29.40 ms | +6.1% | 0.7% | 0.8% | 27.50 to 27.70 | 28.90 to 32.70 | 3/3 | slower |
| store the segment | 12.50 ms | 24 ms | +92% | 0.3% | 0.6% | 12.40 to 12.70 | 23.90 to 24.40 | 3/3 | slower |
| look whether there is enough to pack | 0.200 ms | 0.200 ms | 0% | 0.0% | 0.0% | 0.200 to 0.200 | 0.200 to 0.200 | 3/3 | same |
| read the events | 0.1000 ms | 0.1000 ms | 0% | 0.0% | 0.0% | 0.1000 to 0.1000 | 0.1000 to 0.1000 | 3/3 | same |
| all of them | 3,828 ms | 3,824 ms | −0.1% | 100.0% | 100.0% | 3,760 to 3,963 | 3,822 to 3,963 | 3/3 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | e344e57d4f8ec870 | e344e57d4f8ec870 | 3/3 | equal |
| passes | 2 | 2 | 3/3 | equal |
| batches the other writer stored meanwhile | 149 (144 to 151) | 145 (145 to 148) | 3/3 | changed |

## MySQL, light, 65,536 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 105.2 MiB | **95.10 MiB** | −9.6% | 105.2 to 105.2 | 95.10 to 95.10 | 3/3 | smaller |
| whole compaction | 2,012 ms | **1,844 ms** | −8.4% | 1,997 to 2,045 | 1,772 to 1,907 | 3/3 | faster |
| other writer alone, median | 3.142 ms | 3.011 ms | −4.2% | 3.084 to 3.213 | 3.005 to 3.941 | 3/3 | same |
| other writer meanwhile, longest | 48.91 ms | 39.42 ms | −19% | 26.30 to 78.13 | 26.92 to 51.58 | 3/3 | no clear change |
| other writer meanwhile, median | 3.944 ms | 3.719 ms | −5.7% | 3.720 to 3.954 | 3.573 to 3.876 | 3/3 | no clear change |

| Phase | Before | After | Change | Share before | Share after | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything in Java, mostly the encoding | 1,175 ms | 1,210 ms | +3.0% | 60.0% | 66.1% | 1,170 to 1,181 | 1,160 to 1,308 | 3/3 | same |
| delete the events | 587.3 ms | **400.2 ms** | −32% | 30.0% | 21.9% | 586.3 to 588.8 | 397.4 to 430.1 | 3/3 | faster |
| read the events | 53.20 ms | 62.90 ms | +18% | 2.7% | 3.4% | 53 to 53.70 | 58.50 to 75.70 | 3/3 | slower |
| store the segment | 61.20 ms | 55.90 ms | −8.7% | 3.1% | 3.1% | 57.80 to 76.60 | 53.40 to 60.10 | 3/3 | no clear change |
| check them in the transaction | 48.40 ms | 50.90 ms | +5.2% | 2.5% | 2.8% | 47.80 to 48.60 | 49.50 to 52 | 3/3 | slower |
| commit | 22 ms | 43.50 ms | +98% | 1.1% | 2.4% | 21.20 to 43 | 41.50 to 46 | 3/3 | no clear change |
| look whether there is enough to pack | 4.900 ms | 4.900 ms | 0% | 0.3% | 0.3% | 4.900 to 7.400 | 4.900 to 4.900 | 3/3 | same |
| store its index rows | 2.800 ms | 3 ms | +7.1% | 0.1% | 0.2% | 2.600 to 2.800 | 2.900 to 3.500 | 3/3 | slower |
| all of them | 1,957 ms | **1,831 ms** | −6.5% | 100.0% | 100.0% | 1,954 to 1,990 | 1,804 to 1,945 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | ff135ca755b0af3b | ff135ca755b0af3b | 3/3 | equal |
| passes | 1 | 1 | 3/3 | equal |
| batches the other writer stored meanwhile | 80 (74 to 82) | 72 (71 to 76) | 3/3 | changed |

## MySQL, mixed, 65,536 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 127.6 MiB | **117.7 MiB** | −7.8% | 127.6 to 127.6 | 117.7 to 117.7 | 3/3 | smaller |
| whole compaction | 2,087 ms | **1,927 ms** | −7.7% | 2,081 to 2,095 | 1,897 to 1,940 | 3/3 | faster |
| other writer alone, median | 3.087 ms | 2.998 ms | −2.9% | 2.875 to 3.095 | 2.849 to 3.181 | 3/3 | same |
| other writer meanwhile, longest | 161.4 ms | 161.8 ms | +0.3% | 33.97 to 168.1 | 27.05 to 162.5 | 3/3 | same |
| other writer meanwhile, median | 3.820 ms | 3.665 ms | −4.1% | 3.663 to 3.884 | 3.628 to 3.773 | 3/3 | same |

| Phase | Before | After | Change | Share before | Share after | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything in Java, mostly the encoding | 1,244 ms | 1,241 ms | −0.3% | 58.4% | 64.0% | 1,244 to 1,264 | 1,237 to 1,356 | 3/3 | same |
| delete the events | 640.3 ms | **442.5 ms** | −31% | 30.1% | 22.8% | 615.3 to 652.1 | 424.2 to 447.2 | 3/3 | faster |
| store the segment | 91.20 ms | 95.20 ms | +4.4% | 4.3% | 4.9% | 90 to 104.9 | 83.70 to 142.4 | 3/3 | same |
| read the events | 55.10 ms | 69.10 ms | +25% | 2.6% | 3.6% | 54.60 to 56.30 | 63 to 70.70 | 3/3 | slower |
| check them in the transaction | 48.60 ms | 50.60 ms | +4.1% | 2.3% | 2.6% | 47.70 to 50 | 50.40 to 64 | 3/3 | same |
| commit | 31.20 ms | 30.80 ms | −1.3% | 1.5% | 1.6% | 28 to 32.60 | 30.60 to 32.10 | 3/3 | same |
| look whether there is enough to pack | 5.100 ms | 5.200 ms | +2.0% | 0.2% | 0.3% | 5.100 to 5.300 | 5.100 to 5.300 | 3/3 | same |
| store its index rows | 2.700 ms | 3.300 ms | +22% | 0.1% | 0.2% | 2.700 to 2.900 | 2.900 to 3.700 | 3/3 | no clear change |
| all of them | 2,131 ms | **1,937 ms** | −9.1% | 100.0% | 100.0% | 2,111 to 2,131 | 1,924 to 2,096 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | 9819387c2a1228ed | 9819387c2a1228ed | 3/3 | equal |
| passes | 1 | 1 | 3/3 | equal |
| batches the other writer stored meanwhile | 77 (77 to 79) | 72 (71 to 78) | 3/3 | changed |

## MySQL, heavy, 12,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 447.8 MiB | **425.2 MiB** | −5.0% | 447.8 to 447.8 | 425.2 to 425.2 | 3/3 | smaller |
| whole compaction | 5,414 ms | 5,328 ms | −1.6% | 5,067 to 5,578 | 5,142 to 5,354 | 3/3 | same |
| other writer alone, median | 3.422 ms | **3.243 ms** | −5.2% | 3.350 to 3.433 | 3.186 to 3.273 | 3/3 | faster |
| other writer meanwhile, longest | 1,131 ms | 983.5 ms | −13% | 161.3 to 1,724 | 198.0 to 1,500 | 3/3 | no clear change |
| other writer meanwhile, median | 4.278 ms | 4.196 ms | −1.9% | 4.265 to 4.360 | 4.063 to 4.222 | 3/3 | same |

| Phase | Before | After | Change | Share before | Share after | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything in Java, mostly the encoding | 3,805 ms | 3,738 ms | −1.8% | 70.1% | 71.4% | 3,653 to 3,913 | 3,733 to 3,822 | 3/3 | same |
| store the segment | 551.6 ms | 556.7 ms | +0.9% | 10.2% | 10.6% | 544.2 to 566.4 | 538.9 to 564 | 3/3 | same |
| read the events | 255.6 ms | 295.2 ms | +15% | 4.7% | 5.6% | 213.3 to 447.9 | 202 to 308.6 | 3/3 | no clear change |
| commit | 278 ms | 270.8 ms | −2.6% | 5.1% | 5.2% | 266.9 to 278.4 | 264.4 to 283 | 3/3 | same |
| check them in the transaction | 200.7 ms | 167.8 ms | −16% | 3.7% | 3.2% | 200.1 to 213.6 | 163.9 to 258.5 | 3/3 | no clear change |
| look whether there is enough to pack | 5.700 ms | 5.800 ms | +1.8% | 0.1% | 0.1% | 5.600 to 76.90 | 5.400 to 252.3 | 3/3 | same |
| delete the events | 324.2 ms | **168.5 ms** | −48% | 6.0% | 3.2% | 225.2 to 452 | 168.2 to 198.8 | 3/3 | faster |
| store its index rows | 22.10 ms | 16.40 ms | −26% | 0.4% | 0.3% | 16.90 to 24 | 13.20 to 26.40 | 3/3 | no clear change |
| all of them | 5,426 ms | 5,237 ms | −3.5% | 100.0% | 100.0% | 5,376 to 5,739 | 5,125 to 5,660 | 3/3 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | e344e57d4f8ec870 | e344e57d4f8ec870 | 3/3 | equal |
| passes | 2 | 2 | 3/3 | equal |
| batches the other writer stored meanwhile | 158 (84 to 209) | 157 (102 to 201) | 3/3 | changed |

## MariaDB, light, 65,536 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 105.1 MiB | **95.10 MiB** | −9.5% | 105.1 to 105.2 | 95.10 to 95.10 | 3/3 | smaller |
| whole compaction | 1,835 ms | **1,665 ms** | −9.2% | 1,825 to 1,846 | 1,661 to 1,672 | 3/3 | faster |
| other writer alone, median | 1.841 ms | **1.661 ms** | −9.8% | 1.822 to 1.896 | 1.614 to 1.784 | 3/3 | faster |
| other writer meanwhile, longest | 17.24 ms | 121.1 ms | +602% | 9.690 to 77.21 | 109.2 to 126.2 | 3/3 | slower |
| other writer meanwhile, median | 2.396 ms | 2.404 ms | +0.3% | 2.320 to 2.429 | 2.296 to 2.490 | 3/3 | same |

| Phase | Before | After | Change | Share before | Share after | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything in Java, mostly the encoding | 1,154 ms | 1,157 ms | +0.3% | 61.6% | 68.2% | 1,150 to 1,165 | 1,146 to 1,344 | 3/3 | same |
| delete the events | 551.6 ms | **361 ms** | −35% | 29.4% | 21.3% | 527.8 to 566.7 | 355.9 to 369.8 | 3/3 | faster |
| read the events | 56.30 ms | 65.40 ms | +16% | 3.0% | 3.9% | 55.40 to 56.80 | 64.40 to 65.70 | 3/3 | slower |
| check them in the transaction | 49.10 ms | 52.80 ms | +7.5% | 2.6% | 3.1% | 49 to 51.30 | 52.30 to 54.40 | 3/3 | slower |
| store the segment | 55.50 ms | **50.30 ms** | −9.4% | 3.0% | 3.0% | 54.70 to 58.40 | 50 to 53.90 | 3/3 | faster |
| look whether there is enough to pack | 3.800 ms | 3.700 ms | −2.6% | 0.2% | 0.2% | 3.800 to 3.900 | 3.700 to 3.900 | 3/3 | same |
| commit | 0.700 ms | 2.300 ms | +229% | 0.0% | 0.1% | 0.600 to 0.700 | 1.800 to 3 | 3/3 | slower |
| store its index rows | 2 ms | 2.400 ms | +20% | 0.1% | 0.1% | 1.900 to 2 | 2.200 to 2.400 | 3/3 | slower |
| all of them | 1,873 ms | 1,696 ms | −9.5% | 100.0% | 100.0% | 1,860 to 1,888 | 1,692 to 1,880 | 3/3 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | ff135ca755b0af3b | ff135ca755b0af3b | 3/3 | equal |
| passes | 1 | 1 | 3/3 | equal |
| batches the other writer stored meanwhile | 80 (76 to 80) | 61 (60 to 67) | 3/3 | changed |

## MariaDB, mixed, 65,536 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 127.6 MiB | **117.7 MiB** | −7.8% | 127.6 to 127.6 | 117.7 to 117.7 | 3/3 | smaller |
| whole compaction | 1,921 ms | **1,777 ms** | −7.5% | 1,913 to 1,963 | 1,763 to 1,812 | 3/3 | faster |
| other writer alone, median | 1.846 ms | **1.714 ms** | −7.2% | 1.821 to 1.899 | 1.680 to 1.753 | 3/3 | faster |
| other writer meanwhile, longest | 41.82 ms | 156.5 ms | +274% | 16.99 to 157.9 | 134.5 to 162.0 | 3/3 | no clear change |
| other writer meanwhile, median | 2.608 ms | **2.447 ms** | −6.2% | 2.531 to 2.630 | 2.432 to 2.458 | 3/3 | faster |

| Phase | Before | After | Change | Share before | Share after | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything in Java, mostly the encoding | 1,223 ms | 1,198 ms | −2.1% | 62.2% | 67.1% | 1,218 to 1,227 | 1,192 to 1,214 | 3/3 | same |
| delete the events | 544.3 ms | **360 ms** | −34% | 27.7% | 20.2% | 527.5 to 554.3 | 342.1 to 366.7 | 3/3 | faster |
| store the segment | 92.30 ms | 91.10 ms | −1.3% | 4.7% | 5.1% | 91.80 to 93 | 88.30 to 93.10 | 3/3 | same |
| read the events | 57.20 ms | 66.80 ms | +17% | 2.9% | 3.7% | 57.20 to 57.30 | 66.70 to 68.80 | 3/3 | slower |
| check them in the transaction | 49.10 ms | 53.70 ms | +9.4% | 2.5% | 3.0% | 48.50 to 49.60 | 52.50 to 53.80 | 3/3 | slower |
| commit | 0.600 ms | 4.700 ms | +683% | 0.0% | 0.3% | 0.500 to 0.700 | 3.600 to 5 | 3/3 | slower |
| look whether there is enough to pack | 3.900 ms | 4.100 ms | +5.1% | 0.2% | 0.2% | 3.900 to 3.900 | 4 to 4.300 | 3/3 | slower |
| store its index rows | 1.800 ms | 2.400 ms | +33% | 0.1% | 0.1% | 1.800 to 1.900 | 2.200 to 2.400 | 3/3 | slower |
| all of them | 1,966 ms | **1,786 ms** | −9.2% | 100.0% | 100.0% | 1,961 to 1,981 | 1,755 to 1,799 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | 9819387c2a1228ed | 9819387c2a1228ed | 3/3 | equal |
| passes | 1 | 1 | 3/3 | equal |
| batches the other writer stored meanwhile | 78 (69 to 82) | 72 (67 to 72) | 3/3 | changed |

## MariaDB, heavy, 12,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 447.8 MiB | **425.2 MiB** | −5.0% | 447.8 to 447.8 | 425.2 to 425.2 | 3/3 | smaller |
| whole compaction | 6,868 ms | 6,603 ms | −3.9% | 6,791 to 6,877 | 6,109 to 6,736 | 3/3 | same |
| other writer alone, median | 1.833 ms | 1.931 ms | +5.3% | 1.802 to 2.138 | 1.787 to 2.203 | 3/3 | no clear change |
| other writer meanwhile, longest | 1,437 ms | **19.47 ms** | −99% | 701.7 to 2,073 | 19.21 to 128.6 | 3/3 | faster |
| other writer meanwhile, median | 2.537 ms | 2.437 ms | −3.9% | 2.413 to 2.639 | 2.413 to 2.524 | 3/3 | same |

| Phase | Before | After | Change | Share before | Share after | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything in Java, mostly the encoding | 3,666 ms | 3,764 ms | +2.7% | 57.9% | 56.5% | 3,605 to 3,671 | 3,724 to 4,076 | 3/3 | same |
| read the events | 603.6 ms | 697.6 ms | +16% | 9.5% | 10.5% | 482.5 to 1,139 | 616.1 to 1,239 | 3/3 | no clear change |
| delete the events | 681.8 ms | 676 ms | −0.9% | 10.8% | 10.1% | 657.2 to 712.5 | 624.8 to 891.8 | 3/3 | same |
| check them in the transaction | 536 ms | 616.3 ms | +15% | 8.5% | 9.2% | 524.3 to 560.5 | 591.8 to 708.9 | 3/3 | slower |
| store the segment | 510.7 ms | 531.2 ms | +4.0% | 8.1% | 8.0% | 485.1 to 515.7 | 508.2 to 568.8 | 3/3 | same |
| look whether there is enough to pack | 326.4 ms | **137 ms** | −58% | 5.2% | 2.1% | 316.6 to 351 | 6.200 to 243.3 | 3/3 | faster |
| store its index rows | 9.200 ms | 10 ms | +8.7% | 0.1% | 0.2% | 6.500 to 14.90 | 6.100 to 16.90 | 3/3 | no clear change |
| commit | 1.300 ms | 3.100 ms | +138% | 0.0% | 0.0% | 1.300 to 1.500 | 2 to 3.800 | 3/3 | slower |
| all of them | 6,335 ms | 6,665 ms | +5.2% | 100.0% | 100.0% | 6,168 to 6,877 | 6,606 to 6,992 | 3/3 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | e344e57d4f8ec870 | e344e57d4f8ec870 | 3/3 | equal |
| passes | 2 | 2 | 3/3 | equal |
| batches the other writer stored meanwhile | 198 (193 to 263) | 265 (264 to 287) | 3/3 | changed |

## PostgreSQL, light, 65,536 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 104.7 MiB | 103.6 MiB | −1.1% | 104.7 to 104.7 | 103.6 to 103.6 | 3/3 | same |
| whole compaction | 1,525 ms | **1,406 ms** | −7.8% | 1,522 to 1,600 | 1,405 to 1,418 | 3/3 | faster |
| other writer alone, median | 3.989 ms | 3.755 ms | −5.9% | 3.766 to 4.820 | 3.724 to 3.911 | 3/3 | no clear change |
| other writer meanwhile, longest | 30.68 ms | 11.43 ms | −63% | 17.65 to 158.7 | 11.27 to 20.09 | 3/3 | no clear change |
| other writer meanwhile, median | 4.695 ms | 4.485 ms | −4.5% | 4.537 to 5.372 | 4.434 to 4.600 | 3/3 | same |

| Phase | Before | After | Change | Share before | Share after | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything in Java, mostly the encoding | 1,221 ms | 1,187 ms | −2.8% | 78.2% | 83.6% | 1,193 to 1,331 | 1,180 to 1,205 | 3/3 | same |
| read the events | 80.20 ms | 88.10 ms | +9.9% | 5.1% | 6.2% | 76.30 to 80.40 | 74.80 to 94.60 | 3/3 | no clear change |
| check them in the transaction | 67.60 ms | 70.40 ms | +4.1% | 4.3% | 5.0% | 65 to 71.80 | 70.20 to 74.20 | 3/3 | same |
| delete the events | 169.2 ms | **37.50 ms** | −78% | 10.8% | 2.6% | 162.5 to 170.9 | 37.30 to 37.50 | 3/3 | faster |
| store the segment | 20 ms | 18.40 ms | −8.0% | 1.3% | 1.3% | 19.80 to 22.60 | 18.20 to 20.60 | 3/3 | no clear change |
| look whether there is enough to pack | 12 ms | 11.90 ms | −0.8% | 0.8% | 0.8% | 11.90 to 12.30 | 11.80 to 12 | 3/3 | same |
| store its index rows | 4.100 ms | 3.900 ms | −4.9% | 0.3% | 0.3% | 3.900 to 4.300 | 3.900 to 4 | 3/3 | same |
| commit | 0.600 ms | 0.500 ms | −17% | 0.0% | 0.0% | 0.500 to 1.700 | 0.500 to 0.600 | 3/3 | no clear change |
| session settings | not sent | 0.200 ms |   | 0.0% | 0.0% |   | 0.200 to 0.300 | 3/3 | slower |
| all of them | 1,561 ms | **1,420 ms** | −9.1% | 100.0% | 100.0% | 1,548 to 1,693 | 1,409 to 1,435 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | ff135ca755b0af3b | ff135ca755b0af3b | 3/3 | equal |
| passes | 1 | 1 | 3/3 | equal |
| batches the other writer stored meanwhile | 57 (56 to 59) | 56 (54 to 57) | 3/3 | changed |

## PostgreSQL, mixed, 65,536 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 134.9 MiB | 133.7 MiB | −0.9% | 134.9 to 134.9 | 133.7 to 133.7 | 3/3 | same |
| whole compaction | 1,641 ms | 1,560 ms | −5.0% | 1,620 to 1,680 | 1,543 to 1,722 | 3/3 | same |
| other writer alone, median | 3.744 ms | 3.944 ms | +5.3% | 3.744 to 3.777 | 3.841 to 3.991 | 3/3 | slower |
| other writer meanwhile, longest | 77.69 ms | 49.94 ms | −36% | 10.12 to 79.46 | 10.86 to 194.4 | 3/3 | no clear change |
| other writer meanwhile, median | 4.554 ms | 5.174 ms | +14% | 4.509 to 5.279 | 5.170 to 5.220 | 3/3 | no clear change |

| Phase | Before | After | Change | Share before | Share after | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything in Java, mostly the encoding | 1,259 ms | 1,193 ms | −5.3% | 74.5% | 78.4% | 1,204 to 1,266 | 1,191 to 1,293 | 3/3 | no clear change |
| read the events | 123.2 ms | 143.1 ms | +16% | 7.3% | 9.4% | 121.7 to 130.3 | 135.6 to 149.2 | 3/3 | slower |
| check them in the transaction | 65.60 ms | 72.50 ms | +11% | 3.9% | 4.8% | 64.20 to 66.20 | 71.80 to 76.10 | 3/3 | slower |
| delete the events | 175.5 ms | **52.80 ms** | −70% | 10.4% | 3.5% | 174.8 to 180.3 | 52.60 to 53.70 | 3/3 | faster |
| store the segment | 44 ms | 46.30 ms | +5.2% | 2.6% | 3.0% | 43.60 to 45.30 | 45.20 to 46.30 | 3/3 | no clear change |
| look whether there is enough to pack | 11.90 ms | 12 ms | +0.8% | 0.7% | 0.8% | 11.90 to 11.90 | 11.80 to 12 | 3/3 | same |
| store its index rows | 4.500 ms | 4.500 ms | 0% | 0.3% | 0.3% | 4.400 to 4.700 | 4.300 to 4.600 | 3/3 | same |
| commit | 0.700 ms | 0.500 ms | −29% | 0.0% | 0.0% | 0.500 to 0.700 | 0.500 to 0.600 | 3/3 | no clear change |
| session settings | not sent | 0.200 ms |   | 0.0% | 0.0% |   | 0.200 to 0.300 | 3/3 | slower |
| all of them | 1,690 ms | 1,522 ms | −10.0% | 100.0% | 100.0% | 1,628 to 1,697 | 1,521 to 1,631 | 3/3 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | 9819387c2a1228ed | 9819387c2a1228ed | 3/3 | equal |
| passes | 1 | 1 | 3/3 | equal |
| batches the other writer stored meanwhile | 62 (61 to 65) | 60 (57 to 61) | 3/3 | changed |

## PostgreSQL, heavy, 12,000 events

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated by the archiving thread | 560.3 MiB | **458.4 MiB** | −18% | 560.3 to 560.3 | 458.4 to 458.4 | 3/3 | smaller |
| whole compaction | 5,617 ms | **5,098 ms** | −9.2% | 5,512 to 5,669 | 5,075 to 5,130 | 3/3 | faster |
| other writer alone, median | 3.780 ms | 3.750 ms | −0.8% | 3.699 to 4.093 | 3.537 to 4.321 | 3/3 | same |
| other writer meanwhile, longest | 31.86 ms | 21.52 ms | −32% | 22.18 to 950.6 | 17.20 to 1,400 | 3/3 | no clear change |
| other writer meanwhile, median | 4.983 ms | 4.637 ms | −6.9% | 4.568 to 5.262 | 4.468 to 4.897 | 3/3 | no clear change |

| Phase | Before | After | Change | Share before | Share after | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| everything in Java, mostly the encoding | 3,861 ms | 3,827 ms | −0.9% | 69.5% | 73.4% | 3,830 to 3,867 | 3,782 to 3,881 | 3/3 | same |
| read the events | 999.8 ms | **701.7 ms** | −30% | 18.0% | 13.5% | 974 to 1,029 | 673.7 to 791.1 | 3/3 | faster |
| store the segment | 353.9 ms | 344 ms | −2.8% | 6.4% | 6.6% | 345.9 to 354.4 | 343.9 to 358.3 | 3/3 | same |
| delete the events | 277.5 ms | **255.6 ms** | −7.9% | 5.0% | 4.9% | 272.7 to 397.8 | 254.5 to 259.4 | 3/3 | faster |
| check them in the transaction | 13.50 ms | 14 ms | +3.7% | 0.2% | 0.3% | 13.30 to 13.80 | 13.70 to 14.20 | 3/3 | same |
| store its index rows | 13.30 ms | 13 ms | −2.3% | 0.2% | 0.2% | 12.90 to 13.30 | 12.90 to 13.20 | 3/3 | same |
| look whether there is enough to pack | 4.200 ms | 4.100 ms | −2.4% | 0.1% | 0.1% | 3.900 to 5.200 | 4 to 4.400 | 3/3 | same |
| commit | 1.300 ms | 1.100 ms | −15% | 0.0% | 0.0% | 1 to 7.600 | 1 to 1.200 | 3/3 | no clear change |
| session settings | not sent | 0.500 ms |   | 0.0% | 0.0% |   | 0.400 to 0.600 | 3/3 | slower |
| all of them | 5,554 ms | **5,214 ms** | −6.1% | 100.0% | 100.0% | 5,481 to 5,632 | 5,091 to 5,265 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| digest | e344e57d4f8ec870 | e344e57d4f8ec870 | 3/3 | equal |
| passes | 2 | 2 | 3/3 | equal |
| batches the other writer stored meanwhile | 181 (161 to 222) | 200 (104 to 202) | 3/3 | changed |
