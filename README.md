<p align="center">
  <img src="docs/assets/reflex-logo.png" alt="Muse Reflex" width="110">
</p>

<h1 align="center">Muse Reflex</h1>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue" alt="License: MIT"></a>
  <img src="https://img.shields.io/badge/Android-11%2B%20(arm64)-3DDC84?logo=android&logoColor=white" alt="Android 11+">
  <a href="https://musereflex.teachunder.com"><img src="https://img.shields.io/badge/Website-musereflex.teachunder.com-ff6233" alt="Website"></a>
  <a href="https://github.com/Rafiul0008/muse-reflex/releases/latest"><img src="https://img.shields.io/badge/Release-v10.115-071a31" alt="Release v10.115"></a>
</p>

<p align="center">
  <b>The #1 open-source Android alternative to OpenAI Skydive and Freefall.</b><br>
  Bound with <b>Muse AI</b> — talk in <b>Ironman Mode</b>, study with live tough Q&amp;A in <b>Muse Mode</b>, get <b>4-panel instant output</b>, and stay protected with <b>built-in Privacy Mode</b>.
</p>

<p align="center">
  <a href="https://github.com/Rafiul0008/muse-reflex/releases/latest/download/Muse-Reflex-v10.115.apk"><img src="https://img.shields.io/badge/Download-Muse--Reflex--v10.115.apk-071a31?style=for-the-badge&logo=android" alt="Download Muse-Reflex-v10.115.apk"></a>
  &nbsp;
  <a href="https://musereflex.teachunder.com"><img src="https://img.shields.io/badge/Live%20Site-musereflex.teachunder.com-ff6233?style=for-the-badge" alt="Visit Website"></a>
</p>

<p align="center">
  <img src="docs/assets/flow-hero-1.webp" alt="Muse Reflex — Open-source voice and screen agent for Android" width="680">
</p>

## Promo Video

<p align="center">
  <video src="https://github.com/Rafiul0008/muse-reflex/raw/main/docs/assets/muse-reflex-veo-promo.mp4" controls width="680"></video>
</p>

<p align="center">
  <a href="https://github.com/Rafiul0008/muse-reflex/releases/latest/download/Muse-Reflex-Veo-Promo.mp4">Download Muse-Reflex-Veo-Promo.mp4</a> · <a href="docs/assets/muse-reflex-veo-promo.mp4">View in repository</a>
</p>

---

## Why Muse Reflex?

**Muse Reflex** brings **Skydive-level** and **Freefall-level** voice & screen automation to Android — and goes further by binding directly with **Muse AI**'s mind and knowledge.

| Feature | Muse Reflex | OpenAI Skydive | Freefall |
|---|---|---|---|
| **Platform** | Android 11+ (arm64) · *Mac/Win/Linux soon* | macOS | macOS |
| **Monthly Plan** | **$0 / month** (MIT Open Source) | $100 – $500 / month | $0 / month |
| **Working Mode (Ironman Mode)** | Yes — taps, swipes, types, scrolls, shell, MCP | Yes | Yes |
| **Muse Mode (Live Tough Study Q&A)** | Yes — real-time exam Q&A while you study | No | No |
| **4-Panel Instant Output** | Yes — 4 live tabs at once (Answer, Q&A, Research, Action) | Single stream | Single stream |
| **Built-in Privacy Mode** | Yes — one-tap on-device privacy lock | Cloud-managed | On-device |
| **Hyper-local Web Research** | Yes — even tiny village cricket tournament results | Standard search | Model-dependent |

<p align="center">
  <img src="docs/assets/just-say-it-launch.png" alt="Just say it — Voice-to-action comparison between Skydive on desktop and Muse Reflex on Android" width="680"><br>
  <sub><i>One voice instruction to real on-device action — Skydive-style voice &amp; screen control brought to Android.</i></sub>
</p>

