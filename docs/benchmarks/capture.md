# Recording events


[Back to the index](README.md)

- [Events through the listeners](#events-through-the-listeners)
- [Recording one event](#recording-one-event)

## Events through the listeners

Benchmark `listeners`. The load average before the runs was 2.25 to 5.6. A whole run took 108 seconds before and 13 after.

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result | Note |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| place a block | 2.188 µs | 1.664 µs | −24% | 1.531 to 3.327 | 1.319 to 2.071 | 1.014 to 9.618 | 1.002 to 6.747 | 5/5 | no clear change |   |
| water flowing into air | 1.603 µs | 2.471 µs | +54% | 1.590 to 2.922 | 2.166 to 3.292 | 1.404 to 7.806 | 1.396 to 21.48 | 5/5 | no clear change |   |
| drop an item | 1.124 µs | 2.626 µs | +134% | 0.735 to 1.353 | 1.828 to 4.227 | 0.588 to 9.708 | 0.696 to 7.829 | 5/5 | slower | A short run, likely before Java had compiled this code well. Seven longer pairs show 1.025 and 1.056 µs, which counts as the same. They are in the controls. |
| pick up an item | 1.188 µs | 1.186 µs | −0.2% | 1.068 to 1.818 | 1.100 to 1.633 | 0.959 to 3.783 | 0.951 to 7.377 | 5/5 | same |   |
| open a chest, change two stacks and close it | 19.49 µs | 17.31 µs | −11% | 13.37 to 23.41 | 13.32 to 22.03 | 10.14 to 56.52 | 10.31 to 70.76 | 5/5 | no clear change |   |
| hopper move into a chest with 1 viewer(s) | 11.69 µs | **3.214 µs** | −73% | 10.69 to 13.70 | 2.736 to 4.216 | 10.02 to 30.20 | 1.531 to 6.959 | 5/5 | faster | `logging.hoppers` is off here, as it is by default, so none of the 5,000 moves is recorded. This is what a hopper costs while players look at the chest. A move that is recorded, of an item with metadata, is measured under `Recording one event`. |
| hopper move into a chest with 10 viewer(s) | 114.5 µs | **3.220 µs** | −97% | 102.6 to 138.8 | 2.562 to 4.510 | 101.3 to 171.4 | 2.209 to 9.482 | 5/5 | faster | `logging.hoppers` is off here, as it is by default, so none of the 5,000 moves is recorded. This is what a hopper costs while players look at the chest. A move that is recorded, of an item with metadata, is measured under `Recording one event`. |
| hopper move into a chest with 50 viewer(s) | 829.2 µs | **9.649 µs** | −99% | 791.0 to 872.6 | 8.198 to 12.24 | 734.9 to 949.2 | 7.203 to 16.46 | 5/5 | faster | `logging.hoppers` is off here, as it is by default, so none of the 5,000 moves is recorded. This is what a hopper costs while players look at the chest. A move that is recorded, of an item with metadata, is measured under `Recording one event`. |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| place a block | 4096 events recorded by 4096 | 4096 events recorded by 4096 | 5/5 | equal |
| water flowing into air | 4096 events recorded by 4096 | 4096 events recorded by 4096 | 5/5 | equal |
| drop an item | 2000 events recorded by 2000 | 2000 events recorded by 2000 | 5/5 | equal |
| pick up an item | 2000 events recorded by 2000 | 2000 events recorded by 2000 | 5/5 | equal |
| open a chest, change two stacks and close it | 1000 events recorded by 500 | 1000 events recorded by 500 | 5/5 | equal |
| hopper move into a chest with 1 viewer(s) | 0 events recorded by 5000 | 0 events recorded by 5000 | 5/5 | equal |
| hopper move into a chest with 10 viewer(s) | 0 events recorded by 5000 | 0 events recorded by 5000 | 5/5 | equal |
| hopper move into a chest with 50 viewer(s) | 0 events recorded by 5000 | 0 events recorded by 5000 | 5/5 | equal |

## Recording one event

Benchmark `capture`. The load average before the runs was 2.65 to 5.11. A whole run took 32 seconds before and 32 after.

| Work | Before | After | Change | Range before | Range after | Samples before | Samples after | Runs | Result | Note |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| hopper move (50 containers open) | 433 ns | 480 ns | +11% | 305 to 527 | 330 to 505 | 295 to 1,499 | 316 to 1,680 | 5/5 | no clear change |   |
| block break (stone cube) | 2.275 µs | 1.988 µs | −13% | 1.704 to 2.497 | 1.690 to 3.592 | 1.496 to 6.566 | 1.363 to 6.978 | 5/5 | no clear change |   |
| block break (stone cube) tasksPerOp | 0 | 0 |   | 0 to 0 | 0 to 0 |   |   | 5/5 | same |   |
| kill payload | 23.86 µs | 24.05 µs | +0.8% | 23.47 to 27.68 | 23.73 to 30.64 | 23.00 to 33.60 | 23.12 to 37.65 | 5/5 | same |   |
| recorded hopper move (item with meta) | 3.579 µs | 3.216 µs | −10% | 2.821 to 4.518 | 2.936 to 3.897 | 2.572 to 7.876 | 2.538 to 6.546 | 5/5 | no clear change | `logging.hoppers` is on here and every move is recorded. The moves with players looking at the chest are another measure, under `Events through the listeners`, and record nothing. |
| chest break payload (27 items) | 112.9 µs | 111.7 µs | −1.1% | 108.5 to 117.6 | 108.9 to 123.7 | 105.5 to 137.5 | 105.7 to 149.9 | 5/5 | same |   |
| explosion (per destroyed block) | 3.395 µs | 2.546 µs | −25% | 2.600 to 4.389 | 2.404 to 4.697 | 1.346 to 7.402 | 1.470 to 12.96 | 5/5 | no clear change |   |
| rolled-back block | 1.878 µs | 1.230 µs | −35% | 1.219 to 2.271 | 1.221 to 1.477 | 1.170 to 3.492 | 1.177 to 3.163 | 5/5 | no clear change |   |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| kill payload crc32 | e34f54fc | e34f54fc | 5/5 | equal |
| chest break payload (27 items) crc32 | a3b7f4e1 | a3b7f4e1 | 5/5 | equal |
