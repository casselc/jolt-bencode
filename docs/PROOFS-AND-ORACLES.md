# Proof and oracle evidence

This package uses several independent layers of evidence. None is described as
a proof of the entire codec or of its host runtime.

## Source contract

The source anchors are:

- `parse-string` in `src/jolt/bencode.clj`, which recognizes the canonical
  decimal length, includes the colon in the header, and accepts only when the
  entire payload is available;
- `parse-list` and `parse-dictionary`, which compose successful child
  boundaries without publishing intermediate cursors; and
- `decode`, which constructs a new Cursor only for `:ok` and returns the
  identical input Cursor for both `:need-more` and `:invalid`.

The first formal slice deliberately covers the byte-string framing seam rather
than claiming that a small arithmetic model proves the recursive grammar.

## Bounded framing model

For payload lengths `0..16`, the model derives the canonical decimal digit
count, adds one byte for the colon, and defines:

```text
required = digit-count + 1 + payload-length
complete = available >= required
commit   = complete ? start + required : start
```

The available suffix is constrained to fit inside the Cursor's Window.
`proofs/models/byte-string-frame-corrected.smt2` asks Z3 for any status
disagreement, incomplete-input consumption, incorrect successful boundary, or
commit beyond the Window. The query is UNSAT. Its Chiasmus/Z3 unsat core is:

```text
available_is_window_suffix
specification_status
implementation_status
implementation_commit
violation_definition
violation_query
```

This is a bounded counterexample result, not an unbounded proof and not a proof
that the source implements the equations.

Two one-fault controls remain SAT:

- `byte-string-frame-failure-consumes-buggy.smt2` advances across available
  input on failure. A witness is the one-byte prefix of `0:`: payload length
  `0`, available `1`, required `2`, start `0`, committed `1`.
- `byte-string-frame-header-omission-buggy.smt2` omits the colon from the
  required size. One witness has payload length `10`, available `12`, and
  correct required size `13`.

`byte-string-frame-nonvacuity.smt2` is SAT while requiring both an exact-tail
complete frame and a nonempty incomplete prefix.

Run the standalone models with:

```bash
bin/verify-models
```

The same four constraint sets were linted and checked through Chiasmus. The
checked verdicts are corrected UNSAT, both buggy controls SAT, and non-vacuity
SAT.

## Exhaustive runtime oracle

`test/jolt/bencode_oracle_test.clj` contains a small model encoder independent
of `jolt.bencode/encode`. It exhausts:

- 162 bounded ASCII values made from signed integers, strings, lists, and
  dictionaries;
- every proper prefix of each canonical frame; and
- all 26,244 ordered pairs of those values.

The runtime must match the model bytes, round-trip every value, classify every
proper prefix as `:need-more` without changing Cursor identity, and stop at
both exact boundaries of every concatenated pair. Generated leading-zero
integer and string-length families are rejected. JVM and Jolt currently each
pass 109,209 assertions.

## Hegel

`test/hegel/jolt/bencode/hegel_runner.clj` generates bounded nested nREPL-shaped
maps, lists, UTF-8 text, and signed integers. It checks 500 cases each for:

- encode/decode value and exact-boundary round trips;
- arbitrary nonempty chunkings, with every proper accumulated prefix remaining
  incomplete and failure-atomic; and
- two concatenated frames with exact first and second boundaries.

The deliberately buggy incomplete-input-consumes control fails, reproduces,
and shrinks non-flakily to `{:length 0 :cut 1}`. That is independently the same
minimal shape found by the SAT framing control.

## Ansatz boundary

`spikes/ansatz-framing-oracle` checks the constructive framing equation and
commit transition, which compose with the existing checked `jolt.bytes` Cursor
advance/containment/commit theorems. Ansatz is an oracle and proof source, not a
runtime dependency.

The spike pins Ansatz `0.2.75`, its source commit, Maven JAR digest, bundled
environment digest, and Clojure `1.12.2`. It:

- strictly replays all 2,997 bundled declarations through the Java kernel,
  including explicit validation of all four Quot declarations;
- installs and kernel-checks three definitions and four theorems;
- audits the complete 45-constant transitive dependency closure, rejecting
  axioms/foreign declarations, opaque declarations, Quot, missing bodies, and
  partial or unsafe definitions;
- verifies that optional optimizer and code-generation seams remain empty; and
- compares plain arithmetic, Ansatz-generated JVM functions, and kernel
  reduction across 9,537 bounded rows.

The checked definitions are header size, frame size, and success/failure commit.
The theorems establish addition association, exact successful commit,
failure-atomic commit, and successful containment from a constructive tail
witness. The proof parameterizes the decimal digit count; the bounded oracle
ties payload lengths `0..16` to canonical one- or two-digit counts. It does not
misrepresent that bounded function as an unbounded decimal theorem.

The generated artifacts are:

- `spikes/ansatz-framing-oracle/provenance.edn`; and
- `spikes/ansatz-framing-oracle/resources/framing-proof-closure-v1.edn`.

Recheck them with:

```bash
bin/verify-ansatz
```

The larger recursive grammar remains a differential and property-testing
obligation. A later Ansatz slice may model list/dictionary composition, but
only if the additional theorem is clearer than the runtime oracle and does not
blur the extraction boundary.

## Not claimed

The evidence does not establish:

- Ansatz elaborator or code-generator soundness;
- JVM, Jolt, Chez, or native-memory correctness;
- arbitrary binary byte-string semantics (this profile requires UTF-8 text);
- unbounded recursion, allocation, or denial-of-service safety;
- transport scheduling, socket delivery, or nREPL request semantics; or
- correctness of code outside the named source anchors.
