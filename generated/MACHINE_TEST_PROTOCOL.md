# DHE Writer Spike — Human Verification & Machine Test Protocol

> **Scope note:** Passing our own decoder proves self-consistency (`decodes back to the same geometry in our parser`), **not** acceptance by emCAD or embroidery hardware. Every generated file below must be checked by a human in the reference viewer, emCAD, and (if safe/permitted) on the embroidery machine.

## 0. Current Progress (2026-12-18)

- **Web viewer (`https://prithvirajdesigner.com/viewer/`):**
  - `probe_all_features.dhe` — **Accepted** (`95` stitches, `18` colours, `6` sequins, `33.3 x 6.4 mm` reported vs our parser's `117` stitches, `22` jumps, `48` sequins, `2` cc, `25.4 x 6.4 mm`).
  - `tiny_5_stitches.dhe` — **Rejected** (`Could not read DHE file: Not a readable Dahao design (no stitch data).`).
  - `tiny_50_stitches.dhe` — **Accepted** (`21` stitches, `2` colours, `0` sequins, `7.5 x 1.7 mm` reported vs our parser's `50` stitches, `3.3 x 4.6 mm`).
  - `badge_demo.dhe` — **Accepted** (`233` stitches, `27` colours, `6` sequins, `111.8 x 84.4 mm` reported vs our parser's `281` stitches, `6` jumps, `9` cc, `37.0 x 34.0 mm`).
  - `reencode_154.dhe`, `reencode_9.dhe`, `reencode_9_variant.dhe` (and raw `154_TOP____.DHE`, `9.DHE`) — **Not yet tested** via browser automation; drag-and-drop manually on desktop to check whether larger generated files match originals on the web viewer.
- **Android `Stitch Viewer` (`com.stitchviewer.embroidermodder.embroideryviewer.dstfile`):**
  - Emulator run on `Medium_Phone_API_37.0` crashed repeatedly under ~8 GB host RAM / GPU constraints before completing file checks. Copy `generated/*.dhe` (plus `samples/154 TOP__/154_TOP____.DHE` and `samples/9/9.DHE` for side-by-side comparison) onto your physical phone's `Download/` folder (`adb push generated /sdcard/Download/generated` or USB transfer) and test directly in `Stitch Viewer`.

---

## 1. Files to Test (in `generated/`)

| # | File | What it tests | Expected geometry / colors |
| --- | --- | --- | --- |
| 1 | `probe_all_features.dhe` | All 4 quadrants, short & long steps, split jump chain, 2 color changes, sequins, aligned EOF | 3-color motif, split long jump, 48 sequins, clean closure |
| 2 | `reencode_154.dhe` | Round-trip of `154_TOP` with its own extracted profile | Should match `154_TOP____.DHE` (`702.2 x 1197.4 mm`, 1 color) |
| 3 | `reencode_9.dhe` | Round-trip of `9.DHE` with its own extracted profile | Should match `9.DHE` (`752.7 x 734.6 mm`, 16 colors / 15 changes) |
| 4 | `reencode_9_variant.dhe` | `9.DHE` geometry encoded with a borrowed `6-PATTA` profile + opcodes shifted by `+1` | Same geometry & colors as `reencode_9.dhe` (tests whether external tools derive opcodes from anchor vs hardcoded tables) |
| 5 | `tiny_5_stitches.dhe` | Minimal 5-stitch design | Tiny ~`3 x 3 mm` motif (tests minimum record threshold in external viewers/machines) |
| 6 | `tiny_50_stitches.dhe` | Compact 50-stitch 4-quadrant motif | Small ~`6 x 4 mm` 4-quadrant motif |
| 7 | `badge_demo.dhe` | Hand-built `30 x 30 mm` 2-color badge (blue fill rows, crimson outline, inner diamond, 8 sequins) | `30.0 x 30.0 mm` square badge with blue interior fill, red border, red inner diamond, 8 sequins |

---

## 2. Step-by-Step Testing Procedure

### A. Reference Viewer (Windows / Desktop DHE viewer)
1. Open each `.dhe` file in order from `1` to `7` (start with `reencode_154.dhe`, `reencode_9.dhe`, and `badge_demo.dhe`).
2. Compare `reencode_154.dhe` side-by-side against `samples/154 TOP__/154_TOP____.DHE` and `reencode_9.dhe` against `samples/9/9.DHE`:
   - Check stitch count, jump count, color-change count, thread length, width/height (`mm`), and color legend swatches.
   - Export CSV if the viewer supports it for `probe_all_features.dhe` and `badge_demo.dhe`.
3. Check `reencode_9_variant.dhe` against `reencode_9.dhe` to see if the reference viewer handles borrowed/shifted opcodes identically.
4. Check `tiny_5_stitches.dhe` and `tiny_50_stitches.dhe` to record whether the reference viewer opens small stitch counts or rejects/mis-orients them.

### B. emCAD
1. Import/open each of the 7 `.dhe` files in emCAD.
2. Record whether each file opens without error, whether the `30 x 30 mm` scale of `badge_demo.dhe` is accurate, and whether sequins, jumps, and color changes appear in the object/stitch list.
3. Pay special attention to `reencode_9_variant.dhe` (shifted opcodes) and `reencode_154.dhe` (cloned `0x100..0x537` header region with updated `0x10`/`0x1C` palette).

### C. Real Embroidery Machine (USB / Machine Controller)
> **Safety check:** Before pressing start on any physical needle bar, inspect the design preview on the machine's screen (bounds, stitch count, origin) with **trace/frame check** enabled and needles disengaged/dry-run if available.

1. Copy the `generated/` folder onto a FAT32 USB stick formatted for the machine.
2. Insert USB and browse the file list on the machine controller:
   - First check if the controller lists all 7 `.dhe` files and renders thumbnails/dimensions.
   - Load `badge_demo.dhe` (`30 x 30 mm`) and `probe_all_features.dhe` into machine memory and run a **frame/contour trace** (no stitching yet).
   - Load `reencode_154.dhe`, `reencode_9.dhe`, and `reencode_9_variant.dhe` and compare controller-reported stitch count and dimensions (`mm`) against the originals (`154_TOP____.DHE` and `9.DHE`).
   - Optionally run `badge_demo.dhe` on scrap backing if the preview and frame trace look clean.

---

## 3. What to Photograph

For each tool (**Reference Viewer**, **emCAD**, **Machine Screen**):
1. **File open / thumbnail screen** showing dimensions (`mm`), stitch count, and color count.
2. **Full design preview** zoomed to fit (especially `badge_demo.dhe` and `probe_all_features.dhe`).
3. **Any error dialog, warning banner, or garbled drawing** (take a sharp photo of the exact error code/message text).
4. **Side-by-side / comparison** of `reencode_9.dhe` vs `reencode_9_variant.dhe` if either renders differently.

---

## 4. Reporting Template

Fill in one row per file and return with photos:

| File | Web Viewer (`prithvirajdesigner.com`) | Android `Stitch Viewer` / Reference Viewer | emCAD | Machine Controller | Notes / Exact Error Text |
| --- | --- | --- | --- | --- | --- |
| `probe_all_features.dhe` | Accepted (`95 st, 18 col, 6 seq, 33.3x6.4 mm`) — counts differ from ours | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | |
| `reencode_154.dhe` | `[ ] Tested manually` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | |
| `reencode_9.dhe` | `[ ] Tested manually` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | |
| `reencode_9_variant.dhe` | `[ ] Tested manually` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | |
| `tiny_5_stitches.dhe` | Error: `Not a readable Dahao design (no stitch data).` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | |
| `tiny_50_stitches.dhe` | Accepted (`21 st, 2 col, 0 seq, 7.5x1.7 mm`) — counts differ from ours | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | |
| `badge_demo.dhe` | Accepted (`233 st, 27 col, 6 seq, 111.8x84.4 mm`) — counts/bounds differ from ours | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | `[ ] Accepted  [ ] Wrong drawing  [ ] Error` | |
