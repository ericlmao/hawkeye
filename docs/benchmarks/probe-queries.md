# Queries, two builds on the same tables

[Back to the index](README.md)

Before is `28f74bb3` and after is `dc6c06ec`. Dataset `final-queries`.

Both builds ran in turn in one JVM, and again in a second JVM that loads them in the other order. The result is faster or slower only when both JVMs agree on more than 5% in at least 80% of the pairs.

The change is the mean of the two JVMs' medians of pairs, so it can differ from the change of the two medians beside it. Runs 5 to 9, in the second part, are before PostgreSQL changes a prepared statement to a plan for any values. The other times are after that change.

## SQLite, hot

| Work | Before | After | Change | Range before | Range after | Slower pairs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 0.488 ms | 0.450 ms | −0.6% | 0.352 to 0.537 | 0.325 to 0.721 | 11 of 22 | same |
| everything: oldest 1000 | 2.757 ms | 2.651 ms | −4.8% | 1.824 to 3.855 | 1.549 to 3.821 | 11 of 22 | same |
| everything: exact count | 31.70 ms | 31.73 ms | +0.1% | 30.98 to 32.99 | 30.88 to 32.76 | 13 of 22 | same |
| everything: every event | 249.5 ms | 269.3 ms | +9.7% | 230.4 to 306.2 | 248.9 to 331.0 | 18 of 22 | same |
| block breaks: page of 10 | 0.304 ms | 0.327 ms | 0% | 0.268 to 0.509 | 0.268 to 0.526 | 11 of 22 | same |
| block breaks: oldest 1000 | 1.758 ms | 1.917 ms | +6.6% | 1.700 to 2.163 | 1.806 to 2.586 | 20 of 22 | same |
| block breaks: exact count | 36.03 ms | 36.14 ms | +0.2% | 35.48 to 36.60 | 35.17 to 36.86 | 12 of 22 | same |
| block breaks: every event | 93.03 ms | 102.0 ms | +8.6% | 89.72 to 105.6 | 94.87 to 112.9 | 20 of 22 | slower |
| busiest player: page of 10 | 0.312 ms | 0.317 ms | +3.4% | 0.288 to 0.369 | 0.293 to 0.376 | 14 of 22 | same |
| busiest player: oldest 1000 | 1.923 ms | 1.973 ms | +2.0% | 1.856 to 2.159 | 1.890 to 2.052 | 16 of 22 | same |
| busiest player: exact count | 2.001 ms | 2.016 ms | +1.7% | 1.866 to 2.673 | 1.866 to 2.666 | 11 of 22 | same |
| busiest player: every event | 5.547 ms | 6.397 ms | +11% | 5.147 to 7.098 | 5.503 to 11.82 | 14 of 22 | same |
| busiest block: page of 10 | 0.278 ms | 0.279 ms | +0.5% | 0.250 to 0.372 | 0.249 to 0.361 | 12 of 22 | same |
| busiest block: oldest 1000 | 0.284 ms | 0.300 ms | +5.1% | 0.260 to 0.342 | 0.264 to 0.335 | 14 of 22 | same |
| busiest block: exact count | 0.203 ms | 0.234 ms | +8.8% | 0.185 to 0.281 | 0.208 to 0.275 | 18 of 22 | same |
| busiest block: every event | 0.281 ms | 0.378 ms | +34% | 0.260 to 0.353 | 0.347 to 0.459 | 22 of 22 | slower |
| radius 40: page of 10 | 1.576 ms | 1.547 ms | +2.0% | 1.402 to 2.354 | 1.427 to 2.483 | 16 of 22 | same |
| radius 40: oldest 1000 | 4.655 ms | 4.614 ms | +1.0% | 4.383 to 6.092 | 4.402 to 5.253 | 11 of 22 | same |
| radius 40: exact count | 0.976 ms | 0.998 ms | +2.0% | 0.939 to 1.405 | 0.974 to 1.276 | 18 of 22 | same |
| radius 40: every event | 4.905 ms | 5.343 ms | +8.1% | 4.822 to 11.92 | 5.164 to 6.716 | 18 of 22 | same |
| stone: page of 10 | 0.440 ms | **0.270 ms** | −39% | 0.417 to 0.651 | 0.247 to 0.312 | 0 of 22 | faster |
| stone: oldest 1000 | 3.186 ms | **3.024 ms** | −5.6% | 2.903 to 3.954 | 2.769 to 3.556 | 3 of 22 | faster |
| stone: exact count | 36.53 ms | 36.28 ms | −0.7% | 35.93 to 37.24 | 35.54 to 36.85 | 8 of 22 | same |
| stone: every event | 52.62 ms | 54.85 ms | +3.8% | 51.88 to 57.25 | 53.64 to 59.16 | 19 of 22 | same |
| chat with a word: page of 10 | 8.172 ms | **3.119 ms** | −62% | 7.980 to 11.52 | 3.002 to 4.317 | 0 of 22 | faster |
| chat with a word: oldest 1000 | 41.79 ms | 42.98 ms | +2.3% | 41.00 to 49.12 | 42.27 to 47.48 | 19 of 22 | same |
| chat with a word: exact count | 39.22 ms | 40.56 ms | +3.3% | 38.19 to 42.20 | 40.21 to 44.44 | 22 of 22 | same |
| chat with a word: every event | 41.71 ms | 42.70 ms | +2.8% | 41.19 to 43.16 | 42.19 to 44.63 | 21 of 22 | same |
| chat with a word in radius 250: page of 10 | 2.489 ms | 2.527 ms | +1.9% | 2.357 to 3.186 | 2.409 to 3.728 | 12 of 22 | same |
| chat with a word in radius 250: oldest 1000 | 2.519 ms | 2.606 ms | +1.5% | 2.363 to 2.930 | 2.447 to 3.062 | 12 of 22 | same |
| chat with a word in radius 250: exact count | 2.374 ms | 2.452 ms | +2.6% | 2.275 to 2.913 | 2.319 to 2.893 | 13 of 22 | same |
| chat with a word in radius 250: every event | 2.409 ms | 2.510 ms | +3.6% | 2.336 to 3.140 | 2.445 to 4.016 | 18 of 22 | same |
| everything: a page in the middle | 0.191 ms | 0.204 ms | +5.0% | 0.182 to 0.227 | 0.183 to 0.275 | 14 of 22 | same |
| newest id | 0.0540 ms | 0.0525 ms | −2.8% | 0.0490 to 0.0780 | 0.0480 to 0.0850 | 6 of 22 | same |
| flag 10000 events | 30.51 ms | 30.76 ms | +0.8% | 30.19 to 35.94 | 30.29 to 31.80 | 17 of 22 | same |
| purge of everything, first 10000 | 22.32 ms | 22.34 ms | +0.1% | 22.12 to 23.46 | 22.09 to 23.05 | 12 of 22 | same |
| purge of the nether, first 10000 | 31.18 ms | 31.33 ms | 0% | 30.48 to 33.31 | 30.59 to 32.90 | 10 of 22 | same |

## SQLite, packed

| Work | Before | After | Change | Range before | Range after | Slower pairs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 1.697 ms | 1.716 ms | +0.9% | 0.994 to 2.251 | 1.108 to 2.195 | 14 of 22 | same |
| everything: oldest 1000 | 5.458 ms | 5.367 ms | +6.0% | 3.946 to 20.95 | 4.094 to 12.31 | 13 of 22 | same |
| everything: exact count | 7.974 ms | **0.466 ms** | −94% | 7.617 to 20.73 | 0.322 to 1.194 | 0 of 22 | faster |
| everything: every event | 142.4 ms | 143.5 ms | −0.6% | 113.0 to 180.5 | 109.3 to 171.8 | 12 of 22 | same |
| block breaks: page of 10 | 0.779 ms | 0.777 ms | +1.5% | 0.559 to 1.005 | 0.564 to 0.881 | 15 of 22 | same |
| block breaks: oldest 1000 | 3.452 ms | 3.469 ms | +1.0% | 3.344 to 4.746 | 3.347 to 8.359 | 12 of 22 | same |
| block breaks: exact count | 8.756 ms | 8.735 ms | +1.8% | 8.204 to 17.73 | 8.325 to 13.45 | 13 of 22 | same |
| block breaks: every event | 45.31 ms | 49.04 ms | +1.6% | 42.55 to 67.10 | 38.55 to 62.41 | 14 of 22 | same |
| busiest player: page of 10 | 2.779 ms | 2.803 ms | +1.5% | 2.565 to 8.886 | 2.643 to 5.555 | 12 of 22 | same |
| busiest player: oldest 1000 | 7.554 ms | 7.465 ms | 0% | 7.324 to 9.707 | 7.197 to 14.43 | 9 of 22 | same |
| busiest player: exact count | 6.821 ms | 7.069 ms | −4.1% | 6.304 to 16.54 | 6.188 to 10.39 | 5 of 22 | same |
| busiest player: every event | 13.82 ms | 13.79 ms | +0.2% | 13.59 to 25.92 | 13.35 to 22.33 | 10 of 22 | same |
| busiest block: page of 10 | 3.688 ms | 3.606 ms | 0% | 3.214 to 4.883 | 3.164 to 4.671 | 10 of 22 | same |
| busiest block: oldest 1000 | 4.287 ms | 4.227 ms | 0% | 3.939 to 4.859 | 3.992 to 5.332 | 10 of 22 | same |
| busiest block: exact count | 3.189 ms | 3.280 ms | +3.1% | 3.055 to 3.323 | 3.166 to 4.434 | 15 of 22 | same |
| busiest block: every event | 4.185 ms | 4.190 ms | +1.4% | 3.881 to 5.399 | 4.064 to 6 | 13 of 22 | same |
| radius 40: page of 10 | 0.885 ms | 0.873 ms | −2.7% | 0.823 to 1.290 | 0.823 to 1.201 | 6 of 22 | same |
| radius 40: oldest 1000 | 3.833 ms | 3.819 ms | +0.2% | 3.681 to 4.417 | 3.668 to 4.844 | 11 of 22 | same |
| radius 40: exact count | 3.454 ms | 3.503 ms | +2.4% | 3.350 to 4.784 | 3.375 to 3.857 | 13 of 22 | same |
| radius 40: every event | 5.671 ms | 5.778 ms | +0.7% | 5.356 to 6.956 | 5.526 to 5.934 | 15 of 22 | same |
| stone: page of 10 | 0.756 ms | **0.589 ms** | −22% | 0.730 to 0.819 | 0.564 to 0.645 | 0 of 22 | faster |
| stone: oldest 1000 | 3.519 ms | 3.394 ms | −4.4% | 3.420 to 3.807 | 3.266 to 3.501 | 2 of 22 | same |
| stone: exact count | 9.598 ms | 9.579 ms | +0.4% | 9.133 to 12.28 | 9.308 to 11.96 | 15 of 22 | same |
| stone: every event | 23.59 ms | 24.06 ms | +0.8% | 22.63 to 24.25 | 22.70 to 25.58 | 13 of 22 | same |
| chat with a word: page of 10 | 1.037 ms | 1.069 ms | +2.8% | 1.014 to 1.118 | 1.040 to 1.120 | 20 of 22 | same |
| chat with a word: oldest 1000 | 4.971 ms | 5.078 ms | 0% | 4.732 to 6.461 | 4.719 to 5.345 | 12 of 22 | same |
| chat with a word: exact count | 4.139 ms | 4.212 ms | +1.7% | 4.091 to 4.343 | 4.071 to 4.408 | 17 of 22 | same |
| chat with a word: every event | 4.789 ms | 4.828 ms | +1.1% | 4.680 to 5.105 | 4.723 to 5.130 | 18 of 22 | same |
| chat with a word in radius 250: page of 10 | 3.009 ms | 3.036 ms | +0.9% | 2.965 to 3.193 | 2.978 to 3.235 | 15 of 22 | same |
| chat with a word in radius 250: oldest 1000 | 3.040 ms | 3.042 ms | −0.4% | 2.964 to 3.253 | 2.947 to 3.256 | 8 of 22 | same |
| chat with a word in radius 250: exact count | 2.988 ms | 3.039 ms | +0.8% | 2.881 to 3.247 | 2.974 to 3.142 | 13 of 22 | same |
| chat with a word in radius 250: every event | 3.003 ms | 3.119 ms | +3.3% | 2.938 to 3.398 | 2.982 to 3.266 | 18 of 22 | same |
| everything: a page in the middle | 2.833 ms | 2.844 ms | −1.1% | 2.743 to 3.446 | 2.702 to 4.122 | 11 of 22 | same |
| newest id | 0.0615 ms | 0.0535 ms | −2.5% | 0.0420 to 0.438 | 0.0390 to 0.476 | 8 of 22 | same |
| flag 10000 events | 11.02 ms | **9.192 ms** | −17% | 10.53 to 15.56 | 8.633 to 12.99 | 2 of 22 | faster |
| purge of everything, first 10000 | 2.255 ms | 2.565 ms | +9.3% | 1.814 to 3.211 | 1.807 to 3.344 | 16 of 22 | same |
| purge of the nether, first 10000 | 1,483 ms | 1,484 ms | +0.2% | 1,472 to 1,649 | 1,475 to 1,738 | 14 of 22 | same |

## SQLite, spread

| Work | Before | After | Change | Range before | Range after | Slower pairs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| radius 5: every event | 0.546 ms | 0.641 ms | +19% | 0.514 to 0.672 | 0.613 to 0.711 | 21 of 22 | slower |
| radius 5: exact count | 0.299 ms | 0.308 ms | +5.6% | 0.280 to 0.341 | 0.298 to 0.401 | 15 of 22 | same |
| radius 5: page of 10 | 0.438 ms | 0.440 ms | −0.4% | 0.419 to 0.526 | 0.416 to 0.490 | 11 of 22 | same |
| radius 5 in the last tenth: exact count | 0.264 ms | 0.287 ms | +7.7% | 0.256 to 0.364 | 0.275 to 0.518 | 17 of 22 | same |
| radius 5 in the last tenth: page of 10 | 0.377 ms | 0.375 ms | −0.5% | 0.365 to 0.454 | 0.365 to 0.436 | 10 of 22 | same |
| radius 25: every event | 4.630 ms | 4.980 ms | +11% | 4.314 to 5.536 | 4.642 to 6.329 | 18 of 22 | same |
| radius 25: exact count | 1.012 ms | 1.039 ms | +2.3% | 0.992 to 1.165 | 1.005 to 1.074 | 15 of 22 | same |
| radius 25: page of 10 | 1.335 ms | 1.332 ms | −0.1% | 1.299 to 1.396 | 1.305 to 1.385 | 11 of 22 | same |
| radius 25 in the last tenth: exact count | 0.774 ms | 0.795 ms | +3.4% | 0.745 to 0.813 | 0.769 to 0.925 | 19 of 22 | same |
| radius 25 in the last tenth: page of 10 | 0.956 ms | 0.963 ms | +0.9% | 0.929 to 0.986 | 0.935 to 1.040 | 16 of 22 | same |
| radius 100: every event | 171.4 ms | **88.03 ms** | −48% | 169.1 to 173.4 | 86.45 to 90.06 | 0 of 22 | faster |
| radius 100: exact count | 15.50 ms | 15.55 ms | +0.4% | 15.23 to 15.97 | 15.32 to 16.36 | 13 of 22 | same |
| radius 100: page of 10 | 17.90 ms | 17.89 ms | +0.1% | 17.74 to 18.59 | 17.75 to 18.22 | 10 of 22 | same |
| radius 100 in the last tenth: exact count | 12.22 ms | 12.24 ms | 0% | 12.12 to 12.66 | 12.15 to 12.97 | 12 of 22 | same |
| radius 100 in the last tenth: page of 10 | 12.80 ms | 12.77 ms | −0.5% | 12.66 to 13.12 | 12.67 to 13.26 | 10 of 22 | same |
| radius 250: every event | 4,556 ms | **518.1 ms** | −89% | 4,527 to 4,856 | 491.3 to 567.1 | 0 of 22 | faster |
| radius 250: exact count | 126.1 ms | 126.1 ms | −0.2% | 125.0 to 128.2 | 124.8 to 127.3 | 10 of 22 | same |
| radius 250: page of 10 | 139.1 ms | 139.3 ms | −0.1% | 137.6 to 140.2 | 137.8 to 140.0 | 9 of 22 | same |
| radius 250 in the last tenth: exact count | 107.6 ms | 107.6 ms | +0.4% | 105.9 to 108.9 | 106.2 to 109.9 | 12 of 22 | same |
| radius 250 in the last tenth: page of 10 | 109.6 ms | 109.7 ms | +0.1% | 109.0 to 111.0 | 108.5 to 111.9 | 11 of 22 | same |
| the last tenth: exact count | 1.907 ms | 1.907 ms | +0.3% | 1.845 to 1.974 | 1.832 to 1.981 | 12 of 22 | same |