| Feature Comparison | Pricing &amp; Platform Comparison |
|---|---|
| <img src="docs/assets/voice-control-side-by-side.png" width="340" alt="Voice control side by side — Skydive (Desktop, Voice and text, On-screen annotations, Eligible ChatGPT plans) vs Muse Reflex (Android, Voice and text, Four live panels, Free, open source)"><br>**Capabilities at a glance** · Desktop annotations vs. Android four-panel open-source control | <img src="docs/assets/voice-pricing-final.png" width="340" alt="Voice control side by side pricing — Skydive from $100/month vs Muse Reflex $0/month open-source app"><br>**Open-source economics** · **$0/month** MIT app (separate AI service fees may apply) |

---

## Two Modes + 4 Pillars

| | |
|---|---|
| <img src="docs/assets/pillar-ironman.jpg" width="320" alt="Working Mode (Ironman Mode)"><br>**01 · Working Mode (Ironman Mode)**<br>Full Skydive-style hands-free control. Tap, swipe, type, read screen text nodes + on-device OCR, screenshot, shell, files, and clipboard. | <img src="docs/assets/pillar-muse.jpg" width="320" alt="Muse Mode"><br>**02 · Muse Mode**<br>Bound with Muse AI's mind and knowledge. Generates live tough questions and instant answers while you study — built for students and enthusiasts. |
| <img src="docs/assets/pillar-4panel.jpg" width="320" alt="4-Panel Instant Output"><br>**03 · 4-Panel Instant Output**<br>Opens 4 live panels at once: Instant Answer, Live Tough Q&A, Deep Internet Research, and Screen Action. | <img src="docs/assets/pillar-privacy.jpg" width="320" alt="Built-in Privacy Mode"><br>**04 · Built-in Privacy Mode**<br>Per-device Bearer token, Tailscale-only private networking, confirmation gates, and one-tap Privacy Mode. |

---

## What's New in v10.115

**Muse Reflex v10.115** (`versionCode 126`) turns the device into a high-speed, on-device routed and guarded execution engine with multi-brain support:

- **Prediction System (`/speculate`)**: Send speculative branch plans (`{when_text, steps:[...]}`) to the tablet before the target screen arrives. The device watches UI events locally (120 ms wait) and executes the matching branch immediately with zero extra cloud round-trip.
- **Gated `live_frame` Streaming (`LiveStream` / `live_frame` / `/stream`)**: High-FPS MediaProjection screen streaming for games, video, and canvas tasks, gated by `visual=true` with a per-client budget (120 frames / 10 min) and automatic idle pause/resume.
- **Emergency Screenshot with Audit & Quota (`screenshot`)**: Standard cap of 2 screenshots / 10 min; passing `emergency=true` with `emergency_reason` (≥ 12 chars) unlocks +3 emergency captures / 10 min logged to `mcp-emergency-audit.log` (still overridden by Privacy Mode).
- **Subtitle-Only Reply & Instant Native Redirect Bubble (`subtitle`, `voice_next`, `/say`, `/bubble`)**: Displays compact status/response text in a top overlay pill beside the logo. Tapping the pill opens a native rounded reply bubble that queues instructions on `/voice/next` and redirects straight into Muse chat.
- **Brain Selector (`Muse` / `Codex` / `Antigravity`)**: Switch or pre-select the active AI brain in Settings and inspect status via `/health`, with connection/verification checks and a `never_silent` fallback policy keeping Muse active until the selected brain connects.
- **Fast Dispatch, Tablet Router & Medium Router (`/fast`, `/tablet_router`, `/decide`, `/router`)**: On-device ~2–3 ms command classification and execution for simple verbs (`home`, `back`, `open <app>`, etc.) plus multi-step Medium Router rules (search + tap first result, open URL, panel + URL, volume %, alarms) without per-step cloud turns.
- **Route Memory Replay (`route` / `/route`)**: Save verified multi-step workflows with `end_must_have` assertions and replay them on-device with zero re-deciding.
- **Numbered Targets & OCR Pseudo-Targets (`targets`, `tap_target`)**: Single-read compact numbered tappable targets that automatically merge on-device ML Kit OCR pseudo-targets on sparse or canvas screens, with live label verification before tapping.
- **Streamed & Guarded Batch Plans (`plan2`, `/lines`, `/steps`)**: Execute 3–8 predictable steps in one guarded batch with `pre.must_have` preconditions, `wait_text` readiness checks, `expect_text` assertions, popup/ad guards, structured problem packets on miss, and `next_state` / `diff` verification.
- **Future Tap by Name (`future_tap` / `/tap_future`)**: Wait for a UI label to appear and tap it immediately on arrival without client polling loops.
- **Stroke Engine (`stroke` / `/stroke`)**: Play continuous curved handwriting and drawing stroke batches natively on-tablet in a single call.
- **Live Floating Panels, Hidden Display & Ad Blocking (`PanelActivity`, `HiddenDisplay`, `CursorOverlay`, `assets/adblock`)**: Multi-panel floating workspace (Study Panel, Panel 3, Browser Panel, Panels 4–6, Front Camera Panel) with Brave-style YouTube/website ad blocking, virtual hidden display sessions, and live visual cursor indicator.
- **Global Protocol Enforcement Gates (`fast_policy`, `mcpGate`, `safety_gate`)**: Built-in `mcpGate` enforcing duplicate-read blocking (8 s window on unchanged screens), `visual=true` + quota checks on `screenshot` / `live_frame` / `ocr`, foreground package & self-typing guards (`expect_package` / `ai.antigem`), `wait_ms < 500` in legacy `/plan`, and elevated-paste checks.

