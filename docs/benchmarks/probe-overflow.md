# Counting items without room

[Back to the index](README.md)

Before is `28f74bb3` and after is `dc6c06ec`. Dataset `final-overflow`.

The result is faster or slower only when every round of one build is beyond every round of the other, with at least three of each and 5% between the medians.

## One, 100 containers

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| count | 23.30 ms | **1.700 ms** | −93% | 23.20 to 34.50 | 1.300 to 3.200 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| stacks | 2,673 | 2,673 | 3/3 | equal |

## Few, 100 containers

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| count | 25.60 ms | **1.400 ms** | −95% | 25 to 28 | 1.300 to 2.700 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| stacks | 2,673 | 2,673 | 3/3 | equal |

## Distinct, 100 containers

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| count | 151.7 ms | **3.400 ms** | −98% | 151.3 to 192 | 3.300 to 4.800 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| stacks | 2,673 | 2,673 | 3/3 | equal |

## One, 300 containers

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| count | 233 ms | **3.800 ms** | −98% | 224.8 to 254 | 3.800 to 7 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| stacks | 8,073 | 8,073 | 3/3 | equal |

## Few, 300 containers

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| count | 263.9 ms | **4 ms** | −98% | 262.2 to 315.6 | 3.700 to 7.200 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| stacks | 8,073 | 8,073 | 3/3 | equal |

## Distinct, 300 containers

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| count | 1,455 ms | **10.70 ms** | −99.3% | 1,450 to 1,687 | 10.40 to 26.50 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| stacks | 8,073 | 8,073 | 3/3 | equal |