## MySQL, hot

| Work | Before | After | Change | Range before | Range after | Slower pairs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 0.854 ms | 0.879 ms | +3.3% | 0.730 to 0.993 | 0.772 to 0.994 | 15 of 22 | same |
| everything: oldest 1000 | 2.268 ms | 2.296 ms | −1.5% | 2.031 to 11.38 | 2.024 to 3.209 | 8 of 22 | same |
| everything: exact count | 52.33 ms | 52.75 ms | +1.0% | 51.95 to 53.30 | 52.24 to 54.43 | 19 of 22 | same |
| everything: every event | 333.3 ms | 348.5 ms | +5.4% | 301.1 to 389.8 | 327.4 to 428.2 | 18 of 22 | same |
| block breaks: page of 10 | 0.794 ms | 0.798 ms | −3.2% | 0.680 to 0.975 | 0.675 to 0.884 | 9 of 22 | same |
| block breaks: oldest 1000 | 3.237 ms | 3.314 ms | −0.1% | 3.149 to 4.422 | 3.068 to 3.668 | 11 of 22 | same |
| block breaks: exact count | 49.26 ms | 49.87 ms | +1.0% | 48.82 to 49.77 | 49.38 to 50.38 | 22 of 22 | same |
| block breaks: every event | 164.6 ms | 170.1 ms | +3.4% | 160.9 to 168.8 | 162.9 to 176.0 | 20 of 22 | same |
| busiest player: page of 10 | 24.60 ms | 24.64 ms | +0.3% | 24.04 to 26.27 | 24.14 to 30.32 | 12 of 22 | same |
| busiest player: oldest 1000 | 8.982 ms | 8.939 ms | −0.1% | 8.683 to 9.517 | 8.506 to 9.750 | 12 of 22 | same |
| busiest player: exact count | 6.370 ms | 6.676 ms | +4.5% | 6.155 to 7.125 | 6.416 to 7.546 | 20 of 22 | same |
| busiest player: every event | 14.01 ms | 14.89 ms | +7.3% | 12.93 to 21.28 | 13.88 to 23.14 | 21 of 22 | slower |
| busiest block: page of 10 | 0.897 ms | 0.916 ms | −1.1% | 0.828 to 1.057 | 0.858 to 1.782 | 11 of 22 | same |
| busiest block: oldest 1000 | 1.149 ms | 1.179 ms | +7.4% | 0.934 to 2.352 | 0.898 to 2.412 | 9 of 22 | same |
| busiest block: exact count | 0.859 ms | 1.113 ms | +31% | 0.775 to 0.922 | 1.059 to 1.162 | 22 of 22 | slower |
| busiest block: every event | 1.019 ms | 1.477 ms | +44% | 0.978 to 1.248 | 1.308 to 1.650 | 22 of 22 | slower |
| radius 40: page of 10 | 2.441 ms | 2.364 ms | −0.8% | 2.102 to 4.355 | 2.106 to 4.083 | 10 of 22 | same |
| radius 40: oldest 1000 | 8.063 ms | 7.240 ms | +4.0% | 6.386 to 10.49 | 6.408 to 11.55 | 13 of 22 | same |
| radius 40: exact count | 1.931 ms | 2.051 ms | +6.7% | 1.786 to 1.982 | 1.926 to 2.332 | 19 of 22 | same |
| radius 40: every event | 7.848 ms | 8.698 ms | +9.7% | 7.514 to 10.52 | 8.114 to 10.56 | 21 of 22 | slower |
| stone: page of 10 | 0.955 ms | 0.944 ms | −0.3% | 0.890 to 1.174 | 0.893 to 1.122 | 9 of 22 | same |
| stone: oldest 1000 | 6.904 ms | 6.983 ms | +1.4% | 6.697 to 9.969 | 6.657 to 9.813 | 10 of 22 | same |
| stone: exact count | 49.85 ms | 49.95 ms | +0.3% | 49.32 to 51.74 | 49.47 to 51.25 | 14 of 22 | same |
| stone: every event | 120.5 ms | 123.6 ms | +2.9% | 117.9 to 124.2 | 120.4 to 130.6 | 20 of 22 | same |
| chat with a word: page of 10 | 23.48 ms | **8.609 ms** | −63% | 22.73 to 26.11 | 8.410 to 13.40 | 0 of 22 | faster |
| chat with a word: oldest 1000 | 110.1 ms | 111.0 ms | +0.9% | 109.1 to 139.6 | 110.2 to 129.1 | 18 of 22 | same |
| chat with a word: exact count | 97.21 ms | 93.85 ms | −3.3% | 95.25 to 101.1 | 93.11 to 96.50 | 0 of 22 | same |
| chat with a word: every event | 110.0 ms | 112.1 ms | +1.9% | 109.2 to 111.3 | 111.1 to 117.8 | 22 of 22 | same |
| chat with a word in radius 250: page of 10 | 7.228 ms | 7.229 ms | +0.2% | 7.024 to 7.828 | 7.089 to 7.629 | 11 of 22 | same |
| chat with a word in radius 250: oldest 1000 | 7.220 ms | 7.261 ms | +0.7% | 7.080 to 7.417 | 7.066 to 8.480 | 13 of 22 | same |
| chat with a word in radius 250: exact count | 7.097 ms | 7.324 ms | +2.7% | 6.928 to 7.688 | 7.165 to 7.962 | 20 of 22 | same |
| chat with a word in radius 250: every event | 7.322 ms | 7.775 ms | +7.1% | 7.128 to 7.857 | 7.544 to 8.262 | 22 of 22 | slower |
| everything: a page in the middle | 0.720 ms | 0.752 ms | +5.3% | 0.668 to 0.760 | 0.726 to 0.782 | 20 of 22 | same |
| newest id | 0.808 ms | 0.919 ms | +9.3% | 0.739 to 1.397 | 0.856 to 1.433 | 17 of 22 | same |
| flag 10000 events | 123.8 ms | 121.4 ms | −2.2% | 116.3 to 157.5 | 117.3 to 149.3 | 8 of 22 | same |
| purge of everything, first 10000 | 117.2 ms | 116.3 ms | −0.6% | 112.7 to 163.6 | 113.0 to 121.3 | 5 of 22 | same |
| purge of the nether, first 10000 | 139.9 ms | 137.8 ms | −0.5% | 134.3 to 184.0 | 134.1 to 181.0 | 9 of 22 | same |

## MySQL, packed

| Work | Before | After | Change | Range before | Range after | Slower pairs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 1.714 ms | 1.734 ms | +1.3% | 1.418 to 3.076 | 1.394 to 4.090 | 13 of 22 | same |
| everything: oldest 1000 | 5.147 ms | 5.065 ms | +2.0% | 4.695 to 19.36 | 4.646 to 11.59 | 14 of 22 | same |
| everything: exact count | 10.81 ms | **1.166 ms** | −89% | 10.01 to 21.70 | 0.849 to 2.457 | 0 of 22 | faster |
| everything: every event | 149.7 ms | 154.8 ms | −0.6% | 134.4 to 182.8 | 123.6 to 176.2 | 11 of 22 | same |
| block breaks: page of 10 | 1.285 ms | 1.312 ms | +3.0% | 1.177 to 1.846 | 1.189 to 8.121 | 17 of 22 | same |
| block breaks: oldest 1000 | 4.467 ms | 4.518 ms | −0.1% | 4.240 to 7.745 | 4.146 to 9.608 | 12 of 22 | same |
| block breaks: exact count | 11.35 ms | 13.00 ms | +10% | 10.85 to 17.33 | 11.18 to 22.56 | 19 of 22 | same |
| block breaks: every event | 50.31 ms | 52.40 ms | +10% | 43.48 to 64.17 | 44.15 to 66.47 | 11 of 22 | same |
| busiest player: page of 10 | 3.913 ms | 3.968 ms | +0.9% | 3.711 to 11.56 | 3.692 to 6.957 | 8 of 22 | same |
| busiest player: oldest 1000 | 9.646 ms | 9.725 ms | +1.3% | 9.103 to 18.83 | 9.109 to 19.50 | 13 of 22 | same |
| busiest player: exact count | 10.20 ms | 10.05 ms | −1.0% | 8.998 to 19.18 | 9.255 to 20.10 | 9 of 22 | same |
| busiest player: every event | 17.90 ms | 19.08 ms | +8.1% | 16.24 to 28.68 | 16.80 to 33.38 | 15 of 22 | same |
| busiest block: page of 10 | 4.715 ms | 4.551 ms | −2.2% | 4.304 to 13.12 | 4.268 to 6.679 | 7 of 22 | same |
| busiest block: oldest 1000 | 8.787 ms | 8.875 ms | +0.5% | 5.965 to 9.533 | 5.654 to 9.429 | 13 of 22 | same |
| busiest block: exact count | 5.342 ms | 5.781 ms | +11% | 4.801 to 5.770 | 5.274 to 11.02 | 21 of 22 | slower |
| busiest block: every event | 6.624 ms | 6.969 ms | +6.0% | 5.668 to 13.75 | 5.966 to 9.885 | 20 of 22 | same |
| radius 40: page of 10 | 2.392 ms | **2.133 ms** | −10% | 2.282 to 2.648 | 2.056 to 2.495 | 0 of 22 | faster |
| radius 40: oldest 1000 | 5.291 ms | 5.313 ms | +0.8% | 4.917 to 5.837 | 4.890 to 6.446 | 14 of 22 | same |
| radius 40: exact count | 5.518 ms | 5.700 ms | +3.5% | 4.991 to 6.632 | 5.177 to 10.73 | 19 of 22 | same |
| radius 40: every event | 7.499 ms | 7.877 ms | +4.2% | 7.005 to 11.63 | 7.574 to 11.74 | 19 of 22 | same |
| stone: page of 10 | 1.474 ms | 1.480 ms | −0.9% | 1.402 to 1.522 | 1.387 to 1.638 | 10 of 22 | same |
| stone: oldest 1000 | 5.758 ms | 6.199 ms | +0.6% | 4.527 to 7.529 | 4.485 to 7.175 | 10 of 22 | same |
| stone: exact count | 12.45 ms | 12.56 ms | +0.8% | 11.57 to 14.72 | 11.87 to 14.96 | 13 of 22 | same |
| stone: every event | 27.55 ms | 28.35 ms | +2.9% | 25.19 to 34.66 | 25.84 to 42.68 | 11 of 22 | same |
| chat with a word: page of 10 | 1.827 ms | 1.873 ms | −0.8% | 1.643 to 2.301 | 1.590 to 2.246 | 9 of 22 | same |
| chat with a word: oldest 1000 | 5.937 ms | 6.008 ms | +1.7% | 5.462 to 7.152 | 5.629 to 7.350 | 12 of 22 | same |
| chat with a word: exact count | 5.655 ms | 6.168 ms | +11% | 5.128 to 6.220 | 5.371 to 7.098 | 21 of 22 | slower |
| chat with a word: every event | 6.030 ms | 6.342 ms | +8.1% | 5.435 to 6.356 | 6.014 to 6.972 | 20 of 22 | slower |
| chat with a word in radius 250: page of 10 | 3.811 ms | 4.003 ms | +2.6% | 3.608 to 4.389 | 3.618 to 5.128 | 14 of 22 | same |
| chat with a word in radius 250: oldest 1000 | 3.724 ms | 3.763 ms | +2.0% | 3.559 to 4.144 | 3.589 to 4.168 | 14 of 22 | same |
| chat with a word in radius 250: exact count | 3.727 ms | 3.915 ms | +3.5% | 3.483 to 4.963 | 3.698 to 4.351 | 17 of 22 | same |
| chat with a word in radius 250: every event | 3.856 ms | 4.216 ms | +9.9% | 3.560 to 4.204 | 3.970 to 4.685 | 22 of 22 | slower |
| everything: a page in the middle | 3.758 ms | 3.753 ms | −0.2% | 3.431 to 4.693 | 3.470 to 5.718 | 10 of 22 | same |
| newest id | 0.909 ms | 0.817 ms | −13% | 0.806 to 0.990 | 0.695 to 1.014 | 3 of 22 | same |
| flag 10000 events | 29.93 ms | **27.71 ms** | −7.0% | 28.93 to 38.83 | 26.41 to 29.12 | 0 of 22 | faster |
| purge of everything, first 10000 | 15.67 ms | 17.79 ms | +15% | 14.95 to 16.88 | 17.16 to 32.41 | 22 of 22 | slower |
| purge of the nether, first 10000 | 1,704 ms | 1,708 ms | +0.2% | 1,692 to 1,882 | 1,691 to 1,926 | 12 of 22 | same |

## MySQL, spread

