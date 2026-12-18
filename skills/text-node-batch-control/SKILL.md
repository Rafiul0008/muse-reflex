# Text-Node Batch Phone Control

Use this method for fast Android phone control whenever the accessibility
tree exposes the screen's text and controls. It replaces repeated
screenshot-read-decide cycles with one full text read, one complete plan,
and one batched execution.

## Core principle

- A screenshot shows only the visible viewport. The accessibility tree
  often contains the full underlying content, including items below the
  fold, off-screen rows, and text split into single-letter nodes.
- Read that full tree once, reconstruct the complete content locally, decide
  the whole sequence, and send it to the phone as one batch. The phone then
  executes locally without waiting for a new decision after every step.
- Read the screen again only at a genuine decision point, on a genuinely
  new screen, or once at the end to verify the result.

## Procedure

1. Check the control connection first. Restart your own forwarders or
   reconnect the device yourself if they have died; do not hand setup steps
   back to the user.
2. Fetch the full accessibility node tree in one call. Keep each node's
   text, content description, bounds, class, clickability, and — critically
   — its original order in the returned list.
3. Extract every relevant label and control, including off-screen ones.
   Prefer tap-by-text or live node bounds over remembered coordinates.
4. When text arrives as single-letter nodes, reconstruct words from the
   returned node order, not by sorting on bounds alone: off-screen bounds
   can be capped at the screen edge, so sorting by position scrambles later
   rows. Use bound gaps only to find word boundaries — a wider horizontal
   gap than normal letter spacing, a row change, or a horizontal jump back
   to the left edge marks a new word.
5. Verify the reconstruction before acting: the item or word count must
   match what the screen claims, boundaries must produce real words, and
   duplicates must be genuine repeats rather than parsing artefacts. If the
   count does not match, re-parse or fall back; never act on a guess.
6. Decide the entire action sequence before the first tap. For navigation,
   map every target label from the extracted tree and batch the predictable
   steps with on-device readiness waits (wait for text, package, or screen
   change) instead of fixed sleeps. Cap in-batch waits around 1.5–2 seconds
   so a miss fails fast.
7. Execute as one batch through the planner, line-by-line, or instant route
   as appropriate. For fast typing, focus the input first, then send the
   whole text in one on-device loop, one word at a time with a separate
   space key event after each word; sending many words in one text string
   can merge them.
8. Verify once at the end: re-read text nodes for the expected end state,
   or take one screenshot when the result is visual. Report only the
   verified result.

## Where this applies

- Any app or web page whose content and controls appear in the
  accessibility tree: lists, forms, menus, messages, settings, search
  results, long text, and multi-step navigation with predictable screens.
- Long content that would otherwise need many scroll-and-screenshot cycles:
  extract it all from the tree in one read instead.
- Known tasks in known apps: combine the extracted labels with the saved
  per-app layout so the whole task is one plan with one final check.

## Fallbacks, in order

1. Text nodes first, always.
2. Parallel OCR when nodes miss canvas or custom-view text. Never prefetch
   in the background; it consumes battery.
3. Screenshot only for genuinely visual content, unclear OCR, or icon-only
   screens after nodes fail. Default 700px wide, quality 60.
4. If the same approach fails twice, change method instead of retrying
   blindly. If a batch fails midway, stop and inspect the live screen
   before sending anything else.

## Limits to state honestly

- Some apps expose little or nothing in the accessibility tree (canvas
  editors, games, some web views). There the method degrades to OCR or
  screenshots and whole-task speed drops; say so instead of promising the
  fast rate.
- Dynamic content can change between the read and the batch. Re-verify
  labels that could have moved, and never tap a list row by position alone.
- Duplicate labels need bounds or surrounding context to disambiguate.
- Speed inside one batch is not whole-task speed. App loading, new-screen
  decisions, and network relay time still count; never quote the batch
  rate as the task rate.

## Safety and pace

- Stop means stop immediately: cancel queued plans and taps, send nothing
  further, and confirm the screen is still. If the user touches the screen,
  pause and resume only when asked.
- Keep a human-looking pace on real apps and sites (typing near 100 words
  a minute, clicks near 100 a minute). Machine-burst rates are only for
  speed tests the user explicitly asks for, because they can trigger bot
  detection.
- Accuracy before speed: verify the exact end state — correct item, exact
  value, text landed — before reporting done.
- Apply this method from the first action of every phone task without
  being reminded. The user should never have to re-teach it.

## Browser panel (Gecko) typing — verified 2026-12-18
- Extract words with `POST /browser_text` (DOM words + innerText), ~80ms for 100 words; no screenshot/OCR needed.
- Type via elevated shell only: `input text '<word>'` + `input keyevent 62` (space), 0.03s sleeps, batches, verify `.word.active` cursor after each batch. Non-elevated shell input fails (INJECT_EVENTS); `%s`-joined chunks merge words in Gecko.
- Result verified: Monkeytype words 100 in browser panel — 309 WPM, 100% accuracy.
- Faster (2026-12-18, explicit speed test): one elevated shell command for all 100 words, no sleeps, no mid-batch verification — 623 WPM, acc 100% displayed, raw 664, consistency 89%, 9s (Monkeytype words 100, browser panel). 0.01s sleeps gave 549 WPM. Restart via Tab+Enter keyevents 61/66, then poll /browser_text for 100 words.
