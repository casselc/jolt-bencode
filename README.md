# jolt-bencode

`jolt.bencode` is an incubating, byte-native bencode codec for the nREPL value
profile. It depends on `jolt.bytes`, accepts an immutable Cursor, and reports
success, incomplete input, and malformed input separately.

```clojure
(require '[jolt.bencode :as bencode]
         '[jolt.bytes :as bytes])

(def cursor
  (bytes/cursor
   (bytes/window
    (bencode/encode {"op" "describe" "id" "1"}))))

(bencode/decode cursor)
;; {:status :ok
;;  :value {"id" "1", "op" "describe"}
;;  :cursor next}
```

Incomplete and invalid input return the identical original Cursor:

```clojure
{:status :need-more
 :cursor original}

{:status :invalid
 :reason :noncanonical-integer
 :offset 0
 :cursor original}
```

The first slice intentionally implements the nREPL text profile rather than a
universal binary-bencode object model:

- byte strings are strict UTF-8 Clojure strings;
- dictionary keys are strings, keywords, or symbols encoded and ordered by
  their UTF-8 octets;
- integers are signed 64-bit values;
- vectors and lists encode as bencode lists;
- `nil` retains nREPL's historical normalization to an empty string; and
- unsupported values fail instead of being silently stringified.

The parser rejects noncanonical integers and lengths, invalid UTF-8, unordered
or duplicate dictionary keys, numeric overflow, and configured resource-limit
violations. A successful decode commits once at the exact frame boundary;
incomplete and malformed input consume nothing.

## Development

This package pins the public `casselc/jolt-bytes` incubation branch at
`c34b4d2275240a1efc7630f94cf97880cb905cc9` and targets the rebased
`casselc/jolt` proposal fork at
`46e1f74fc14f29283586900ef4b98c45375c0500` (upstream v0.5.7 plus the
proposal stack).

```bash
bin/test-jvm
bin/jnc -M:test
bin/jnc -A:hegel -m hegel.install
bin/jnc -M:hegel
bin/verify-models
bin/verify-ansatz
clojure -Srepro -M:jvm-bench
bin/jnc -M:bench
```

No stable release or tag has been cut; the current public Git coordinate is
pinned by commit. The bounded model, exhaustive runtime oracle, and Hegel
message-and-chunking properties are described in
`docs/PROOFS-AND-ORACLES.md`. The pure framing/commit geometry also has a
kernel-checked Ansatz artifact. `docs/PERFORMANCE.md` records the first bounded
performance baseline. `docs/PLATFORM-COVERAGE.md` records the hosted JVM,
Linux, macOS, and native Windows evidence matrix, including the complete
Windows ARM64 Hegel gate.

The external `nrepl` branch `codex/byte-native-bencode` is the first consumer.
Its client transport retains Cursors across reads and copies only an unread
partial frame when another socket chunk arrives. Jolt core's built-in nREPL
server still owns a legacy Latin-1 carrier boundary; replacing that boundary
must wait until this package has a stable, independently consumable coordinate
or stdlib placement.