| Work | Before | After | Change | Range before | Range after | Slower pairs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| radius 5: every event | 1.441 ms | 1.744 ms | +25% | 1.287 to 1.540 | 1.647 to 1.953 | 22 of 22 | slower |
| radius 5: exact count | 1.180 ms | 1.494 ms | +22% | 1.153 to 1.256 | 1.208 to 1.588 | 21 of 22 | slower |
| radius 5: page of 10 | 1.196 ms | 1.285 ms | +8.1% | 1.156 to 1.298 | 1.239 to 1.420 | 22 of 22 | slower |
| radius 5 in the last tenth: exact count | 1.075 ms | 1.191 ms | +15% | 0.971 to 1.127 | 1.108 to 1.281 | 22 of 22 | slower |
| radius 5 in the last tenth: page of 10 | 1.091 ms | 1.110 ms | +7.2% | 0.965 to 1.240 | 1.016 to 1.242 | 18 of 22 | same |
| radius 25: every event | 6.703 ms | 7.425 ms | +11% | 6.431 to 7.977 | 7.019 to 9.957 | 20 of 22 | slower |
| radius 25: exact count | 1.994 ms | 2.040 ms | +4.4% | 1.799 to 2.051 | 1.971 to 2.172 | 21 of 22 | same |
| radius 25: page of 10 | 2.107 ms | 2.112 ms | 0% | 1.943 to 3.013 | 1.953 to 2.186 | 12 of 22 | same |
| radius 25 in the last tenth: exact count | 1.581 ms | 1.665 ms | +6.8% | 1.430 to 1.686 | 1.632 to 1.758 | 15 of 22 | same |
| radius 25 in the last tenth: page of 10 | 2.054 ms | 2.122 ms | +4.1% | 1.967 to 2.300 | 2.040 to 2.203 | 16 of 22 | same |
| radius 100: every event | 267.2 ms | **125.1 ms** | −53% | 263.5 to 299.7 | 122.1 to 139.1 | 0 of 22 | faster |
| radius 100: exact count | 21.15 ms | 21.28 ms | +0.8% | 20.70 to 21.67 | 20.87 to 22.45 | 14 of 22 | same |
| radius 100: page of 10 | 1.324 ms | 1.386 ms | +5.1% | 1.221 to 1.380 | 1.293 to 1.492 | 21 of 22 | same |
| radius 100 in the last tenth: exact count | 8.088 ms | 8.314 ms | +3.0% | 8.013 to 8.388 | 8.171 to 8.455 | 22 of 22 | same |
| radius 100 in the last tenth: page of 10 | 1.291 ms | 1.292 ms | −0.4% | 1.216 to 1.377 | 1.179 to 1.375 | 10 of 22 | same |
| radius 250: every event | 466.0 ms | 466.7 ms | −0.6% | 452.0 to 505.6 | 447.0 to 548.2 | 11 of 22 | same |
| radius 250: exact count | 276.7 ms | 278.4 ms | +0.7% | 275.3 to 281.0 | 275.6 to 285.2 | 16 of 22 | same |
| radius 250: page of 10 | 1.506 ms | 1.523 ms | +1.3% | 1.446 to 1.612 | 1.433 to 1.823 | 14 of 22 | same |
| radius 250 in the last tenth: exact count | 29.35 ms | 29.53 ms | +0.8% | 28.80 to 30.33 | 29.01 to 30.51 | 15 of 22 | same |
| radius 250 in the last tenth: page of 10 | 1.498 ms | 1.687 ms | +9.5% | 1.367 to 1.642 | 1.467 to 1.773 | 21 of 22 | slower |
| the last tenth: exact count | 5.900 ms | 6.011 ms | +2.8% | 5.773 to 6.299 | 5.916 to 6.882 | 19 of 22 | same |

## MariaDB, hot

| Work | Before | After | Change | Range before | Range after | Slower pairs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 0.788 ms | 0.764 ms | −0.3% | 0.705 to 0.985 | 0.690 to 0.983 | 10 of 22 | same |
| everything: oldest 1000 | 2.421 ms | 2.380 ms | +2.0% | 2.178 to 2.674 | 2.206 to 2.736 | 13 of 22 | same |
| everything: exact count | 43.85 ms | 44.25 ms | −0.3% | 43.12 to 59.71 | 42.80 to 55.53 | 8 of 22 | same |
| everything: every event | 337.8 ms | 364.1 ms | +9.1% | 321.0 to 385.5 | 348.6 to 400.4 | 21 of 22 | slower |
| block breaks: page of 10 | 0.744 ms | 0.796 ms | +4.4% | 0.688 to 0.838 | 0.696 to 1.251 | 17 of 22 | same |
| block breaks: oldest 1000 | 3.242 ms | 3.229 ms | −2.8% | 3.088 to 3.586 | 2.984 to 3.436 | 5 of 22 | same |
| block breaks: exact count | 43.07 ms | 43.27 ms | +0.3% | 42.13 to 44.10 | 42.56 to 44.26 | 15 of 22 | same |
| block breaks: every event | 152.5 ms | 160.3 ms | +5.2% | 144.6 to 163.2 | 153.8 to 172.6 | 21 of 22 | same |
| busiest player: page of 10 | 1.077 ms | 1.067 ms | −2.7% | 1.011 to 1.108 | 1.012 to 1.125 | 9 of 22 | same |
| busiest player: oldest 1000 | 3.781 ms | 3.725 ms | −2.1% | 3.584 to 3.974 | 3.529 to 3.878 | 5 of 22 | same |
| busiest player: exact count | 5.336 ms | 5.444 ms | +2.0% | 5.033 to 6.823 | 5.208 to 5.931 | 19 of 22 | same |
| busiest player: every event | 9.915 ms | 11.72 ms | +14% | 9.171 to 12.07 | 10.29 to 12.62 | 22 of 22 | slower |
| busiest block: page of 10 | 0.995 ms | 1.002 ms | −0.1% | 0.944 to 1.275 | 0.954 to 1.251 | 11 of 22 | same |
| busiest block: oldest 1000 | 1.073 ms | 1.057 ms | −2.0% | 0.987 to 1.395 | 0.972 to 1.420 | 11 of 22 | same |
| busiest block: exact count | 1.058 ms | 1.297 ms | +21% | 0.879 to 1.163 | 1.054 to 1.574 | 22 of 22 | slower |
| busiest block: every event | 1.121 ms | 1.603 ms | +46% | 0.977 to 1.252 | 1.435 to 1.864 | 22 of 22 | slower |
| radius 40: page of 10 | 2.285 ms | 2.449 ms | +15% | 2.167 to 2.395 | 2.084 to 3.234 | 16 of 22 | same |
| radius 40: oldest 1000 | 4.474 ms | 4.524 ms | +0.2% | 4.371 to 5.257 | 4.359 to 5.420 | 11 of 22 | same |
| radius 40: exact count | 1.768 ms | 2.046 ms | +12% | 1.721 to 1.901 | 1.912 to 2.303 | 22 of 22 | slower |
| radius 40: every event | 5.791 ms | 6.438 ms | +10% | 5.377 to 8.926 | 6.002 to 6.891 | 21 of 22 | slower |
| stone: page of 10 | 1.043 ms | 1.006 ms | +0.1% | 0.891 to 1.121 | 0.904 to 1.242 | 11 of 22 | same |
| stone: oldest 1000 | 6.042 ms | 5.984 ms | −1.0% | 5.894 to 12.11 | 5.877 to 6.201 | 4 of 22 | same |
| stone: exact count | 39.71 ms | 40.08 ms | −1.2% | 38.82 to 56.11 | 39.30 to 56.72 | 14 of 22 | same |
| stone: every event | 103.0 ms | 106.1 ms | +2.1% | 100.4 to 107.3 | 103.0 to 108.2 | 19 of 22 | same |
| chat with a word: page of 10 | 20.06 ms | **7.574 ms** | −62% | 19.65 to 20.63 | 7.368 to 7.813 | 0 of 22 | faster |
| chat with a word: oldest 1000 | 89.55 ms | 90.45 ms | +1.1% | 88.75 to 91.94 | 89.75 to 91.78 | 19 of 22 | same |
| chat with a word: exact count | 81.50 ms | **74.96 ms** | −8.0% | 79.37 to 84.93 | 74.39 to 76.82 | 0 of 22 | faster |
| chat with a word: every event | 89.16 ms | 90.72 ms | +1.8% | 88.63 to 89.71 | 90.27 to 96.21 | 22 of 22 | same |
| chat with a word in radius 250: page of 10 | 6.946 ms | 6.873 ms | −1.0% | 6.715 to 8.050 | 6.661 to 7.509 | 5 of 22 | same |
| chat with a word in radius 250: oldest 1000 | 6.845 ms | 6.839 ms | +0.1% | 6.671 to 7.619 | 6.690 to 8.141 | 11 of 22 | same |
| chat with a word in radius 250: exact count | 6.848 ms | 6.973 ms | +1.9% | 6.625 to 7.335 | 6.793 to 7.358 | 17 of 22 | same |
| chat with a word in radius 250: every event | 6.807 ms | 7.229 ms | +6.9% | 6.605 to 7.096 | 7.106 to 7.823 | 22 of 22 | slower |
| everything: a page in the middle | 0.716 ms | 0.756 ms | −1.4% | 0.652 to 0.915 | 0.657 to 0.866 | 11 of 22 | same |
| newest id | 0.766 ms | 0.777 ms | +0.8% | 0.666 to 0.851 | 0.675 to 0.873 | 11 of 22 | same |
| flag 10000 events | 97.37 ms | 96.98 ms | −0.3% | 93.21 to 187.5 | 94.77 to 115.9 | 10 of 22 | same |
| purge of everything, first 10000 | 104.1 ms | 104.8 ms | +0.5% | 101.9 to 117.4 | 101.4 to 131.1 | 15 of 22 | same |
| purge of the nether, first 10000 | 127.1 ms | 126.1 ms | −1.2% | 122.5 to 190.7 | 122.4 to 141.9 | 8 of 22 | same |

## MariaDB, packed

| Work | Before | After | Change | Range before | Range after | Slower pairs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 3.859 ms | 3.960 ms | +2.5% | 2 to 5.291 | 2.300 to 7.022 | 14 of 22 | same |
| everything: oldest 1000 | 4.976 ms | 4.985 ms | −0.6% | 4.675 to 23.38 | 4.629 to 21.68 | 12 of 22 | same |
| everything: exact count | 11.50 ms | **1.115 ms** | −90% | 10.39 to 23.73 | 0.881 to 1.800 | 0 of 22 | faster |
| everything: every event | 148.9 ms | 151.1 ms | −1.0% | 134.4 to 196.9 | 127.8 to 180.6 | 12 of 22 | same |
| block breaks: page of 10 | 1.324 ms | 1.227 ms | −7.4% | 1.170 to 1.456 | 1.154 to 1.416 | 4 of 22 | same |
| block breaks: oldest 1000 | 4.445 ms | 4.514 ms | +1.7% | 4.306 to 7.777 | 4.205 to 8.199 | 13 of 22 | same |
| block breaks: exact count | 12.58 ms | 11.82 ms | −5.4% | 10.89 to 18.64 | 10.94 to 18.32 | 12 of 22 | same |
| block breaks: every event | 49.35 ms | 51.66 ms | +17% | 43.77 to 64.43 | 43.24 to 73.71 | 13 of 22 | same |
| busiest player: page of 10 | 4.508 ms | 4.684 ms | +4.7% | 3.887 to 11.36 | 3.896 to 6.933 | 15 of 22 | same |
| busiest player: oldest 1000 | 9.720 ms | 9.566 ms | +0.4% | 9.125 to 16.54 | 9.014 to 16.84 | 11 of 22 | same |
| busiest player: exact count | 9.881 ms | 10.23 ms | +1.9% | 9.404 to 18.98 | 9.570 to 15.98 | 15 of 22 | same |
| busiest player: every event | 17.38 ms | 17.96 ms | +3.9% | 15.87 to 30.77 | 16.43 to 30.47 | 13 of 22 | same |
| busiest block: page of 10 | 4.642 ms | 4.663 ms | +0.5% | 4.267 to 9.421 | 4.221 to 10.28 | 11 of 22 | same |
| busiest block: oldest 1000 | 6.209 ms | 5.889 ms | −4.1% | 5.718 to 9.979 | 5.582 to 12.45 | 6 of 22 | same |
| busiest block: exact count | 5.117 ms | 5.396 ms | +5.4% | 4.778 to 11.10 | 4.904 to 11.34 | 17 of 22 | same |
| busiest block: every event | 6.042 ms | 6.623 ms | +11% | 5.728 to 8.340 | 6.028 to 14.17 | 18 of 22 | same |
| radius 40: page of 10 | 2.122 ms | 1.893 ms | −6.0% | 1.862 to 2.431 | 1.838 to 2.366 | 7 of 22 | same |
| radius 40: oldest 1000 | 5.547 ms | 5.213 ms | −2.5% | 4.914 to 11.05 | 4.935 to 11.95 | 7 of 22 | same |
| radius 40: exact count | 6.583 ms | 6.118 ms | +3.8% | 4.912 to 11.61 | 5.162 to 12.61 | 16 of 22 | same |
| radius 40: every event | 8.186 ms | 8.689 ms | +6.6% | 7.026 to 10.07 | 7.545 to 18.56 | 18 of 22 | slower |
| stone: page of 10 | 1.714 ms | 1.729 ms | +3.4% | 1.400 to 2.872 | 1.562 to 3.011 | 13 of 22 | same |
| stone: oldest 1000 | 5.663 ms | 6.332 ms | +1.7% | 4.289 to 10.24 | 4.412 to 11.64 | 15 of 22 | same |
| stone: exact count | 12.38 ms | 12.91 ms | +2.3% | 11.50 to 19.74 | 11.93 to 17.81 | 17 of 22 | same |
| stone: every event | 26.42 ms | 27.26 ms | +2.7% | 25.30 to 29.55 | 25.89 to 29.94 | 14 of 22 | same |
| chat with a word: page of 10 | 1.735 ms | 1.696 ms | −2.3% | 1.661 to 1.955 | 1.630 to 1.980 | 5 of 22 | same |
| chat with a word: oldest 1000 | 5.676 ms | 5.837 ms | +0.8% | 5.379 to 7.178 | 5.456 to 6.806 | 12 of 22 | same |
| chat with a word: exact count | 5.418 ms | 5.797 ms | +6.8% | 5.075 to 5.743 | 5.474 to 6.997 | 21 of 22 | slower |
| chat with a word: every event | 5.854 ms | 6.450 ms | +9.0% | 5.692 to 6.936 | 6.089 to 6.784 | 21 of 22 | slower |
| chat with a word in radius 250: page of 10 | 3.687 ms | 3.819 ms | +1.7% | 3.509 to 4.176 | 3.605 to 4.438 | 16 of 22 | same |
| chat with a word in radius 250: oldest 1000 | 3.684 ms | 3.841 ms | +1.4% | 3.488 to 4.221 | 3.580 to 4.131 | 14 of 22 | same |
| chat with a word in radius 250: exact count | 3.904 ms | 4.207 ms | +5.7% | 3.545 to 4.335 | 3.763 to 4.441 | 21 of 22 | same |
| chat with a word in radius 250: every event | 3.925 ms | 4.659 ms | +12% | 3.536 to 4.633 | 4.041 to 5.207 | 22 of 22 | slower |
| everything: a page in the middle | 3.901 ms | 3.938 ms | +1.2% | 3.675 to 6.331 | 3.640 to 5.011 | 13 of 22 | same |
| newest id | 0.768 ms | 0.792 ms | +6.1% | 0.669 to 0.854 | 0.759 to 0.878 | 14 of 22 | same |
| flag 10000 events | 30.67 ms | **28.37 ms** | −7.4% | 29.13 to 32.51 | 27.17 to 29.17 | 0 of 22 | faster |
| purge of everything, first 10000 | 8.550 ms | 10.75 ms | +24% | 8.212 to 8.936 | 10.09 to 11.36 | 22 of 22 | slower |
| purge of the nether, first 10000 | 1,687 ms | 1,687 ms | 0% | 1,673 to 2,360 | 1,676 to 2,061 | 12 of 22 | same |

## MariaDB, spread

