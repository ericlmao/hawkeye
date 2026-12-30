# Searching items by text


[Back to the index](README.md)

- [Item text index](#item-text-index)
- [Item searches](#item-searches)

## Item text index

Benchmark `item-text`. The load average before the runs was 2.53 to 8.95. A whole run took 239 seconds before and 228 after.

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| events | 2,000,000 | 2,000,000 | 5/5 | equal |

### Storage

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| segment body | 24,944,022 B | 24,944,022 B | 0% | 24,944,022 to 24,944,022 | 24,944,022 to 24,944,022 | 5/5 | same |
| text body | 5,061 B | 5,061 B | 0% | 5,061 to 5,061 | 5,061 to 5,061 | 5/5 | same |
| text page | 53,248 B | 53,248 B | 0% | 53,248 to 53,248 | 53,248 to 53,248 | 5/5 | same |
| file page | 52,912,128 B | 52,912,128 B | 0% | 52,912,128 to 52,912,128 | 52,912,128 to 52,912,128 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| segments | 8 | 8 | 5/5 | equal |
| archived events | 1,900,000 | 1,900,000 | 5/5 | equal |
| hot events | 100,000 | 100,000 | 5/5 | equal |
| text rows | 1,215 | 1,215 | 5/5 | equal |
| text largest row | 17 | 17 | 5/5 | equal |

### Indexed

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| rare name, page | 259.6 ms | 353.1 ms | +36% | 225.2 to 370.3 | 206.6 to 400.6 | 5/5 | no clear change |
| rare name, open | 398.5 ms | 617.8 ms | +55% | 383.1 to 613.7 | 365.5 to 800.2 | 5/5 | no clear change |
| rare name, exact count | 229.0 ms | 231.4 ms | +1.1% | 169.0 to 236.2 | 173.7 to 280.2 | 5/5 | same |
| gradient name, page | 362.3 ms | 318.2 ms | −12% | 269.6 to 419.1 | 264.2 to 648.5 | 5/5 | no clear change |
| gradient name, open | 573.0 ms | 542.2 ms | −5.4% | 484.4 to 647.5 | 467.4 to 1,127 | 5/5 | no clear change |
| gradient name, exact count | 235.5 ms | 304.6 ms | +29% | 224.2 to 274.6 | 234.2 to 426.2 | 5/5 | no clear change |
| lore in a shulker box, page | 212.5 ms | 203.2 ms | −4.4% | 166.2 to 233.2 | 175.0 to 290.9 | 5/5 | same |
| lore in a shulker box, open | 409.4 ms | 348.6 ms | −15% | 312.6 to 456.0 | 316.4 to 667.2 | 5/5 | no clear change |
| lore in a shulker box, exact count | 151.6 ms | 181.2 ms | +20% | 143.1 to 182.2 | 147.3 to 346.5 | 5/5 | no clear change |
| absent name, page | 164.5 ms | 183.2 ms | +11% | 152.8 to 243.1 | 160.7 to 204.4 | 5/5 | no clear change |
| absent name, open | 369.2 ms | 335.5 ms | −9.1% | 259.4 to 378.4 | 293.0 to 390.4 | 5/5 | no clear change |
| absent name, exact count | 150.5 ms | 165.7 ms | +10% | 112.9 to 174.8 | 130.8 to 192.9 | 5/5 | no clear change |
| common name, page | 1.950 ms | 1.010 ms | −48% | 1.720 to 4.370 | 0.640 to 1.990 | 5/5 | no clear change |
| common name, open | 729.6 ms | 870.5 ms | +19% | 672.5 to 920.8 | 678.5 to 1,285 | 5/5 | no clear change |
| common name, exact count | 1,489 ms | 1,613 ms | +8.3% | 1,370 to 1,693 | 1,354 to 2,222 | 5/5 | no clear change |
| mid name, page | 64.90 ms | 72.60 ms | +12% | 60.93 to 92.49 | 65.25 to 196.8 | 5/5 | no clear change |
| mid name, open | 767.0 ms | 952.7 ms | +24% | 728.2 to 914.6 | 811.2 to 1,620 | 5/5 | no clear change |
| mid name, exact count | 1,578 ms | 1,606 ms | +1.8% | 1,329 to 1,848 | 1,359 to 2,244 | 5/5 | same |
| word in many names, page | 1.840 ms | **0.810 ms** | −56% | 1.700 to 2.030 | 0.600 to 1.630 | 5/5 | faster |
| word in many names, open | 781.5 ms | 781.6 ms | 0% | 672.8 to 1,062 | 690.2 to 1,335 | 5/5 | same |
| word in many names, exact count | 1,699 ms | 1,444 ms | −15% | 1,386 to 1,878 | 1,350 to 2,386 | 5/5 | no clear change |
| lore of one player, page | 10.83 ms | 9.010 ms | −17% | 7.380 to 16.13 | 8.120 to 16.09 | 5/5 | no clear change |
| lore of one player, open | 874.4 ms | 801.3 ms | −8.4% | 676.1 to 917.8 | 685.8 to 1,032 | 5/5 | no clear change |
| lore of one player, exact count | 1,585 ms | 1,625 ms | +2.5% | 1,340 to 1,820 | 1,346 to 2,320 | 5/5 | same |
| name and lore, page | 10.32 ms | 11.12 ms | +7.8% | 8.680 to 14.73 | 10.25 to 15.52 | 5/5 | no clear change |
| name and lore, open | 833.5 ms | 926.1 ms | +11% | 684.1 to 890.9 | 690.9 to 1,107 | 5/5 | no clear change |
| name and lore, exact count | 1,715 ms | 1,796 ms | +4.7% | 1,340 to 1,937 | 1,344 to 1,876 | 5/5 | same |
| short needle (not indexed), page | 1,748 ms | 1,814 ms | +3.8% | 1,503 to 1,975 | 1,366 to 2,044 | 5/5 | same |
| short needle (not indexed), open | 2,703 ms | 2,631 ms | −2.7% | 2,395 to 2,985 | 2,036 to 3,354 | 5/5 | same |
| short needle (not indexed), exact count | 1,646 ms | 1,664 ms | +1.1% | 1,385 to 1,807 | 1,358 to 2,162 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rare name, page events | 4 | 4 | 5/5 | equal |
| rare name, page segments read | 3 | 3 | 5/5 | equal |
| rare name, count | 4 | 4 | 5/5 | equal |
| rare name, count segments read | 3 | 3 | 5/5 | equal |
| rare name, text index | True | True | 5/5 | equal |
| gradient name, page events | 5 | 5 | 5/5 | equal |
| gradient name, page segments read | 5 | 5 | 5/5 | equal |
| gradient name, count | 5 | 5 | 5/5 | equal |
| gradient name, count segments read | 5 | 5 | 5/5 | equal |
| gradient name, text index | True | True | 5/5 | equal |
| lore in a shulker box, page events | 1 | 1 | 5/5 | equal |
| lore in a shulker box, page segments read | 1 | 1 | 5/5 | equal |
| lore in a shulker box, count | 1 | 1 | 5/5 | equal |
| lore in a shulker box, count segments read | 1 | 1 | 5/5 | equal |
| lore in a shulker box, text index | True | True | 5/5 | equal |
| absent name, page events | 0 | 0 | 5/5 | equal |
| absent name, page segments read | 0 | 0 | 5/5 | equal |
| absent name, count | 0 | 0 | 5/5 | equal |
| absent name, count segments read | 0 | 0 | 5/5 | equal |
| absent name, text index | True | True | 5/5 | equal |
| common name, page events | 10 | 10 | 5/5 | equal |
| common name, page segments read | 0 | 0 | 5/5 | equal |
| common name, count | 130,821 | 130,821 | 5/5 | equal |
| common name, count segments read | 8 | 8 | 5/5 | equal |
| common name, text index | True | True | 5/5 | equal |
| mid name, page events | 10 | 10 | 5/5 | equal |
| mid name, page segments read | 0 | 0 | 5/5 | equal |
| mid name, count | 467 | 467 | 5/5 | equal |
| mid name, count segments read | 8 | 8 | 5/5 | equal |
| mid name, text index | True | True | 5/5 | equal |
| word in many names, page events | 10 | 10 | 5/5 | equal |
| word in many names, page segments read | 0 | 0 | 5/5 | equal |
| word in many names, count | 394,560 | 394,560 | 5/5 | equal |
| word in many names, count segments read | 8 | 8 | 5/5 | equal |
| word in many names, text index | True | True | 5/5 | equal |
| lore of one player, page events | 10 | 10 | 5/5 | equal |
| lore of one player, page segments read | 0 | 0 | 5/5 | equal |
| lore of one player, count | 1,966 | 1,966 | 5/5 | equal |
| lore of one player, count segments read | 8 | 8 | 5/5 | equal |
| lore of one player, text index | True | True | 5/5 | equal |
| name and lore, page events | 10 | 10 | 5/5 | equal |
| name and lore, page segments read | 0 | 0 | 5/5 | equal |
| name and lore, count | 5,294 | 5,294 | 5/5 | equal |
| name and lore, count segments read | 8 | 8 | 5/5 | equal |
| name and lore, text index | True | True | 5/5 | equal |
| short needle (not indexed), page events | 0 | 0 | 5/5 | equal |
| short needle (not indexed), page segments read | 8 | 8 | 5/5 | equal |
| short needle (not indexed), count | 0 | 0 | 5/5 | equal |
| short needle (not indexed), count segments read | 8 | 8 | 5/5 | equal |
| short needle (not indexed), text index | True | True | 5/5 | equal |

### Without text index

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| rare name, page | 1,767 ms | 1,724 ms | −2.5% | 1,496 to 1,881 | 1,429 to 2,326 | 5/5 | same |
| rare name, open | 2,426 ms | 2,445 ms | +0.8% | 2,098 to 3,079 | 2,077 to 3,157 | 5/5 | same |
| rare name, exact count | 1,757 ms | 1,757 ms | 0% | 1,353 to 1,922 | 1,360 to 2,554 | 5/5 | same |
| gradient name, page | 1,586 ms | 1,881 ms | +19% | 1,398 to 1,857 | 1,429 to 2,130 | 5/5 | no clear change |
| gradient name, open | 2,352 ms | 2,693 ms | +14% | 2,109 to 2,700 | 2,056 to 3,053 | 5/5 | no clear change |
| gradient name, exact count | 1,551 ms | 1,630 ms | +5.1% | 1,361 to 2,010 | 1,343 to 2,174 | 5/5 | no clear change |
| lore in a shulker box, page | 1,842 ms | 1,766 ms | −4.1% | 1,421 to 2,255 | 1,579 to 2,008 | 5/5 | same |
| lore in a shulker box, open | 2,438 ms | 2,551 ms | +4.6% | 2,109 to 2,970 | 2,474 to 3,415 | 5/5 | same |
| lore in a shulker box, exact count | 1,721 ms | 1,696 ms | −1.5% | 1,478 to 1,987 | 1,540 to 2,092 | 5/5 | same |
| absent name, page | 1,747 ms | 1,677 ms | −4.0% | 1,345 to 2,256 | 1,567 to 2,551 | 5/5 | same |
| absent name, open | 2,599 ms | 2,609 ms | +0.4% | 2,069 to 3,350 | 2,333 to 3,259 | 5/5 | same |
| absent name, exact count | 1,688 ms | 1,787 ms | +5.9% | 1,346 to 2,373 | 1,596 to 1,980 | 5/5 | no clear change |
| common name, page | 2.490 ms | **0.940 ms** | −62% | 2.050 to 3.300 | 0.830 to 1.340 | 5/5 | faster |
| common name, open | 845.2 ms | 981.7 ms | +16% | 668.6 to 1,131 | 763.6 to 1,333 | 5/5 | no clear change |
| common name, exact count | 1,647 ms | 1,692 ms | +2.7% | 1,365 to 2,168 | 1,329 to 3,255 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| rare name, page events | 4 | 4 | 5/5 | equal |
| rare name, page segments read | 8 | 8 | 5/5 | equal |
| rare name, count | 4 | 4 | 5/5 | equal |
| rare name, count segments read | 8 | 8 | 5/5 | equal |
| rare name, text index | False | False | 5/5 | equal |
| gradient name, page events | 5 | 5 | 5/5 | equal |
| gradient name, page segments read | 8 | 8 | 5/5 | equal |
| gradient name, count | 5 | 5 | 5/5 | equal |
| gradient name, count segments read | 8 | 8 | 5/5 | equal |
| gradient name, text index | False | False | 5/5 | equal |
| lore in a shulker box, page events | 1 | 1 | 5/5 | equal |
| lore in a shulker box, page segments read | 8 | 8 | 5/5 | equal |
| lore in a shulker box, count | 1 | 1 | 5/5 | equal |
| lore in a shulker box, count segments read | 8 | 8 | 5/5 | equal |
| lore in a shulker box, text index | False | False | 5/5 | equal |
| absent name, page events | 0 | 0 | 5/5 | equal |
| absent name, page segments read | 8 | 8 | 5/5 | equal |
| absent name, count | 0 | 0 | 5/5 | equal |
| absent name, count segments read | 8 | 8 | 5/5 | equal |
| absent name, text index | False | False | 5/5 | equal |
| common name, page events | 10 | 10 | 5/5 | equal |
| common name, page segments read | 0 | 0 | 5/5 | equal |
| common name, count | 130,821 | 130,821 | 5/5 | equal |
| common name, count segments read | 8 | 8 | 5/5 | equal |
| common name, text index | False | False | 5/5 | equal |

### Text catch up

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| seconds | 3.030 s | 3.100 s | +2.3% | 2.390 to 4.510 | 2.500 to 4.030 | 5/5 | same |
| millis per segment | 378.8 ms | 387.5 ms | +2.3% | 298.8 to 563.8 | 312.5 to 503.8 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| segments | 8 | 8 | 5/5 | equal |

### Storage after catch up

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| segment body | 24,944,022 B | 24,944,022 B | 0% | 24,944,022 to 24,944,022 | 24,944,022 to 24,944,022 | 5/5 | same |
| text body | 5,061 B | 5,061 B | 0% | 5,061 to 5,061 | 5,061 to 5,061 | 5/5 | same |
| text page | 53,248 B | 53,248 B | 0% | 53,248 to 53,248 | 53,248 to 53,248 | 5/5 | same |
| file page | 52,912,128 B | 52,912,128 B | 0% | 52,912,128 to 52,912,128 | 52,912,128 to 52,912,128 | 5/5 | same |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| segments | 8 | 8 | 5/5 | equal |
| archived events | 1,900,000 | 1,900,000 | 5/5 | equal |
| hot events | 100,000 | 100,000 | 5/5 | equal |
| text rows | 1,215 | 1,215 | 5/5 | equal |
| text largest row | 17 | 17 | 5/5 | equal |

## Item searches

Benchmark `item-search`. The load average before the runs was 2.82 to 9.27. A whole run took 53 seconds before and 53 after.

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| common name: page of 10 | 3.829 ms | 1.717 ms | −55% | 2.684 to 4.541 | 1.660 to 3.427 | 5/5 | no clear change |
| common name: exact count | 1,576 ms | 1,723 ms | +9.3% | 1,395 to 2,173 | 1,547 to 2,157 | 5/5 | no clear change |
| mid name: page of 10 | 93.03 ms | 91.66 ms | −1.5% | 63.34 to 110.5 | 70.02 to 108.4 | 5/5 | same |
| mid name: exact count | 1,596 ms | 1,551 ms | −2.9% | 1,377 to 1,762 | 1,506 to 2,150 | 5/5 | same |
| word in many names: page of 10 | 2.200 ms | 0.868 ms | −61% | 1.997 to 3.033 | 0.828 to 4.543 | 5/5 | no clear change |
| word in many names: exact count | 1,636 ms | 1,746 ms | +6.7% | 1,397 to 2,213 | 1,472 to 2,240 | 5/5 | no clear change |
| name and lore: page of 10 | 13.98 ms | 11.07 ms | −21% | 8.939 to 15.04 | 10.97 to 16.96 | 5/5 | no clear change |
| name and lore: exact count | 1,646 ms | 1,596 ms | −3.1% | 1,361 to 1,748 | 1,432 to 2,120 | 5/5 | same |
| absent name: page of 10 | 164.7 ms | 185.6 ms | +13% | 155.7 to 234.1 | 167.1 to 271.9 | 5/5 | no clear change |
| absent name: exact count | 143.7 ms | 154.7 ms | +7.6% | 121.1 to 184.0 | 136.4 to 253.8 | 5/5 | no clear change |
| short needle (not indexed): page of 10 | 1,790 ms | 1,729 ms | −3.4% | 1,452 to 2,054 | 1,449 to 2,236 | 5/5 | same |
| short needle (not indexed): exact count | 1,461 ms | 1,601 ms | +9.6% | 1,383 to 1,895 | 1,391 to 1,836 | 5/5 | no clear change |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| common name: rows | page 10, exact count 130821 | page 10, exact count 130821 | 5/5 | equal |
| common name: page of 10 | result=40 | result=40 | 5/5 | equal |
| common name: exact count | result=392463 | result=392463 | 5/5 | equal |
| mid name: rows | page 10, exact count 467 | page 10, exact count 467 | 5/5 | equal |
| mid name: page of 10 | result=40 | result=40 | 5/5 | equal |
| mid name: exact count | result=1401 | result=1401 | 5/5 | equal |
| word in many names: rows | page 10, exact count 394560 | page 10, exact count 394560 | 5/5 | equal |
| word in many names: page of 10 | result=40 | result=40 | 5/5 | equal |
| word in many names: exact count | result=1183680 | result=1183680 | 5/5 | equal |
| name and lore: rows | page 10, exact count 5294 | page 10, exact count 5294 | 5/5 | equal |
| name and lore: page of 10 | result=40 | result=40 | 5/5 | equal |
| name and lore: exact count | result=15882 | result=15882 | 5/5 | equal |
| absent name: rows | page 0, exact count 0 | page 0, exact count 0 | 5/5 | equal |
| absent name: page of 10 | result=0 | result=0 | 5/5 | equal |
| absent name: exact count | result=0 | result=0 | 5/5 | equal |
| short needle (not indexed): rows | page 0, exact count 0 | page 0, exact count 0 | 5/5 | equal |
| short needle (not indexed): page of 10 | result=0 | result=0 | 5/5 | equal |
| short needle (not indexed): exact count | result=0 | result=0 | 5/5 | equal |