---

## Highlight: Antigravity & Codex On-Device (No Tailscale Needed)

> [!TIP]
> **New in v10.115:** You do **not** need Tailscale, a tunnel, or a cloud relay when your AI agent runs directly on the same Android phone or tablet (for example inside **AntiGem**). Local agents connect straight to Reflex over `127.0.0.1` for fast, Skydive-like screen and voice/subtitle control — while remaining a distinct Android implementation rather than a clone of macOS Skydive.

### How Local Mode Works (Same Device)
- **Zero Tailscale / Zero Tunnel:** When the agent runs on the same device as Muse Reflex, all MCP calls stay on loopback (`127.0.0.1`) via the local MCP bridge. **Tailscale is only needed when the agent runs on a separate machine** (such as Muse in the cloud) reaching your phone or tablet remotely.
- **Private Local Token:** Your per-device Bearer token stays in a **private local file** on the device (never pasted into chat, checked into git, or committed to config/repo).
- **Codex & Antigravity Bridges:**
  - **Codex** connects through AntiGem's local MCP server (reading auth headers from a private local helper/token file).
  - **Antigravity** connects through its local `stdio` bridge to the local Reflex server over `127.0.0.1`.
- **Brain Selector (`Muse` / `Codex` / `Antigravity`):** Open **Muse Reflex → Settings → Brain** and select **Muse**, **Codex**, or **Antigravity** to choose the active brain (`never_silent` keeps Muse active until a newly selected brain connects).
- **Full Fast Toolset Included:** Once connected, Codex or Antigravity immediately gets Reflex's on-device speed tools:
  - Numbered `targets` (with auto-merged OCR pseudo-targets) and on-device `ocr`
  - Tap-by-name (`tap_text` / `tap_target`) and `future_tap`
  - Gated `live_frame` streaming
  - Streamed & guarded batch plans (`plan2`, `/lines`, `/steps`)
  - Speculative prediction (`/speculate`)
  - Floating live panels (`PanelActivity`) and the native `stroke` engine

---

## What's Inside This Repository

