# Planning and applying rollbacks

[Back to the index](README.md)

Before is `28f74bb3` and after is `dc6c06ec`. Dataset `unit-dc6c06ec`.

Each run is one execution on the mocked server of the unit tests.

The first run of the build before was made on the day before the others, before the host was restarted. It has the longest tick of the last row, 448.8 ms, and the other two have 130.3 and 126.5 ms. Every run is counted.

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| plan a rollback of one place with 2,000 container events and a minecart | 246 ms | **75 ms** | −70% | 195 to 425 | 64 to 147 | 3/3 | faster |
| plan a rollback of one place with 2,000 container events and a minecart, again in the same JVM | 57 ms | **8 ms** | −86% | 38 to 57 | 7 to 8 | 3/3 | faster |
| plan a rollback of one place with 5,000 container events and a minecart | 296 ms | **16 ms** | −95% | 198 to 348 | 15 to 19 | 3/3 | faster |
| plan a rollback of one place with 10,000 container events and a minecart | 600 ms | **34 ms** | −94% | 465 to 650 | 32 to 46 | 3/3 | faster |
| plan a rollback of one place with 20,000 container events and a minecart | 2,082 ms | **61 ms** | −97% | 1,999 to 2,769 | 49 to 99 | 3/3 | faster |
| longest tick of a rollback with 1,000 events beside 0 broken container(s) | 18.97 ms | 17.75 ms | −6.5% | 18.91 to 28.54 | 17.20 to 19.12 | 3/3 | no clear change |
| longest tick of a rollback with 1,000 events beside 1 broken container(s) | 58.52 ms | 44.07 ms | −25% | 47.32 to 78.97 | 34.76 to 48.73 | 3/3 | no clear change |
| longest tick of a rollback with 5,000 events beside 0 broken container(s) | 33.00 ms | **12.00 ms** | −64% | 29.75 to 44.16 | 11.88 to 12.23 | 3/3 | faster |
| longest tick of a rollback with 5,000 events beside 1 broken container(s) | 65.55 ms | **23.48 ms** | −64% | 47.01 to 68.67 | 16.66 to 24.64 | 3/3 | faster |
| longest tick of a rollback with 20,000 events beside 0 broken container(s) | 54.12 ms | **20.02 ms** | −63% | 53.08 to 55.34 | 17.43 to 24.60 | 3/3 | faster |
| longest tick of a rollback with 20,000 events beside 1 broken container(s) | 130.3 ms | **16.62 ms** | −87% | 126.5 to 448.8 | 15.86 to 30.32 | 3/3 | faster |

| Checked | Before | After | Runs | Result |
|---|---|---|---:|---|
| plan a rollback of one place with 2,000 container events and a minecart, outcome | 3 changes | 3 changes | 3/3 | equal |
| plan a rollback of one place with 2,000 container events and a minecart, again in the same JVM, outcome | 3 changes | 3 changes | 3/3 | equal |
| plan a rollback of one place with 5,000 container events and a minecart, outcome | 3 changes | 3 changes | 3/3 | equal |
| plan a rollback of one place with 10,000 container events and a minecart, outcome | 3 changes | 3 changes | 3/3 | equal |
| plan a rollback of one place with 20,000 container events and a minecart, outcome | 3 changes | 3 changes | 3/3 | equal |
| longest tick of a rollback with 1,000 events beside 0 broken container(s), outcome | mode=ROLLBACK, events=1500, blocks=0, items=1, entities=0 | mode=ROLLBACK, events=1500, blocks=0, items=1, entities=0 | 3/3 | equal |
| longest tick of a rollback with 1,000 events beside 1 broken container(s), outcome | mode=ROLLBACK, events=1502, blocks=1, items=1, entities=0 | mode=ROLLBACK, events=1502, blocks=1, items=1, entities=0 | 3/3 | equal |
| longest tick of a rollback with 5,000 events beside 0 broken container(s), outcome | mode=ROLLBACK, events=5896, blocks=0, items=1, entities=0 | mode=ROLLBACK, events=5896, blocks=0, items=1, entities=0 | 3/3 | equal |
| longest tick of a rollback with 5,000 events beside 1 broken container(s), outcome | mode=ROLLBACK, events=5898, blocks=1, items=1, entities=0 | mode=ROLLBACK, events=5898, blocks=1, items=1, entities=0 | 3/3 | equal |
| longest tick of a rollback with 20,000 events beside 0 broken container(s), outcome | mode=ROLLBACK, events=20896, blocks=0, items=1, entities=0 | mode=ROLLBACK, events=20896, blocks=0, items=1, entities=0 | 3/3 | equal |
| longest tick of a rollback with 20,000 events beside 1 broken container(s), outcome | mode=ROLLBACK, events=20898, blocks=1, items=1, entities=0 | mode=ROLLBACK, events=20898, blocks=1, items=1, entities=0 | 3/3 | equal |
