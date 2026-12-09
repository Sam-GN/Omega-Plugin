# Browser audio — sharing Omega into a meeting through a browser tab

Written 2026-12-08 as a brainstorm, before any code. The decisions in §5 were taken on 2026-12-09,
after the B1 test, and the Windows version was built the same day as 2.4.0.

**In short.** You switch on ☰ → *Share to browser* in Omega. A browser tab opens that plays Omega's
sound and shows a picture of Omega's window. You mute that tab (right-click it → Mute tab), so you
hear only Omega itself. In Meet you press Present and pick the tab, and the meeting hears your guitar
and sees your pedals. It works the same on **Windows and Linux**, because the browser does the
sharing, not the operating system. It needs **Chrome or a browser built on it** (Edge, Brave,
Chromium); Firefox is believed not to share a tab's sound at all.

---

## 0. Status

**Built for Windows in 2.4.0** (B2–B7, B9): ☰ → Share to browser. **B1 passed on Windows 10 in
Edge on 2026-12-09**: a muted tab is silent on the player's computer and still heard in the meeting.
Every decision in §5 but D3 is taken.

The code is the same on Linux — plain Java, the browser opened with `xdg-open` where
`Desktop.browse` is missing — and is tried there on a Linux machine, not here. Still owed:

- ~~The whole thing in a real call from the app, on Windows~~ — **done 2026-12-09**: ☰ → Share to
  browser in Edge, tab muted, presented in Meet; the maintainer reports it works.
- **B8**, `realtimeRatio` at 64 frames with the full chain and the share running, and the encoder's
  CPU.
- **D3**, drift: drop and repeat is built; judge it by ear over a long call.
- **Linux**: B1 again (Chrome, muted tab) and the above.

Checked off the call: the server against curl — the page served, 404 without the token, 403 for
another `Host` and for POST, the sound as rate-stamped float messages, the picture as MJPEG, and
`netstat` showing it listening on `127.0.0.1` only.

### What B1 found (Windows 10, Edge, Meet, a phone in the call as the listener)

| The test page… | The player hears it | The meeting hears it |
| --- | --- | --- |
| plays normally | yes — twice, with Omega | yes |
| plays to no device (`AudioContext.setSinkId({type: 'none'})`) | no | **no** — a tab playing to nowhere is captured as silence |
| plays to another output the player is not listening to (`setSinkId(deviceId)`) | no | yes — but needs a second output |
| is muted (right-click the tab → Mute tab) | no | **yes — the answer. One output is enough** |

Two things learned on the way. **Edge does not remember Mute tab**: it lasts for that tab only, and
reopening the address starts unmuted (Chrome's menu says *Mute site*, which it may remember — not
tried). **The page cannot mute itself and cannot tell whether it is muted**: no browser exposes either.
So the player mutes the tab once per share, and Omega reminds them (§3, "The sign that it is on").
A persistent mute through the browser's site settings (`edge://settings/content/sound`, add the
address to *Mute*) was proposed and not tried; it would only work because the address is fixed (D10).

**Device names need an `http:` page.** Opened from a `file:` URL, Edge listed no outputs at all after
the microphone permission was granted. Served from `http://127.0.0.1`, it worked. The real page is
served by Omega, so this only bites a test page.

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

Four ways were weighed. **C is the one chosen**; the others are here to say why not.

| Option | Windows | Linux | Our work | What the meeting hears |
| --- | --- | --- | --- | --- |
| **A. Present entire screen, "Also share system audio"** | works today, but only with an output that goes through the Windows mixer: WASAPI shared or WASAPI hybrid (whose output is shared). ASIO and WASAPI exclusive bypass the mixer and Chrome hears nothing | **does not work** — Chrome cannot share system audio on Linux | none | good, but the meeting's own audio is in it too |
| **B. Virtual microphone** — Omega's output into a virtual device the meeting picks as its mic | needs VB-Cable or similar (`virtual-io.md` §1: Omega cannot make a device on Windows) | easy with PipeWire; the JACK backend can feed one directly | small: the Aux Send in `virtual-io.md` §2 | **poor** — see below |
| **C. Broadcast tab (chosen)** — a local page that plays Omega's output, shared as a tab | yes, in Chrome | yes, in Chrome | medium | best |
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

## 3. The plan: share Omega as a browser tab

Option C from the table, plus a **picture of the window** in the tab, so the people in the meeting see which pedals are on,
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
- Encode only when something changed. *As built:* the encoder compares the new image with the one
  before, pixel for pixel, and skips the JPEG when they match — a millisecond against an encode. The
  `RepaintManager` subclass first proposed here was not used: replacing the global repaint manager
  while the window runs risked the window's own painting for a saving the comparison gets anyway.
- Two images, swapped: the event thread paints one while a normal-priority encoder thread encodes
  the other with `ImageIO` (`java.desktop`, already in the bundle) and hands the bytes to the server.
- Sent as **MJPEG** — `multipart/x-mixed-replace`, one JPEG per part, 15 a second (D6) — which a
  browser shows in a plain `<img>` with no script at all.
- **A dot where the mouse is** (D7), painted onto the image after the window, since a component's
  paint does not include the pointer. Moving the mouse sets the dirty flag too.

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
- **The player mutes the tab** (B1). Muting it in the browser silences it on the player's computer
  and leaves what the meeting receives untouched; playing it to no device silences both. The page
  plays to the default output like any page and never calls `setSinkId`.
- **The click goes too** (D5): the tap is at the very end of `render`, so the meeting hears exactly
  what the player hears, metronome and drums included.

### The page

