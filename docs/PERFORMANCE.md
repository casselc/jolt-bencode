# Bounded performance baseline

This is an incubation baseline for detecting gross regressions. It is not a
comparative language benchmark, a throughput promise, or evidence about socket
and middleware performance.

The benchmark encodes a representative five-entry nREPL `eval` message to a
98-byte frame, decodes that frame from a fresh Window, and decodes 64
concatenated frames by advancing one Cursor through a shared Window. Each
runtime receives its own warmup in the same source program. The checksum keeps
the results observable.

On 2026-07-25, the checked commands were:

```bash
clojure -Srepro -M:jvm-bench

JOLT_CACHE_DIR=/tmp/jolt-bencode-bench-cache \
JOLT_AOT_CACHE=0 \
CHEZ=/home/chuck/.local/chez-10.4.1/bin/scheme \
bin/jnc -M:bench
```

The single bounded observations were:

| Runtime | Operation | Operations | ns/op | ops/s |
| --- | --- | ---: | ---: | ---: |
| JVM Clojure 1.12.2 | encode | 20,000 | 40,539 | 24,667 |
| JVM Clojure 1.12.2 | decode, fresh Window | 20,000 | 22,084 | 45,279 |
| JVM Clojure 1.12.2 | decode, concatenated Cursor | 64,000 | 22,192 | 45,060 |
| Jolt, Chez 10.4.1 | encode | 20,000 | 246,119 | 4,063 |
| Jolt, Chez 10.4.1 | decode, fresh Window | 20,000 | 991,008 | 1,009 |
| Jolt, Chez 10.4.1 | decode, concatenated Cursor | 64,000 | 948,269 | 1,054 |

Checksums were stable at `1,960,000`, `2,060,000`, and `320,000`
respectively. The Cursor case avoids rebuilding a Window between concatenated
messages, but it does not yet make decoding allocation-free: decoded Clojure
values and parser result maps are still allocated.

The JVM and Jolt numbers are not directly comparable. They use different
compilers, runtime warmup behavior, and process environments, and this is a
single non-isolated sample. Future changes should compare a runtime with itself
under the same command, toolchain, and host. A sustained regression should be
confirmed with repeated samples before it becomes a gate.
