# DHE Decoder Scoreboard

Every real `.dhe` file tested across `DHE Studio` versions, recording whether it decoded cleanly on first run under the architecture at that time and what gaps were discovered. Parser changes on new files are only permitted when grounded in general format invariants (`F1`–`F14` in [DHE_FORMAT_FINDINGS.md](../DHE_FORMAT_FINDINGS.md)).

| File | First-Time Pass (when introduced) | Baseline / v5 Status | Failure / Issue History & General Invariant Fix |
|---|---|---|---|
| `samples/6-PATTA ++/6-PATTA ++.DHE` | Yes (v3 hardcoded profile) | Pass (`Verified`, `0` / `131,449` CSV mismatches) | Initially distorted by 56 bias-pair `(35, 41)` null-payload movement records (`F9`) and wrong fallback `#007FFF` vs `#0080FF` (`F13`). Verified under v5 with zero hardcoded tables. |
| `samples/154 TOP__/154_TOP____.DHE` | No (v3 hardcoded `35/41` failed) | Pass (`Verified`, `0` / `59,029` CSV mismatches) | Rotated opcodes, bias pair `(48, 39)`, `longSub = (39, 30)`, `61` wrap threshold (`F8`/`F9`), `+49` jump wrap (`F13`), and leading non-stitch trimming. Solved generally via Stages A–F. |
| `samples/130 TOP_HALKI/130_TOP_HALKI.DHE` | No (needed bias `(7, 59)` & `T2` solver) | Pass (`Verified`, `6` known Y `0.1mm` diffs + `3` extra trailing CSV rows out of `42,252`) | Bias pair `(7, 59)`, `longSub = (14, 37)`, `(-, -)` non-bipartite stitch self-loops (`F10`), 1 stray byte `169` (`0.0017%`, `F8`). Trimming leading jumps before `unwrapJumpChainLongDeltas` eliminates first-stitch X jump-chain cascade. |
| `8-CENTER.DHE` (external emulator verification in v4; not bundled in `samples/`) | No (`+0x20/+0x40` triad assumption needed extension) | Verified in v4 AVD (`82,326` stitches, `869` jumps, `774.3 × 793.3 mm`); not re-tested under v5 yet | Highlighted alternate `(+0x13, +0x33)` `T2` spacing; replaced triad heuristics with `F10` bipartite 2-coloring + `F12` area search in v5. |
| `samples/9/9.DHE` | No (`sub = (30, 39)` guess misaligned shoulders/neckline) | Pass (`Verified`, `sub = (35, 44)`, `752.7 × 734.6 mm`) | Max jump length was `6.5 mm` instead of `7.0 mm`; 22 mixed `60 <-> long` consecutive transitions prove `longSub = (35, 44)` instead of assuming `109 == 70`. |
| `samples/12/12.DHE` | No (wrapped stitches + alternate layout) | Pass (`Verified`, `sub = (46, 27)`, `742.2 × 733.9 mm`) | Mod-49 wrapped long stitches (`F13`), alternate bipartite spacing (`F10`), and wrapped jump band `[107..109, 61..67]`. |
| `16.DHE` (external emulator verification in v4; not bundled in `samples/`) | Yes (on v4 after `9.DHE` fixes) | Verified in v4 AVD (`95,145` stitches, `869` jumps); not re-tested under v5 yet | Same structural family as `9.DHE`; replaced per-variant heuristics with `F10`–`F13` stages in v5. |
| `samples/17/17.DHE` | No (rejected in v4 before `solveOpcodesViaJumpGraph` + dual ceiling wrap) | Pass (`Verified`, `sub = (43, 46)`, `727.1 × 739.2 mm`) | Non-triad opcode table and dual role ceiling wrap (`61..67` + `104..109` on both roles). Solved cleanly in v5 via bipartite 3+3 graph (`F10`), mutual jump pairing (`F11`), and area search (`F12`). |

## DHA / DHP support branch

| File | Status | Validation / remaining issue |
|---|---|---|
| `samples/DHP/9.DHP` | Pass (`Verified`) | All 104,757 CSV rows match exactly; one native chain and no closed-decoy exclusion. |
| `samples/DHP/17.DHP` | Pass with `LowConfidence` | All 110,589 CSV rows match exactly; three closed nonterminal decoys excluded because native visibility metadata is unresolved. |
| `samples/DHP/6-PATTA ++ (1).DHP` | Pass with `LowConfidence` | All 36,771 CSV rows match exactly; one closed nonterminal decoy excluded with an explicit warning. |
| `samples/DHP/130 TOP+HALKI.DHP` | Pass with `LowConfidence` | All 57,831 CSV rows match exactly across three selected chains; one closed decoy excluded and fragment visibility remains heuristic. |
| `samples/DHA/9.DHA` | Provisional (`LowConfidence`) | 91,742 normal / 4,138 jumps / 5,668 sequins; strong crossover calibration. Needs genuine DHA reference export. |
| `samples/DHA/17.DHA` | Provisional (`LowConfidence`) | 98,365 normal / 4,359 jumps / 8,485 sequins; sparse long-offset calibration evidence. |
| `samples/DHA/130 TOP+HALKI.DHA` | Provisional (`LowConfidence`) | Anchor mate removal prevents null jump records from displacing primary stitches; 26,366 normal / 15,882 jumps / 2,001 sequins. |
