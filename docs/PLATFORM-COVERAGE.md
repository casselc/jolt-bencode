# Platform coverage

The first hosted cross-platform evidence run is
[GitHub Actions run 30276173889](https://github.com/casselc/jolt-bencode/actions/runs/30276173889)
at `d211b9f6d66d373f821e4d3ca9502b9cfd95258f`. All seven jobs completed
successfully on 2026-07-27.

Every Jolt lane uses the proposal core fork at
`89fe46e8a826b60b69d264fab76c864881055830`, official Chez Scheme 10.4.1, and
the public `casselc/jolt-bytes` dependency pinned in `deps.edn`. Source-mode
Windows execution disables Jolt's AOT cache and invokes native Chez directly
through `host\chez\cli.ss`.

| Target | Runtime evidence | Property/proof evidence |
| --- | --- | --- |
| JVM, Linux x86-64 | 13 tests and 109,209 assertions | The canonical Ansatz framing oracle replayed; all generated proof artifacts matched; all four framing models had their declared UNSAT/SAT/SAT/SAT verdicts |
| Jolt, Linux x86-64 | 13 tests and 109,209 assertions | 500 message round trips, 500 chunking cases, 500 concatenated-frame cases, and the pinned failure-atomicity shrink control |
| Jolt, Linux aarch64 | Same complete codec suite | Same complete Hegel suite |
| Jolt, macOS arm64 | Same complete codec suite | Same complete Hegel suite |
| Jolt, macOS x86-64 | Same complete codec suite | Same complete Hegel suite using libhegel 0.30.1 built from its pinned source because no release asset exists for this target |
| Jolt, Windows x86-64 | Same complete codec suite in native source mode | Same complete Hegel suite |
| Jolt, Windows ARM64 | All 13 tests and 109,209 assertions in native `tarm64nt` source mode | The exhaustive suite exercises the same checked-in framing/oracle fixtures; native Hegel is not yet claimed |

The runtime assertions cover valid nREPL-profile values, exact frame
boundaries, incomplete-input atomicity, malformed and noncanonical input,
resource limits, concatenated frames, and JVM/Jolt agreement. The Hegel
properties add generated nested messages and delivery chunkings; the
deliberately consuming incomplete-input control shrinks reproducibly to
`{:length 0 :cut 1}` without flakiness.

## Boundaries

- The Ansatz kernel and generator run on the JVM. Other targets exercise the
  generated framing artifacts and portable codec; they do not run Ansatz
  itself.
- The Windows jobs establish native source-mode behavior, not packaged `jolt`
  binaries or AOT output.
- Windows ARM64 Hegel remains withheld until jolt-hegel can verify downloaded
  artifacts without depending on the unavailable `Get-FileHash` cmdlet. The
  codec suite is independent of that installer and therefore remains gating.
- This is the nREPL text profile, not a general binary-bencode object model.