| Work | Before | After | Change | Range before | Range after | Slower pairs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| radius 5: every event | 1.298 ms | 1.747 ms | +33% | 1.223 to 1.369 | 1.632 to 2.025 | 22 of 22 | slower |
| radius 5: exact count | 1.196 ms | 1.323 ms | +16% | 1.038 to 1.374 | 1.200 to 1.708 | 22 of 22 | slower |
| radius 5: page of 10 | 1.181 ms | 1.198 ms | +5.3% | 1.062 to 1.271 | 1.078 to 1.372 | 17 of 22 | same |
| radius 5 in the last tenth: exact count | 0.991 ms | 1.228 ms | +23% | 0.974 to 1.069 | 1.137 to 1.341 | 22 of 22 | slower |
| radius 5 in the last tenth: page of 10 | 1.185 ms | 1.077 ms | −5.8% | 1.002 to 1.408 | 0.992 to 1.286 | 3 of 22 | same |
| radius 25: every event | 5.071 ms | 5.753 ms | +12% | 4.739 to 6.725 | 5.304 to 7.273 | 21 of 22 | slower |
| radius 25: exact count | 1.969 ms | 2.100 ms | +8.5% | 1.761 to 2.307 | 1.908 to 2.663 | 21 of 22 | slower |
| radius 25: page of 10 | 2.052 ms | 2.056 ms | +0.6% | 2.022 to 2.112 | 1.960 to 2.191 | 11 of 22 | same |
| radius 25 in the last tenth: exact count | 1.441 ms | 1.626 ms | +14% | 1.334 to 1.594 | 1.495 to 1.808 | 22 of 22 | slower |
| radius 25 in the last tenth: page of 10 | 1.994 ms | 1.970 ms | −2.8% | 1.978 to 2.042 | 1.863 to 2.027 | 5 of 22 | same |
| radius 100: every event | 156.9 ms | **97.26 ms** | −38% | 154.5 to 185.3 | 94.81 to 142.2 | 0 of 22 | faster |
| radius 100: exact count | 18.65 ms | 19.03 ms | +1.4% | 18.22 to 19.80 | 18.41 to 20.10 | 17 of 22 | same |
| radius 100: page of 10 | 1.357 ms | 1.354 ms | +0.1% | 1.268 to 1.436 | 1.305 to 1.390 | 11 of 22 | same |
| radius 100 in the last tenth: exact count | 7.873 ms | 8.114 ms | +3.1% | 7.706 to 9.623 | 7.961 to 8.804 | 20 of 22 | same |
| radius 100 in the last tenth: page of 10 | 1.329 ms | 1.265 ms | −3.7% | 1.221 to 1.414 | 1.190 to 1.343 | 3 of 22 | same |
| radius 250: every event | 439.0 ms | 488.4 ms | +11% | 425.6 to 457.4 | 463.9 to 504.3 | 22 of 22 | slower |
| radius 250: exact count | 135.1 ms | 136.7 ms | +0.9% | 134.0 to 137.7 | 135.1 to 137.9 | 18 of 22 | same |
| radius 250: page of 10 | 1.651 ms | 1.633 ms | +0.2% | 1.470 to 3.870 | 1.478 to 3.273 | 9 of 22 | same |
| radius 250 in the last tenth: exact count | 25.55 ms | 25.88 ms | −0.1% | 24.96 to 34.36 | 24.87 to 37.27 | 10 of 22 | same |
| radius 250 in the last tenth: page of 10 | 1.575 ms | 1.613 ms | +0.4% | 1.480 to 1.953 | 1.494 to 2.110 | 11 of 22 | same |
| the last tenth: exact count | 5.510 ms | 5.654 ms | +3.0% | 5.401 to 5.591 | 5.565 to 5.853 | 22 of 22 | same |

## PostgreSQL, hot

| Work | Before | After | Change | Range before | Range after | Slower pairs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 0.827 ms | 0.817 ms | +0.5% | 0.687 to 0.932 | 0.677 to 0.965 | 10 of 22 | same |
| everything: oldest 1000 | 2.828 ms | 2.976 ms | +4.5% | 2.479 to 3.373 | 2.584 to 9.655 | 19 of 22 | same |
| everything: exact count | 62.81 ms | **25.77 ms** | −58% | 60.01 to 73.42 | 24.71 to 35.89 | 0 of 22 | faster |
| everything: every event | 358.8 ms | 379.5 ms | +7.2% | 327.4 to 395.7 | 347.3 to 435.8 | 16 of 22 | same |
| block breaks: page of 10 | 0.671 ms | 0.654 ms | −1.3% | 0.578 to 0.847 | 0.576 to 0.965 | 9 of 22 | same |
| block breaks: oldest 1000 | 2.727 ms | 2.755 ms | +2.6% | 2.455 to 3.266 | 2.415 to 5.670 | 17 of 22 | same |
| block breaks: exact count | 44.91 ms | **22.75 ms** | −49% | 44.27 to 45.72 | 22.22 to 23.28 | 0 of 22 | faster |
| block breaks: every event | 127.8 ms | 134.3 ms | +2.6% | 114.3 to 141.3 | 117.5 to 148.2 | 14 of 22 | same |
| busiest player: page of 10 | 1.054 ms | 1.020 ms | −8.8% | 0.903 to 1.264 | 0.899 to 1.098 | 6 of 22 | same |
| busiest player: oldest 1000 | 2.777 ms | 2.832 ms | +4.2% | 2.515 to 3.904 | 2.520 to 3.257 | 14 of 22 | same |
| busiest player: exact count | 2.287 ms | 2.391 ms | +3.6% | 2.257 to 2.408 | 2.279 to 2.499 | 21 of 22 | same |
| busiest player: every event | 7.278 ms | 8.261 ms | +15% | 6.127 to 9.317 | 6.919 to 15.25 | 19 of 22 | same |
| busiest block: page of 10 | 0.754 ms | 0.821 ms | +8.2% | 0.665 to 1.202 | 0.725 to 1.007 | 17 of 22 | same |
| busiest block: oldest 1000 | 0.863 ms | 0.889 ms | +0.1% | 0.735 to 1.097 | 0.701 to 1.103 | 12 of 22 | same |
| busiest block: exact count | 0.724 ms | 1.038 ms | +45% | 0.653 to 0.801 | 0.884 to 1.182 | 22 of 22 | slower |
| busiest block: every event | 0.713 ms | 1.120 ms | +54% | 0.674 to 0.760 | 1.008 to 1.157 | 22 of 22 | slower |
| radius 40: page of 10 | 2.623 ms | 2.686 ms | +2.2% | 2.560 to 4.646 | 2.567 to 4.957 | 16 of 22 | same |
| radius 40: oldest 1000 | 5.441 ms | 5.498 ms | +1.3% | 5.069 to 8.199 | 4.739 to 7.463 | 11 of 22 | same |
| radius 40: exact count | 3.416 ms | 3.996 ms | +21% | 2.648 to 4.495 | 3.459 to 5.068 | 22 of 22 | slower |
| radius 40: every event | 5.327 ms | 5.931 ms | +12% | 4.677 to 7.282 | 5.569 to 8.588 | 22 of 22 | slower |
| stone: page of 10 | 1.038 ms | **0.956 ms** | −8.7% | 0.920 to 1.519 | 0.877 to 1.912 | 4 of 22 | faster |
| stone: oldest 1000 | 4.030 ms | 3.904 ms | −2.5% | 3.567 to 4.606 | 3.497 to 5.116 | 4 of 22 | same |
| stone: exact count | 38.13 ms | **21.60 ms** | −43% | 37.33 to 39.18 | 20.89 to 24.22 | 0 of 22 | faster |
| stone: every event | 61.39 ms | 64.46 ms | +5.6% | 57.74 to 64.17 | 58.73 to 67.35 | 20 of 22 | slower |
| chat with a word: page of 10 | 8.594 ms | **3.861 ms** | −55% | 8.375 to 10.64 | 3.521 to 4.105 | 0 of 22 | faster |
| chat with a word: oldest 1000 | 45.64 ms | 46.88 ms | +2.9% | 44.57 to 47.03 | 46.05 to 48.83 | 22 of 22 | same |
| chat with a word: exact count | 43.18 ms | 45.53 ms | +5.7% | 41.14 to 43.73 | 43.60 to 49.38 | 22 of 22 | slower |
| chat with a word: every event | 46.39 ms | 48.58 ms | +4.7% | 44.69 to 50.12 | 46.68 to 50.38 | 20 of 22 | same |
| chat with a word in radius 250: page of 10 | 37.93 ms | 38.04 ms | +0.4% | 37.41 to 38.62 | 37.64 to 38.54 | 14 of 22 | same |
| chat with a word in radius 250: oldest 1000 | 38.60 ms | 38.71 ms | 0% | 38.12 to 39.03 | 38.32 to 45.09 | 12 of 22 | same |
| chat with a word in radius 250: exact count | 38.01 ms | 38.04 ms | +0.1% | 37.42 to 38.43 | 37.22 to 38.56 | 13 of 22 | same |
| chat with a word in radius 250: every event | 38.35 ms | 38.40 ms | 0% | 37.81 to 39.10 | 37.57 to 38.67 | 9 of 22 | same |
| everything: a page in the middle | 0.536 ms | 0.634 ms | +17% | 0.498 to 0.602 | 0.525 to 0.690 | 21 of 22 | slower |
| newest id | 0.643 ms | 0.641 ms | −1.9% | 0.564 to 0.765 | 0.581 to 0.700 | 9 of 22 | same |
| flag 10000 events | 143.3 ms | 135.0 ms | −18% | 113.5 to 224.0 | 114.7 to 153.9 | 10 of 22 | same |
| purge of everything, first 10000 | 36.73 ms | **24.86 ms** | −32% | 35.25 to 37.80 | 24.16 to 26.37 | 0 of 22 | faster |
| purge of the nether, first 10000 | 67.07 ms | **57.29 ms** | −14% | 64.37 to 69.72 | 55.21 to 77.37 | 1 of 22 | faster |

## PostgreSQL, packed

| Work | Before | After | Change | Range before | Range after | Slower pairs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| everything: page of 10 | 1.748 ms | 1.736 ms | +2.3% | 1.498 to 1.990 | 1.501 to 2.044 | 13 of 22 | same |
| everything: oldest 1000 | 7.676 ms | 7.727 ms | +0.6% | 7.375 to 10.66 | 7.380 to 12.23 | 10 of 22 | same |
| everything: exact count | 27.34 ms | **1.264 ms** | −95% | 26.64 to 37.30 | 0.956 to 1.942 | 0 of 22 | faster |
| everything: every event | 172.0 ms | 165.9 ms | −5.1% | 151.8 to 202.6 | 146.9 to 196.1 | 8 of 22 | same |
| block breaks: page of 10 | 1.579 ms | 1.595 ms | +2.0% | 1.463 to 1.736 | 1.464 to 1.802 | 10 of 22 | same |
| block breaks: oldest 1000 | 7.393 ms | 7.152 ms | −3.9% | 6.792 to 11.02 | 6.746 to 9.298 | 9 of 22 | same |
| block breaks: exact count | 29.66 ms | 29.43 ms | −0.9% | 27.79 to 40.03 | 27.23 to 33.42 | 12 of 22 | same |
| block breaks: every event | 67.20 ms | 67.55 ms | −0.6% | 59.72 to 86.42 | 61.80 to 85.31 | 11 of 22 | same |
| busiest player: page of 10 | 7.806 ms | 7.739 ms | 0% | 6.222 to 8.848 | 6.195 to 13.30 | 9 of 22 | same |
| busiest player: oldest 1000 | 16.84 ms | 17.14 ms | −0.9% | 15.77 to 25.57 | 15.88 to 24.34 | 10 of 22 | same |
| busiest player: exact count | 22.43 ms | 23.58 ms | +4.0% | 21.01 to 29.00 | 21.20 to 27.87 | 15 of 22 | same |
| busiest player: every event | 30.13 ms | 31.07 ms | +0.8% | 28.82 to 40.19 | 28.79 to 43.02 | 11 of 22 | same |
| busiest block: page of 10 | 7.316 ms | 7.664 ms | +3.2% | 7.073 to 8.725 | 7.059 to 9.905 | 12 of 22 | same |
| busiest block: oldest 1000 | 10.11 ms | 10.06 ms | −1.4% | 9.699 to 16.47 | 9.673 to 13.27 | 6 of 22 | same |
| busiest block: exact count | 9.408 ms | 9.692 ms | +5.5% | 8.733 to 10.31 | 8.961 to 16.30 | 16 of 22 | same |
| busiest block: every event | 10.30 ms | 10.85 ms | +4.5% | 9.734 to 11.64 | 9.995 to 16.17 | 17 of 22 | same |
| radius 40: page of 10 | 2.122 ms | 2.003 ms | −1.8% | 1.929 to 2.341 | 1.921 to 3.177 | 8 of 22 | same |
| radius 40: oldest 1000 | 7.968 ms | 8.136 ms | +2.0% | 7.490 to 10.12 | 7.567 to 15.36 | 13 of 22 | same |
| radius 40: exact count | 9.533 ms | 10.15 ms | +6.8% | 9.111 to 11.15 | 9.629 to 17.90 | 22 of 22 | slower |
| radius 40: every event | 11.84 ms | 12.34 ms | +3.2% | 11.05 to 20.08 | 11.51 to 13.93 | 16 of 22 | same |
| stone: page of 10 | 1.784 ms | 1.761 ms | −2.0% | 1.716 to 1.895 | 1.608 to 1.941 | 10 of 22 | same |
| stone: oldest 1000 | 7.776 ms | 7.794 ms | −0.2% | 7.116 to 10.18 | 7 to 9.960 | 7 of 22 | same |
| stone: exact count | 29.27 ms | 29.81 ms | +1.6% | 28.26 to 32.01 | 28.57 to 32.24 | 17 of 22 | same |
| stone: every event | 45.44 ms | 45.90 ms | +0.3% | 42.92 to 47.20 | 42.92 to 49.31 | 15 of 22 | same |
| chat with a word: page of 10 | 1.956 ms | 1.853 ms | −6.9% | 1.856 to 2.112 | 1.728 to 1.928 | 1 of 22 | same |
| chat with a word: oldest 1000 | 6.063 ms | 6.248 ms | +1.6% | 5.698 to 7.686 | 5.856 to 7.357 | 13 of 22 | same |
| chat with a word: exact count | 5.337 ms | 5.591 ms | +5.7% | 5.068 to 7.402 | 5.413 to 6.174 | 20 of 22 | same |
| chat with a word: every event | 5.969 ms | 6.419 ms | +6.0% | 5.580 to 6.484 | 6.105 to 6.812 | 22 of 22 | slower |
| chat with a word in radius 250: page of 10 | 3.828 ms | 3.918 ms | −0.4% | 3.474 to 4.735 | 3.417 to 4.230 | 13 of 22 | same |
| chat with a word in radius 250: oldest 1000 | 4.005 ms | 4.107 ms | +3.3% | 3.712 to 4.400 | 3.687 to 4.378 | 16 of 22 | same |
| chat with a word in radius 250: exact count | 4.016 ms | 4.022 ms | +1.0% | 3.750 to 4.378 | 3.739 to 4.578 | 14 of 22 | same |
| chat with a word in radius 250: every event | 4.473 ms | 4.762 ms | +9.1% | 3.790 to 5.906 | 4.135 to 5.299 | 18 of 22 | slower |
| everything: a page in the middle | 7.344 ms | 7.302 ms | −0.7% | 6.565 to 8.494 | 6.844 to 8.342 | 9 of 22 | same |
| newest id | 0.495 ms | 0.500 ms | −2.1% | 0.456 to 0.566 | 0.456 to 0.556 | 8 of 22 | same |
| flag 10000 events | 17.14 ms | **15.17 ms** | −12% | 16.11 to 18.64 | 14.05 to 16.35 | 0 of 22 | faster |
| purge of everything, first 10000 | 6.759 ms | 9.317 ms | +35% | 6.272 to 7.231 | 8.293 to 9.975 | 22 of 22 | slower |
| purge of the nether, first 10000 | 1,656 ms | 1,660 ms | +0.3% | 1,619 to 1,916 | 1,635 to 2,003 | 12 of 22 | same |

## PostgreSQL, spread

