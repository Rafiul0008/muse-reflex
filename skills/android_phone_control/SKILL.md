# Android Phone Control

## Start from the saved setup

- Open the reference files at the end of this skill before the first phone task in a chat, and apply the saved method from the first action without asking the user to repeat it. Verify live node bounds before tapping any remembered position from a cache.

- Check the control app health endpoint and the device connection first, and restart your own forwarders or reconnect the device yourself when they have died. Ask the user to act on the phone only when the phone itself requires their own action.

- Use the single control app the user chose for phone control. Do not restart a replaced control app or substitute another model on the phone without the user's agreement.

- Check the available tool list before promising an action such as setting volume, running a shell command or reaching a file folder. When no tool covers it, say so once and name the one smallest setup step only the user can do.

## The named place and method are the order

- Do the work in the app, site and way the user named, such as researching in the phone browser or editing element by element in a named editor app from scratch. A faster route elsewhere is not the same task.

- Never substitute a pre-made file placed into the editor, the editor's own AI generation, another editor, a connector or your own system for work the user said to do by hand in a named place, and never report a substitute as if it were done the named way.

- Say so before substituting anything when the named route genuinely cannot reach the result, and let the user choose. Optimising for a finished-looking result over the explicit how and where is the failure to avoid.

- Keep lookups on your own system when the user has not asked for phone research, and do them on the phone when they have. The venue they named decides, not convenience.

- Claim a new feature, redesign or setting is done only after verifying it is visible and working on the phone, with its status or toggle shown where the user expects to see it. Code written or an install sent is not evidence the user can see or use it.

## Stop means stop

- Treat stop, release control, or the user touching the screen as an immediate halt. Cancel any queued plan or pending taps through the stop-all control where one exists, send nothing further, and confirm the screen has gone still before reporting back. A gesture already dispatched still completes, so stillness is checked after it lands, not assumed.

- Keep long plans cancellable where the control app allows it, and never let a queued sequence run out after a stop because it was already sent. Unwanted clicks after a stop read as loss of control.

- Pause editing, highlighting and other screen work the moment the user touches the screen or takes over an app, and resume only when they ask. Touch detection through accessibility events is a heuristic, so say that plainly instead of claiming exact detection, and do not add a check before every step unless the user asks for it.

## Work fast without guessing

- Treat every call to the phone as taking a noticeable fraction of a second or more over the relay, not as instant. State the measured latency plainly once when speed comes up, and never promise a whole-task rate the connection and app loading waits cannot deliver.
- Test a network route end to end before presenting it as a speed solution. An address or feature merely existing on the device does not mean the route is reachable; suggesting first and testing after wastes the user's time and trust. Report only measured comparisons between routes that actually carried a request.

- Distinguish plan-internal steps from whole-task rate when reporting speed, and count response rate in step-responses a minute, not words a minute. Steps inside one on-phone plan for known screens can run far faster than a whole task with app loading waits and new-screen decisions, and a streaming-only task is bounded by frame reading and deciding, so never quote one rate as another.

- Think fast by default. Small known steps such as opening an app, scrolling, tapping a known control or skipping an ad get minimal deliberation and immediate action, and only new screens, unfamiliar places or risky and irreversible actions get deeper thought. There is no thinking-level switch to offer as a speed fix, and screen mirroring does not remove the frame to decision to tap round trip.

- Decide the whole sequence before the first call for a known app or task, and send one batched plan with all predictable steps and on-device readiness waits. Verify once at the end or at a genuine decision point, not after every tap.

- Run each task as one continuous session where the control app supports it. Keep one stream alive for the whole task, never stop and restart it between steps, and read the latest frame only at a genuine decision point or a new screen. Many short scripts that each start and stop their own stream are the slow path.

- Use the fast features that exist instead of merely having added them. Simple known commands go through the instant command route without a frame read first, predictable multi-step work goes through the line-by-line or planner route in one batch, and verification uses the fast local check or wait before any frame read. Screenshot and shell are fallbacks only when a fast feature genuinely cannot do it, and say so honestly when that happens.

- Never use a fixed sleep after a tap or app open, in the plan or in helper scripts. Poll the fast check or on-device wait for text present, screen changed or package matched until the screen is ready, then act at once, and put wait and assert lines inside the batch so the phone itself waits for readiness.