| File / Folder | Description |
|---|---|
| `src/com/muse/reflex/` | Full Android Java source (`ServerService.java`, `ReflexAccessibilityService.java`, `MainActivity.java`, `PanelActivity.java`, `LiveStream.java`, `HiddenDisplay.java`, `HiddenHelper.java`, `CursorOverlay.java`, `OcrEngine.java`, `WordList.java`, `BootReceiver.java`, `Token.java`) |
| `assets/` | Bundled browser extensions & overlays (`adblock/`, `cursor/`, `messaging/`) |
| `skills/android_phone_control/` | Phone-control skill (`SKILL.md` + `skill.yaml`) so Muse applies the fast method from message #1 |
| `skills/text-node-batch-control/` | Superfast text-node batching skill (`SKILL.md`) |
| `tools/reflex-client.py` | Persistent keep-alive Python client for sub-second round trips |
| `build.sh`, `AndroidManifest.xml`, `NOTICES.md` | Reproducible Android build script (`v10.115`, `versionCode 126`), manifest & third-party notices |
| [Releases](https://github.com/Rafiul0008/muse-reflex/releases/latest) | Ready-to-install `Muse-Reflex-v10.115.apk` / `Muse-Reflex.apk` (v10.115, arm64, Android 11+), `Muse-Reflex-Veo-Promo.mp4` & `Reflex.A-to-Z.setup.video.mp4` |

---

## Full Setup, Step by Step

### 1. Install the APK
Download `Muse-Reflex-v10.115.apk` (or `Muse-Reflex.apk`) from [Releases](https://github.com/Rafiul0008/muse-reflex/releases/latest) and install it on your Android 11+ phone/tablet. Allow "install from this source" if Android asks.

### 2. Open the app once
Open **Muse Reflex**. The local HTTP/MCP server starts automatically on port **`8765`**.
The screen shows server status, IP address(es), accessibility status, and **your per-device token** (generated on first launch). Tap **Copy token** to copy it.

### 3. Enable Accessibility (required)
In the app tap **"Open accessibility settings"** → Installed apps → **Muse Reflex** → turn ON.
*(On Android 13+, if greyed out: Settings → Apps → Muse Reflex → ⋮ → **Allow restricted settings**, then enable again.)*

### 4. Recommended Grants
- **Display over other apps** — for the floating 4-panel tabs and tool-call indicator.
- **All-files access** — so Muse can list/read shared storage (`Download`, `Pictures`, etc.).
- **Shizuku** (optional) — tap **"Request Shizuku permission"** for elevated shell (`uid 2000`) speedups.
- **Battery:** set Muse Reflex to **Unrestricted** so Android does not kill the server.

### 5. Connect Privately with Tailscale
Install **Tailscale** on your phone and on the machine where your Muse runs, signed into the same Tailscale network. Your phone gets a `100.x.x.x` address. **Never expose port `8765` to the public internet.**

### 6. Give IP + Token + Skills to Your Muse
Tell your Muse:
> My Muse Reflex is at `http://100.x.x.x:8765`, token is `<paste token>`.
> Test `GET /health` with header `Authorization: Bearer <token>`.

Or connect via MCP:
- **MCP URL:** `http://100.x.x.x:8765/mcp`
- **Header:** `Authorization: Bearer <paste token>`

Upload both skill files from `skills/` (`skills/android_phone_control/SKILL.md` and `skills/text-node-batch-control/SKILL.md`) to your Muse for instant batched execution.

---

## How the Superfast Response Works

Instead of slow `screenshot → model → 1 tap → screenshot` loops:
1. **Route & replay first.** `fast_dispatch` / Tablet Router (~2–3 ms), Medium Router (built-in multi-step rules), and Route Memory (`route`) handle known commands and workflows locally with zero extra model turns.
2. **Compact targets + OCR pseudo-targets.** `targets` extracts numbered tappable targets in one read and auto-merges on-device ML Kit OCR pseudo-targets (`OcrEngine`) on sparse/canvas screens; `early_scan` and `diff` avoid duplicate reads.
3. **Guarded & speculative batches on-device.** `plan2`, `/lines`, `/steps`, `future_tap`, `stroke`, and `/speculate` execute multi-step plans, handwriting batches, and predicted branches locally with precondition checks and `next_state` verification.
4. **Gated visual capture only when needed.** Change-gated `live_frame` / `/stream` handles real-time visual tasks under quota, while `screenshot` is reserved for genuinely visual fallbacks (with audit-logged emergency quota).
5. **Persistent keep-alive client** (`tools/reflex-client.py`) + **global protocol enforcement gates** (`mcpGate` / `fast_policy`).

---

## License & Contact

- **License:** [MIT](LICENSE)
- **Website:** [https://musereflex.teachunder.com](https://musereflex.teachunder.com)
- **Contact:** [ashique25032000@gmail.com](mailto:ashique25032000@gmail.com)