| Work | Before | After | Change | Range before | Range after | Slower pairs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| radius 5: every event | 1.518 ms | 2.106 ms | +29% | 1.385 to 2.069 | 1.732 to 2.377 | 22 of 22 | slower |
| radius 5: exact count | 1.293 ms | 1.902 ms | +46% | 1.258 to 1.533 | 1.778 to 2.099 | 22 of 22 | slower |
| radius 5: page of 10 | 1.442 ms | 1.446 ms | +0.8% | 1.377 to 1.536 | 1.319 to 1.581 | 11 of 22 | same |
| radius 5 in the last tenth: exact count | 0.881 ms | 1.304 ms | +50% | 0.854 to 0.926 | 1.263 to 1.405 | 22 of 22 | slower |
| radius 5 in the last tenth: page of 10 | 0.919 ms | 0.911 ms | −3.3% | 0.883 to 1.077 | 0.813 to 0.984 | 10 of 22 | same |
| radius 25: every event | 60.93 ms | 60.93 ms | +0.1% | 60.37 to 62.00 | 60.18 to 62.10 | 13 of 22 | same |
| radius 25: exact count | 58.60 ms | **4.175 ms** | −93% | 57.49 to 59.41 | 3.291 to 5.307 | 0 of 22 | faster |
| radius 25: page of 10 | 1.151 ms | 1.195 ms | +3.0% | 1.124 to 1.221 | 1.124 to 1.271 | 17 of 22 | same |
| radius 25 in the last tenth: exact count | 6.369 ms | **1.772 ms** | −73% | 6.220 to 6.605 | 1.567 to 2.050 | 0 of 22 | faster |
| radius 25 in the last tenth: page of 10 | 1.196 ms | 1.184 ms | +6.5% | 1.117 to 1.261 | 1.134 to 1.427 | 16 of 22 | same |
| radius 100: every event | 113.8 ms | **71.32 ms** | −38% | 111.0 to 119.3 | 67.92 to 77.13 | 0 of 22 | faster |
| radius 100: exact count | 87.40 ms | **23.59 ms** | −73% | 86.20 to 89.58 | 22.94 to 24.15 | 0 of 22 | faster |
| radius 100: page of 10 | 0.831 ms | 0.954 ms | +24% | 0.775 to 0.965 | 0.809 to 1.144 | 20 of 22 | slower |
| radius 100 in the last tenth: exact count | 9.279 ms | **6.653 ms** | −33% | 9.053 to 9.499 | 4.312 to 8.644 | 0 of 22 | faster |
| radius 100 in the last tenth: page of 10 | 0.811 ms | 0.823 ms | 0% | 0.756 to 0.918 | 0.766 to 0.917 | 11 of 22 | same |
| radius 250: every event | 372.8 ms | 365.9 ms | −2.2% | 341.9 to 408.0 | 330.2 to 440.6 | 8 of 22 | same |
| radius 250: exact count | 182.8 ms | **65.54 ms** | −64% | 179.4 to 186.7 | 64.75 to 66.61 | 0 of 22 | faster |
| radius 250: page of 10 | 1.042 ms | 0.972 ms | −5.3% | 0.997 to 1.150 | 0.930 to 1.143 | 3 of 22 | same |
| radius 250 in the last tenth: exact count | 19.31 ms | **13.82 ms** | −28% | 18.72 to 19.86 | 13.32 to 14.28 | 0 of 22 | faster |
| radius 250 in the last tenth: page of 10 | 1.024 ms | 0.986 ms | +2.1% | 0.895 to 1.054 | 0.934 to 1.112 | 10 of 22 | same |
| the last tenth: exact count | 4.030 ms | 4.160 ms | +2.7% | 3.915 to 4.206 | 3.942 to 4.294 | 19 of 22 | same |

## Each JVM, the first runs, the driver and memory

The same measures in more detail. The driver is the part of the time spent in the database and its driver. All times are in ms and memory is in MiB, before and after.

### SQLite, hot, in detail

| Work | Change in each JVM | Runs 5 to 9 | In the driver | Allocated |
|---|---:|---:|---:|---:|
| everything: page of 10 | +38%, −29% | 0.456 → 0.418 | 0.0965 → 0.0990 | 0.0160 → 0.0160 |
| everything: oldest 1000 | +77%, −49% | 3.125 → 3.074 | 0.0860 → 0.0875 | 0.355 → 0.355 |
| everything: exact count | −0.5%, +0.7% | 31.48 → 31.49 | 31.23 → 31.28 | 0.00900 → 0.01000 |
| everything: every event | +10%, +9.1% | 249.9 → 278.1 | 1.400 → 1.632 | 67.48 → 67.49 |
| block breaks: page of 10 | −1.0%, +1.1% | 0.342 → 0.335 | 0.0715 → 0.0800 | 0.0150 → 0.0150 |
| block breaks: oldest 1000 | +8.8%, +4.4% | 1.837 → 2.056 | 0.0765 → 0.0760 | 0.323 → 0.323 |
| block breaks: exact count | −0.1%, +0.5% | 36.12 → 35.80 | 35.65 → 35.72 | 0.00900 → 0.01000 |
| block breaks: every event | +12%, +5.5% | 90.96 → 98.54 | 0.518 → 0.585 | 18.96 → 18.96 |
| busiest player: page of 10 | +4.9%, +1.9% | 0.334 → 0.337 | 0.0615 → 0.0610 | 0.0170 → 0.0170 |
| busiest player: oldest 1000 | +2.6%, +1.4% | 1.926 → 1.982 | 0.0650 → 0.0645 | 0.360 → 0.359 |
| busiest player: exact count | +5.5%, −1.9% | 1.997 → 2.127 | 1.759 → 1.784 | 0.0120 → 0.0130 |
| busiest player: every event | +24%, −1.1% | 5.633 → 6.388 | 0.0705 → 0.114 | 1.041 → 1.045 |
| busiest block: page of 10 | +2.2%, −1.2% | 0.281 → 0.282 | 0.0500 → 0.0500 | 0.0160 → 0.0160 |
| busiest block: oldest 1000 | +4.9%, +5.2% | 0.297 → 0.304 | 0.0500 → 0.0500 | 0.0240 → 0.0240 |
| busiest block: exact count | +5.4%, +12% | 0.195 → 0.220 | 0.0290 → 0.0340 | 0.0110 → 0.0110 |
| busiest block: every event | +37%, +32% | 0.282 → 0.408 | 0.0505 → 0.0825 | 0.0240 → 0.0270 |
| radius 40: page of 10 | +1.9%, +2.2% | 1.600 → 1.628 | 1.119 → 1.118 | 0.0250 → 0.0250 |
| radius 40: oldest 1000 | +3.9%, −1.7% | 5.008 → 5.048 | 3.259 → 3.248 | 0.391 → 0.391 |
| radius 40: exact count | +1.3%, +2.6% | 0.994 → 1.023 | 0.703 → 0.710 | 0.0190 → 0.0200 |
| radius 40: every event | +8.8%, +7.4% | 5.179 → 5.601 | 3.103 → 3.304 | 0.579 → 0.582 |
| stone: page of 10 | −39%, −39% | 0.452 → 0.263 | 0.0795 → 0.0700 | 0.0160 → 0.0160 |
| stone: oldest 1000 | −5.2%, −6.0% | 2.971 → 2.884 | 0.0825 → 0.0750 | 0.304 → 0.304 |
| stone: exact count | −0.7%, −0.8% | 36.71 → 36.64 | 36.05 → 35.90 | 0.01000 → 0.0110 |
| stone: every event | +4.9%, +2.7% | 53.06 → 54.61 | 0.205 → 0.248 | 5.375 → 5.378 |
| chat with a word: page of 10 | −62%, −62% | 8.206 → 3.262 | 0.0725 → 0.109 | 0.202 → 0.102 |
| chat with a word: oldest 1000 | +2.5%, +2.1% | 43.44 → 46.28 | 0.336 → 0.354 | 2.036 → 2.037 |
| chat with a word: exact count | +4.0%, +2.5% | 40.15 → 41.02 | 0.231 → 0.310 | 1.569 → 1.906 |
| chat with a word: every event | +3.1%, +2.5% | 41.69 → 43.00 | 0.318 → 0.373 | 2.031 → 2.029 |
| chat with a word in radius 250: page of 10 | +2.3%, +1.4% | 2.479 → 2.625 | 1.698 → 1.695 | 0.170 → 0.167 |
| chat with a word in radius 250: oldest 1000 | +5.7%, −2.5% | 2.573 → 2.700 | 1.722 → 1.768 | 0.170 → 0.170 |
| chat with a word in radius 250: exact count | +5.8%, −0.5% | 2.413 → 2.556 | 1.644 → 1.684 | 0.160 → 0.168 |
| chat with a word in radius 250: every event | +3.2%, +3.9% | 2.428 → 2.526 | 1.646 → 1.697 | 0.170 → 0.172 |
| everything: a page in the middle | +12%, −1.6% | 0.187 → 0.197 | 0.0580 → 0.0585 | 0.0150 → 0.0150 |
| newest id | 0%, −5.5% | 0.0550 → 0.0570 | 0.0220 → 0.0220 | 0.00400 → 0.00400 |
| flag 10000 events | +0.5%, +1.2% | 30.60 → 31.67 | 26.24 → 26.27 | 1.441 → 1.520 |
| purge of everything, first 10000 | +0.4%, −0.3% | 22.19 → 22.27 | 22.26 → 22.29 | 0.00200 → 0.00250 |
| purge of the nether, first 10000 | −0.2%, +0.3% | 31.35 → 31.23 | 30.95 → 31.08 | 0.00500 → 0.00500 |

### SQLite, packed, in detail

| Work | Change in each JVM | Runs 5 to 9 | In the driver | Allocated |
|---|---:|---:|---:|---:|
| everything: page of 10 | +0.6%, +1.3% | 2.980 → 2.982 | 0.101 → 0.102 | 0.373 → 0.373 |
| everything: oldest 1000 | −5.2%, +19% | 6.577 → 6.502 | 0.508 → 0.508 | 4.714 → 4.714 |
| everything: exact count | −94%, −95% | 8.618 → 0.705 | 2.396 → 0.0515 | 13.06 → 0.0360 |
| everything: every event | +12%, −12% | 147.6 → 140.3 | 2.820 → 2.872 | 90.67 → 89.14 |
| block breaks: page of 10 | +2.3%, +0.8% | 0.665 → 0.756 | 0.0985 → 0.105 | 0.286 → 0.286 |
| block breaks: oldest 1000 | +3.7%, −1.6% | 4.242 → 4.003 | 0.425 → 0.425 | 4.028 → 4.028 |
| block breaks: exact count | +2.0%, +1.6% | 8.395 → 9.104 | 2.320 → 2.322 | 13.46 → 13.46 |
| block breaks: every event | +13%, −8.8% | 48.04 → 48.26 | 2.509 → 2.551 | 42.33 → 41.88 |
| busiest player: page of 10 | −0.4%, +3.4% | 2.726 → 2.812 | 0.432 → 0.438 | 2.909 → 2.910 |
| busiest player: oldest 1000 | +1.8%, −1.7% | 7.986 → 7.591 | 1.189 → 1.191 | 9.734 → 9.735 |
| busiest player: exact count | −7.3%, −0.7% | 8.239 → 7.851 | 1.899 → 1.894 | 9.792 → 9.793 |
| busiest player: every event | +1.4%, −1.0% | 14.98 → 16.55 | 2.015 → 2.077 | 18.89 → 18.87 |
| busiest block: page of 10 | −1.6%, +1.6% | 3.797 → 4.063 | 0.786 → 0.767 | 2.675 → 2.675 |
| busiest block: oldest 1000 | +2.7%, −2.7% | 4.204 → 4.274 | 1.002 → 1.024 | 3.821 → 3.821 |
| busiest block: exact count | +4.5%, +1.7% | 3.288 → 3.245 | 0.958 → 0.961 | 2.668 → 2.668 |
| busiest block: every event | +3.8%, −0.9% | 4.143 → 4.188 | 1.002 → 1.031 | 3.820 → 3.822 |
| radius 40: page of 10 | −0.1%, −5.2% | 0.899 → 0.911 | 0.200 → 0.193 | 0.366 → 0.365 |
| radius 40: oldest 1000 | +1.7%, −1.2% | 4.000 → 4.023 | 0.764 → 0.760 | 3.620 → 3.620 |
| radius 40: exact count | +2.2%, +2.6% | 3.492 → 3.530 | 0.967 → 0.978 | 2.694 → 2.694 |
| radius 40: every event | +3.3%, −1.8% | 5.621 → 5.731 | 1.132 → 1.172 | 5.656 → 5.646 |
| stone: page of 10 | −22%, −22% | 0.762 → 0.587 | 0.103 → 0.0950 | 0.357 → 0.357 |
| stone: oldest 1000 | −3.1%, −5.6% | 3.867 → 3.530 | 0.428 → 0.414 | 4.081 → 4.082 |
| stone: exact count | +1.7%, −1.0% | 9.709 → 9.768 | 2.284 → 2.276 | 13.88 → 13.88 |
| stone: every event | +6.3%, −4.3% | 23.33 → 24.10 | 2.482 → 2.503 | 29.41 → 29.28 |
| chat with a word: page of 10 | +2.8%, +2.7% | 1.141 → 1.124 | 0.341 → 0.355 | 0.434 → 0.430 |
| chat with a word: oldest 1000 | +0.3%, −0.3% | 5.037 → 5.158 | 1.689 → 1.705 | 2.420 → 2.420 |
| chat with a word: exact count | +1.1%, +2.2% | 4.442 → 4.527 | 1.609 → 1.623 | 1.878 → 1.883 |
| chat with a word: every event | +1.4%, +0.7% | 4.835 → 4.940 | 1.648 → 1.678 | 2.335 → 2.334 |
| chat with a word in radius 250: page of 10 | +1.6%, +0.2% | 3.075 → 3.072 | 1.249 → 1.260 | 0.685 → 0.687 |
| chat with a word in radius 250: oldest 1000 | −0.3%, −0.6% | 3.085 → 3.088 | 1.266 → 1.269 | 0.685 → 0.691 |
| chat with a word in radius 250: exact count | +3.0%, −1.4% | 2.986 → 3 | 1.273 → 1.285 | 0.603 → 0.614 |
| chat with a word in radius 250: every event | +4.1%, +2.4% | 2.999 → 3.105 | 1.261 → 1.302 | 0.682 → 0.691 |
| everything: a page in the middle | −2.8%, +0.6% | 3.016 → 3.020 | 0.430 → 0.429 | 3.307 → 3.307 |
| newest id | +7.1%, −11% | 0.0460 → 0.0520 | 0.0215 → 0.0190 | 0.00400 → 0.00400 |
| flag 10000 events | −18%, −16% | 12.71 → 11.37 | 2.554 → 2.492 | 6.688 → 2.022 |
| purge of everything, first 10000 | +17%, +2.4% | 2.580 → 2.530 | 1.081 → 1.104 | 0.260 → 0.266 |
| purge of the nether, first 10000 | +0.2%, +0.1% | 1,489 → 1,489 | 17.17 → 17.30 | 479.3 → 483.0 |

### SQLite, spread, in detail

