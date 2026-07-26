# Ansatz bencode framing oracle

This JVM-only development spike proves the pure natural-number geometry and
commit transition for one length-prefixed bencode byte string. It is not a
runtime dependency and does not attempt to encode the recursive bencode
grammar in CIC.

Run with Java 21 or newer:

```bash
clojure -Srepro -P
clojure -Srepro -J-Xmx4g -M:generate
clojure -Srepro -J-Xmx4g -M:verify
```

The spike strictly replays the pinned Ansatz bundled environment through the
Java kernel, installs three definitions and four theorems, rejects forbidden
dependencies in their complete transitive closure, closes optional optimizer
and code-generation seams, and differentially compares plain arithmetic,
Ansatz-generated JVM functions, and kernel reduction.

The proof parameterizes the decimal digit count. The bounded validation ties
payload lengths `0..16` to their canonical one- or two-digit header, and the
runtime oracle independently checks the actual decimal scanner. This avoids
pretending that a two-case bounded digit function is a correct unbounded
decimal implementation.
