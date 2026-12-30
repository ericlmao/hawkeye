# Writing during purges and index work


[Back to the index](README.md)

- [Other writes while the archive works](#other-writes-while-the-archive-works)
- [Packing the text index](#packing-the-text-index)

## Other writes while the archive works

Benchmark `archive-locks`. The load average before the runs was 2.4 to 11.99. A whole run took 57 seconds before and 70 after.

### Segments=64 segmentEvents=65536

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| catch up | 2.500 s | 3 s | +20% | 2.300 to 3.200 | 2.100 to 3.400 | 5/5 | no clear change |
| catch up writer max | 732 ms | 1,138 ms | +56% | 730.6 to 1,134 | 731.1 to 1,242 | 5/5 | no clear change |
| catch up writer P99 | 30.30 ms | 15.40 ms | −49% | 15.10 to 52 | 12.80 to 35.30 | 5/5 | no clear change |
| catch up writer failures | 0 | 0 |   | 0 to 0 | 0 to 0 | 5/5 | same |
| purge | 44.10 s | 51.50 s | +17% | 38.90 to 67.40 | 39.80 to 76.90 | 5/5 | no clear change |
| purge writer max | 378.3 ms | 335.2 ms | −11% | 180.1 to 466.8 | 180.8 to 630.5 | 5/5 | no clear change |
| purge writer P99 | 80.30 ms | 80.30 ms | 0% | 80 to 105 | 80.10 to 107.2 | 5/5 | same |
| purge writer failures | 0 | 0 |   | 0 to 0 | 0 to 0 | 5/5 | same |
| lookups | 8.200 s | 8.300 s | +1.2% | 8.100 to 8.300 | 8.200 to 8.500 | 5/5 | same |
| lookups writer max | 104.7 ms | 119.9 ms | +15% | 69.90 to 149 | 90.40 to 132.8 | 5/5 | no clear change |
| lookups writer P99 | 21.10 ms | 16.80 ms | −20% | 14.80 to 31.40 | 16.60 to 27.10 | 5/5 | no clear change |
| lookups writer failures | 0 | 0 |   | 0 to 0 | 0 to 0 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| catch up writes | 133 to 162 | 123 to 170 | 5/5 | varies by run |
| catch up digest | [ef82fded4fd5ce2f/5942] | [ef82fded4fd5ce2f/5942] | 5/5 | equal |
| purge writes | 2,939 to 4,415 | 2,994 to 4,762 | 5/5 | varies by run |
| purge digest | [1bfded0bf53d4935/5925] | [1bfded0bf53d4935/5925] | 5/5 | equal |
| lookups writes | 498 to 590 | 506 to 607 | 5/5 | varies by run |
| lookups digest | [862fd0f66eab11ea/5942] | [862fd0f66eab11ea/5942] | 5/5 | equal |

## Packing the text index

Benchmark `text-pack`. The load average before the runs was 2.87 to 12.62. A whole run took 19 seconds before and 20 after.

### Segments=5500 trigrams=10000 oldest=1 before

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| body | 133,347,876 B | 133,347,876 B | 0% | 133,347,876 to 133,347,876 | 133,347,876 to 133,347,876 | 5/5 | same |
| body | 127.2 MiB | 127.2 MiB | 0% | 127.2 to 127.2 | 127.2 to 127.2 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows | 10,000 | 10,000 | 5/5 | equal |
| sha256 | b0c48e64095c999728a36e1b5dac568033c2418b3b08db92375ad8b06e84c715 | b0c48e64095c999728a36e1b5dac568033c2418b3b08db92375ad8b06e84c715 | 5/5 | equal |
| expected after sha256 | a57fc82a3d8d13ee0faa60ab0f7cb13e329e51897d64cfad5592b6afef92cf4a | a57fc82a3d8d13ee0faa60ab0f7cb13e329e51897d64cfad5592b6afef92cf4a | 5/5 | equal |

### Segments=5500 trigrams=10000 oldest=1 pass=0 segment=5501

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated | 407,036,968 B | 407,078,176 B | 0% | 407,036,904 to 407,037,664 | 406,871,328 to 407,080,024 | 5/5 | same |
| allocated | 0.379 GiB | 0.379 GiB | 0% | 0.379 to 0.379 | 0.379 to 0.379 | 5/5 | same |
| apply | 2,115 ms | 2,328 ms | +10% | 1,586 to 3,029 | 1,595 to 3,030 | 5/5 | no clear change |
| transaction | 2,437 ms | 2,587 ms | +6.2% | 1,881 to 3,377 | 1,918 to 3,366 | 5/5 | no clear change |
| collecting | 74 ms | 77 ms | +4.1% | 38 to 236 | 70 to 169 | 5/5 | same |
| heap before | 12 MiB | 12 MiB | 0% | 12 to 12 | 12 to 12 | 5/5 | same |
| largest heap after collection | 77 MiB | 74 MiB | −3.9% | 47 to 90 | 50 to 122 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| outcome | ok | ok | 5/5 | equal |
| decoded rows | 0 | 0 | 5/5 | equal |
| collections | 5 to 26 | 8 to 26 | 5/5 | varies by run |

### Segments=5500 trigrams=10000 oldest=1 pass=1 segment=5502

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated | 406,426,072 B | 406,426,072 B | 0% | 406,426,072 to 406,426,072 | 406,186,072 to 406,426,072 | 5/5 | same |
| allocated | 0.379 GiB | 0.379 GiB | 0% | 0.379 to 0.379 | 0.378 to 0.379 | 5/5 | same |
| apply | 1,497 ms | 1,471 ms | −1.7% | 1,289 to 2,571 | 1,359 to 2,093 | 5/5 | same |
| transaction | 1,749 ms | 1,688 ms | −3.5% | 1,521 to 2,852 | 1,581 to 2,361 | 5/5 | same |
| collecting | 41 ms | 76 ms | +85% | 24 to 218 | 42 to 106 | 5/5 | no clear change |
| heap before | 12 MiB | 12 MiB | 0% | 12 to 12 | 12 to 12 | 5/5 | same |
| largest heap after collection | 85 MiB | 106 MiB | +25% | 45 to 104 | 84 to 115 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| outcome | ok | ok | 5/5 | equal |
| decoded rows | 0 | 0 | 5/5 | equal |
| collections | 5 to 30 | 10 to 15 | 5/5 | varies by run |

### Segments=5500 trigrams=10000 oldest=1 pass=2 segment=5503

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated | 406,505,088 B | 406,505,088 B | 0% | 406,505,088 to 406,505,088 | 406,265,088 to 406,505,088 | 5/5 | same |
| allocated | 0.379 GiB | 0.379 GiB | 0% | 0.379 to 0.379 | 0.378 to 0.379 | 5/5 | same |
| apply | 1,474 ms | 1,553 ms | +5.4% | 1,190 to 2,021 | 1,283 to 1,798 | 5/5 | no clear change |
| transaction | 1,805 ms | 1,840 ms | +1.9% | 1,452 to 2,465 | 1,529 to 2,093 | 5/5 | same |
| collecting | 54 ms | 90 ms | +67% | 16 to 220 | 41 to 110 | 5/5 | no clear change |
| heap before | 12 MiB | 12 MiB | 0% | 12 to 12 | 12 to 12 | 5/5 | same |
| largest heap after collection | 83 MiB | 100 MiB | +20% | 51 to 107 | 87 to 104 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| outcome | ok | ok | 5/5 | equal |
| decoded rows | 0 | 0 | 5/5 | equal |
| collections | 5 to 29 | 12 to 30 | 5/5 | varies by run |

### Segments=5500 trigrams=10000 oldest=1 pass=3 segment=5504

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| allocated | 406,587,128 B | 406,587,336 B | 0% | 406,587,128 to 406,587,336 | 406,347,128 to 406,587,336 | 5/5 | same |
| allocated | 0.379 GiB | 0.379 GiB | 0% | 0.379 to 0.379 | 0.378 to 0.379 | 5/5 | same |
| apply | 1,773 ms | 1,569 ms | −12% | 1,300 to 2,770 | 1,289 to 2,240 | 5/5 | no clear change |
| transaction | 2,031 ms | 1,858 ms | −8.5% | 1,574 to 3,081 | 1,510 to 2,549 | 5/5 | no clear change |
| collecting | 112 ms | 80 ms | −29% | 20 to 186 | 58 to 190 | 5/5 | no clear change |
| heap before | 12 MiB | 12 MiB | 0% | 12 to 12 | 12 to 12 | 5/5 | same |
| largest heap after collection | 60 MiB | 83 MiB | +38% | 43 to 76 | 65 to 114 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| outcome | ok | ok | 5/5 | equal |
| decoded rows | 0 | 0 | 5/5 | equal |
| collections | 5 to 25 | 13 to 24 | 5/5 | varies by run |

### Segments=5500 trigrams=10000 oldest=1 after

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| body | 133,459,964 B | 133,459,964 B | 0% | 133,459,964 to 133,459,964 | 133,459,964 to 133,459,964 | 5/5 | same |
| body | 127.3 MiB | 127.3 MiB | 0% | 127.3 to 127.3 | 127.3 to 127.3 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rows | 10,000 | 10,000 | 5/5 | equal |
| sha256 | a57fc82a3d8d13ee0faa60ab0f7cb13e329e51897d64cfad5592b6afef92cf4a | a57fc82a3d8d13ee0faa60ab0f7cb13e329e51897d64cfad5592b6afef92cf4a | 5/5 | equal |
