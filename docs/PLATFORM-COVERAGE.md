# Platform coverage

The current hosted cross-platform evidence is
[GitHub Actions run 30332520165](https://github.com/casselc/jolt-bencode/actions/runs/30332520165)
at `8129768b0b0540fb06777014aae1eedda8610f74`. All seven jobs completed
successfully on 2026-07-27.

Every Jolt lane uses the proposal core fork at
`46e1f74fc14f29283586900ef4b98c45375c0500`, official Chez Scheme 10.4.1,
public `casselc/jolt-bytes` at
`c34b4d2275240a1efc7630f94cf97880cb905cc9`, and public
`chucklehead-dev/jolt-hegel` at
`c406e6a85e9902dd89a42a3abce3d6161e5cd406`. Source-mode Windows execution
disables Jolt's AOT cache and invokes native Chez directly through
`host\chez\cli.ss`.

| Target | Runtime evidence | Property/proof evidence |
| --- | --- | --- |
| JVM, Linux x86-64 | 13 tests and 109,209 assertions | The canonical Ansatz framing oracle replayed; all generated proof artifacts matched; all four framing models had their declared UNSAT/SAT/SAT/SAT verdicts |
| Jolt, Linux x86-64 | 13 tests and 109,209 assertions | 500 message round trips, 500 chunking cases, 500 concatenated-frame cases, and the pinned failure-atomicity shrink control |
| Jolt, Linux aarch64 | Same complete codec suite | Same complete Hegel suite |
| Jolt, macOS arm64 | Same complete codec suite | Same complete Hegel suite |
| Jolt, macOS x86-64 | Same complete codec suite | Same complete Hegel suite using libhegel 0.30.1 built from its pinned source because no release asset exists for this target |
| Jolt, Windows x86-64 | Same complete codec suite in native source mode | Same complete Hegel suite |
| Jolt, Windows ARM64 | All 13 tests and 109,209 assertions in native `tarm64nt` source mode | Same complete Hegel suite, including native download and in-process checksum verification of libhegel 0.30.1 |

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
- The Windows ARM64 lane fails closed unless the hosted runner identifies
  ARM64 and Chez reports `machine-type` `tarm64nt`. It then verifies the
  downloaded libhegel artifact in-process and runs all 1,500 generated codec
  cases plus the non-flaky failure-atomicity shrink control.
- This is the nREPL text profile, not a general binary-bencode object model.
