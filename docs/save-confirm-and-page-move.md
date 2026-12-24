# Saving, confirmations, and page reordering

**Status:** proposal — awaiting maintainer approval before implementation.
**Area:** Android app (`android/`), mostly `ui/viewer/`, with engine semantics read-only unless noted.
**Scope owner:** external contributor (issue tracking this work is filed on `Chethan616/Artefact`).

This document records what the app does today, what it should do instead, and the phased plan to
get there. It is the reference for every PR in this series; each PR stays to one change, as
`CONTRIBUTING.md` asks.

---

## 1. The problem in one paragraph

The reader has no save step: the working document *is* the file, and edits are written back when the
document closes, the app is paused, or the tool that owns them is left. That is a good model for
typing, styling, drawing and notes. It is a bad model for whole-page operations and whole-element
deletions, which currently happen instantly with no confirmation and, in the Organize grid, with no
honest feedback about what changed. The reported symptoms — page drags "snapping" into place, no
sense of which page went where, and a reorder rewriting the document without asking — come from that
gap plus a concrete off-by-one in the drag mapping.

A second, unrelated report from another user ([#197](https://github.com/Chethan616/Artefact/issues/197))
is folded in at the end as F16 / 5.9 / P6.5: Edit PDF's text entry boxes are placed behind the keyboard
and inside the docked tool bar's band, so a box typed low on the page cannot be seen. It is a separate
bug from the save/confirm contract above and is deliberately last in priority, but it touches the same
Edit PDF surface as P6, so it is scheduled next to P6 rather than at the very end.

## 2. Behaviour contract (decided)

Every surface picks exactly one of three behaviours.

| Mode | Meaning | Surfaces |
| --- | --- | --- |
| **Silent auto-save** | Committed immediately; no prompt, no toast | Typing, inline text edits, styling, images, annotations, fill & sign, notes, Office typing/formatting |
| **Auto-save + toast** | Committed immediately, toast says what and where | Insert page, extract pages, export images |
| **Confirm first** | Nothing is committed until confirmed | Page move / rotate / delete (PDF and Office), delete a whole element, crop, photo-editor Back with changes |

Invariant, stated by the product owner: **deleting characters is ordinary editing; deleting a whole
element, moving a page, or cropping a page is not.** Page order is document structure, not content
editing, so it always asks — including in DOCX/PPTX where an A4 page is still a page.

Explicitly out of scope, unchanged: Annotate/Draw, Notes, the read-only-source "Save a copy /
Discard" prompt.

## 3. How saving works today

Key symbols in `android/app/src/main/java/com/chethan616/clearpdf/ui/AppViewModel.kt`:

| Symbol | Line | Behaviour |
| --- | --- | --- |
| `readOnlyPrompt` | 293 | Only prompt in the app: source file can't be written |
| `closeDocument()` | 298 | Leaves the tool, saves quietly, closes. Comment: "no prompt" |
| `saveAndClose()` | 342 | Records reading position, `save()`, closes |
| `onPause()` | 375 | Commits Draw ink only, then `save()` |
| `save()` | 386 | `doc_save` / `saveOffice`, then writes back over the source |
| `runTool()` | 438 | Runs an engine tool and refreshes; the app's edit primitive |
| `leaveTool()` | 502 | Commits the tool (inline edit commit happens here) |
| `commitInlineEdit()` | 1791 | Writes the edited paragraph; only called from `leaveTool` |
| `crop()` | 2496 | `page_set_box` applied immediately, toast after |
| `writeImages()` | 2545 | Saves to `Pictures/Artefact`, existing toast |
| `extractPages()` | 2629 | New PDF delivered to Downloads |

`MainActivity.onPause()` (line 212) forwards to `vm.onPause()`.

So: edits persist, but only at these boundaries. `onPause` is not a full commit — see F11.

## 4. Findings

### F1 — Grid items have no stable identity; they are rebuilt on every edit

`ui/viewer/PagesScreen.kt:166` keys each item `"${doc.info.generation}-$i"`. `generation` changes on
*every* mutation, so after a reorder every key changes and Compose treats all cells as new. Combined
with the absence of `animateItem()`, a move can only jump. The Home list already does this correctly
(`ui/home/HomeScreen.kt:275` uses `animateItem` with a placement spring), so the pattern exists in the
codebase to copy.

### F2 — Thumbnail cache is destroyed by the edit it should survive

`PagesScreen.kt:88`: `remember(doc.info.generation)` throws away every rendered thumbnail whenever the
document changes. After a move the grid flashes to blank cards while pages re-render at 300 px, which
reads as "everything reloaded" and hides the movement. Cache should be keyed by stable page identity,
not generation.

### F3 — Forward drags land one slot past the highlighted slot

`PagesScreen.kt:191-193`:

```kotlin
val target = if (to > from) to + 2 else to + 1
vm.runTool(doc, "page_move", mapOf("pages" to listOf(from + 1), "to" to target))
```

Engine contract: `automation::position` (`engine/crates/automation/src/lib.rs:2058-2070`) takes a
1-based insertion position in `1..=n+1`, converts to 0-based; `organize::move_pages`
(`engine/crates/organize/src/lib.rs:517`) removes the moved pages first, then splices at
`to.min(rest.len())`.

Worked through, with `A B C D` (0-based indices) and `to` = index of the card under the finger:

| Drag | Current `target` | Engine insert | Result | Expected (drop occupies the slot) |
| --- | --- | --- | --- | --- |
| A→B (`from 0, to 1`) | 3 | 2 of `[B,C,D]` | `B C A D` | `B A C D` |
| A→C (`from 0, to 2`) | 4 | 3 of `[B,C,D]` | `B C D A` | `B C A D` |
| B→D (`from 1, to 3`) | 5 | clamped 3 of `[A,C,D]` | `A C D B` | `A C D B` (only correct because of the clamp) |
| D→B (`from 3, to 1`) | 2 | 1 of `[A,B,C]` | `A D B C` | `A D B C` |

Backward moves are right; forward moves are one too far, except at the end where the clamp hides it.
The correct mapping for the same contract is `target = to + 1` in both directions. This is why a drop
"doesn't go where I put it", independently of the animation problem.

### F4 — There is no drag feedback: no lifted card, no insertion gap, no auto-scroll

`PagesScreen.kt:175-200`: the dragged card only drops to `alpha = 0.4`; the target card gets a border.
There is no floating drag proxy under the finger, no empty slot, and no edge auto-scroll, so a move
beyond the visible rows is impossible. `dragTo` is only updated when the finger is over a visible item,
so releasing in the gap keeps the last hovered index and commits a move the user did not aim at.

### F5 — Selection (ticks) does not follow pages after a mutation

`selected` is `mutableStateMapOf<Int, Boolean>` keyed by index (`PagesScreen.kt:86`). After a move or
delete, indices shift, so ticks stay on positions rather than pages. Delete clears the map but move and
rotate do not, so the ticked set silently refers to different pages afterwards.

### F6 — The page counter and grid position are not remapped

`doc.viewer.currentPage` is an index. Moving the page you are reading leaves the counter pointing at
whatever page took that index. Separately, `rememberLazyGridState(initialFirstVisibleItemIndex = ...)`
reads `currentPage` once and never re-syncs.

### F7 — Move, rotate, delete are applied instantly

- Move: `runTool(doc, "page_move", ...)` on drag release (`PagesScreen.kt:193`), immediately mutating the
  working document and, on save, the source file.
- Delete: `page_delete` (`PagesScreen.kt:260-262`), immediately, only disabled when every page is picked.
- Rotate: `page_rotate` ±90 (`PagesScreen.kt:264-265`), immediately.

On a content-URI source the write-back is deferred to the next `save()`, but the document the user is
looking at is already reordered and will be written back; from the user's point of view the original
file reordered itself.

### F8 — Deleting a whole element is as instant as deleting a character

- `deleteParagraph()` (`AppViewModel.kt:1938`) sends `text_edit` with `text = ""`.
- `deleteImage()` (`AppViewModel.kt:2012`) sends `image_edit` with `action = "delete"`.

Both are reached from a one-tap menu entry in `ui/viewer/Edit.kt` (lines 528, 772). Deleting a text
element and backspacing inside it currently have the same weight, which is exactly the asymmetry the
owner flagged.

### F9 — Crop applies before the user can reconsider

`crop()` (`AppViewModel.kt:2496`) calls `page_set_box`, closes the tool screen and shows a toast. A
mistaken crop has to be undone through the document's undo stack, which is not where a user looks.

### F10 — Image export and extraction already toast; insertion does not

`writeImages()` (`AppViewModel.kt:2545`) ends with `msg_images_saved`, whose strings already name the
destination (`res/values/strings.xml:1251-1253`: "N images saved to Pictures/Artefact").
`extractPages()` (`2629`) delivers through `deliver()` → `msg_saved_downloads` ("Saved as %1$s in
Downloads"). Page insertion (`page_insert_blank`, `page_insert_file`, scan) gives no toast at all. So
the owner's "toast only, and say where" is already the model for two of three; insertion just needs to
join it.

### F11 — Drafts can be lost on backgrounding

`onPause()` commits Draw ink and calls `save()`, but does not call `commitInlineEdit()`. Typed text in
an Edit-PDF paragraph lives in `editDraft` (`AppViewModel.kt:1785`) and is only written on
`leaveTool()`. If Android kills the process after `onPause`, the typed paragraph is gone while the rest
of the document is saved. The Word path has the same shape: `WordEditDock`'s Done calls
`vm.stopWordEdit()` (`ui/viewer/WordEdit.kt:136`) and paragraph commit happens there.

### F12 — Photo editor Back discards silently

`ui/notes/PhotoEditor.kt:520-526`:

```kotlin
BackHandler(enabled = true) {
    when {
        typing != null -> finishTyping()
        chosen != null -> chosen = null
        else -> close()
    }
}
```

`close` goes straight to `onClose`; only Done (`~477`) writes a JPEG. Edited marks, geometry and labels
are dropped without a word. Notes auto-save is correct and stays; this is the one photo-editor case
that must ask.

### F13 — Office page operations share the PDF gap

`page_move`, `page_delete` and `page_rotate` act on the engine document for any open type, including
DOCX/PPTX, and Organize is reachable for Office files. So the same instant-structure-change problem
applies there, with the same fix.

### F14 — Undo already exists, so the feedback loop is cheap

Every structural tool pushes a labelled undo step (`doc.info.undo`, `edit_undo` / `edit_redo`,
`AppViewModel.kt:438-500`). A "Page 3 moved to 5 · Undo" snackbar can reuse it with no engine work.

### F15 — Test surface is thin

No tests cover the drag mapping or index remapping; the mapping is derivable pure arithmetic, so it can
be unit-tested without a device.

### F16 — Edit PDF's text entry boxes land behind the keyboard and inside the tool bar (#197)

Reported by another user: a text box typed or edited low on the page "stays down and cannot be seen" and
"the text boxes are staying over the editing tools bar layer". Two separate mechanisms produce that one
symptom.

**No reveal, no reserved space.** While a tool is docked, the page area deliberately runs under the
floating bar: `doc.viewer.setPadding(top = 0f, bottom = navPx)` (`ui/viewer/ViewerScreen.kt:150`). The
text-entry overlays take their position from that same full-height area, so for them the bar's band counts
as page. Nothing measures the bar, and nothing keeps an editing box out of it.

- `TextEntry` (`ui/viewer/ViewerOverlays.kt:363-417`) — the free-text field for Add text, comment text and
  form text — is positioned at a fixed `.offset` from the tapped point. Its only keyboard accommodation is
  `.imePadding()` on that same box, which adds padding *inside* the box rather than moving the field; the
  viewer never scrolls for it. A tap in the lower half therefore leaves the field under the keyboard, with
  the page exactly where it was. That is literally the report's "please zoom so the text box stays
  somewhere up".
- `InlineEditor` (`ui/viewer/Edit.kt:575-700`) does reveal the edited paragraph:
  `LaunchedEffect(ime)` scrolls so the box bottom clears
  `viewH - ime - (BottomBarHeight + 64.dp)` (`Edit.kt:~590`). Two gaps: it keys on the IME inset only, so
  opening a formatting panel afterwards (Size/Font/Color/Align/List, `Edit.kt:224-260`) grows the bar and
  nothing re-reveals; and the clearance is a hard-coded constant rather than the bar's measured height.

**Draw order.** The bars are later siblings in the viewer root (`ViewerScreen.kt:~420`) than the overlays
(`~306-313`), so the bar paints over the field. Because the bar is translucent glass, a field underneath
shows through it, which reads as text sitting *over* the tool bar. The repair is not a z-index swap in
favour of the field — it is giving the field a stop line above the bar and moving the view to reach it.

Confirmed from code: the missing reveal, the fixed clearance, and the unmeasured bar. Not confirmed
without a device: the exact geometry in the report's two screenshots (a 1440×3034 capture and a
1440-wide one), so the first step of P6.5 is reproducing it on a phone.

## 5. Proposed design

### 5.1 Confirmation, one mechanism

Add a single `ConfirmRequest` to `AppViewModel` (a small sealed class: title, body, confirm label,
destructive flag, action). Render it once in `ClearApp.Dialogs` with the existing `GlassDialog`
(`ui/glass/Overlays.kt:106`), `destructive = true` for deletes and crop, Cancel as the dismiss button.
Rules:

- One confirmation at a time; no stacked dialogs.
- The action runs only on confirm; the dialog closes first, then the tool call.
- The grid never mutates optimistically. Move/rotate/delete apply after confirm; if the engine refuses,
  the existing `runTool` snackbar reports it and state is unchanged.
- Copy lives in `strings.xml` in every `values-xx`, per `CONTRIBUTING.md` and `UiTextTest`.

### 5.2 Page identity and motion

Recommended: have the engine expose a stable per-page identity in the document summary (PDF object
reference, or a stable synthetic id for Office), and key grid items by it. This survives every
generation change and makes selection remapping exact.

Fallback if an engine change is unwanted in phase 1: keep a client-side `keys: List<String>` parallel to
the page list, assigned once per page and reordered with the confirmed move. It works, but new/inserted
pages and any external mutation have to be reconciled, so the engine id is the cleaner contract.

Then, matching Home's pattern:

- `Modifier.animateItem(placementSpec = spring(0.82f, 420f))` on grid cells (no fade for the item being
  dragged).
- A lifted drag proxy: the card follows the finger at ~1.04 scale with the glass shadow, while the
  source slot keeps a dashed placeholder.
- An explicit insertion gap at `dragTo`, animated open, so "where it will land" is literal.
- Edge auto-scroll while dragging, using the grid's `layoutInfo` plus a coroutine that scrolls while the
  finger is within an edge band.
- Haptics on pick-up and whenever `dragTo` changes, through the existing `Feel` API (not raw
  `HapticFeedback`), so the user's motion/haptics settings apply.

### 5.3 Correct reorder math

Pure function, unit-tested:

```kotlin
// final 0-based slot for a page dragged from `from` onto `to`, in the pre-move list
fun dropIndex(from: Int, to: Int): Int = to
// engine call: 1-based insertion position in the pre-removal list
fun enginePosition(from: Int, to: Int): Int = dropIndex(from, to) + 1
```

That replaces `if (to > from) to + 2 else to + 1` and matches the table in F3. Test cases: every
`(from, to)` pair for n = 1..6, asserting the resulting order equals "remove, insert at `to`".

### 5.4 State remap

```kotlin
fun remapAfterMove(i: Int, from: Int, to: Int): Int = when {
    i == from -> to
    from < to && i in (from + 1)..to -> i - 1
    to < from && i in to..(from - 1) -> i + 1
    else -> i
}
```

Applied to `doc.viewer.currentPage`, to the `selected` set, and to the lazily remembered grid index.
Rotation leaves indices alone but keeps selection. Deletion remaps `currentPage` by counting removed
pages below it, clamped.

### 5.5 Undo feedback

After a confirmed move/delete/rotate, show a snackbar with the engine's undo label and an Undo action
that calls `vm.undo(doc)`. Copy: "Page 3 moved to 5", "2 pages deleted", "Page rotated". No new engine
work.

### 5.6 Crop

Keep the existing crop preview; replace the immediate apply with the confirm dialog ("Crop this page? /
Crop all pages?"), destructive styling, and keep the existing success toast afterwards.

### 5.7 Photo editor Back

`BackHandler` gains a discard confirmation (`GlassDialog`, destructive "Discard", dismiss "Keep
editing"). Only when `changed`; an untouched photo still closes directly. Done keeps saving as now.

### 5.8 Draft safety (separate, optional last phase)

Commit inline text and the Word paragraph in `onPause()` before `save()`, mirroring what `leaveTool()`
already does. Higher risk: it changes when engine calls happen, so it lands alone, behind its own PR and
its own device test.

### 5.9 Keep text entry above the keyboard and under the bar (F16)

One mechanism for both overlays, because they already share `pageToScreen`:

1. **Measure the bar once.** `onSizeChanged` on the docked bottom column (it wraps the bar and its panels,
   so panels are covered automatically) publishes a height the viewer state can read. No hard-coded
   `BottomBarHeight + 64.dp`.
2. **One reveal function.** `ViewerState.revealForEditing(box, ime, barPx)`: scroll the minimum amount so
   the box's bottom sits at `viewH - ime - barPx - 8.dp`. If the box is taller than the space left, zoom
   out first (bounded at fit-width) and then scroll. Pure arithmetic on numbers the state already holds, so
   it is unit-testable like the reorder math.
3. **Call it from both paths.** `TextEntry` re-reveals on focus, on IME inset change and on its own height
   change as text grows; `InlineEditor` re-reveals on IME change *and* when the bar height changes, which
   is what a panel opening does.
4. **Keep the bar above the field.** Draw order already does this; the change is that the field's box is
   clamped to the reveal line so it never enters the bar's band, rather than relying on the glass to cover
   it.
5. **Never move the document coordinate.** Reveal changes `scrollX/scrollY/zoom` only; the insertion point
   stays the tapped page coordinate, so this does not touch the save contract in section 2.

## 6. Phased plan

Each phase is one PR, references the tracking issue, and is independently shippable.

| # | Change | Files | Acceptance | Tests |
| --- | --- | --- | --- | --- |
| P1 | Correct drop mapping as a pure function | `PagesScreen.kt`, new small util | Table in F3 all correct; no UI change yet | Unit tests over all `(from,to)` |
| P2 | Stable key, `animateItem`, lifted card, gap, auto-scroll, haptics | `PagesScreen.kt`, engine summary if identity comes from there | Move interpolates; gap tracks the finger; drag past the fold works; no thumbnail flash | Device: 20-page and 200-page docs |
| P3 | Remap `currentPage`, selection, grid index; undo snackbar | `PagesScreen.kt`, `AppViewModel.kt` | Reading page follows the moved page; ticks follow pages; Undo restores order | Device + unit on remap |
| P4 | Confirm infrastructure + Organize move/rotate/delete confirms | new `ConfirmRequest`, `AppViewModel.kt`, `ClearApp.kt`, `PagesScreen.kt`, strings | Nothing is written before confirm; Cancel is a no-op; destructive styling | Device: confirm/cancel each action |
| P5 | Toasts for insert; verify extract/export wording | `AppViewModel.kt`, strings | Insert says what happened; export names the folder | Device |
| P6 | Element-delete confirm + crop confirm | `AppViewModel.kt`, `Edit.kt`, crop UI, strings | Whole-element delete asks; character delete does not; crop asks | Device |
| P6.5 | Edit PDF text entry: reveal above the keyboard, clamp under the bar (F16, #197) | `ViewerState.kt`, `Edit.kt`, `ViewerOverlays.kt`, `ViewerScreen.kt` | Typing low on the page brings the box into view; a formatting panel does not hide it; the document coordinate does not change | Unit on `revealForEditing`; device: portrait, landscape, panel open |
| P7 | Office page move/delete/rotate confirms | shared with P4 path | DOCX/PPTX reorder asks | Device |
| P8 | Photo editor Back guard | `PhotoEditor.kt` | Back with changes asks; Discard discards; Keep editing stays | Device |
| P9 | Commit drafts on pause (optional) | `AppViewModel.kt` | Killed-after-pause keeps typed text | Device |

Sequencing note: P1–P3 are the visual/structural core and should land first; P4 can be built in parallel
but merges after P3 to avoid touching the same gesture code twice. P6.5 is independent of P1–P4 (it
touches no Organize code) and is placed after P6 only so the two Edit PDF changes review together; if
#197 turns urgent it can be lifted forward on its own without disturbing the rest of the order.

## 7. Verification

This workspace has no JDK, Android SDK or emulator, so Android compilation and the visual checks happen
in CI and on device, not here. Engine changes (if any) are validated with
`cargo test -p artefact-mobile` and `cargo clippy` from `engine/`, per `CONTRIBUTING.md`.

Per-phase device checklist:

- 2-page, 20-page and 200-page PDFs; portrait and landscape (2 and 4 columns).
- Move first→last, last→first, adjacent forward, adjacent backward, and drop in the gutter.
- Confirm and Cancel on move, rotate, delete; cancel must leave order, ticks and page counter untouched.
- Move the page currently being read; reopen the viewer and check the counter.
- Rotate a page, then delete it, then Undo twice.
- A read-only/content-URI PDF: confirm the working copy reorders only after confirmation and that
  write-back still happens on close.
- A DOCX and a PPTX: reorder and delete ask; typing does not.
- Photo editor: edit, press Back, Keep editing, then Done; edit, Back, Discard.
- Large document: scrolling during a drag stays smooth; thumbnails do not flash.
- Add text with a tap in the bottom third of the page: the field rises above the keyboard and stays clear of
  the bar; Done places the text where the page was tapped, not where the view moved to.
- Edit an existing paragraph near the bottom, then open Size, Font, Colour, Align and List in turn: the
  edited box stays visible above the grown bar each time.
- The same two checks in landscape and at 2x zoom, where there is less room to scroll into.
- With a hardware keyboard (IME inset 0) the box still stays clear of the bar.

## 8. Risks

- **Gesture rewrite (P2)** touches the most fragile file. Mitigation: keep the engine call and mapping in
  the pure function from P1, and land P2 with no behaviour change other than presentation.
- **Engine page identity** is a contract change. Mitigation: the client-side key list fallback keeps P2
  shippable without it; adopt the engine id as a follow-up if the maintainer prefers.
- **Confirmations can feel heavy** if applied too widely. Mitigation: the contract table is explicit;
  nothing new asks except whole-structure and whole-element actions.
- **String churn** across `values-xx` is the most likely CI failure. Mitigation: add all copy in one
  commit per phase and run the string test.

## 9. Open questions for the maintainer

1. Is the per-page stable identity acceptable as an engine summary field, or should the client keep its
   own key list for now?
2. Preferred copy/UX for the Organize confirmation: modal dialog (proposed, reuses `GlassDialog`) or an
   inline confirmation bar above the grid?
3. Should a confirmed move apply immediately to the source file (current behaviour on close/pause), or
   should Organize accumulate structural changes until the user leaves the grid? The former keeps the
   save model intact; the latter is a bigger behavioural change.
4. For Office files, is page-level reorder expected to survive round-trip through the Office writer
   (does it re-flow pages or preserve the page list)? This affects what the confirmation copy should
   promise.
5. One PR per phase as proposed, or fewer, larger PRs?

## Appendix — symbol map

```
android/app/src/main/java/com/chethan616/clearpdf/
  ui/AppViewModel.kt           closeDocument 298, saveAndClose 342, onPause 375, save 386,
                               runTool 438, leaveTool 502, commitInlineEdit 1791,
                               deleteParagraph 1938, deleteImage 2012, crop 2496,
                               writeImages 2545, extractPages 2629
  ui/ClearApp.kt               Dialogs() ~467 (read-only, link, script, bookmarks, busy)
  ui/glass/Overlays.kt         GlassDialog 106
  ui/viewer/PagesScreen.kt     keys 166, thumbs 88, drag 175-200, delete 260, rotate 264,
                               insert sheet 292-308, Done 130
  ui/viewer/ViewerBars.kt      Done/leave tool 145
  ui/viewer/Edit.kt            paragraph menu 528, image menu 772, format panels 224-260,
                               InlineEditor 575-700 (IME reveal ~590)
  ui/viewer/ViewerOverlays.kt  TextEntry 363-417 (fixed offset + imePadding, no reveal)
  ui/viewer/ViewerScreen.kt    page padding 150, overlay stack 306-313, bottom bar ~420
  ui/viewer/ViewerState.kt     pageToScreen 267, pixelsPerPoint 275, setScroll 222
  ui/viewer/WordEdit.kt        Done → stopWordEdit 136
  ui/notes/PhotoEditor.kt      done ~483, BackHandler 520
  notes/Notes.kt               debounced save 143
  res/values/strings.xml       msg_images_saved 1251, msg_saved_downloads 1150
engine/crates/organize/src/lib.rs     move_pages 517
engine/crates/automation/src/lib.rs   position/opt_position 2058-2070, page_move 311
```
