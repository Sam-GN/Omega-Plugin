# Browser audio — sharing Omega into a meeting through a browser tab

Written 2026-12-08 as a brainstorm, before any code. A plan, not a promise: nothing here is built,
and the decision points at the end are open.

---

## 0. Status

Nothing built. The direction is chosen (option C, with a mirror of the window — §3); the first piece
of work is the spike in B1, because its answer changes the design of the page.

---

## 1. The problem

Google Meet, Zoom in a browser, and most browser meeting apps can share **a tab's audio** and little
else. Meet offers no way to share system audio on Linux at all, and on any platform its microphone
path is built for speech. The wish is to play guitar through Omega to people in a meeting and have
it reach them sounding like Omega.

The bare idea was: a ☰ item, *Open in browser*, that starts a server inside the program and opens the
default browser on a page that both plays Omega's output and lets the GUI be driven from the
browser. That is then shared into the meeting as a tab.

## 2. The options

| Option | Windows | Linux | Our work | What the meeting hears |
| --- | --- | --- | --- | --- |
| **A. Present entire screen, "Also share system audio"** | works today, but only with an output that goes through the Windows mixer: WASAPI shared or WASAPI hybrid (whose output is shared). ASIO and WASAPI exclusive bypass the mixer and Chrome hears nothing | Chrome cannot share system audio on Linux | none | good, but the meeting's own audio is in it too |
| **B. Virtual microphone** — Omega's output into a virtual device the meeting picks as its mic | needs VB-Cable or similar (`virtual-io.md` §1: Omega cannot make a device on Windows) | easy with PipeWire; the JACK backend can feed one directly | small: the Aux Send in `virtual-io.md` §2 | **poor** — see below |
| **C. Broadcast tab** — a local page that plays Omega's output, shared as a tab | yes | yes | medium | best |
| **D. The whole GUI in the browser**, driven from there | yes | yes | very large: a second front end | same as C |

**Why B sounds worse than it looks.** A meeting app runs its microphone through noise suppression,
automatic gain and echo cancellation, and Meet offers no "original sound" switch to turn them off.
Distorted guitar is gated and pumped and reverb tails are eaten. A presented tab's audio is treated
as content rather than voice and arrives much closer to what left Omega. That, and that it needs no
driver on Windows, is why C beats B for this use, even though B is less code.

**Why not D.** A second front end in HTML has to be kept in step with every pedal, every FX slot type
and every control change for ever, and it buys nothing for the sound. Rejected.

**A is worth telling users about now** — it costs nothing on Windows — but it cannot cover Linux or
ASIO, so it is a note in the manual, not the feature.

## 3. The chosen direction: C, with a mirror

C, plus a **picture of the window** in the tab, so the people in the meeting see which pedals are on,
which drive and amp are selected, and the knob values. It is a reflection only: the player works
Omega itself, and nothing in the page can be clicked to change anything.

### What the mirror shows

Judged from "the main app itself":

