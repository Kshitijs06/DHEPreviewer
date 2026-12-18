# DHE Writer Findings & Implementation Notes

> **Verification scope:** Encoder/decoder self-consistency tests reflect round-trip and invariant checks against our own decoder (`DheParser.parseWithReport`) — i.e., *decodes back to the same geometry in our parser*. Four small generated files were also checked on the external web viewer `https://prithvirajdesigner.com/viewer/` (see §4). Large re-encoded files, Android `Stitch Viewer` (APK), desktop reference viewers, emCAD, and real embroidery hardware have **not** completed external verification yet; see [../generated/MACHINE_TEST_PROTOCOL.md](../generated/MACHINE_TEST_PROTOCOL.md).

---

## 1. Encoding Rules Implemented (`DheEncoder`)

### 1.1 Container Header & Palette (`0x000..streamStart - 1`)
- Clones `profile.headerTemplate` (`0x000..0x537` when `streamStart == 0x538`), preserving header bytes `0x00..0x03` (`2562 / 7070`) and the unexplained `0x100..0x537` region verbatim.
- Sets uint16 little-endian color count at `0x10` to `min(palette.size, 76)` (`(0x100 - 0x1C) / 3`).
- Writes `[R, G, B]` triples starting at `0x1C` and zeroes all remaining bytes in `0x1C..0xFF`.

### 1.2 Stream Head & Track State
- Stream starts immediately after the cloned header template (`0x538` across all 6 real samples) with 3-byte records `[opcode, b1, b2]`.
- First record is `[profile.anchorOpcode, biasY, biasX]`, where `biasY != biasX` and both are `< 61`.
- Because `biasY < 61` and `biasX < 61`, the head record flips the rolling bias `curBias` twice (`biasY -> biasX -> biasY`), leaving `curBias == biasY` for record 1.
- A single shared alternating track (`nextHalfIsB`) governs **both** stitch and jump records in the three alternating quadrants (`++`, `+-`, `-+`):
  - Initialized from the anchor opcode's bipartite half (`ppJump.first -> true`, `ppJump.second -> false`), so even the transition from anchor to record 1 alternates.
  - Flips on every `++`, `+-`, `-+` stitch or jump.
  - `--` stitches and jumps pick freely between `mmStitch` / `mmJump` via seeded `Random(profile.rngSeed)` without flipping `nextHalfIsB`.
  - `ColorChange` and `Sequin` records cycle/alternate through `colorChangeOpcodes` / `sequinOpcodes` with `(curBias, otherBias)` payloads (two short flips preserving `curBias`) and do **not** flip `nextHalfIsB`.

### 1.3 Coordinate Coding, Splitting & Null-Collision Avoidance
- Sign convention matches `DheParser`: `dxStream = targetX - curX`, `dyStream = curY - targetY` (since the parser updates `y -= dySign * absDy * 0.1f`). Zero-length moves are skipped; zero components default to `+1` sign.
- **Short coding (`0 <= m <= min(60, maxStepUnits)`):** `byte = (m + curBias) mod 61`, then `curBias` flips `biasY <-> biasX`.
- **Long coding (`61 <= m <= maxStepUnits` when `longSubA, longSubB != null`):**
  - `isRoleA` is `(curBias == biasY)` for Y (`b1`) and `(curBias == biasX)` for X (`b2`).
  - `longSub = if (isRoleA) longSubA else longSubB`.
  - Directly codable only if `(m + longSub) in 61..109` (`DheFormat.LONG_WRAP_MAX_BYTE`). `curBias` does **not** flip on a long byte.
- **Splitting (never emitting mod-49 wraps):**
  - Default `maxStepUnits = 60` (all short).
  - Whenever an axis magnitude `remMag` cannot be coded directly in one record (either `remMag > 60` in short mode, or `remMag > 109 - longSub` in long mode), `DheEncoder` splits `remMag` evenly into `ceil(remMag / maxShort)` short chunks `<= 60`. Splitting evenly into short chunks (rather than `maxLong + tinyShortRemnant`) avoids placing small short jumps immediately after long jumps.