| Work | Change in each JVM | Runs 5 to 9 | In the driver | Allocated |
|---|---:|---:|---:|---:|
| radius 5: every event | +21%, +17% | 0.558 → 0.645 | 0.291 → 0.328 | 0.0380 → 0.0410 |
| radius 5: exact count | +5.6%, +5.6% | 0.290 → 0.307 | 0.150 → 0.154 | 0.0130 → 0.0140 |
| radius 5: page of 10 | +3.3%, −4.1% | 0.434 → 0.429 | 0.253 → 0.253 | 0.0180 → 0.0180 |
| radius 5 in the last tenth: exact count | +5.3%, +10% | 0.273 → 0.282 | 0.128 → 0.133 | 0.0130 → 0.0140 |
| radius 5 in the last tenth: page of 10 | −0.3%, −0.8% | 0.372 → 0.389 | 0.205 → 0.203 | 0.0170 → 0.0170 |
| radius 25: every event | +11%, +10.0% | 4.464 → 4.889 | 3.105 → 3.131 | 0.411 → 0.433 |
| radius 25: exact count | +0.8%, +3.8% | 1.006 → 1.023 | 0.839 → 0.835 | 0.0150 → 0.0160 |
| radius 25: page of 10 | −0.2%, +0.1% | 1.339 → 1.363 | 1.123 → 1.119 | 0.0200 → 0.0200 |
| radius 25 in the last tenth: exact count | +3.7%, +3.1% | 0.769 → 0.794 | 0.611 → 0.613 | 0.0150 → 0.0160 |
| radius 25 in the last tenth: page of 10 | +1.5%, +0.3% | 0.965 → 0.961 | 0.754 → 0.756 | 0.0200 → 0.0200 |
| radius 100: every event | −48%, −49% | 171.6 → 88.73 | 149.8 → 43.25 | 6.441 → 6.509 |
| radius 100: exact count | +0.8%, −0.1% | 15.44 → 15.43 | 15.16 → 15.20 | 0.0410 → 0.0420 |
| radius 100: page of 10 | +0.3%, −0.2% | 17.92 → 17.86 | 17.53 → 17.52 | 0.0460 → 0.0460 |
| radius 100 in the last tenth: exact count | +0.4%, −0.3% | 12.22 → 12.25 | 11.93 → 11.92 | 0.0410 → 0.0420 |
| radius 100 in the last tenth: page of 10 | −0.1%, −0.8% | 12.81 → 12.84 | 12.44 → 12.41 | 0.0460 → 0.0460 |
| radius 250: every event | −89%, −89% | 4,545 → 510.2 | 4,394 → 186.1 | 39.68 → 39.97 |
| radius 250: exact count | +0.2%, −0.5% | 126.5 → 126.5 | 125.3 → 125.2 | 0.142 → 0.142 |
| radius 250: page of 10 | +0.1%, −0.2% | 139.4 → 139.2 | 138.1 → 138.3 | 0.146 → 0.146 |
| radius 250 in the last tenth: exact count | +0.5%, +0.3% | 107.9 → 107.9 | 106.7 → 106.7 | 0.142 → 0.142 |
| radius 250 in the last tenth: page of 10 | 0%, +0.1% | 109.7 → 109.7 | 108.6 → 108.6 | 0.146 → 0.146 |
| the last tenth: exact count | +0.3%, +0.4% | 1.889 → 1.884 | 1.819 → 1.813 | 0.00700 → 0.00800 |

### MySQL, hot, in detail

| Work | Change in each JVM | Runs 5 to 9 | In the driver | Allocated |
|---|---:|---:|---:|---:|
| everything: page of 10 | +3.7%, +2.8% | 0.896 → 0.839 | 0.750 → 0.780 | 0.0210 → 0.0210 |
| everything: oldest 1000 | +1.3%, −4.1% | 2.431 → 2.680 | 1.715 → 1.772 | 0.439 → 0.439 |
| everything: exact count | +1.2%, +0.7% | 52.11 → 52.74 | 52.11 → 52.55 | 0.0110 → 0.0130 |
| everything: every event | +6.6%, +4.3% | 320.7 → 343.1 | 212.3 → 226.6 | 83.01 → 83.17 |
| block breaks: page of 10 | −3.4%, −3.0% | 0.748 → 0.786 | 0.715 → 0.720 | 0.0200 → 0.0200 |
| block breaks: oldest 1000 | −4.7%, +4.7% | 3.240 → 3.178 | 2.740 → 2.812 | 0.391 → 0.391 |
| block breaks: exact count | +1.0%, +1.1% | 49.29 → 49.79 | 49.13 → 49.71 | 0.0120 → 0.0130 |
| block breaks: every event | +4.0%, +2.7% | 164.1 → 171.7 | 135.6 → 137.6 | 22.71 → 22.72 |
| busiest player: page of 10 | +0.4%, +0.2% | 24.52 → 24.67 | 24.45 → 24.50 | 0.0230 → 0.0230 |
| busiest player: oldest 1000 | −0.7%, +0.6% | 9.015 → 9.135 | 8.339 → 8.342 | 0.450 → 0.450 |
| busiest player: exact count | +5.4%, +3.7% | 6.354 → 6.537 | 6.271 → 6.572 | 0.0150 → 0.0170 |
| busiest player: every event | +5.7%, +8.9% | 13.75 → 14.67 | 12.27 → 13.15 | 1.307 → 1.315 |
| busiest block: page of 10 | −2.3%, +0.1% | 0.898 → 0.899 | 0.822 → 0.829 | 0.0210 → 0.0210 |
| busiest block: oldest 1000 | −7.8%, +25% | 1.133 → 0.970 | 1.048 → 1.042 | 0.0300 → 0.0300 |
| busiest block: exact count | +26%, +35% | 0.959 → 1.113 | 0.792 → 1.044 | 0.0130 → 0.0140 |
| busiest block: every event | +44%, +44% | 1.019 → 1.520 | 0.931 → 1.368 | 0.0300 → 0.0350 |
| radius 40: page of 10 | +0.2%, −1.7% | 2.349 → 2.539 | 2.327 → 2.227 | 0.0320 → 0.0320 |
| radius 40: oldest 1000 | +0.2%, +7.8% | 6.704 → 6.686 | 7.272 → 6.523 | 0.478 → 0.478 |
| radius 40: exact count | +13%, +0.7% | 1.960 → 2.107 | 1.868 → 1.978 | 0.0240 → 0.0250 |
| radius 40: every event | +9.2%, +10% | 7.951 → 8.597 | 6.987 → 7.784 | 0.710 → 0.715 |
| stone: page of 10 | −1.4%, +0.8% | 0.957 → 0.922 | 0.873 → 0.879 | 0.0215 → 0.0220 |
| stone: oldest 1000 | +3.7%, −0.8% | 6.796 → 6.882 | 6.405 → 6.501 | 0.365 → 0.366 |
| stone: exact count | +0.1%, +0.5% | 49.67 → 50.15 | 49.67 → 49.74 | 0.0140 → 0.0150 |
| stone: every event | +2.6%, +3.2% | 120.7 → 123.5 | 111.9 → 114.6 | 6.358 → 6.366 |
| chat with a word: page of 10 | −63%, −63% | 23.43 → 8.745 | 23.04 → 8.369 | 0.300 → 0.137 |
| chat with a word: oldest 1000 | +1.0%, +0.8% | 110.6 → 111.6 | 106.9 → 107.5 | 2.554 → 2.571 |
| chat with a word: exact count | −3.8%, −2.9% | 97.44 → 93.70 | 95.19 → 91.40 | 1.924 → 2.361 |
| chat with a word: every event | +2.2%, +1.6% | 109.7 → 111.5 | 106.8 → 108.6 | 2.550 → 2.566 |
| chat with a word in radius 250: page of 10 | −0.3%, +0.7% | 7.406 → 7.346 | 6.950 → 6.940 | 0.188 → 0.185 |
| chat with a word in radius 250: oldest 1000 | −0.6%, +1.9% | 7.283 → 7.293 | 6.926 → 6.983 | 0.189 → 0.189 |
| chat with a word in radius 250: exact count | +2.5%, +3.0% | 7.054 → 7.194 | 6.837 → 7.032 | 0.175 → 0.185 |
| chat with a word in radius 250: every event | +6.5%, +7.7% | 7.256 → 7.684 | 7.005 → 7.469 | 0.188 → 0.194 |
| everything: a page in the middle | +9.6%, +1.2% | 0.730 → 0.744 | 0.658 → 0.689 | 0.0200 → 0.0200 |
| newest id | +18%, +0.8% | 0.839 → 0.885 | 0.325 → 0.368 | 0.00300 → 0.00300 |
| flag 10000 events | −4.1%, −0.4% | 120.4 → 121.1 | 81.25 → 80.70 | 2.647 → 2.727 |
| purge of everything, first 10000 | −0.8%, −0.3% | 118.0 → 117.0 | 117.1 → 116.2 | 0.00200 → 0.00200 |
| purge of the nether, first 10000 | −1.9%, +0.9% | 140.0 → 138.9 | 139.8 → 137.6 | 0.00600 → 0.00600 |

### MySQL, packed, in detail

| Work | Change in each JVM | Runs 5 to 9 | In the driver | Allocated |
|---|---:|---:|---:|---:|
| everything: page of 10 | +2.0%, +0.6% | 2.413 → 2.441 | 1.223 → 1.264 | 0.465 → 0.465 |
| everything: oldest 1000 | +0.3%, +3.7% | 5.975 → 5.385 | 1.710 → 1.673 | 5.573 → 5.573 |
| everything: exact count | −89%, −90% | 10.84 → 1.177 | 5.223 → 0.996 | 18.10 → 0.0460 |
| everything: every event | +10%, −10% | 149.6 → 150.8 | 9.873 → 9.471 | 95.70 → 94.18 |
| block breaks: page of 10 | +4.4%, +1.7% | 1.301 → 1.323 | 0.992 → 1.004 | 0.376 → 0.376 |
| block breaks: oldest 1000 | −1.3%, +1.2% | 4.365 → 4.405 | 1.516 → 1.534 | 4.861 → 4.861 |
| block breaks: exact count | +6.1%, +15% | 11.54 → 11.60 | 5.158 → 5.608 | 18.34 → 18.34 |
| block breaks: every event | +28%, −5.4% | 48.95 → 55.06 | 6.273 → 8.282 | 47.21 → 46.76 |
| busiest player: page of 10 | +3.6%, −1.8% | 4.010 → 4.112 | 2.104 → 2.152 | 3.746 → 3.745 |
| busiest player: oldest 1000 | +1.5%, +1.1% | 9.559 → 9.775 | 3.638 → 3.644 | 11.80 → 11.80 |
| busiest player: exact count | −1.5%, −0.5% | 10.06 → 10.01 | 5.255 → 5.434 | 13.52 → 13.52 |
| busiest player: every event | +13%, +3.2% | 17.28 → 18.60 | 5.707 → 6.337 | 22.63 → 22.61 |
| busiest block: page of 10 | −0.3%, −4.0% | 4.856 → 4.606 | 2.596 → 2.486 | 3.589 → 3.589 |
| busiest block: oldest 1000 | +1.0%, 0% | 8.043 → 7.438 | 3.805 → 3.663 | 5.126 → 5.125 |
| busiest block: exact count | +6.2%, +15% | 5.105 → 5.646 | 3.251 → 3.448 | 3.971 → 3.972 |
| busiest block: every event | +4.3%, +7.6% | 6.460 → 6.778 | 3.424 → 3.761 | 5.125 → 5.130 |
| radius 40: page of 10 | −8.2%, −12% | 2.107 → 2.083 | 1.770 → 1.536 | 0.456 → 0.456 |
| radius 40: oldest 1000 | +1.2%, +0.4% | 6.610 → 6.450 | 2.489 → 2.491 | 4.452 → 4.452 |
| radius 40: exact count | +4.6%, +2.5% | 5.461 → 5.667 | 3.296 → 3.364 | 3.998 → 4.000 |
| radius 40: every event | +4.0%, +4.4% | 7.481 → 7.974 | 3.199 → 3.688 | 6.963 → 6.956 |
| stone: page of 10 | −0.7%, −1.1% | 1.556 → 1.496 | 1.174 → 1.168 | 0.447 → 0.447 |
| stone: oldest 1000 | −0.8%, +2.1% | 4.957 → 4.614 | 1.758 → 1.729 | 4.943 → 4.943 |
| stone: exact count | −0.6%, +2.3% | 13.44 → 13.91 | 5.646 → 5.633 | 18.94 → 18.94 |
| stone: every event | +8.7%, −2.5% | 26.92 → 27.68 | 5.957 → 6.627 | 34.46 → 34.33 |
| chat with a word: page of 10 | +2.3%, −3.9% | 1.865 → 1.885 | 1.266 → 1.290 | 0.484 → 0.480 |
| chat with a word: oldest 1000 | −0.2%, +3.7% | 6.103 → 5.953 | 2.886 → 3.005 | 2.606 → 2.606 |
| chat with a word: exact count | +13%, +10% | 5.610 → 5.838 | 3.203 → 3.641 | 2.062 → 2.069 |
| chat with a word: every event | +9.3%, +7.0% | 6.043 → 6.491 | 3.058 → 3.330 | 2.520 → 2.522 |
| chat with a word in radius 250: page of 10 | −2.4%, +7.8% | 3.896 → 3.925 | 2.621 → 2.744 | 0.791 → 0.794 |
| chat with a word in radius 250: oldest 1000 | +1.7%, +2.3% | 3.804 → 3.947 | 2.546 → 2.580 | 0.792 → 0.798 |
| chat with a word in radius 250: exact count | +5.7%, +1.4% | 3.712 → 3.998 | 2.575 → 2.780 | 0.709 → 0.720 |
| chat with a word in radius 250: every event | +11%, +8.9% | 3.885 → 4.113 | 2.599 → 2.971 | 0.790 → 0.801 |
| everything: a page in the middle | −1.4%, +1.1% | 3.554 → 3.564 | 1.511 → 1.508 | 4.162 → 4.162 |
| newest id | −3.7%, −21% | 0.839 → 0.837 | 0.366 → 0.328 | 0.00300 → 0.00300 |
| flag 10000 events | −7.2%, −6.8% | 29.31 → 28.06 | 22.83 → 22.70 | 7.924 → 3.245 |
| purge of everything, first 10000 | +14%, +16% | 15.83 → 17.98 | 10.28 → 12.39 | 0.275 → 0.278 |
| purge of the nether, first 10000 | +0.2%, +0.2% | 1,703 → 1,702 | 205.9 → 205.1 | 585.0 → 588.7 |

### MySQL, spread, in detail

