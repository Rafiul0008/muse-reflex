<p align="center">
  <img src="docs/assets/reflex-logo.png" alt="Muse Reflex" width="110">
</p>

<h1 align="center">Muse Reflex</h1>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue" alt="License: MIT"></a>
  <img src="https://img.shields.io/badge/Android-11%2B%20(arm64)-3DDC84?logo=android&logoColor=white" alt="Android 11+">
  <a href="https://musereflex.teachunder.com"><img src="https://img.shields.io/badge/Website-musereflex.teachunder.com-ff6233" alt="Website"></a>
  <a href="https://github.com/Rafiul0008/muse-reflex/releases/latest"><img src="https://img.shields.io/badge/Release-v10.0.0-071a31" alt="Release v10.0.0"></a>
</p>

<p align="center">
  <b>The #1 open-source Android alternative to OpenAI Skydive and Freefall.</b><br>
  Bound with <b>Muse AI</b> — talk in <b>Ironman Mode</b>, study with live tough Q&amp;A in <b>Muse Mode</b>, get <b>4-panel instant output</b>, and stay protected with <b>built-in Privacy Mode</b>.
</p>

<p align="center">
  <a href="https://github.com/Rafiul0008/muse-reflex/releases/latest/download/Muse-Reflex.apk"><img src="https://img.shields.io/badge/Download-Muse--Reflex.apk-071a31?style=for-the-badge&logo=android" alt="Download Muse-Reflex.apk"></a>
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

---

## Two Modes + 4 Pillars

| | |
|---|---|
| <img src="docs/assets/pillar-ironman.jpg" width="320" alt="Working Mode (Ironman Mode)"><br>**01 · Working Mode (Ironman Mode)**<br>Full Skydive-style hands-free control. Tap, swipe, type, read screen text nodes + on-device OCR, screenshot, shell, files, and clipboard. | <img src="docs/assets/pillar-muse.jpg" width="320" alt="Muse Mode"><br>**02 · Muse Mode**<br>Bound with Muse AI's mind and knowledge. Generates live tough questions and instant answers while you study — built for students and enthusiasts. |
| <img src="docs/assets/pillar-4panel.jpg" width="320" alt="4-Panel Instant Output"><br>**03 · 4-Panel Instant Output**<br>Opens 4 live panels at once: Instant Answer, Live Tough Q&A, Deep Internet Research, and Screen Action. | <img src="docs/assets/pillar-privacy.jpg" width="320" alt="Built-in Privacy Mode"><br>**04 · Built-in Privacy Mode**<br>Per-device Bearer token, Tailscale-only private networking, confirmation gates, and one-tap Privacy Mode. |

---

## What's Inside This Repository

| File / Folder | Description |
|---|---|
| `src/com/muse/reflex/` | Full Android Java source (`ServerService.java`, `ReflexAccessibilityService.java`, `MainActivity.java`, `PanelActivity.java`, `OcrEngine.java`, `WordList.java`, `BootReceiver.java`) |
| `skills/android_phone_control/` | Phone-control skill (`SKILL.md` + `skill.yaml`) so Muse applies the fast method from message #1 |
| `skills/text-node-batch-control/` | Superfast text-node batching skill (`SKILL.md`) |
| `tools/reflex-client.py` | Persistent keep-alive Python client for sub-second round trips |
| `build.sh` & `AndroidManifest.xml` | Reproducible Android build script & manifest |
| [Releases](https://github.com/Rafiul0008/muse-reflex/releases/latest) | Ready-to-install `Muse-Reflex.apk` (v10.0, arm64, Android 11+), `Muse-Reflex-Veo-Promo.mp4` & `Reflex.A-to-Z.setup.video.mp4` |

---

## Full Setup, Step by Step

### 1. Install the APK
Download `Muse-Reflex.apk` from [Releases](https://github.com/Rafiul0008/muse-reflex/releases/latest) and install it on your Android 11+ phone/tablet. Allow "install from this source" if Android asks.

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
1. **Text nodes first, always.** One `GET /screen` read extracts text, bounds, and clickability (and `POST /browser_text` extracts DOM words in ~80 ms).
2. **Reconstruct, then plan the whole sequence.** Single-letter nodes are rebuilt in order before the first tap.
3. **One batched plan on-device.** Steps (`tap_text`, `type_text`, `wait_text`, `key`, `swipe`) execute locally via `/plan`, `/planner`, or `/lines`.
4. **Instant / check / wait routes.** `/instant`, `/check`, `/wait`, and change-gated `/stream` avoid unnecessary screenshots.
5. **Persistent keep-alive client** (`tools/reflex-client.py`) + **on-device ML Kit OCR fallback** (`GET /ocr`).

---

## License & Contact

- **License:** [MIT](LICENSE)
- **Website:** [https://musereflex.teachunder.com](https://musereflex.teachunder.com)
- **Contact:** [ashique25032000@gmail.com](mailto:ashique25032000@gmail.com)