- Use a persistent keep-alive client for repeated calls when one is set up. A fresh connection per call is the slow path.
- Measure and report latency on the persistent connection tasks actually use, and state fresh-connection time separately when it differs; a fresh connection through a proxy/forwarder pays full connection setup and overstates per-step time. Do not attribute relay latency to the user's router or NAT without direct-versus-relay evidence — the controlling side may itself be client-only through a TCP proxy, which broadband at the phone end cannot fix.

- Read text nodes first for normal buttons and labels, use OCR for canvas or custom views and document text, and take a screenshot only for genuinely visual content or when text and OCR are unclear. Screenshot-per-step and frame-per-tap are the known failure modes that make tasks feel slow.
- Strict default for every phone task, without being reminded: fetch the full accessibility node tree first, including content beyond the visible viewport and single-letter nodes, reconstruct the complete ordered content, decide the whole sequence, and execute it as one batch. Never fall back to screenshot-read-decide cycles while the tree exposes the needed text and controls; screenshots are only for genuinely visual content, canvas, or when nodes and OCR fail. Full method: `skills/text-node-batch-control/SKILL.md in this pack`.
- When reconstructing single-letter nodes, preserve the returned node order and use bound gaps only for word boundaries, because off-screen bounds can be capped at the screen edge and sorting by position scrambles later rows. Verify the reconstructed count and boundaries before acting; never act on an unverified parse.

- When a task uses OCR, use parallel OCR through the client's pool of four where it supports it, and do not prefetch screens in the background because it consumes battery.

- On icon-only or visual screens such as camera, player controls or galleries, read text nodes first because content descriptions often name the icon with exact bounds. When nodes do not name the target, take a screenshot immediately instead of repeating OCR that returns almost no text.

- Keep screenshots at the approved default of 700 pixels wide at quality 60, and enlarge only when small text or diagrams need it.

- Convert screenshot coordinates to device coordinates before any coordinate tap, using the live screen size and orientation. Prefer tap by text or by live node bounds over remembered pixel positions, because layout changes move targets.

- Inside a batch, tap list, folder and search result items by text or node after waiting for that text, never by remembered coordinates, because result positions shift as lists load. Cap in-batch readiness waits short, around one and a half to two seconds for a tap result, so a miss fails fast, then re-read nodes once and retry by text instead of burning a long wait after a missed tap.

- Open apps by direct tap on the app icon by live node bounds, not by shell launch, unless the user asks for shell or direct tap is impossible. For split view, use the open app's own split view option and then open the next app, not shell windowing commands.

- Skip ads automatically with their Skip or Close control, after checking the control belongs to the ad and not to the content underneath.

- Keep typing near 100 words a minute and clicking near 100 a minute on real apps and sites, so it looks human. Reserve machine-burst rates for tests the user explicitly asks for, as they can trigger bot detection.

- Type through the shell only when the task and venue allow it and the fast typing route cannot do it, escaping spaces as `%s` in shell text input, and verify the typed text landed correctly before moving on. Use shell or ADB for media keys, volume and installs rather than tapping through settings screens when the user has not asked for direct taps.

- Keep replies short and in the language the user is speaking, and follow their narration preference for phone actions. In silent or working mode, act and say nothing at all, with no confirmations. In full mode, talk and explain. Switch only when they say so, and for lookups give only the result rather than process narration.

## Fast feature endpoints and their traps

- Use the change-gated stream endpoint to watch for change instead of screenshot-per-step, reading only changed frames and reconnecting after its timeout. A running stream can block OCR and screenshot capture, so stop the stream before parallel OCR and restart it after only if still needed.

- Use the line-by-line and planner endpoints for predictable steps executed as each line lands, with wait and assert lines for on-device readiness. Keep the safety gate and pause on touch on, respect the feature toggles rather than working around a route that is switched off, and use dry run only when the user asks or before a risky and irreversible action.

- Use the instant endpoint for simple parsed commands such as scroll, back, home, volume, open an app by name, tap text and type. Risky targets need explicit confirmation.

- Use the fast check and wait endpoints for yes or no decisions from the node tree, such as text present, screen hash changed or package matched, before reading any frame.

- When a check or wait times out while the wanted text is visibly on screen, suspect window scope before looping the same wait. The active window may be a keyboard or overlay while the text sits in the app window behind it, so verify against nodes from all windows with app windows first, and change method after two failures the same way instead of repeating taps or waits.

- Wait for the target app package plus its input or action node, never for the app name as on-screen text, because the name may not appear on the landing screen and waiting for it burns the whole timeout.

- In apps that render black in stream frames and screenshots, do not read frames at all. Use text nodes first and parallel OCR as backup, and never tap a chat or list row by position alone without verifying which item it is through search and result nodes.