- **Null-collision avoidance:**
  - If a candidate non-zero record's `(b1, b2)` equals `(biasY, biasX)` or `(biasX, biasY)` (which only occurs when both `b1 < 61` and `b2 < 61` and both `stepXMag > 0`, `stepYMag > 0`), `DheEncoder` reduces `stepXMag` by `1` for that record (`b2'` shifts by `-1 mod 61`, guaranteeing `(b1, b2')` cannot equal either bias pair) and emits the remaining `1` unit on the following record.

### 1.4 End-of-File Tail Structure (Observed Across 6/6 Samples)
- Inspection of all 6 real `.DHE` files showed:
  - Total file size is an exact multiple of `16` bytes in `6/6` samples.
  - The alternating bias-pair run starts with `[eofOpcode, curBias, otherBias, curBias, ...]` and extends for the smallest length `nBiasBytes >= 6` (`DheFormat.MIN_END_RUN_PAIRS * 2`) such that `(eofOffset + 1 + nBiasBytes) mod 16 == 8`.
  - In the `4/6` samples without non-zero trailers (`6-PATTA`, `154_TOP`, `9`, `12`), the final `8` bytes are `0x00`.
- `DheEncoder` implements this exact 16-byte-aligned end run + `8` zero bytes and never emits the unexplained `8`-byte non-zero trailers seen in `130_TOP` and `17`.

---

## 2. Choices That Are Inferred vs Verified

| Topic | Status | Basis |
| --- | --- | --- |
| `0x00..0xFF` palette layout, `0x538` stream start, 3-byte records | Verified in reference viewer & 6/6 samples | `DHE_FORMAT_FINDINGS.md` F1–F4, probes P1–Q6 |
| Short/long bias state machine, `roleA`/`roleB`, no mod-49 wraps needed | Verified in our parser & probes | F5–F8, round trips on 6/6 samples |
| Shared stitch+jump alternating toggle (`++`, `+-`, `-+`) | Verified on 6-PATTA, 154_TOP, 9 (`0.999–1.000`) & round trips | Prompt §1 + round-trip tests |
| Null-payload collision splitting (`stepXMag - 1`) | Verified in our parser | Collision test + 220-seed synthetic tests |
| 16-byte-aligned EOF alternating run + 8 zero bytes | Observed in 4/4 clean real samples (6/6 for alignment) | Binary inspection; **inferred** whether hardware requires 16-byte alignment or just `>= 6` bias bytes |
| `Sequin` encoded with `(curBias, otherBias)` null payload | Accepted by `DheParser` when count `>= 20` per opcode | Real files have small non-zero payloads on sequin opcodes (`<= 20` unique); **inferred** whether the machine expects null or non-zero sequin payloads |
| `ColorChange` cycling through `colorChangeOpcodes` | Accepted by `DheParser` | Observed multiple CC opcodes in 4/6 samples without a known cycle rule |
| Splitting long `Stitch` steps `> maxCodable` into collinear `Stitch` segments | Preserves geometry & canvas path | **Inferred**: real machines may limit max stitch length (e.g. `6.0–12.1 mm`), whereas `Stitch` count increases by the split count |

---

## 3. Small-Design & Long-Calibration Findings (Honest Results)

Testing `DheParser.parseWithReport` on generated small designs (`maxStepUnits = 60`) produced:

| Design | `DheParser.parseWithReport` Result | Why |
| --- | --- | --- |
| `1` stitch | `Unrecognized` (`Stage C: Stream yielded only 2 records after 0x538`) | Stage C requires `>= 4` records after stream start. |
| `5` stitches | `Unrecognized` (`Stage F: Recognized opcode coverage (66.7%) is too low`) | Fewer than `4` coordinate opcodes appear (`anchor` + `<= 3` stitch opcodes), failing Stage D (`coordOps.size < 4`). |
| `12` stitches | `LowConfidence` (`Unrecognized opcodes 1/13`, `margin 1.11x`, `no multi-byte jump baseline`) | `solveCompactCoordSet` ran (`< 8` coord ops), left `anchor` unrecognized, had low F12 area margin, and no long jumps for Stage E. |
| `50` stitches | `LowConfidence` (`margin 1.09x`, `no multi-byte jump baseline`) | Short-only design has `totalJumpLongs == 0`, and symmetric small loops have low F12 bounding-area margin. |
| `500` stitches | `LowConfidence` (`anchor disagrees`, `margin 1.00x`, `no multi-byte jump baseline`) | Uniform repeating 4-quadrant motif produces near-equal bounding area under sign permutations, and all-short moves have no long jumps. |

Additional decoder findings uncovered during the spike:
1. **Small designs (`< 20` records or `< 8` coord opcodes):** AI-generated logos may have small stitch counts or omit one quadrant/direction, causing `solveStandard8StitchAndJumps` (needs `>= 8` coord ops) or `Stage D` (`>= 4` coord ops) to reject or mis-assign signs.
   - **Proposed fix for v6/v7 parser:** When `biasPhaseChecksumPassed == true` and `anchor` matches `++`, add a dedicated compact-stream solver that (a) accepts `1..7` coordinate opcodes (including `1–5` stitch files with `>= 2` records if `hasEndRun && biasPhaseChecksumPassed`), and (b) treats `longOffsetsCalibrated = false` as `Verified` (or `Info`) whenever **zero** long bytes (`>= 61`) appear in the stream (because short bytes `< 61` do not depend on `longSubA`/`longSubB`).
2. **Sparse-jump & odd-jump-count streams (fixed during spike in `DheParser.kt`):**
   - `optimalJumpPairs` previously forced `ops[0]` to pair when `remOps.size` was odd, stealing a mate from another jump pair; and `solveStandard8StitchAndJumps` threw `IndexOutOfBoundsException` when `remOps.size < 8` caused `splitJumpCount > 0`. Both are now fixed cleanly in `DheParser.kt`.
3. **`60 <-> long` mixed crossover boundary (fixed during spike in `DheParser.kt`):**
   - `calibrateLongOffsets` previously added any `(long, short)` consecutive same-sign jump pair to `mixed`, even when `shortDelta < 58` (e.g. a `30`-unit jump next to a `70`-unit jump). Restricting `mixed` to `shortDelta >= 58` eliminates false `sub` miscalibrations when long jumps are mixed with short jumps.
4. **Samples `12` and `17` with `maxStepUnits = 109` vs `60`:**
   - `12` (`longSubA = 46`) and `17` (`longSubB = 46`) originally calibrated `46` only via mod-49 wrapped jumps `[61..67]`. Without wrapping (`<= 109`), role A/B max codable single jump is `109 - 46 = 63` (`6.3 mm`), so `DheParser`'s fallback `maxDense - 70` estimates `39` instead of `46` when no `60 <-> 61` crossovers exist. With default `maxStepUnits = 60`, both round-trip to identical geometry.
5. **Sequin frequency threshold in `DheParser`:**
   - `DheFormat.SEQUIN_MIN_COUNT = 20` causes files with fewer than `20` occurrences per sequin opcode (e.g. `badge_demo.dhe` with `8` sequins) to be classified by `DheParser` as `COLOR_CHANGE`.

---

## 4. Preliminary External Viewer Checks (2026-12-18)

### 4.1 Web Viewer (`https://prithvirajdesigner.com/viewer/`)
Four small generated `.dhe` files were uploaded to the web viewer (`reencode_154.dhe`, `reencode_9.dhe`, `reencode_9_variant.dhe`, and the raw samples were not uploaded in that browser run due to file-size/tooling limits and remain pending manual drag-and-drop):

| File | Web Viewer Result | Web Reported Stats vs Our `DheParser` |
| --- | --- | --- |
| `probe_all_features.dhe` | **Accepted** | Web: `95` stitches, `18` colours, `6` sequins, `33.3 x 6.4 mm` vs Our parser: `117` stitches, `22` jumps, `48` sequins, `2` cc, `25.4 x 6.4 mm` |
| `tiny_5_stitches.dhe` | **Rejected** | Error: `Could not read DHE file: Not a readable Dahao design (no stitch data).` (Our parser: `Unrecognized`) |
| `tiny_50_stitches.dhe` | **Accepted** | Web: `21` stitches, `2` colours, `0` sequins, `7.5 x 1.7 mm` vs Our parser: `50` stitches, `0` jumps, `0` sequins, `0` cc, `3.3 x 4.6 mm` |
| `badge_demo.dhe` | **Accepted** | Web: `233` stitches, `27` colours, `6` sequins, `111.8 x 84.4 mm` vs Our parser: `281` stitches, `6` jumps, `9` cc (`8` sequins + `1` cc), `37.0 x 34.0 mm` |

**Key takeaway:** The web viewer recognizes the container/header on `3/4` small files, rejects `tiny_5_stitches.dhe` just like `DheParser`, and shows large stat/dimension discrepancies on the remaining 3 tiny/synthetic files (`~20–280` stitches — e.g. reporting `18`/`27` colours and `3x` dimensions on `badge_demo.dhe`). Because that viewer itself noted statistical/unreliable inference and only small synthetic files were uploaded, testing **`reencode_154.dhe`, `reencode_9.dhe`, `reencode_9_variant.dhe` alongside `154_TOP____.DHE` and `9.DHE`** via manual browser drag-and-drop is required to separate web-viewer statistical instability from real encoder discrepancies.

### 4.2 Android `Stitch Viewer` (`com.stitchviewer.embroidermodder.embroideryviewer.dstfile`)
- Attempted inside an Android `Medium_Phone_API_37.0` emulator (hosted on ~8 GB RAM Windows machine): the app installed and navigated to `/sdcard/Download/generated/`, but the emulator repeatedly crashed under memory/GPU pressure before completing file open checks.
- **Next step:** Test all `7` files in `generated/` directly on a physical Android phone in `Stitch Viewer`, plus desktop Windows viewer / emCAD / machine controller using [../generated/MACHINE_TEST_PROTOCOL.md](../generated/MACHINE_TEST_PROTOCOL.md).

---

## 5. What Is Still NOT Known

1. **Large generated file acceptance (`reencode_154.dhe`, `reencode_9.dhe`, `reencode_9_variant.dhe`) & real machine / emCAD acceptance:** Whether `Stitch Viewer` on device, `prithvirajdesigner.com/viewer/` on large files, emCAD, and real embroidery hardware accept our cloned `0x100..0x537` header region with modified `0x10`/`0x1C` palette, our 16-byte-aligned zero-padded EOF tail, and null-payload sequin records.
2. **Reason for stats mismatch on `prithvirajdesigner.com/viewer/` for small generated files (`probe_all_features`, `tiny_50_stitches`, `badge_demo`):** Could be small-sample opcode miscalibration in that viewer's heuristic decoder, or sensitivity to how color/sequin/jump opcodes are distributed in short streams.
3. **Meaning of `0x100..0x537` and the `0x128` key block:** Ignored by the Windows reference viewer in prior probes (`P1–P3`, `Q1–Q3`, `Q6`), possibly read by machine controllers (e.g., design metadata, checksums, hoop, or thumbnail).
4. **Rule that generates each file's opcode table:** Still extracted per-sample as data in `DheWriteProfile`; exact generative key-schedule / permutation formula is unknown.
5. **Why `--` ("left-down") uses two opcodes randomly without alternating:** Observed across all 6 samples (`F10`), root reason in the original encoder is unknown.
6. **Non-zero `8`-byte trailers in `130_TOP` and `17`:** Omitted by `DheEncoder` (which emits `8` zero bytes); unknown whether they affect machine parsing or the `3` extra trailing CSV rows in `130_TOP`.
