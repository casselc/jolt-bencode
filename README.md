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

This package currently consumes the sibling `../jolt-bytes` incubation checkout
and the local proposal-Jolt fork.

```bash
bin/test-jvm
bin/jnc -M:test
bin/jnc -A:hegel -m hegel.install
bin/jnc -M:hegel
```

The package is not yet published. Its next gates are an exhaustive bounded
oracle, an Ansatz proof/oracle manifest, Hegel message-and-chunking properties,
and integration with the external nREPL transport.