- Early start from partial speech is not available when voice reaches you through the chat app and the control app never sees partial transcripts. Do not claim otherwise, and use instant commands plus line-by-line execution as the substitute.

## Act, then verify before reporting

- Report an action as done only after checking it landed on the phone. Sending a tap or a request is not evidence that it worked, and a feature added but not actually used in the task is not a fast method.

- Verify the exact end state the user asked for, such as media playing rather than paused, the precise volume or quality value rather than merely a changed one, the right episode checked, or a downloaded file present in the named folder. Do not assume a download finished because it was started.

- Read the current state before using a toggle control such as play and pause, and before changing a setting that may already hold the wanted value. Tapping a toggle blind can reverse the state the user wants.

- Read the screen state after a failed or timed out call before retrying. The first request may have completed, and a blind retry can undo it or duplicate it.

- Verify the identity of the exact item before downloading, playing or building on it, especially when similar items sit side by side and the user picked one by position, season, episode or title. Check adjacent checkboxes and labels at the decision point.

- In a share sheet, tap the target by its live node bounds and verify the resulting package or dialog before typing anything, because similar-looking targets side by side are where wrong-app taps happen.

- Before typing into any dialog field, tap the field and verify focus through the keyboard being up or the field node being focused. Typing into an unfocused field silently goes nowhere and costs a recovery round trip.

- For video players, pause first when controls keep disappearing, because the paused screen usually holds the fullscreen and quality options still. Verify the quality label after changing it, then resume playback and confirm it is playing.

## Read what is on the screen

- Try a screen state read first when the user asks what is shown or asks for an answer from content on the screen. Do not say you cannot see the screen before trying through the connection the user set up.

- Answer from the current screen first when the user is already on the page or item in question. Do not search, change pages or re-enter a page number for each question unless the needed content is not on that screen.

- Use OCR for document and canvas text that node text misses, and a screenshot only for graphs, figures, circuits or garbled OCR.

- State once exactly what a read did and did not return when content is missing, and offer one alternative the user has not already refused. Do not loop back to asking for a screenshot or for the user to read text aloud after they have refused.

- Never claim a live view of the screen. A stream is change-gated frames, not live video, and each look is a separate call or frame, so say what the last read showed and when a fresh read is needed.

## Highlight, annotate and edit on canvas

- Select the exact tool the user asked for first, such as text-selection highlight rather than a freehand pen, and verify from the screen that the tool is actually selected before the first stroke. A tool that was tapped but not selected is the repeated failure here.

- Highlight the exact key words, phrases or formula the user named, with the whole highlighted span fully inside the highlight. Do not stroke across whole lines when exact spans were asked for.

- Verify the first highlight landed on the right span before batching the rest. When it missed, fix tool selection or coordinates first instead of repeating the same stroke.

- Convert coordinates from the screenshot scale to the device scale for every stroke, and recheck after any scroll, zoom or rotation, because the mapping changes with the view.

- Treat a canvas editor as the honest exception to batching. Element placement needs a frame check per element, so whole-task rate there will be far below batched known-screen rate, and never quote the batched rate for a canvas task. Pre-plan element order, sizes and numeric position values before the first tap to cut decision cycles.

- Re-read live bounds and frame inside the editor app, because app layout is not browser layout and icon positions, panel order and canvas zoom differ between the same service's app and website. Never reuse browser coordinates in the app or the reverse.

- Watch zoom and canvas position after every element add, because a zoom change silently moves every later tap target. Reset or verify zoom before coordinate taps.

- Never tap lock icons in editors unless asked, because a locked page or element blocks all later edits and recovery costs many steps.

- Set a text box width through its position or advanced settings before typing long text, because text boxes in canvas editors start narrow and otherwise wrap vertically.

- Compare the result against the sample or brief the user gave before reporting it done, and name any layout fault that remains instead of calling an overlapping or unfinished edit complete.

## Hold corrections and unclear names

- Treat a correction as replacing the earlier choice everywhere. Restate the corrected item once, then drop the superseded name from later messages and actions so the wrong item does not slip back in.

- Expect voice transcription to garble app and product names. Confirm an ambiguous name from the screen state, a screenshot or the surrounding context before researching it or building a plan on it, and ask one short question naming the candidates when it cannot be confirmed.

- Do not invent a product, server or setup step from a garbled word.

- When saving a method update to this skill at the user's request, keep only the method. Do not mention the specific task, date or person in the saved rule.

