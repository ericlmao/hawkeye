# Commands on a mocked server

[Back to the index](README.md)

Before is `28f74bb3` and after is `dc6c06ec`. Dataset `final-commands`.

Each value is the median of 25 runs in one JVM. The result is faster or slower only when every JVM of one build is beyond every JVM of the other and the medians are at least 5% apart.

| Work | Before | After | Change | Range before | Range after | Runs | Result |
|---|---:|---:|---:|---:|---:|---:|---|
| tp to a loaded block, to the reply | 1.626 ms | 1.644 ms | +1.1% | 1.506 to 2.050 | 1.529 to 2.202 | 7/7 | same |
| tp to a loaded block, on the main thread | 1.072 ms | 1.067 ms | −0.5% | 1.010 to 1.432 | 1.034 to 1.502 | 7/7 | same |
| tp to an unknown world, to the reply | 0.789 ms | 0.806 ms | +2.3% | 0.740 to 0.999 | 0.747 to 1.079 | 7/7 | same |
| tp to an unknown world, on the main thread | 0.769 ms | 0.783 ms | +1.8% | 0.712 to 0.973 | 0.731 to 1.055 | 7/7 | same |
| inspect, on, to the reply | 0.440 ms | 0.493 ms | +12% | 0.385 to 0.460 | 0.416 to 0.615 | 7/7 | no clear change |
| inspect, on, on the main thread | 0.414 ms | 0.471 ms | +14% | 0.358 to 0.428 | 0.393 to 0.579 | 7/7 | no clear change |
| inspect, off, to the reply | 0.335 ms | 0.409 ms | +22% | 0.303 to 0.350 | 0.313 to 0.456 | 7/7 | no clear change |
| inspect, off, on the main thread | 0.316 ms | 0.392 ms | +24% | 0.289 to 0.331 | 0.297 to 0.434 | 7/7 | no clear change |
| inspector click on the busiest block, to the reply | 15.41 ms | 13.86 ms | −10% | 12.76 to 16.84 | 12.08 to 17.17 | 7/7 | no clear change |
| inspector click on the busiest block, on the main thread | 0.268 ms | 0.272 ms | +1.5% | 0.259 to 0.291 | 0.252 to 0.279 | 7/7 | same |
| page 2 of that block, to the reply | 11.23 ms | 11.18 ms | −0.5% | 10.25 to 11.75 | 10.62 to 12.77 | 7/7 | same |
| page 2 of that block, on the main thread | 0.744 ms | 0.762 ms | +2.4% | 0.683 to 0.762 | 0.646 to 0.852 | 7/7 | same |
| inspector click on a container, to the reply | 2.842 ms | 2.744 ms | −3.5% | 2.456 to 3.364 | 2.391 to 3.709 | 7/7 | same |
| inspector click on a container, on the main thread | 0.179 ms | 0.180 ms | +0.1% | 0.148 to 0.233 | 0.135 to 0.217 | 7/7 | same |
| inspector click on an untouched block, to the reply | 0.777 ms | 0.794 ms | +2.3% | 0.758 to 0.839 | 0.758 to 0.817 | 7/7 | same |
| inspector click on an untouched block, on the main thread | 0.0820 ms | 0.0845 ms | +3.0% | 0.0748 to 0.0877 | 0.0814 to 0.0892 | 7/7 | same |
| network, 50 servers, to the reply | 2.777 ms | 2.585 ms | −6.9% | 2.474 to 3.457 | 2.480 to 2.825 | 7/7 | no clear change |
| network, 50 servers, on the main thread | 0.316 ms | 0.294 ms | −6.8% | 0.251 to 0.357 | 0.230 to 0.344 | 7/7 | no clear change |
| settings on SQLite, to the reply | 0.339 ms | 0.329 ms | −2.9% | 0.217 to 0.369 | 0.216 to 0.346 | 7/7 | same |
| settings on SQLite, on the main thread | 0.332 ms | 0.324 ms | −2.3% | 0.215 to 0.358 | 0.213 to 0.343 | 7/7 | same |
| dev status, nothing running, to the reply | 0.367 ms | 0.348 ms | −5.1% | 0.279 to 0.381 | 0.274 to 0.378 | 7/7 | no clear change |
| dev status, nothing running, on the main thread | 0.215 ms | 0.209 ms | −3.0% | 0.154 to 0.232 | 0.143 to 0.230 | 7/7 | same |
| dev cancel, nothing running, to the reply | 0.266 ms | 0.272 ms | +2.3% | 0.258 to 0.343 | 0.253 to 0.337 | 7/7 | same |
| dev cancel, nothing running, on the main thread | 0.133 ms | 0.142 ms | +6.7% | 0.130 to 0.196 | 0.128 to 0.191 | 7/7 | no clear change |
| import status, nothing running, to the reply | 0.297 ms | 0.308 ms | +3.7% | 0.288 to 0.390 | 0.286 to 0.420 | 7/7 | same |
| import status, nothing running, on the main thread | 0.171 ms | 0.174 ms | +1.8% | 0.166 to 0.242 | 0.161 to 0.263 | 7/7 | same |
| import cancel, nothing running, to the reply | 0.286 ms | 0.320 ms | +12% | 0.280 to 0.379 | 0.277 to 0.381 | 7/7 | no clear change |
| import cancel, nothing running, on the main thread | 0.162 ms | 0.181 ms | +12% | 0.155 to 0.228 | 0.154 to 0.238 | 7/7 | no clear change |
| cancel without a preview, to the reply | 0.135 ms | 0.134 ms | −0.7% | 0.130 to 0.184 | 0.118 to 0.192 | 7/7 | same |
| cancel without a preview, on the main thread | 0.131 ms | 0.132 ms | +0.8% | 0.126 to 0.180 | 0.116 to 0.189 | 7/7 | same |
| apply without a preview, to the reply | 0.234 ms | 0.266 ms | +14% | 0.225 to 0.254 | 0.233 to 0.333 | 7/7 | no clear change |
| apply without a preview, on the main thread | 0.111 ms | 0.133 ms | +20% | 0.106 to 0.128 | 0.111 to 0.184 | 7/7 | no clear change |
| undo without a rollback, to the reply | 0.347 ms | 0.444 ms | +28% | 0.339 to 0.378 | 0.342 to 0.492 | 7/7 | no clear change |
| undo without a rollback, on the main thread | 0.225 ms | 0.292 ms | +30% | 0.210 to 0.247 | 0.213 to 0.346 | 7/7 | no clear change |
| confirm without a rollback, to the reply | 0.106 ms | 0.150 ms | +41% | 0.104 to 0.120 | 0.103 to 0.173 | 7/7 | no clear change |
| confirm without a rollback, on the main thread | 0.104 ms | 0.146 ms | +40% | 0.102 to 0.118 | 0.101 to 0.169 | 7/7 | no clear change |
| rollback of every world, asks first, to the reply | 0.484 ms | 0.470 ms | −2.9% | 0.377 to 0.558 | 0.352 to 0.546 | 7/7 | same |
| rollback of every world, asks first, on the main thread | 0.479 ms | 0.467 ms | −2.6% | 0.373 to 0.553 | 0.349 to 0.541 | 7/7 | same |
| confirm of every world, nothing to undo, to the reply | 1.073 ms | 1.179 ms | +9.9% | 1.011 to 1.192 | 1.099 to 1.330 | 7/7 | no clear change |
| confirm of every world, nothing to undo, on the main thread | 0.182 ms | 0.174 ms | −4.4% | 0.142 to 0.240 | 0.153 to 0.185 | 7/7 | same |
| errors, 50 waiting, to the reply | 9.805 ms | 10.18 ms | +3.8% | 9.443 to 11.38 | 8.676 to 13.35 | 7/7 | same |
| errors, 50 waiting, on the main thread | 0.398 ms | 0.375 ms | −5.9% | 0.329 to 0.422 | 0.328 to 0.405 | 7/7 | no clear change |
| errors reviewed, 50 waiting, to the reply | 2.964 ms | 3.189 ms | +7.6% | 2.900 to 3.430 | 2.832 to 3.324 | 7/7 | no clear change |
| errors reviewed, 50 waiting, on the main thread | 0.366 ms | 0.360 ms | −1.6% | 0.341 to 0.421 | 0.352 to 0.396 | 7/7 | same |
| errors, none waiting, to the reply | 0.291 ms | 0.265 ms | −8.9% | 0.257 to 0.308 | 0.252 to 0.297 | 7/7 | no clear change |
| errors, none waiting, on the main thread | 0.148 ms | 0.122 ms | −18% | 0.119 to 0.157 | 0.114 to 0.157 | 7/7 | no clear change |
| give the item of an event, to the reply | 1.702 ms | 1.638 ms | −3.8% | 1.597 to 2.043 | 1.465 to 2.095 | 7/7 | same |
| give the item of an event, on the main thread | 0.359 ms | 0.344 ms | −4.3% | 0.304 to 0.486 | 0.269 to 0.450 | 7/7 | same |
| give of an id that is no event, to the reply | 0.842 ms | 0.863 ms | +2.5% | 0.805 to 0.932 | 0.715 to 1.500 | 7/7 | same |
| give of an id that is no event, on the main thread | 0.248 ms | 0.271 ms | +8.9% | 0.224 to 0.310 | 0.218 to 0.479 | 7/7 | no clear change |
| reload, to the reply | 15.35 ms | 22.86 ms | +49% | 14.45 to 18.43 | 18.43 to 26.70 | 7/7 | slower |
| reload, on the main thread | 15.34 ms | **0.324 ms** | −98% | 14.44 to 18.43 | 0.311 to 0.392 | 7/7 | faster |
| reload of an invalid file, to the reply | 10.53 ms | 14.60 ms | +39% | 9.702 to 14.35 | 9.300 to 19.85 | 7/7 | no clear change |
| reload of an invalid file, on the main thread | 10.52 ms | **0.324 ms** | −97% | 9.693 to 14.34 | 0.269 to 0.339 | 7/7 | faster |
| reload, the disk hangs for 100 ms, to the reply | 109.1 ms | 109.0 ms | −0.1% | 108.6 to 109.9 | 108.7 to 109.6 | 7/7 | same |
| reload, the disk hangs for 100 ms, on the main thread | 109.0 ms | **0.283 ms** | −99.7% | 108.6 to 109.9 | 0.261 to 0.315 | 7/7 | faster |