| Work | Change in each JVM | Runs 5 to 9 | In the driver | Allocated |
|---|---:|---:|---:|---:|
| radius 5: every event | +32%, +19% | 1.383 → 1.723 | 1.349 → 1.651 | 0.0480 → 0.0530 |
| radius 5: exact count | +32%, +13% | 1.222 → 1.306 | 1.125 → 1.425 | 0.0170 → 0.0180 |
| radius 5: page of 10 | +7.9%, +8.3% | 1.305 → 1.338 | 1.122 → 1.211 | 0.0240 → 0.0240 |
| radius 5 in the last tenth: exact count | +8.1%, +22% | 1.031 → 1.256 | 1.026 → 1.119 | 0.0170 → 0.0180 |
| radius 5 in the last tenth: page of 10 | +10%, +4.3% | 1.096 → 1.054 | 1.034 → 1.027 | 0.0240 → 0.0240 |
| radius 25: every event | +12%, +11% | 6.755 → 7.473 | 6.056 → 6.668 | 0.491 → 0.502 |
| radius 25: exact count | +5.5%, +3.2% | 1.962 → 2.135 | 1.941 → 1.967 | 0.0200 → 0.0210 |
| radius 25: page of 10 | +0.4%, −0.3% | 2.040 → 1.990 | 2.050 → 2.047 | 0.0270 → 0.0270 |
| radius 25 in the last tenth: exact count | +16%, −1.3% | 1.456 → 1.708 | 1.518 → 1.592 | 0.0200 → 0.0210 |
| radius 25 in the last tenth: page of 10 | +3.5%, +4.8% | 2.170 → 2.082 | 1.990 → 2.054 | 0.0280 → 0.0270 |
| radius 100: every event | −53%, −54% | 267.1 → 125.5 | 258.1 → 110.0 | 7.570 → 7.856 |
| radius 100: exact count | +2.6%, −0.9% | 21.43 → 21.41 | 21.03 → 21.16 | 0.0490 → 0.0500 |
| radius 100: page of 10 | +2.8%, +7.3% | 1.361 → 1.401 | 1.200 → 1.288 | 0.0560 → 0.0560 |
| radius 100 in the last tenth: exact count | +2.7%, +3.4% | 8.109 → 8.387 | 7.982 → 8.211 | 0.0490 → 0.0500 |
| radius 100 in the last tenth: page of 10 | +0.2%, −1.0% | 1.275 → 1.256 | 1.188 → 1.179 | 0.0560 → 0.0560 |
| radius 250: every event | +1.6%, −2.9% | 471.5 → 459.7 | 406.2 → 345.5 | 46.89 → 47.72 |
| radius 250: exact count | +0.4%, +1.0% | 276.3 → 278.5 | 276.2 → 277.8 | 0.153 → 0.154 |
| radius 250: page of 10 | +0.7%, +1.9% | 1.555 → 1.555 | 1.296 → 1.298 | 0.160 → 0.160 |
| radius 250 in the last tenth: exact count | −0.1%, +1.8% | 29.30 → 29.55 | 29.08 → 29.18 | 0.153 → 0.155 |
| radius 250 in the last tenth: page of 10 | +11%, +8.1% | 1.518 → 1.704 | 1.264 → 1.435 | 0.160 → 0.160 |
| the last tenth: exact count | +2.1%, +3.5% | 5.868 → 6.194 | 5.868 → 5.969 | 0.0110 → 0.0120 |

### MariaDB, hot, in detail

| Work | Change in each JVM | Runs 5 to 9 | In the driver | Allocated |
|---|---:|---:|---:|---:|
| everything: page of 10 | −0.2%, −0.4% | 0.918 → 0.924 | 0.730 → 0.710 | 0.0210 → 0.0210 |
| everything: oldest 1000 | −3.3%, +7.5% | 2.696 → 2.655 | 1.888 → 1.883 | 0.439 → 0.439 |
| everything: exact count | −0.7%, 0% | 43.69 → 43.79 | 43.78 → 44.13 | 0.0110 → 0.0130 |
| everything: every event | +8.5%, +9.6% | 335.3 → 373.7 | 226.2 → 249.0 | 83.01 → 83.16 |
| block breaks: page of 10 | +8.6%, +0.4% | 0.710 → 0.705 | 0.696 → 0.742 | 0.0200 → 0.0200 |
| block breaks: oldest 1000 | −0.1%, −5.3% | 3.120 → 3.029 | 2.721 → 2.641 | 0.391 → 0.391 |
| block breaks: exact count | +0.3%, +0.4% | 43.56 → 43.31 | 42.92 → 43.11 | 0.0120 → 0.0130 |
| block breaks: every event | +5.7%, +4.8% | 151.8 → 158.0 | 124.0 → 130.0 | 22.71 → 22.72 |
| busiest player: page of 10 | −1.1%, −4.2% | 1.076 → 1.078 | 1.006 → 1.002 | 0.0230 → 0.0230 |
| busiest player: oldest 1000 | −3.0%, −1.1% | 3.936 → 3.936 | 3.277 → 3.232 | 0.450 → 0.450 |
| busiest player: exact count | +3.5%, +0.5% | 5.177 → 5.274 | 5.269 → 5.383 | 0.0150 → 0.0170 |
| busiest player: every event | +16%, +12% | 11.59 → 12.16 | 8.477 → 9.707 | 1.307 → 1.315 |
| busiest block: page of 10 | −0.9%, +0.6% | 0.996 → 1.018 | 0.917 → 0.932 | 0.0210 → 0.0210 |
| busiest block: oldest 1000 | −4.0%, +0.1% | 1.052 → 1.065 | 0.985 → 0.955 | 0.0300 → 0.0300 |
| busiest block: exact count | +21%, +22% | 1.006 → 1.277 | 0.968 → 1.189 | 0.0130 → 0.0140 |
| busiest block: every event | +48%, +45% | 1.192 → 1.747 | 1.019 → 1.498 | 0.0300 → 0.0350 |
| radius 40: page of 10 | +34%, −1.0% | 2.288 → 2.631 | 2.178 → 2.287 | 0.0320 → 0.0320 |
| radius 40: oldest 1000 | −0.2%, +0.6% | 5.010 → 4.878 | 3.949 → 4.011 | 0.478 → 0.478 |
| radius 40: exact count | +11%, +14% | 1.809 → 1.945 | 1.712 → 2 | 0.0240 → 0.0250 |
| radius 40: every event | +12%, +8.7% | 5.509 → 6.452 | 5.008 → 5.598 | 0.710 → 0.715 |
| stone: page of 10 | −1.2%, +1.5% | 1.019 → 1.032 | 1.000 → 0.941 | 0.0210 → 0.0220 |
| stone: oldest 1000 | −1.3%, −0.6% | 6.024 → 5.966 | 5.559 → 5.531 | 0.365 → 0.366 |
| stone: exact count | +1.4%, −3.8% | 39.25 → 39.50 | 39.57 → 39.91 | 0.0140 → 0.0150 |
| stone: every event | +1.7%, +2.6% | 101.8 → 105.3 | 94.48 → 97.00 | 6.358 → 6.366 |
| chat with a word: page of 10 | −62%, −62% | 20.00 → 7.505 | 19.69 → 7.338 | 0.300 → 0.137 |
| chat with a word: oldest 1000 | +1.0%, +1.3% | 89.66 → 90.58 | 86.33 → 87.00 | 2.554 → 2.571 |
| chat with a word: exact count | −7.3%, −8.6% | 82.82 → 76.08 | 79.65 → 72.56 | 1.924 → 2.360 |
| chat with a word: every event | +1.7%, +1.9% | 89.85 → 91.42 | 86.06 → 87.29 | 2.550 → 2.566 |
| chat with a word in radius 250: page of 10 | −1.1%, −0.8% | 6.946 → 6.916 | 6.663 → 6.606 | 0.188 → 0.185 |
| chat with a word in radius 250: oldest 1000 | −0.8%, +1.0% | 6.923 → 6.936 | 6.580 → 6.569 | 0.189 → 0.189 |
| chat with a word in radius 250: exact count | +3.6%, +0.1% | 6.813 → 7.079 | 6.588 → 6.736 | 0.175 → 0.185 |
| chat with a word in radius 250: every event | +6.8%, +6.9% | 7.105 → 7.585 | 6.515 → 6.950 | 0.188 → 0.193 |
| everything: a page in the middle | +1.9%, −4.6% | 0.743 → 0.746 | 0.665 → 0.718 | 0.0200 → 0.0200 |
| newest id | −15%, +19% | 0.770 → 0.780 | 0.335 → 0.345 | 0.00300 → 0.00300 |
| flag 10000 events | −0.9%, +0.3% | 95.94 → 95.24 | 63.16 → 62.97 | 2.647 → 2.727 |
| purge of everything, first 10000 | −0.5%, +1.4% | 104.7 → 105.0 | 104.1 → 104.7 | 0.00200 → 0.00200 |
| purge of the nether, first 10000 | −1.8%, −0.7% | 132.1 → 131.3 | 127.0 → 125.9 | 0.00600 → 0.00600 |

### MariaDB, packed, in detail

| Work | Change in each JVM | Runs 5 to 9 | In the driver | Allocated |
|---|---:|---:|---:|---:|
| everything: page of 10 | +0.3%, +4.8% | 4.516 → 4.598 | 3.458 → 3.556 | 0.465 → 0.465 |
| everything: oldest 1000 | +1.9%, −3.0% | 6.971 → 5.879 | 1.603 → 1.696 | 5.572 → 5.572 |
| everything: exact count | −90%, −91% | 12.31 → 1.173 | 5.460 → 1.008 | 18.10 → 0.0460 |
| everything: every event | +12%, −12% | 144.2 → 151.5 | 8.300 → 9.875 | 95.70 → 94.18 |
| block breaks: page of 10 | −4.1%, −11% | 1.272 → 1.297 | 1.040 → 0.941 | 0.376 → 0.376 |
| block breaks: oldest 1000 | +4.3%, −0.9% | 4.580 → 4.567 | 1.539 → 1.579 | 4.861 → 4.861 |
| block breaks: exact count | −12%, +1.8% | 11.78 → 11.65 | 5.363 → 5.500 | 18.34 → 18.34 |
| block breaks: every event | +30%, +5.6% | 48.06 → 50.73 | 6.264 → 8.008 | 47.21 → 46.76 |
| busiest player: page of 10 | +3.7%, +5.8% | 4.150 → 4.123 | 2.471 → 2.615 | 3.745 → 3.745 |
| busiest player: oldest 1000 | −0.2%, +1.0% | 10.42 → 10.01 | 3.578 → 3.639 | 11.80 → 11.80 |
| busiest player: exact count | +3.0%, +0.9% | 9.954 → 10.53 | 5.317 → 5.525 | 13.52 → 13.52 |
| busiest player: every event | +5.0%, +2.7% | 16.93 → 19.16 | 5.564 → 6.145 | 22.62 → 22.61 |
| busiest block: page of 10 | −0.4%, +1.5% | 4.621 → 4.521 | 2.573 → 2.624 | 3.589 → 3.589 |
| busiest block: oldest 1000 | −0.3%, −7.8% | 6.290 → 6.152 | 3.143 → 3.039 | 5.125 → 5.125 |
| busiest block: exact count | +3.3%, +7.5% | 5.092 → 5.270 | 3.114 → 3.364 | 3.971 → 3.972 |
| busiest block: every event | +8.6%, +13% | 6.010 → 6.643 | 3.175 → 3.739 | 5.125 → 5.129 |
| radius 40: page of 10 | −12%, +0.1% | 2.284 → 2.090 | 1.760 → 1.545 | 0.456 → 0.456 |
| radius 40: oldest 1000 | −1.4%, −3.6% | 5.481 → 5.139 | 2.530 → 2.428 | 4.452 → 4.452 |
| radius 40: exact count | +4.9%, +2.7% | 5.337 → 5.508 | 3.361 → 3.643 | 3.998 → 4.000 |
| radius 40: every event | +7.4%, +5.7% | 8.224 → 9.003 | 3.441 → 3.846 | 6.962 → 6.955 |
| stone: page of 10 | +6.0%, +0.8% | 1.553 → 1.550 | 1.355 → 1.357 | 0.447 → 0.447 |
| stone: oldest 1000 | +1.8%, +1.6% | 5.008 → 4.912 | 2.038 → 2.077 | 4.943 → 4.943 |
| stone: exact count | +1.9%, +2.6% | 13.37 → 14.28 | 5.341 → 5.848 | 18.94 → 18.94 |
| stone: every event | +6.0%, −0.4% | 27.00 → 27.35 | 5.695 → 6.340 | 34.46 → 34.33 |
| chat with a word: page of 10 | −3.8%, −0.8% | 1.683 → 1.695 | 1.170 → 1.160 | 0.484 → 0.480 |
| chat with a word: oldest 1000 | −0.1%, +1.8% | 5.864 → 5.960 | 2.779 → 2.862 | 2.605 → 2.605 |
| chat with a word: exact count | +6.0%, +7.6% | 5.322 → 5.562 | 2.944 → 3.296 | 2.062 → 2.068 |
| chat with a word: every event | +9.9%, +8.1% | 5.941 → 6.337 | 2.896 → 3.466 | 2.519 → 2.522 |
| chat with a word in radius 250: page of 10 | +1.5%, +1.9% | 3.757 → 3.849 | 2.480 → 2.531 | 0.791 → 0.794 |
| chat with a word in radius 250: oldest 1000 | +1.4%, +1.4% | 3.809 → 3.851 | 2.438 → 2.588 | 0.792 → 0.798 |
| chat with a word in radius 250: exact count | +7.5%, +3.9% | 3.526 → 3.779 | 2.801 → 3.058 | 0.709 → 0.720 |
| chat with a word in radius 250: every event | +13%, +11% | 3.822 → 4.369 | 2.684 → 3.349 | 0.790 → 0.801 |
| everything: a page in the middle | +1.8%, +0.6% | 3.891 → 3.811 | 1.643 → 1.669 | 4.162 → 4.162 |
| newest id | +13%, −0.8% | 0.821 → 0.900 | 0.333 → 0.337 | 0.00300 → 0.00300 |
| flag 10000 events | −8.0%, −6.8% | 29.78 → 28.58 | 24.14 → 23.96 | 7.924 → 3.245 |
| purge of everything, first 10000 | +24%, +25% | 8.695 → 10.46 | 5.269 → 7.418 | 0.275 → 0.278 |
| purge of the nether, first 10000 | +0.1%, 0% | 1,689 → 1,688 | 205.1 → 205.0 | 585.0 → 588.7 |

### MariaDB, spread, in detail

| Work | Change in each JVM | Runs 5 to 9 | In the driver | Allocated |
|---|---:|---:|---:|---:|
| radius 5: every event | +41%, +26% | 1.278 → 1.757 | 1.216 → 1.641 | 0.0480 → 0.0530 |
| radius 5: exact count | +11%, +21% | 1.123 → 1.284 | 1.155 → 1.273 | 0.0170 → 0.0180 |
| radius 5: page of 10 | +11%, +0.2% | 1.099 → 1.138 | 1.123 → 1.148 | 0.0240 → 0.0240 |
| radius 5 in the last tenth: exact count | +30%, +17% | 1.059 → 1.325 | 0.940 → 1.176 | 0.0170 → 0.0180 |
| radius 5 in the last tenth: page of 10 | −9.8%, −1.6% | 1.042 → 1.075 | 1.099 → 1.004 | 0.0240 → 0.0240 |
| radius 25: every event | +13%, +11% | 6.183 → 6.019 | 4.456 → 5.069 | 0.491 → 0.502 |
| radius 25: exact count | +7.1%, +10.0% | 1.841 → 2.007 | 1.906 → 2.038 | 0.0200 → 0.0210 |
| radius 25: page of 10 | +1.4%, −0.1% | 2.052 → 2.015 | 1.992 → 1.995 | 0.0270 → 0.0270 |
| radius 25 in the last tenth: exact count | +13%, +14% | 1.596 → 1.749 | 1.399 → 1.582 | 0.0200 → 0.0210 |
| radius 25 in the last tenth: page of 10 | −5.2%, −0.4% | 2.016 → 2.007 | 1.942 → 1.909 | 0.0270 → 0.0270 |
| radius 100: every event | −39%, −38% | 156.8 → 95.14 | 147.8 → 81.84 | 7.570 → 7.856 |
| radius 100: exact count | +2.5%, +0.4% | 18.64 → 18.78 | 18.54 → 18.93 | 0.0480 → 0.0500 |
| radius 100: page of 10 | −1.1%, +1.3% | 1.356 → 1.351 | 1.244 → 1.244 | 0.0560 → 0.0560 |
| radius 100 in the last tenth: exact count | +3.2%, +3.0% | 7.881 → 8.084 | 7.771 → 8.015 | 0.0490 → 0.0500 |
| radius 100 in the last tenth: page of 10 | −4.9%, −2.5% | 1.292 → 1.262 | 1.242 → 1.162 | 0.0560 → 0.0560 |
| radius 250: every event | +11%, +11% | 441.7 → 486.7 | 378.5 → 368.8 | 46.89 → 47.72 |
| radius 250: exact count | +0.2%, +1.7% | 135.6 → 136.8 | 134.8 → 136.2 | 0.153 → 0.154 |
| radius 250: page of 10 | −2.1%, +2.6% | 1.661 → 1.680 | 1.397 → 1.406 | 0.160 → 0.160 |
| radius 250 in the last tenth: exact count | +1.6%, −1.8% | 25.38 → 25.70 | 25.29 → 25.63 | 0.153 → 0.154 |
| radius 250 in the last tenth: page of 10 | +2.7%, −1.7% | 1.623 → 1.655 | 1.380 → 1.373 | 0.160 → 0.160 |
| the last tenth: exact count | +2.5%, +3.5% | 5.686 → 5.903 | 5.475 → 5.622 | 0.0110 → 0.0120 |