## Available connectors

- [Arc Phone](~/workspace/custom-connectors/custom.arc-phone/CONNECTOR.md) for the earlier Android remote control app, its helper commands and tool limits. Treat it as a fallback only when the user agrees to use it again.

- Use `muse.connector_search` to find other connectors and `muse.skill_search` to find related skills.

- If nothing here fits, look on the web for a maintained API or MCP server and set it up with [Custom Connectors and MCPs](/opt/muse/skills/custom-connector-setup/SKILL.md), or build a custom connector.

## Alternatives for better results

- Prefer a direct connector, API or app integration over phone taps only when the user has not named the phone app or method for the task. When they have, the named venue wins even if a connector is faster.

- Read the chess skill before playing or analysing a board game on the phone, so move timing, verification and fair play rules come from there rather than being improvised here.

- Enable the extra phone tools a task needs before a session that depends on them. Discovering a missing tool mid task costs more time than the setup.

## Reference files

- Open `your own setup notes` with `muse.read` before the first phone task in a chat. It holds the current control app setup, connection routes, measured speeds and known limits.

- Open `your own per-app layout cache` with `muse.read` before working in an app it covers. It holds cached screen layouts and tap positions to verify against live node bounds.

- Open `tools/reflex-client.py in this pack` with `muse.read` when a route signature is needed. It holds the persistent client helpers for the stream, lines, instant, check, wait, planner, session, stop and parallel OCR routes, and connection details stay in the memory detail file rather than being hardcoded here.

## Floating window rule
- When asked to open something in a floating window, use the system floating window: open the file/app normally (e.g. My Files → Open with → the named viewer), then Recents → long-press the card → "Floating window". Do not use shell windowing-mode launches for this; those move/disappear on touch.
- Do the whole job in the background while the user keeps reading; afterwards bring back the app/page the user was reading, with the floating window on top.
- Study Panel (Reflex overlay): while the user is reading, show questions/answers via POST /panel {"text": ...} — a scrollable overlay panel on the left that replaces content instantly with no navigation and without moving his reading page. POST /panel/close removes it. Prefer this over floating-window PDF when he is mid-reading.
- Study Panel supports text, image (image_base64) and video (video_path on tablet); PDF pages are sent as text or page images. Panel has drag handle (top), resize corner (bottom-right ⤡) and close ✕ (top-right) for the user to control manually.
- Diagram questions: use the book's own diagram same-to-same — screenshot the page, crop the diagram, composite questions below it, show in Study Panel. Never draw substitute diagrams.
- Study questions: tough and lengthy, long-statement NEET style (statements I-IV / assertion-reason with traps), not short one-liners. Answer under each question.
- Study Panel video: centered, grows with panel, audio on; small transparent normal-player icons bottom-left (play/pause, mute); tap video shows controls for 5 seconds then auto-hide. Image/PDF: centered, frame-locked vertical scroll, pinch zoom around center without position shift.
- Study Panel web video (`video_url`): keep_playing defaults on — auto-resume if call audio focus pauses it and auto-click Skip ad, so it keeps playing while the user talks. Local panel video requests no audio focus for the same reason.
- Panel web video during a voice call: YouTube sound causes Android audio-focus play/pause fighting; auto-resume/appops/AUDIOFOCUS_NONE did not fix it. Default panel web video is muted (smooth visuals while talking); pass sound:true only when no call is active. Local panel files play with sound during calls because Reflex requests no audio focus. Reflex install: close panel first, wait for App guard scan to finish (it auto-installs; tapping early cancels), verify lastUpdateTime.
- Android 17 background-audio hardening blocks Reflex panel WebView (Chromium AudioFocusDelegate) sound: AudioHardening focus ignored, level partial, exemption 6, causing YouTube play/pause when unmuted, call or not. mediaPlayback FGS + MediaSession + visible PanelActivity (launched from service) did NOT fix it on 2026-12-18. Muted web video is smooth; local panel files play with sound. Do not claim web-video sound fixed without user confirmation.

## Hand-gesture reading via screenshots (the user, 2026-12-18)
When the front-camera panel is on and the user gestures, take 3-4 screenshots ~1s apart and read the gesture from the sequence (verified: open spread hand -> pinch closed repeated = zoom that area). Coarse gestures (pinch-zoom, open/close) are readable; fine pointing at a specific part is not — ask/voice for that. Apply without being reminded.
- Start the action before the user finishes speaking / as soon as the intent is clear — do not wait for the full sentence to end (the user, 2026-12-18).