- **Shown:** everything inside the main window below its title bar — the device row (with MASTER,
  Start and Rec), the rhythm row and the tuner, the tool strip, both boards in split mode, the loop
  box while it is docked, and the status line. Dropdowns opened on any of those (a pedal's type, an
  FX slot's type, FEEL, SIG) are part of the main window and are shown while open.
- **Not shown:** the title bar and its ☰ menu, the window buttons, every dialog (About, Check for
  updates, licences, confirmations, file choosers), and the loop box once popped out into its own
  window — a popped-out loop box simply disappears from the mirror. Accepted.
- **It is what the player sees**, not a separate layout: the window's size, its scroll position and
  its animations. Resize the window and the mirror resizes; scroll the boards and the mirror
  scrolls. A second, independently laid-out copy of the UI would be the start of D.

### How the mirror is made: pictures, not a model

The window is **painted into an image** a few times a second and sent as video frames. The
alternative — send the state as JSON and draw it again in HTML — is D in disguise, and drifts the
first time a pedal gains a knob. Painting needs no per-control code: every pedal, slot type, amp
voice and animation is mirrored the day it is written, and looks exactly as it does in the window.

Sketch:

- A Swing `Timer` on the event thread paints the main window's `root` panel (everything under the
  title bar — `MainWindow`'s `root`) into a reused `BufferedImage`, at the display's scale so HiDPI
  text stays sharp. **Lightweight popups** (dropdowns that fit inside the window) live in the
  frame's layered pane, not in `root`, so the paint is of the layered pane clipped to `root`'s
  bounds. **Heavyweight popups** (a dropdown reaching past the window's edge) are windows of their
  own, owned by the frame: each visible one is painted on top at its offset. The ☰ menu's popup is
  excluded by its invoker, the title bar's menu button. Dialogs are never painted, because they are
  never asked.
- Paint only when something changed: a `RepaintManager` subclass that sets a flag in
  `addDirtyRegion` and otherwise defers to the default. The loop board repaints thirty times a
  second regardless, so the flag is a saving when it is not on screen, not always.
- Two images, swapped: the event thread paints one while a normal-priority encoder thread encodes
  the other with `ImageIO` (`java.desktop`, already in the bundle) and hands the bytes to the server.
- Sent as **MJPEG** — `multipart/x-mixed-replace`, one JPEG per part — which a browser shows in a
  plain `<img>` with no script at all.

**The cost lands on the event thread, not the audio thread**, and the audio thread does not care
about the event thread. What it does care about is the collector: an image a frame is allocation,
and that is why the images are reused and why the encoder's garbage is the only garbage. Measure
`realtimeRatio` with the mirror running at 64 frames before calling it done (B8).

### How the audio gets there

```
guitar ─► Omega ─► chain ─► master ─┬─► output device ─► headphones        (unchanged)
                                    │
                                    └─► BroadcastTap ring ─► server thread ─► HTTP ─► tab ─► meeting
```

- **The tap** is a lock-free ring the callback copies the finished block into, at the very end of
  `AudioEngine.render` — the buffer as it goes to the device: master, after-lanes and the click all
  in it. Its shape is `Tuner.feed`'s: one copy and one volatile store, and nothing at all while the
  broadcast is off. The engine's allocation test runs with it on. Everything in the threading
  contract applies unchanged.
- **The server thread** drains the ring and writes raw little-endian `float32` mono at the engine's
  rate as one long chunked HTTP response. A small header first says the rate. The page reads it
  with `fetch()` and a `ReadableStream`; no WebSocket, which the JDK's server does not have.
- **The page** feeds an `AudioWorklet` holding a small jitter buffer, about 50 ms. The round trip
  from Omega to the meeting is that plus Meet's own buffering, a figure a listener cannot notice.
  The player keeps monitoring through Omega's own output at its own latency.
- **Two clocks.** The browser plays on its output device's crystal, not Omega's, so over an hour the
  buffer creeps. A meeting stream does not need `ClockBridge`: the worklet drops or repeats a
  single sample at a quiet point whenever the buffer leaves its band. Opus will hide it.
- **Autoplay.** A browser will not start an `AudioContext` without a gesture, so the page opens with
  a "Click to start" overlay. One click, then present the tab.

### The page

One HTML file inside the jar: the MJPEG `<img>` scaled to fit the tab on `Theme.BACKGROUND`, the
worklet, the overlay. It cannot change anything in Omega; there is no endpoint that accepts input.

### The server

- Bound to **`127.0.0.1` only**. Never the LAN.
- Three requests: `/` the page, `/audio` the stream, `/screen` the frames. A random token in the path
  of all three, so another local process cannot guess its way in.
- Started by the ☰ item, stopped by pressing it again (the item becomes *Stop browser share*) and on
  quit. One viewer at a time; a new connection replaces the old one.
- Opening the browser: `Desktop.browse` where `Desktop.isSupported(BROWSE)` (Windows), else
  `xdg-open` (Linux, where `Desktop` is often unsupported). If both fail, the status line shows the
  URL to paste.

## 4. The work

| Item | What |
| --- | --- |
| **B1** | **Spike, first, decides B4's shape.** A twenty-line page playing a tone, presented as a tab in a Meet call, heard from a second device. Does the tab's audio reach the meeting when the page plays it to nowhere — `AudioContext.setSinkId({type: 'none'})` — or when the tab is muted? If yes, the player hears only Omega. If no, the player hears the guitar twice, the tab about 80 ms late, and needs another answer (D2). On Windows and on Linux, Chrome and Firefox. |
| **B2** | `BroadcastTap`: the ring, fed at the end of `render`, nothing when off. Allocation test with it on. |
| **B3** | The server: loopback, token, the three requests, start and stop, one viewer. |
| **B4** | The page: worklet, jitter buffer, drift, start overlay, the `<img>`. |
| **B5** | The mirror's capture: paint `root` through the layered pane, the popups, the ☰ exclusion, the dirty flag, the two images. |
| **B6** | The encoder thread and the MJPEG stream. |
| **B7** | The ☰ item, the browser launch with its fallback, an on-screen sign that a broadcast is running (D9). |
| **B8** | Measure: `realtimeRatio` at 64 frames with the full chain and the mirror running, on Windows and Linux. The CPU the encoder takes. |
| **B9** | Documents: `manual.md` (the item, presenting a tab in Meet, option A as a tip), README's *Network* section, `CONTRIBUTING.md`, `UpdatePanel.PROMISE`, `CLAUDE.md`, the CHANGELOG. |

## 5. Decision points, for later

- **D1 — The network promise.** README, CONTRIBUTING, the About dialog and
  `NoNetworkOutsideUpdaterTest` all say the program touches the network only on the two update
  presses. A loopback server is a socket, so the promise is broken as written. The case for it:
  loopback only, started only by a press, stopped by a press. If yes: the promise is reworded
  everywhere it appears, and the new package (`org.example.broadcast`, say) joins the test's
  allowlist with a test of its own that it binds only to loopback.
- **D2 — The player hearing the tab.** Answered by B1. Fallbacks if `setSinkId` and muting both fail:
  play the tab to a device nobody listens to, or monitor through the tab and give up Omega's
  latency while sharing.
- **D3 — Drift handling.** Drop and repeat a sample (proposed) or a small resampler in the worklet.
  Decide after hearing the first.
- **D4 — The device row in the mirror.** Shown by the judgement above, so MASTER and Start are there,
  but it names the player's interfaces. Show it, blank the device names, or leave the row out.
- **D5 — The click in the stream.** The tap takes what the player hears, so the metronome goes to
  the meeting. Keep it, or tap before the click is mixed.
- **D6 — Frame rate and format.** 15 frames a second of JPEG at high quality proposed. PNG keeps the
  text exact at more CPU; Meet re-encodes either way.
- **D7 — A pointer.** Paint a dot where the mouse is, so viewers see what the player reaches for.
- **D8 — The server.** `com.sun.net.httpserver` (needs `jdk.httpserver` added to `portableModules`)
  or a hand-written one on a `ServerSocket`, about 150 lines for three requests.
- **D9 — The sign that it is on.** A lamp on the strip, a line in the status bar, or both. Something
  must say it, since a server is running.
- **D10 — Port.** Random each time (proposed; the tab must be reopened per session) or fixed, so a
  tab or bookmark survives a restart.
- **D11 — The popped-out loop box.** Gone from the mirror (accepted for now). Later: composite its
  window under the main one.
- **D12 — Stereo.** The engine is mono, so the stream is mono. Widen it only when the engine widens.
- **D13 — When the stream stops.** The page keeps the picture and plays silence, or says
  "Omega stopped". Proposed: silence, since the mirror already shows Start.