### PostgreSQL, hot, in detail

| Work | Change in each JVM | Runs 5 to 9 | In the driver | Allocated |
|---|---:|---:|---:|---:|
| everything: page of 10 | −1.0%, +2.0% | 1.261 → 1.335 | 0.733 → 0.731 | 0.0180 → 0.0180 |
| everything: oldest 1000 | +3.0%, +6.1% | 3.240 → 3.295 | 2.279 → 2.362 | 0.604 → 0.603 |
| everything: exact count | −57%, −59% | 24.78 → 25.23 | 62.61 → 25.60 | 0.00900 → 0.0110 |
| everything: every event | +8.4%, +5.9% | 356.1 → 386.4 | 281.4 → 303.6 | 117.0 → 121.9 |
| block breaks: page of 10 | −6.2%, +3.8% | 0.831 → 0.772 | 0.618 → 0.599 | 0.0180 → 0.0180 |
| block breaks: oldest 1000 | +1.4%, +3.9% | 26.40 → 26.32 | 2.369 → 2.397 | 0.574 → 0.574 |
| block breaks: exact count | −50%, −49% | 22.58 → 22.95 | 44.78 → 22.60 | 0.01000 → 0.0110 |
| block breaks: every event | +2.4%, +2.8% | 128.8 → 133.0 | 107.9 → 112.8 | 33.79 → 35.14 |
| busiest player: page of 10 | −16%, −1.0% | 1.282 → 1.251 | 0.987 → 0.950 | 0.0210 → 0.0210 |
| busiest player: oldest 1000 | +9.5%, −0.8% | 5.563 → 5.463 | 2.417 → 2.474 | 0.610 → 0.610 |
| busiest player: exact count | +4.7%, +2.5% | 2.892 → 2.990 | 2.229 → 2.313 | 0.0140 → 0.0150 |
| busiest player: every event | +15%, +15% | 7.141 → 9.469 | 6.192 → 7.167 | 1.821 → 1.902 |
| busiest block: page of 10 | +12%, +4.6% | 1.003 → 1.004 | 0.694 → 0.745 | 0.0200 → 0.0200 |
| busiest block: oldest 1000 | −0.6%, +0.7% | 0.983 → 1.014 | 0.780 → 0.782 | 0.0300 → 0.0300 |
| busiest block: exact count | +37%, +52% | 0.966 → 1.113 | 0.680 → 0.977 | 0.0120 → 0.0130 |
| busiest block: every event | +51%, +58% | 0.708 → 1.361 | 0.661 → 1.042 | 0.0300 → 0.0330 |
| radius 40: page of 10 | +1.7%, +2.7% | 2.917 → 2.782 | 2.565 → 2.626 | 0.0280 → 0.0280 |
| radius 40: oldest 1000 | +4.0%, −1.4% | 7.498 → 6.548 | 4.706 → 4.788 | 0.640 → 0.640 |
| radius 40: exact count | +22%, +20% | 3.886 → 3.905 | 3.244 → 3.777 | 0.0210 → 0.0230 |
| radius 40: every event | +12%, +12% | 5.474 → 6.348 | 4.726 → 5.340 | 0.965 → 1.005 |
| stone: page of 10 | −12%, −5.7% | 1.321 → 1.344 | 0.980 → 0.902 | 0.0190 → 0.0190 |
| stone: oldest 1000 | −3.2%, −1.8% | 25.04 → 23.79 | 3.699 → 3.588 | 0.556 → 0.556 |
| stone: exact count | −44%, −42% | 21.60 → 21.59 | 37.99 → 21.43 | 0.0120 → 0.0130 |
| stone: every event | +5.5%, +5.8% | 61.10 → 63.15 | 55.78 → 59.19 | 9.784 → 10.18 |
| chat with a word: page of 10 | −55%, −56% | 22.52 → 4.002 | 8.338 → 3.689 | 0.425 → 0.181 |
| chat with a word: oldest 1000 | +2.9%, +3.0% | 44.83 → 46.79 | 43.27 → 44.52 | 3.201 → 3.424 |
| chat with a word: exact count | +6.0%, +5.4% | 42.39 → 45.36 | 41.42 → 43.66 | 1.878 → 2.555 |
| chat with a word: every event | +3.2%, +6.3% | 47.09 → 49.33 | 44.15 → 46.44 | 3.197 → 3.418 |
| chat with a word in radius 250: page of 10 | +0.7%, +0.2% | 4.136 → 4.073 | 37.46 → 37.60 | 0.183 → 0.181 |
| chat with a word in radius 250: oldest 1000 | +0.5%, −0.5% | 4.023 → 4.080 | 38.13 → 38.33 | 0.184 → 0.185 |
| chat with a word in radius 250: exact count | +0.4%, −0.1% | 4.214 → 4.226 | 37.64 → 37.69 | 0.164 → 0.175 |
| chat with a word in radius 250: every event | +0.4%, −0.5% | 38.51 → 38.25 | 38.03 → 38.01 | 0.183 → 0.188 |
| everything: a page in the middle | +15%, +19% | 0.703 → 0.786 | 0.494 → 0.581 | 0.0180 → 0.0180 |
| newest id | −3.1%, −0.7% | 0.648 → 0.612 | 0.440 → 0.445 | 0.00300 → 0.00300 |
| flag 10000 events | −17%, −19% | 143.6 → 148.3 | 142.1 → 133.0 | 1.492 → 1.573 |
| purge of everything, first 10000 | −31%, −32% | 36.65 → 25.03 | 36.65 → 24.54 | 0.00200 → 0.00400 |
| purge of the nether, first 10000 | −12%, −17% | 44.75 → 33.19 | 66.92 → 56.81 | 0.00500 → 0.00700 |

### PostgreSQL, packed, in detail

| Work | Change in each JVM | Runs 5 to 9 | In the driver | Allocated |
|---|---:|---:|---:|---:|
| everything: page of 10 | +6.2%, −1.4% | 1.963 → 1.889 | 1.386 → 1.397 | 0.373 → 0.373 |
| everything: oldest 1000 | +2.4%, −1.1% | 8.470 → 8.430 | 4.466 → 4.457 | 4.713 → 4.713 |
| everything: exact count | −95%, −96% | 28.85 → 1.250 | 22.35 → 1.132 | 13.05 → 0.0300 |
| everything: every event | +5.2%, −14% | 180.2 → 179.9 | 27.14 → 28.69 | 90.65 → 89.13 |
| block breaks: page of 10 | −5.3%, +9.9% | 1.831 → 1.763 | 1.294 → 1.309 | 0.287 → 0.287 |
| block breaks: oldest 1000 | −3.1%, −4.6% | 7.484 → 7.508 | 4.495 → 4.283 | 4.029 → 4.028 |
| block breaks: exact count | 0%, −1.8% | 29.50 → 28.65 | 23.61 → 23.23 | 13.46 → 13.46 |
| block breaks: every event | +2.6%, −3.7% | 70.52 → 70.46 | 24.39 → 25.06 | 42.32 → 41.88 |
| busiest player: page of 10 | +1.6%, −1.6% | 7.511 → 7.173 | 4.922 → 4.915 | 2.910 → 2.910 |
| busiest player: oldest 1000 | +2.4%, −4.1% | 16.98 → 17.81 | 10.93 → 11.04 | 9.736 → 9.736 |
| busiest player: exact count | +6.3%, +1.7% | 23.00 → 22.98 | 18.14 → 19.12 | 9.799 → 9.799 |
| busiest player: every event | +2.3%, −0.7% | 31.00 → 30.94 | 18.40 → 19.21 | 18.90 → 18.88 |
| busiest block: page of 10 | +7.4%, −0.8% | 8.128 → 7.839 | 5.389 → 5.704 | 2.679 → 2.679 |
| busiest block: oldest 1000 | −2.1%, −0.7% | 10.05 → 10.05 | 7.345 → 7.351 | 3.825 → 3.825 |
| busiest block: exact count | +8.2%, +2.9% | 9.707 → 10.26 | 7.417 → 7.651 | 2.673 → 2.674 |
| busiest block: every event | +6.3%, +2.8% | 10.37 → 10.87 | 7.530 → 8.067 | 3.825 → 3.827 |
| radius 40: page of 10 | +1.6%, −5.0% | 2.494 → 2.227 | 1.747 → 1.641 | 0.368 → 0.368 |
| radius 40: oldest 1000 | +0.5%, +3.4% | 8.232 → 8.326 | 5.312 → 5.443 | 3.623 → 3.623 |
| radius 40: exact count | +8.5%, +5.1% | 10.31 → 10.87 | 7.419 → 8.059 | 2.698 → 2.700 |
| radius 40: every event | +6.4%, +0.1% | 12.16 → 13.04 | 7.678 → 8.069 | 5.660 → 5.651 |
| stone: page of 10 | +3.4%, −7.1% | 2.043 → 2.025 | 1.518 → 1.495 | 0.355 → 0.355 |
| stone: oldest 1000 | −2.2%, +1.9% | 7.909 → 7.883 | 4.976 → 4.909 | 4.084 → 4.084 |
| stone: exact count | +0.6%, +2.6% | 30.22 → 31.36 | 22.98 → 23.49 | 13.89 → 13.89 |
| stone: every event | +4.8%, −4.0% | 45.74 → 46.61 | 24.46 → 25.38 | 29.41 → 29.28 |
| chat with a word: page of 10 | −4.4%, −9.3% | 2.021 → 2.112 | 1.452 → 1.332 | 0.436 → 0.432 |
| chat with a word: oldest 1000 | +0.1%, +3.1% | 6.149 → 6.288 | 3.211 → 3.221 | 2.423 → 2.423 |
| chat with a word: exact count | +6.6%, +4.8% | 6.007 → 6.181 | 3 → 3.252 | 1.882 → 1.888 |
| chat with a word: every event | +6.0%, +6.0% | 6.131 → 6.410 | 3.019 → 3.514 | 2.338 → 2.338 |
| chat with a word in radius 250: page of 10 | +2.6%, −3.4% | 4.761 → 4.782 | 2.605 → 2.708 | 0.688 → 0.690 |
| chat with a word in radius 250: oldest 1000 | +2.5%, +4.0% | 4.716 → 4.657 | 2.819 → 2.844 | 0.688 → 0.694 |
| chat with a word in radius 250: exact count | −0.3%, +2.4% | 4.602 → 4.697 | 2.829 → 2.872 | 0.607 → 0.618 |
| chat with a word in radius 250: every event | +11%, +7.1% | 3.963 → 4.367 | 2.905 → 3.243 | 0.687 → 0.695 |
| everything: a page in the middle | −0.3%, −1.2% | 7.756 → 7.782 | 4.635 → 4.660 | 3.309 → 3.308 |
| newest id | −3.0%, −1.3% | 0.523 → 0.524 | 0.319 → 0.326 | 0.00300 → 0.00300 |
| flag 10000 events | −13%, −11% | 17.23 → 14.86 | 11.21 → 11.03 | 6.753 → 2.091 |
| purge of everything, first 10000 | +48%, +24% | 7.203 → 9.703 | 5.993 → 8.312 | 0.259 → 0.266 |
| purge of the nether, first 10000 | +0.7%, 0% | 1,647 → 1,652 | 175.0 → 176.8 | 489.8 → 493.5 |

### PostgreSQL, spread, in detail

| Work | Change in each JVM | Runs 5 to 9 | In the driver | Allocated |
|---|---:|---:|---:|---:|
| radius 5: every event | +37%, +22% | 1.847 → 2.514 | 1.447 → 1.998 | 0.0580 → 0.0610 |
| radius 5: exact count | +50%, +41% | 1.580 → 1.922 | 1.247 → 1.856 | 0.0140 → 0.0160 |
| radius 5: page of 10 | +3.6%, −1.8% | 1.715 → 1.700 | 1.394 → 1.394 | 0.0210 → 0.0210 |
| radius 5 in the last tenth: exact count | +58%, +43% | 0.891 → 1.310 | 0.842 → 1.243 | 0.0140 → 0.0160 |
| radius 5 in the last tenth: page of 10 | +1.7%, −7.9% | 0.954 → 0.928 | 0.865 → 0.851 | 0.0210 → 0.0210 |
| radius 25: every event | 0%, +0.2% | 5.870 → 6.896 | 60.39 → 60.34 | 0.768 → 0.802 |
| radius 25: exact count | −93%, −93% | 3.019 → 3.268 | 58.46 → 4.062 | 0.0170 → 0.0190 |
| radius 25: page of 10 | +5.6%, +0.4% | 3.347 → 3.268 | 1.101 → 1.137 | 0.0240 → 0.0240 |
| radius 25 in the last tenth: exact count | −70%, −75% | 6.326 → 1.610 | 6.319 → 1.692 | 0.0170 → 0.0190 |
| radius 25 in the last tenth: page of 10 | +12%, +1.1% | 1.200 → 1.297 | 1.136 → 1.127 | 0.0240 → 0.0240 |
| radius 100: every event | −36%, −39% | 113.6 → 78.24 | 107.1 → 60.75 | 12.09 → 12.66 |
| radius 100: exact count | −73%, −73% | 22.88 → 23.34 | 87.21 → 23.36 | 0.0430 → 0.0450 |
| radius 100: page of 10 | +35%, +15% | 24.30 → 24.31 | 0.766 → 0.888 | 0.0500 → 0.0500 |
| radius 100 in the last tenth: exact count | −8.6%, −51% | 9.238 → 6.483 | 9.194 → 6.532 | 0.0430 → 0.0450 |
| radius 100 in the last tenth: page of 10 | −3.7%, +3.8% | 0.841 → 0.832 | 0.742 → 0.756 | 0.0500 → 0.0500 |
| radius 250: every event | +1.3%, −5.6% | 363.7 → 461.3 | 327.7 → 262.5 | 74.75 → 78.48 |
| radius 250: exact count | −64%, −64% | 64.75 → 65.37 | 182.5 → 65.16 | 0.143 → 0.146 |
| radius 250: page of 10 | −3.3%, −7.3% | 72.22 → 72.18 | 0.853 → 0.782 | 0.150 → 0.150 |
| radius 250 in the last tenth: exact count | −28%, −29% | 18.97 → 13.60 | 19.11 → 13.56 | 0.143 → 0.146 |
| radius 250 in the last tenth: page of 10 | −5.5%, +10% | 1.044 → 0.968 | 0.821 → 0.772 | 0.150 → 0.150 |
| the last tenth: exact count | +2.7%, +2.7% | 4.165 → 4.301 | 3.997 → 4.102 | 0.00800 → 0.01000 |