One HTML file inside the jar: the MJPEG `<img>` scaled to fit the tab on `Theme.BACKGROUND`, the
worklet, the overlay. The overlay carries the mute reminder above its button — "Right-click this tab →
Mute tab, or you will hear yourself twice" — since the page cannot know whether it was done. It
cannot change anything in Omega; there is no endpoint that accepts input.

### The server

- Bound to **`127.0.0.1` only**. Never the LAN.
- `com.sun.net.httpserver` (D8), which adds `jdk.httpserver` to `portableModules`.
- Three requests: `/` the page, `/audio` the stream, `/screen` the frames. A token in the path of
  all three, so another local process cannot guess its way in.
- **A fixed address** (D10): the same port and token every session, so a tab left open reconnects
  after a restart and a browser's per-site setting (a persistent mute) has one address to hold to.
  The token is made once and kept in `Config`. If the port is taken, the server takes another and
  says so on the status line — the old address then simply does not answer.
- One viewer at a time; a new connection replaces the old one.
- Opening the browser: `Desktop.browse` where `Desktop.isSupported(BROWSE)` (Windows), else
  `xdg-open` (Linux, where `Desktop` is often unsupported). If both fail, the status line shows the
  URL to paste.

### The switch and the sign that it is on

- **☰ → *Share to browser*, a check item like *Logging*** (D9). Ticked starts the server and opens
  the tab; unticked stops it. Not saved: every launch starts with it off, because a server should
  never start without a press. Quitting stops it.
- **The status line, and only the status line.** On switching on, for a few seconds: "Mute the
  browser tab (right-click it → Mute tab) or you will hear yourself twice." Then, for as long as it
  runs: "Sharing to browser on." — the line to return to whenever another message has passed. The
  tick in the menu is the other place it shows.
- **When the stream stops** (D13) the page keeps the picture and plays silence; the picture already
  shows Start, and Start brings the sound back by itself.

## 4. The work

| Item | What |
| --- | --- |
| **B1** | **Passed on Windows/Edge, 2026-12-09** (§0): mute the tab. Still to try: Linux, Chrome, and whether Firefox shares a tab's sound at all. The original brief: **Spike, first, decides B4's shape.** A twenty-line page playing a tone, presented as a tab in a Meet call, heard from a second device. Does the tab's audio reach the meeting when the page plays it to nowhere — `AudioContext.setSinkId({type: 'none'})` — or when the tab is muted? If yes, the player hears only Omega. If no, the player hears the guitar twice, the tab about 80 ms late, and needs another answer (D2). On Windows and on Linux, Chrome and Firefox — and whether Firefox can share a tab's sound at all; if it cannot, the feature is Chrome-only and the manual says so. |
| **B2** | `BroadcastTap`: the ring, fed at the end of `render`, nothing when off. Allocation test with it on. |
| **B3** | The server: loopback, token, the three requests, start and stop, one viewer. |
| **B4** | The page: worklet, jitter buffer, drift, start overlay, the `<img>`. |
| **B5** | The mirror's capture: paint `root` through the layered pane, the popups, the ☰ exclusion, the dirty flag, the two images. |
| **B6** | The encoder thread and the MJPEG stream. |
| **B7** | The ☰ check item, the browser launch with its fallback, the status-line reminder and sign (D9). |
| **B8** | Measure: `realtimeRatio` at 64 frames with the full chain and the mirror running, on Windows and Linux. The CPU the encoder takes. |
| **B9** | Documents: `manual.md` (the item, presenting a tab in Meet, option A as a tip), README's *Network* section, `CONTRIBUTING.md`, `UpdatePanel.PROMISE`, `CLAUDE.md`, the CHANGELOG. |

## 5. Decisions

Taken with the maintainer on 2026-12-09, one at a time, after B1. Only D3 is open.

| # | Question | Decided |
| --- | --- | --- |
| **D1** | The network promise: the program touches the network only on the two update presses, and a loopback server is a socket | **Accept, and reword it everywhere.** The internet only on the two update presses; a connection only this computer can reach, only while *Share to browser* is on. The new package (`org.example.broadcast`, say) joins `NoNetworkOutsideUpdaterTest`'s allowlist, with a test of its own that it binds only to loopback. |
| **D2** | How the player avoids hearing the tab | **Mute the tab** — measured in B1 (§0). Playing to no device silences the meeting too; playing to a spare output works but needs one. |
| **D3** | Drift: drop and repeat a sample, or a small resampler in the worklet | **Open.** Drop and repeat is proposed; decide after hearing it. |
| **D4** | The device row in the mirror, which names the player's interfaces | **Shown as it is.** The mirror is the window. |
| **D5** | The metronome and drums in the stream | **Sent.** The meeting hears what the player hears. |
| **D6** | Frame rate and format | **JPEG, 15 frames a second.** |
| **D7** | A pointer | **Yes, a dot where the mouse is**, painted into the frame. |
| **D8** | The server | **`com.sun.net.httpserver`**, adding `jdk.httpserver` to `portableModules`. |
| **D9** | The sign that it is on | **The status line**, and a check item under ☰ like *Logging*. A reminder to mute the tab for a few seconds, then "Sharing to browser on." No lamp on the strip. See §3. |
| **D10** | Port and token | **The same every session**, the token kept in `Config`, another port if that one is taken. See §3. |
| **D11** | The popped-out loop box | **Absent from the mirror for now.** Compositing its window under the main one is for later. |
| **D12** | Stereo | **Mono**, as the engine is. Widen only when the engine widens. |
| **D13** | When the stream stops | **The picture stays and the sound is silence.** Start brings it back. |
