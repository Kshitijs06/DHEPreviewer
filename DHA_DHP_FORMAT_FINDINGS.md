# DHA and DHP format findings

Evidence base: three DHA binaries, four DHP binaries, four complete DHP reference CSV exports (309,948 rows), and the corresponding DHP statistics screenshots. Production parsing must derive all stream/chunk offsets from each file; sample offsets are test fixtures only.

## DHP: verified decoding rules

### Container

- `0x00..0x03` is ASCII `.DHP`.
- `0x0C` is the payload length and equals `fileSize - 0xB8` in all four files.
- `0x1C` is the fixed `0xB8` header size.
- `0x14` is the constant `7070`, not a physical extent.

### Stitch chunks

Each stitch chunk has a 20-byte header followed by 12-byte records:

```text
size:uint32le          # 20 + 12 * recordCount
kind:uint32le          # 0, 1, 2, or terminal kind 7
nextOffset:uint32le    # absolute file offset
previousOffset:uint32le
segmentTag:uint32le    # metadata; NOT the record count

records[recordCount]:
    rawX:int32le       # absolute 0.01 mm units
    rawY:int32le
    flags:uint32le
```

The parser discovers candidates on 4-byte boundaries and requires reciprocal stitch links. It then follows native component links (`previousComponent.last.next == nextComponent.first.previous`) without assuming physical file order.

### Record semantics

- Kind `0`: `STITCH`.
- Kinds `1`, `2`, and `7`: `JUMP`, except the color-change rule below.
- In kind `1`, `(flags & 0xFFFF) == 0x17` means `COLOR_CHANGE` and the new zero-based color index is `(flags >> 16) - 1`.
- Initial color index is zero. Duplicate coordinates are preserved.
- Exactly one terminal kind-7 component is required, with first flags `0x15`, last flags `0x01`, and `nextOffset = 0`.
- Normal-only origin is `(min rawX, min rawY)` over kind-0 records. Display coordinates are `(raw - origin) / 100.0`; there is no axis swap or Y inversion.
- Reference dimensions and density use normal stitches only, excluding jump-only excursions.

All 309,948 supplied CSV rows match exactly for X, Y, type, and color index.

### Closed-component visibility heuristic

The native graph contains non-exported closed components. A nonterminal component is excluded with a `LowConfidence` warning only when:

1. First/last point distance is at most 5 raw units (0.05 mm).
2. It contains only kinds 0 and 1.
3. It contains no color change, kind 2, or kind 7.
4. A separate terminal kind-7 component exists.

This reproduces every supplied file, but it is a heuristic rather than a recovered native visibility flag. `9.DHP` requires no exclusion and is `Verified`; `17`, `6-PATTA`, and `130` are `LowConfidence` with the excluded component/record counts exposed in diagnostics.

### DHP open items

- Native visibility metadata is not understood; ambiguous branches or competing terminal chains are rejected.
- The file-resident RGB palette is not decoded. Embedded color indices are always preserved. Reference-app defaults cover indices 0, 2, 4, 10, 11, and 14; unknown indices use gray placeholders and lower confidence.
- Kind 1 versus kind 2 and non-color record flags need more evidence. Kind 2 is not relabeled as sequins.
- No DHP sequin records are asserted from the supplied references.

## DHA: shared DHE mechanics and provisional geometry

### Verified structural compatibility

All three DHAs use:

- The DHE header/palette layout: color count at `0x10`, RGB triples at `0x1C`.
- A 3-byte record stream at `0x538`.
- A head record `[anchor, biasY, biasX]` with distinct biases below 61.
- The DHE rolling-bias update, including X bias sampled after processing Y.
- Short coordinate `(byte - currentBias) mod 61` and no bias flip on long bytes.
- DHE-like alternating-bias EOF records with a passing phase checksum.

DHA and same-named DHE streams are re-encoded, not embedded copies. DHP CSVs are not exact DHA ground truth.

### Anchor-pair requirement

DHA 130 has thousands of null records in its anchor jump pair, placing both opcodes among the most frequent coordinate opcodes. Before selecting primary stitches, DHA therefore:

1. Builds the coordinate transition graph.
2. Selects the anchor mate using normalized symmetric adjacency after filtering for frequency, long-hit, and null-profile similarity.
3. Rejects an absent or ambiguous mate instead of guessing.
4. Excludes both anchor opcodes from the primary eight-stitch pool.
5. Returns them to the residual jump pool for the existing pairing/direction solver.

Existing DHE parsing keeps its original path. DHA results always include a provisional-reference warning even when the structural DHE checks are clean.

### Provisional sample results

| File | Long offsets `(A,B)` | Normal | Jumps | Sequins | Color changes | Bounds (mm) |
|---|---|---:|---:|---:|---:|---|
| `9.DHA` | `(42,11)` | 91,742 | 4,138 | 5,668 | 12 | `747.7 × 881.5` |
| `17.DHA` | `(37,10)` | 98,365 | 4,359 | 8,485 | 15 | `739.1 × 775.7` |
| `130 TOP+HALKI.DHA` | `(20,35)` | 26,366 | 15,882 | 2,001 | 0 | `830.2 × 1084.6` |

DHA 9 has strong crossover evidence; DHA 17 has sparse calibration evidence and remains particularly tentative. Genuine DHA reference CSV/stat exports are required before any DHA result can be marked `Verified`.

## Regression coverage

`DhpParserTest` compares every supplied DHP CSV row. `DhaParserTest` locks the provisional geometry/counts and mandatory warnings. `EmbroideryParserTest` verifies content/extension routing and DHP diagnostic head selection. The original 16 DHE tests run unchanged.
