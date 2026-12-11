# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

A standalone realtime guitar effects processor with a Swing GUI. Audio comes in from a selected
capture device, runs through a rearrangeable chain of pedals — gate, compressor, EQ, gain,
overdrive, an amp capture, a cabinet, FX slots, delay, reverb — then a master volume, and goes back
out to a selected playback device. **Split mode** adds a second board fed the same input and summed
with the first. **Loop mode** adds a loop box above the boards: four lanes of a minute, recorded
after the master and played back either under the guitar or into the start of the chain.
`docs/WhatsDone.md` records what has been delivered.

Despite the name, this is **not** an IntelliJ Platform plugin — "plugin" here means a guitar effect.
`build.gradle.kts` applies `kotlin("jvm")` and `application`; there is no `plugin.xml` and no
IntelliJ Platform dependency. Don't assume IDE APIs are on the classpath.

**Public at `https://github.com/Sam-GN/Omega-Plugin` since 2026-10-15** — the URL `ui/Licences.kt`
and README.md name, because GPLv3 §6 needs a binary's source to be reachable. `.github/workflows/`
holds a build workflow (Windows and Ubuntu 22.04, the latter also packing and smoke-testing the
AppImage) and a release workflow that runs only after the build has passed on both, then packages the
Windows zip and the Linux AppImage in parallel and publishes both in one draft. The Ubuntu version is
the AppImage's glibc floor — do not move it to `-latest`. **Every push to
`main` is a release**: the version in `build.gradle.kts` becomes the tag, so every change bumps it
and adds a CHANGELOG entry, and the workflows fail a push that does not.

The first run found `gradlew` committed without its executable bit. Windows cannot set one on the
file, so git has to be told directly: `git update-index --chmod=+x gradlew` after any re-add of the
wrapper. `git ls-files -s gradlew` should read `100755`.

**Committing and pushing are the maintainer's, never an agent's.** Do the work, leave it in the
working tree, hand over the commands.

### The other documents

`CHANGELOG.md`, `README.md`, `CONTRIBUTING.md`, `manual.md` and this file are at the root — the
manual since 2.0.9, so a reader finds it beside the README rather than a folder down. `CONTRIBUTING.md` is
the short version of this file written for a stranger — the rules that get a patch turned down, and
nothing about why the code is shaped the way it is. When a rule here changes and it is one of those,
change it there too; when it is not, leave that file alone. Everything else is in `docs/`, and the
split there is worth knowing before adding to it — three different kinds of document that must not
be confused with each other:

| File | What it is |
| --- | --- |
| `manual.md` (at the root) | **The user manual**, written for a player who has never used the program: every control, every pedal, every menu item, and what to do when it goes wrong. The one document here meant for users rather than maintainers — README.md and the About dialog (`Licences.MANUAL_URL`) link to it. **When a control changes, change it here too.** Its table of contents links to its own headings, the one place in these documents a markdown link is allowed, because an anchor survives a move. `docs/manual.md` is a one-line note saying where it went, kept because every About dialog from 1.7.2 to 2.0.8 opens that path. |
| `docs/known-issues.md` | **Defects in code that already ships.** Nothing speculative. Each entry is a shortcoming in something a user can switch on today. |
| `docs/linux-compat.md` | **The Linux work plan**, numbered `F1`–`F11` against workstreams `W1`–`W7`, mostly built in 1.1.0. Its §0 is the current status and overrides the plan text below it. AppImage is the chosen format. |
| `docs/low-latency-backend.md` | The design behind the `AudioBackend` seam. History rather than a plan — the seam it describes is built. |
| `docs/virtual-io.md` | Routing Omega into and out of other applications. |
| `docs/browser-audio.md` | **Sharing Omega into a browser meeting**, items `B1`–`B9` and decisions `D1`–`D13`. A local page that plays Omega's output and mirrors the main window as pictures, shared as a tab in Meet. Built in 2.4.0 as ☰ → Share to browser; its §0 is the current status and what B1's test in a real call found. |
| `docs/WhatsDone.md` | What has been finished, against the original requirements. |
| `docs/update-check.md` | The plan Check for updates was built from, in 1.8.0. History now: its header lists where the build departed from it. The rules it produced are under "Check for updates" below. |
| `docs/zero-dropouts.md` | **The dropout work**, items `Z1`–`Z7`: what was measured on one Linux laptop and the plan from it. Its §0 is the current status. |
| `docs/mac-impl.md` | **The macOS work plan**, items `M1`–`M9` and tests `T1`–`T13`, written 2026-11-02 before anything had run on a Mac. Its §0 is the current status and overrides the plan text below it. Apple Silicon only, unsigned by decision, a zipped `.app` that replaces itself the way the AppImage does. |
| `docs/pickup-optional.md` | **The Electric slot type**, built in 2.5.0: what separates a nylon string from an electric, measured on one recording, what each part does about it, and what is still open. Names no guitar model, on purpose; keep it so. |
| `docs/theme-optional.md`, `docs/profile-optional.md`, `docs/instrument-sampler.md` | **Proposals for things nobody has promised.** Written to review later. Do not treat as commitments or as a backlog. The last is the instrument sampler — a captured note played chromatically from a keyboard, and the guitar as its controller. |

Nothing in any of them is a markdown link — every cross-reference is prose in backticks, which is
what made moving them into `docs/` cost nothing. Keep it that way. The manual's own table of
contents is the one exception, noted above.

## Build and run

Use the Gradle wrapper (Gradle 8.10.2). On Windows/PowerShell use `.\gradlew.bat`; the Bash tool can
use `./gradlew`.

```powershell
.\gradlew.bat build          # compile + test + fat jar + launchers
.\gradlew.bat run            # launch the GUI, with the right JVM flags
.\gradlew.bat test
.\gradlew.bat test --tests "org.example.audio.LoopbackProbeTest"
```

**Java 21+ and ZGC are part of the product, not a preference.** The audio callback is an attached
Java thread and cannot opt out of a safepoint, so the collector decides whether a 1.45 ms deadline
holds. Measured at a 64-frame ASIO buffer with the full pedal chain and an allocation flood on a
side thread: **G1 moved 97.2 % of realtime, generational ZGC moved 100.0 %**. The 2.8 % G1 lost is
audible, and — this is the trap — `deadlineMisses` was **0 in both cases**, because a collection
stalls the thread *between* callbacks rather than making a callback slow. `realtimeRatio` is the
counter that catches it; watch that one.

Flags live in `gcArgs` in `build.gradle.kts` and reach `gradlew run` and the generated start scripts
through `applicationDefaultJvmArgs`. A manifest cannot carry VM options, so **`java -jar` gets none
of them** — hence `build/libs/omega.bat` and `omega.sh`, written next to the fat jar by the
`launchers` task. `Main.collectorWarning()` checks at startup and says so rather than running badly
in silence. If you add a diagnostic entry point, route it through the launchers or it will measure
the wrong JVM.

### Headless diagnostics

```
omega.sh --list-backends                                  # what loaded, what didn't, and why
omega.sh --list-devices                                   # devices per backend
omega.sh --selftest [--backend=asio] [--buffer=128] [--chain] [--split] [--stress] <in> <out> [secs] [--tone]
omega.sh --measure  [--backend=asio] [--buffer=128] <in> <out> [secs]
```

- `--list-backends` is the fastest answer to "why is it 200 ms on this machine".
- `--selftest` runs the real engine through the real seam. `--chain` enables every module that runs
  without a file on disk — everything but NAM, with the IR pedal on a synthesised cabinet and the
  amp on its four-stage voice — with the EQ's five bands all active and an FX slot set to Pitch Shift,
  which is the heaviest thing a slot can hold, plus the rhythm section running 16ths at 240 BPM and
  the loop box with three lanes playing (one through the boards) and a fourth recording. It is the
  only way the DSP cost gets measured; without it you are testing the
  device path alone. **Keep it in step with the shipping chain**: it drifted to four pedals once and
  spent several versions quietly measuring less than half the app. `--split` runs that chain on a
  second board as well, summed, which is the application's split mode and its worst case without a
  file on disk.
  `--stress` floods the heap from a side thread — an idle machine holds almost any buffer size, so
  this is what separates "runs" from "stable". `--tone` emits 1470 Hz instead of passing the input
  through; without it the chain is empty and it is safe to point at speakers.
- `--measure` is the only number that is not somebody's claim. Patch a lead from the output back
  into the input and it reports the true cable-to-cable round trip; see `LoopbackProbe`.
- `--version` prints one line, touching no device and no display. The updater runs a new AppImage
  with it before replacing anything; see "Check for updates".
- `--check-update` prints what About's Check for updates would say. **The one network request a
  headless run can make.** Its exit code is about reaching GitHub, not about the answer: both
  workflows run it from the AppImage, and a bundle whose runtime cannot complete the TLS
  handshake (the `jdk.crypto.ec` trap, below) fails there and nowhere else.

There is no linter or formatter configured.

## Architecture

Five packages under `src/main/kotlin/org/example/`. Three are layered strictly `ui -> dsp <- audio`;
the fourth, `update/`, is called by `ui` and imports nothing from `dsp` or `audio` beyond the OS
check — see "Check for updates" below; the fifth, `broadcast/`, is called by `ui`, reads
`audio/BroadcastTap` and nothing else of the engine — see "Share to browser" below. The three:

- **`audio/`** — the backend seam and the callback body.
  - `AudioBackend.kt` defines the seam: a **duplex stream driven by one clock**, callback-driven,
    mono float in and out. `Backends` is the registry and the fallback ladder, ordered by
    `BackendId.rank`; on Windows since 2.3.4: ASIO, ASIO hybrid, WASAPI hybrid, WASAPI exclusive,
    WASAPI shared, Java Sound — so a first run without an ASIO driver starts on WASAPI hybrid.
  - `audio/asio/` — the primary path on Windows. `IASIO` is reached by walking its COM vtable by
    hand through JNA; there is no Steinberg SDK and there must never be one (licence).
  - `audio/wasapi/` — exclusive, event-driven, two endpoints and two clocks. Three backends from
    one class, a mode per direction: exclusive, shared, and since 2.2.0 **hybrid** — the input
    exclusive, the output shared at `IAudioClient3`'s shortest period (`WasapiHybridBackend`).
    Hybrid exists because an exclusive output can hide latency: a Cirrus Logic SoundWire laptop
    output reported a 4 ms buffer while its own `IAudioClock` showed 102 ms written and not played,
    at every size, and 2.4 ms through the engine at 96 frames. **Exclusive and shared keep their
    own endpoint modes** — hybrid is a separate choice so no machine's output path changes. What
    they share is the join between the clocks: **since 2.3.0 every WASAPI mode joins its clocks
    with `audio/ClockBridge`, which never splices a sample** — hybrid first, exclusive and shared
    once measured on the Pocket Master (two devices on exclusive: 12 splices and 45 dropouts a
    minute before, none spliced and 4 dropouts after; one device: 2 splices before, none after, at
    4.7 ms more round trip, which the bridge's 0.7 ms resampler delay, 1 ms safety margin and 3 ms
    starting allowance account for). The rule that decided it: a fix goes wherever the defect
    exists, measured, and nowhere it does not. The bridge is sized by the output's wake — its
    period, not its buffer, on a shared output (`renderWakeFrames`). The
    capture thread writes the input at its own rate, timestamped as it lands; the render thread
    reads exactly what the wake wants through `dsp/SincInterpolator` at a ratio of nominal times
    `1 + c`, so the one resampler does the C conversion and the drift together. `c` comes from a
    slow PI loop on the level measured as if the input arrived continuously (the sawtooth would
    otherwise alias against the output's period), and the level's target is learned from the
    input's lateness. **Two rules the hardware taught, both with tests that fail without them:**
    the target never drops below the floor plus the worst lateness seen this session plus 1 ms,
    and drops at all only after a quiet minute — the first build lowered after ten seconds, walked
    the allowance to zero and dropped out at the next late packet (13 in ten minutes against a 6 ms
    spike every 20 s); and a level held 8 ms over the target for 30 ms is a backlog, the late
    packets of a stall landing after the refill, and is cut with a 3 ms crossfade rather than
    drained at 2000 ppm, which kept it as delay for half a minute. The input's timing is logged
    (longest gap, packets over 2 and 5 ms late), so a dropout report says what the device did.
    It replaced `LowPointRegulator`, which steered by deleting or repeating
    single samples and mistook a USB input's lateness for drift: 12 565 splices and 20 dropouts in
    88 s on a Pocket Master into a Cirrus output. `ClockBridgeTest` drives it with simulated clocks
    and **measures the sound** — a 1 kHz tone's broadband noise, 107 dB down where splicing gave 28
    — and a test that the measure fails the old behaviour. ALSA's converted input uses the bridge
    too, below 512 frames (see `audio/alsa/` below); Java Sound is measured separately (see "Java Sound only"). Since 2.2.1 exclusive also
    **reports** that hidden delay: the render thread reads `IAudioClock` 32 times after 100 settled
    wakes (preallocated, before the period is written), and `WasapiStream.format` adds the median
    excess over the reported output latency as `StreamFormat.hiddenOutputLatencyFrames`. The window
    polls `format`, so no event is fired — `onFormatChanged` re-prepares the chain and must not be
    used for a figure that changes nothing the DSP sees.
  - `audio/hybrid/` — **ASIO hybrid** (2.3.0): an ASIO input and WASAPI hybrid's output, joined by
    `ClockBridge`. Composed, not reimplemented: `AsioBackend` opens the driver as always with a
    callback that writes the input into the bridge and the interface's outputs silence, and
    `WasapiBackend.openRenderOnly` runs a `WasapiStream` with an external bridge and no capture
    thread (`externalBridge`; null for every WASAPI mode, which then behaves exactly as before).
    Devices are both backends' lists under `asio:` and `out:` ids. `BackendId.ASIO_HYBRID` is
    appended to the enum, not inserted — inserting `WASAPI_HYBRID` once cost `ALSA` its place.
    **The bridge tells holes from lateness**: a dropout raises the target only if the audio came
    late; a hole — reported by a WASAPI input from its capture timestamps (`noteHole`), or judged
    by an ASIO one's delivery falling short after it resumes — adds nothing, since no latency would
    have covered audio that was never captured. Built after the Pocket Master's input was measured
    pausing 15-72 ms on every driver, plain ASIO included, on a laptop on battery with USB
    selective suspend on; ASIO's health line now reports its longest gap between callbacks, the
    only figure that shows a one-clock pause.
  - `audio/jack/` — Linux's primary path, and PipeWire's through its JACK library. One clock, the
    server's realtime thread, so it is shaped like ASIO. Each client owning hardware ports is a
    device. `JackLibrary` tries PipeWire's shim **by path** before the system `libjack.so.0` when
    PipeWire is running: Debian and Ubuntu ship it off the library path, and a machine with jack2
    installed and no `jackd` would otherwise find the wrong one and give up.
  - `audio/alsa/` — Linux's always-present rung: `Default` through the sound server, or `hw:`
    straight to a card. Capture and playback are separate `BackendDevice`s (`in:`/`out:` ids),
    because `capabilities()` must know which direction it is answering for. The thread is ours.
    `joinFor` picks the join, each from a measurement (2.3.1). One clock — one card, or `default` both
    ways (`clockOf`) — runs in lockstep (read a period, render, write). **Two clocks at one rate**
    keep that loop, paced by the input, with `DriftFollower` resampling what is *written* by a few ppm
    to hold the audio in hand at its starting level: 32 frames, no cushion. **Never drive that pair
    from the output**: 2.3.0 did, and PipeWire at 44.1 kHz on a 48 kHz graph stopped taking audio at
    291 queued frames against the 256 the loop waited for — silence, with every counter clean. The
    level is `snd_pcm_delay`, since the queue alone moves in the server's lumps; a jump beyond the
    queue relearns it. A **converted input** runs `outputDrivenLoop`: below 512 frames a
    `ClockBridge`, stamped by `snd_pcm_htimestamp` on CLOCK_MONOTONIC, and from `RESERVOIR_FROM`
    up 2.2.4's fixed-ratio `Resampler` into `CaptureReservoir`, which splices but does not drop out
    where the bridge did. `StallWatch` stops a stream that writes nothing for two seconds. The
    follower was played on hardware once and read -250 ppm, unsettled (`zero-dropouts.md` Z3); `known-issues.md` §5 says what to check.
    `DropoutCounters` (2.3.2) counts late periods, split by the thread's own CPU time, and an output
    found empty; the last stays out of `xruns`, since a server's lumps can do it without a gap.
  - `audio/linux/` — `LinuxRt` (realtime via `SCHED_FIFO`, else rtkit over D-Bus) and
    `LinuxPlatform` (the OS check). **They are separate on purpose**: `LinuxRt` declares JNA
    interfaces, so touching it loads JNA, and the OS check is what has to work when JNA does not.
  - `audio/javasound/` — the bottom rung, always available. The old `pump()` loop, priming, line
    sizing and `CushionRegulator` all live here now, because they are answers to Java Sound's
    behaviour and to nothing else.
  - `AudioEngine` is now just the callback body plus lifecycle. `LoopbackProbe` measures true
    round-trip latency. `Pcm` is Java Sound's codec; other backends have their own.
- **`dsp/`** — `AudioProcessor` implementations plus `EffectChain`. All DSP works on **mono float
  samples in [-1, 1]**, in place; conversion happens only at the device boundary. `Biquad` is the
  shared second-order section (`Eq`, `DeEsser`); `FxSlot` is a module that holds one instance of
  every type it offers and runs whichever the dropdown selects.
  - **`dsp/rhythm/`** — the metronome. **The one thing here that generates audio rather than shaping
    it**, which is why `Transport` is not an `AudioProcessor` and not in `EffectChain`: those model a
    pedal the guitar passes *through*, and a click routed through the overdrive and the reverb would
    be absurd. `AudioEngine.render` mixes it in **after** `chain.process`. See "Adding to the rhythm
    section" below before touching it.
  - **`dsp/loop/`** — the loop box. `Looper` is four `Lane`s and one playhead, driven by three calls
    the engine makes around the chain each block; also not an `AudioProcessor`, because it touches
    the signal in two places. See "Loop mode" below.
  - **`dsp/tuner/`** — the tuner. `Tuner` is a ring the callback copies the dry input into and a
    `PitchTracker` a UI thread reads it through; it touches no audio at all. See "The tuner" below.
- **`ui/`** — Swing. `Knob`, `ToggleSwitch`, `LevelMeter` and `BeatLamps` are custom-painted
  `JComponent`s; `EffectPanel` builds one pedal from any `AudioProcessor` by reflecting over its
  `parameters` list. `Board` is one pedal board — its effect instances, its `EffectChain`, its
  `ChainBoard`, and the per-board state that used to be fields of `MainWindow` (which file the NAM
  loaded, which FX slot is first) — and exists twice, because of split mode. `BoardStack` holds the
  `Stackable` panels in the scroll view: the `LoopBoard` above, the first board, the second board
  below. `ToolStrip` is the band between the top bars and the stack with the eye, the loop and the
  fork; `LoopWindow` is the frame the loop board moves into when popped out. `MainWindow` keeps what
  there is one of: the master, the device bar, the session, the presets, the looper.

  **The window opens in its final shape.** Anything the saved session changes about the picture —
  the eye, loop mode — is applied in the constructor with no animation (`refreshVisibility` snaps
  while the board has no width; `setLoop(atOnce = true)`), because there is nothing on screen for
  a fade to start from, and a fade that starts from nothing eases every pedal out of a point. The
  sound itself is restored after the first paint, for the NAM warm-up. The entrance is the logo:
  `Splash` holds it in a small frameless window from the moment `main` reaches Swing, dead centre
  of where the window will be, the window's glass-pane veil paints the same logo at the same point and lifts
  over `VEIL_MILLIS`, logo out and window in, and the splash is dismissed on the veil's first tick,
  not on `windowOpened`, which arrives while the event thread is still busy behind it. Both
  surfaces draw through `Splash.paint`, which is what keeps them in register. Only the GUI path
  shows it. **Where the window will be is remembered** (1.9.0): `WindowPlacement` keeps the normal
  bounds and the maximised flag in `Config.mainWindow`, `MainWindow` applies them before it is shown
  and `main` centres the splash on the same point, so the two stay in register on a second monitor.
  The place is used only if a hand's width of the title bar is inside some monitor's work area —
  `WindowPlacement.resolve`, tested against fake monitors — and otherwise the window is centred as
  on a first run. The pop-out goes through the same class.

  **Linux takes a different route to the same picture, and Windows must not be moved onto it.**
  X11 maps a window and asks for its paint later, as an event of its own, so on Linux: the splash
  and the frame get `Theme.BACKGROUND` as their native background (unset, X11 shows white);
  `main` builds the window only after `Splash.whenPainted`; the restore runs off the veil's first
  paint rather than an `invokeLater` that could beat it; and `liftVeilSettled` holds the veil until
  nothing in the window has moved for `VEIL_QUIET_MILLIS`, then fades a snapshot. Early frames
  there cost 45-65 ms against Windows' few, so the restore's pedal animations used to outlast the
  fade and play out in jumps. Quiet is judged by component events, not paints — the loop board's
  lanes repaint thirty times a second regardless. Every branch is behind `LinuxPlatform.isLinux`.

  **Borrowed components have to be opted in by name, one at a time.** The dark look is applied per
  instance — `DarkComboBoxUI.install(...)`, `DarkMenu.popup()`, `DarkTextField.style(...)` — not
  through UIManager keys, because Nimbus paints most controls through *painters* in its defaults that
  ignore the component's own colours. A new combo, popup or text field therefore arrives looking like
  stock Nimbus until it is added to those calls, and beside the styled ones that reads as a rendering
  fault. It has already happened once: the rhythm row shipped in 1.0.49 with two silver combos, a
  grey popup and a black bar across the tempo field.

  `DarkTextField.installClickAwayCommit` is on the toolkit rather than per field, so it reaches the
  editors built on demand. It moves focus and nothing else — every field here commits on `focusLost`,
  so moving focus *is* Enter, and firing the action too would commit twice.

  **A button fires on the release, never on `mouseClicked`.** AWT generates that event only when
  the pointer did not move a pixel between press and release, so a firm press that drifts is lost
  and the user clicks twice. `Clicks.onRelease` is the one place that does it right — press on the
  component, left release still inside it — and every custom button goes through it or through
  `PushButton`, which has the same rule built in.

  **Wheel notches belong to a gesture, not to what is under the pointer.** `WheelGesture` is the
  one place that decides: the first notch of a run picks its owner — the boards' scroll pane, a
  `Knob`, the loop board's time scroll — and notches under `GAP_MILLIS` apart go to that owner
  however the content has moved since, a knob passing a notch it may not take up to its parent.
  Real pointer motion ends the gesture (a toolkit listener, because content sliding under a still
  mouse fires enter and exit events but never a move). Anything new that turns on the wheel must
  ask `WheelGesture.take` first, or scrolling will stop on it.

### Threading contract

The deadline used to be 5.8 ms and is now **1.45 ms at 64 frames, 0.36 ms at 16**. The old rules
still apply; they are just no longer negotiable, and a few new ones join them.

**The thread is not ours.** Under ASIO the callback arrives on a thread the driver created, which
JNA attaches to the JVM. Two things follow. First, it is attached **once** at stream open with
`CallbackThreadInitializer(daemon = true, detach = false)` — attaching per callback is a
hundreds-of-microseconds allocating operation and an instant failure at this period. Second, an
attached thread is a Java thread and **stops at safepoints**; there is no opting out, which is what
makes the collector choice part of the design rather than a tuning knob.

Priority is set **natively**, on the callback thread itself, at the first callback:
`Rt.joinProAudio()` puts it in MMCSS's "Pro Audio" class. `Thread.MAX_PRIORITY` is close to
meaningless on Windows. `Rt.beginHighResolutionTimer()` raises the system timer to 1 ms for the life
of the stream and drops it on stop.

**Forbidden in `AudioEngine.render` and in any backend's callback**, each for a reason:

- **Any allocation** — including boxing, capturing lambdas, iterators (`for (x in list)` allocates),
  varargs, string concatenation and `String.format`. Allocation is not slow; allocation is what
  triggers the collection that stops the thread.
- **Locks of any kind**, and unbounded CAS retry loops.
- **`Thread.sleep`, `park`, `yield`, `wait`.**
- **Any I/O, including `println`.** This is where a debugging session breaks the product.
- **Exceptions as control flow.** One `try/catch (Throwable)` wraps the whole body, fills silence
  and raises a flag; an exception escaping into JNI is not well defined.
- **Class loading, reflection, and lazy initialisation** (`by lazy`, first touch of an `object`).
  Mitigated by the warm-up pass, which is why that is mandatory rather than an optimisation.

`System.nanoTime()` is allowed and needed — a QPC read at ~20 ns, and the load meter is built on it.

**Errors never travel on the callback thread.** The audio side does a volatile store of a flag; a
per-stream monitor thread at normal priority — allowed to allocate and log — turns it into a
`StreamEvents` call. That is what keeps the "no I/O on the audio thread" rule intact at the one
moment it is most tempting to break it. `kAsioResetRequest`, which is what the user changing the
buffer size in the driver's own control panel produces, arrives this way and is **not** an error.
Since 2.2.4 `AsioStream.rebuild` answers it as the spec asks a host to: stop the driver, dispose
the buffers, create them at the driver's current preferred size and rate, then `onFormatChanged`
(the chain is prepared while nothing calls it), then start the driver. Everything the callback
reads that a rebuild replaces is one immutable `Buffers` behind one volatile reference. Before
that, only the chain was re-prepared while the old buffers kept running, and the UI showed a size
that was not playing.

**A module is never handed more than it was prepared for, and never prepared while it runs**
(2.2.4). A backend may call `render` with more frames than the format it reported before start —
a shared WASAPI output writes whatever is free, 441 frames into a chain prepared for 264, and the
NAM converter overflowed — so `AudioEngine.render` processes any longer call in pieces of
`preparedFrames`. A format change on a monitor thread goes through `prepareWhileRunning`: it
raises `holding`, waits for `inRender` to fall, prepares, and lowers it; the callback raises
`inRender` before reading `holding` and writes silence while held. Two volatiles, so one side
always sees the other, and the audio thread never waits. A backend should still report the size
it will run at when it knows it before start, as WASAPI exclusive now does, so no pieces are
needed. `BlockSizeContractTest` holds both promises against a fake backend.

**UI to audio** is unchanged and already correct: `Parameter.value` and `AudioProcessor.enabled` are
`@Volatile`, so a knob turn is one unsynchronised store. Smaller blocks make that *better*, not
worse — the staircase from applying a knob value once per block gets finer as the block shrinks. If
some future effect needs two parameters to change together, do not add a lock: publish an immutable
snapshot through one volatile reference, allocated on the UI thread.

**Audio to UI** is plain volatile scalars polled at 30 Hz: `outputLevel`, `outputPeakHold`,
`loadPercent`, `deadlineMisses`, `worstCallbackMicros`, `xruns`, `realtimeRatio`.

### Meter ballistics

`outputLevel` is no longer a per-block peak. At 64 frames the UI would see one block in twenty-two
and miss most transients — on a guitar, that is the interesting part of the signal. The audio thread
keeps the value itself: instant attack, exponential release (~150 ms), plus a slower peak hold
(~1.5 s), both expressed per callback so the ballistics do not change with the buffer size. It is
still two plain volatile floats.

### The warm-up pass is mandatory

`AudioEngine.warmUp` runs the full chain over 400 blocks of noise, with every effect temporarily
enabled, on the opening thread before `stream.start()`. Without it the first second runs interpreted
and class-loading against the deadline, and the app xruns on start *every single time* — which users
read as "it's broken", not "it warms up".

Three properties of it are load-bearing, and two were learned by getting them wrong:

- **It runs at a fixed 64-frame block, not the device's.** It used to use the device's block size,
  which made the cost `400 × bufferFrames` samples — linear in the buffer, for no benefit. Measured
  with a NAM capture in the chain: 236 ms at 64 frames, **7286 ms at 2048**. JIT compiles methods and
  loop bodies and neither knows how many frames a call carried, so the block size was never the thing
  that mattered. 64 is the buffer the deadline work was done at. Four blocks at the real size follow,
  to first-touch what `prepare` just allocated.
- **The full pass is owed once per class, not once per start.** Class loading and JIT last as long as
  the process, so repeat starts were redoing finished work — 271 ms became 26 ms once
  `warmedClasses` was consulted. That set is static, because that is the scope the property has, and
  is only added to after a pass that completed.
- **It must reach an `FxSlot`'s unselected types**, through `AudioProcessor.alternates`. Those are
  entered by changing a dropdown *while the stream runs*. The same applies to every pattern in
  `dsp/rhythm/`, which `warmUpRhythm` walks — that one is not in `EffectChain`, so nothing reaches it
  by accident.

It costs a few hundred milliseconds behind the Start button on a cold process — dominated by a NAM
capture if one is loaded — and a few tens of milliseconds after that. `AudioEngine.lastStartTiming`
breaks that down and logs it; `--selftest` prints it. **`engine.start` runs on a worker thread**, not
the event thread, so the window keeps painting and `onStartProgress` can report a stage and a
percentage; everything after it marshals back through `invokeLater`.

### Adding a backend

Implement `AudioBackend`, add its fully-qualified name **and its OS** to `Backends.OPTIONAL`, and
nothing else in the app changes. A backend is only constructed on its own OS, so a Windows user never
sees a JACK entry and the Windows picker is exactly what it was before Linux existed —
`BackendSeamTest` pins that in both directions. Rules the registry depends on:

- **It must never throw from the constructor or from `devices()`.** A backend that cannot run
  reports `Availability.Unavailable(reason)` and the reason goes in front of the user verbatim.
- The registry reaches candidates by `Class.forName` and catches **`Throwable`**, not `Exception` —
  `UnsatisfiedLinkError` and `NoClassDefFoundError` are `Error`s, and catching only `Exception` is
  the single most common way this pattern fails. `Backends.rootCause` then digs the real message out
  from under `InvocationTargetException`, because "InvocationTargetException: no detail" helps
  nobody.
- **Enumerate by capability, never by arithmetic.** `DeviceCapabilities.bufferSizes` must contain
  only sizes the driver will actually accept, *at the rate asked about* — hence
  `capabilities(device, sampleRate)`. Two measured reasons, both from this machine:
  - The Sonicake reports a 3.0 ms WASAPI minimum period and then refuses it with
    `AUDCLNT_E_INVALID_DEVICE_PERIOD`. So `WasapiBackend` probes with a real `Initialize`.
  - `Initialize` returning `S_OK` is still not proof: the AORUS HDMI output accepts a 144-frame
    request and reports a 192-frame buffer. `accepts()` therefore also requires
    `GetBufferSize() == requested`.

  ASIO's granularity encoding (-1 powers of two, 0 preferred-only, positive step) is in
  `legalBufferSizes`, which has tests.
- **Never round-trip a frame count through 100 ns units to compare it.** 264 frames at 44.1 kHz is
  59 863 945.578 units, which comes back as 263. Keep the frame count you asked for. The same
  arithmetic bites the driver: a duration *handed to* `Initialize` must be rounded **up**
  (`hnsForFrames`), because a truncated one — or one rounded to nearest, as Microsoft's sample
  does — can be a hair short, and a driver that floors grants a frame less. At 44.1 kHz that
  refused every size on a Cirrus Logic SoundWire output until 2.1.5.
- **The engine runs at the output's rate; only the input is ever converted.** See `SampleRates`.
  On a two-clock backend that sets `convertsInput` (every WASAPI mode, ASIO hybrid) the picker
  offers the output's rates, and one the input cannot do is marked `C`: the capture endpoint opens
  at its own rate and its packets go into the `ClockBridge` as they are, which converts on the way
  out with the same resampler that follows the drift between the two crystals (2.3.0; before, a
  fixed-ratio `Resampler` sat on the way in and the drift was spliced). ALSA's `DriftFollower` does
  resample the output, by ppm at one rate; that is drift, not a conversion. The output is never
  converted — the round trip is set by the hardware periods in milliseconds and the engine's rate
  only changes how many frames that is. ALSA
  converts too since 1.7.0, through the bridge or the reservoir, in `outputDrivenLoop`: its lockstep
  loop has nowhere to put uneven counts, so a converted ALSA stream is driven by the output. A backend
  without the converter (JACK, where the server owns the one rate) offers the intersection. Before
  1.6.0 nothing converted, on the belief that it would cost more than the backend saved; measured,
  it is 32 frames at the input's rate, 0.7 ms, against a ring hop of a whole period. A backend
  that ignores the output's rates will still ask a 48 kHz-only device for 44.1 kHz and then report
  the refusal as though the user could fix it in Windows.
- **Declare what the adapter adds.** `StreamFormat.adapterLatencyFrames` is the ring hop on a
  two-clock backend, the cushion on Java Sound, and the converter's delay when `inputRate` differs
  from `sampleRate`. Hiding it makes cross-backend comparison a lie.
- **Release in a `finally`.** Under exclusive mode a device left held can need a reboot.
- **The OS check comes first and must not load JNA.** `LinuxPlatform.isLinux` is JNA-free;
  `LinuxRt.isLinux` used to exist and broke this — JNA off the classpath made the guard itself fail,
  and `--list-backends` crashed on it. `Rt.isWindows` has the same flaw, since `Rt` declares JNA
  interfaces; the registry's `Throwable` catch contains it on Windows (the backend becomes an
  explained `Broken` entry), but code outside the registry should not lean on it.
- **Realtime calls go through a direct mapping.** JNA's interface mapping allocates an argument array
  on every call; `JackRt` and `AlsaRt` are `Native.register`ed `external fun`s taking primitives and
  existing `Pointer`s, and pass buffer addresses as `Long` so a partial read needs no `Pointer.share`.
- **A thread of ours waits for everything it still needs, not for a period.** ALSA wakes on
  `avail_min`, one period; a loop that reads a partial period and then waits sleeps a whole period
  for the remainder and falls behind the card every cycle. That was an xrun every third period at
  256 frames until `AlsaStream` checked `snd_pcm_avail` before reading.
- **…and never trusts a wait to have slept.** PipeWire's ALSA plugin ignores `avail_min`:
  `snd_pcm_wait` on its playback returns at once, 1.39 million times in three seconds against 559
  periods written. A `SCHED_FIFO` thread that goes round without blocking is killed by the kernel
  at the 200 ms `RLIMIT_RTTIME` rtkit requires — SIGKILL, the whole process, nothing in the log,
  exit status 9 in the journal. That was a converted ALSA stream into `Default` until 2.2.3. Every
  `AlsaStream` wait goes through `await`, and `WaitGuard` sleeps the shortfall (direct-mapped
  `usleep`, `PosixRt`) when the wait came back early. A new loop, or a new wait in an old one,
  goes through the same door. A JVM test that dies with exit 137 is this.

The degradation path is tested by deliberately breaking it — run with JNA off the classpath and
confirm the app starts, streams on Java Sound and explains itself. A degradation path that has never
been exercised is one that does not work.

### Java Sound only: do not shrink the buffers

Everything in this section is `audio/javasound/`'s business and nothing else's. It is why that
backend exists at all and why its numbers look nothing like the others'.

The single biggest source of "crackly and robotic" audio here is not DSP, it is how Java Sound's
Windows backend blocks. `com.sun.media.sound.DirectAudioDevice` implements blocking `read`/`write`
as a poll: when the native call cannot move everything it does `lock.wait(waitTime)` and retries,
with `waitTime = lineBufferMillis / 4` (forced to 1 ms when that is under 10). On Windows the
scheduler tick is 15.6 ms unless something has raised the timer resolution, and nothing in the JVM
does — so **every one of those waits costs ~15.6 ms whatever it asked for**. Measured on a 23 ms
playback buffer, the loop moved 5 900 frames/s instead of 44 100: the device was starved 87 % of the
time and replayed stale buffer content.

Three things follow, and all three are load-bearing:

1. **Prime before starting.** `JavaSoundStream` writes `AudioConfig.CUSHION_MS` of silence into the
   playback line *before* `start()`. Starting an empty line and writing into it underruns on block
   one and, on this backend, on most blocks after it.
2. **Keep the line buffers large.** See `AudioConfig` for the numbers. Line buffer *capacity* is
   free — latency is set by how much audio is actually queued, not by how much could be. Capacity is
   sized so `write` never enters the polling path at all.
3. **Regulate the queue, do not target it.** `CushionRegulator` splices a single frame in or out at
   the quietest point in a block, at most once every four blocks, and only when the smoothed queue
   approaches either end of the buffer. It deliberately has no setpoint: the driver keeps a lead of
   its own that priming cannot take back, so an earlier setpoint version could never converge and
   corrected at its rate limit forever.

A callback backend needs none of it: one clock, exactly `bufferFrames` in and out per callback,
forever. `CushionRegulator` is not compiled into those paths and must not be — splicing frames into
a sample-locked stream would be actively harmful.

### Logging

`util/Log` writes `logs/omega.txt` in the settings folder, and only when **☰ → Logging** is on. The
setting lives in `Config.loggingEnabled` and survives a restart, because the faults worth a log are
the intermittent ones. Off means nothing on disk — no folder, no writer thread.

**It must never be called from the audio thread.** It allocates a string, takes a queue slot and has
a disk behind it, so every clause of the threading contract above applies to it. The existing calls
are on the EDT, on stream monitor threads, and on the opening thread. A bounded queue and one
`MIN_PRIORITY` daemon writer keep a stalled disk off the caller's thread and narrow the damage if
that rule is ever broken — they do not make it safe, and they are not an invitation.

When adding a call, the bar is whether a stranger's submitted log would be worse without it. Prefer
the ones that record **what the machine did rather than what the user did**: a driver granting a
different buffer than was asked for, a backend that would not load and why, a counter that moved.
`realtimeRatio` belongs in any line about stream health, and belongs first — see the note on
`AudioStream.realtimeRatio` for why `deadlineMisses` reading zero proves nothing.

### Adding an effect

Implement `AudioProcessor`, declare its knobs as `Parameter`s in the `parameters` list, and add it to
`Board.pedals`. The UI needs no changes — `EffectPanel` renders whatever parameters it finds — and
nor does split mode, since the second board is another `Board`.

**If a module's control set can change while it is on the board** — an `FxSlot` switching type, an
expandable module — call `EffectPanel.transitionKnobs()`, never `rebuildKnobs()` directly. It fades
the old controls out, swaps them while nothing is visible, then resizes the pedal as the new ones
fade in, so a change of knob *count* and of *arrangement* costs no more visually than a change of one
label. Change the effect's own state immediately and let only the picture wait: an FX slot switching
type is a change to what the audio thread is running, and delaying that would put the sound behind
the click.

Size every rate-dependent buffer and coefficient in `prepare(sampleRate, maxBlockFrames)` and clear
state in `reset()`; the engine calls both before the stream starts, `prepare` with the rate the line
actually negotiated. **Never derive anything from a hardcoded 44 100** — that was a real bug: the
delay line, the overdrive tone filter, the reverb tunings and the gain ramps were all pinned to
44.1 kHz, so on a 96 kHz device the 1000 ms delay knob silently topped out near 505 ms. `prepare` has
no default implementation on purpose, so a new effect cannot forget it. Effects must still work
un-prepared — the constructor assumes `DEFAULT_SAMPLE_RATE`, which is what the headless tests use.

`dsp/` must not import from `audio/`. It processes mono float blocks at whatever rate it is told and
knows nothing about devices; that is what makes it carry over unchanged to another backend.

**Do not iterate a `List` inside a per-sample loop.** `for (x in list)` allocates an iterator. In
`Reverb` that was ~96 000 objects a second, which is how a young-generation collection becomes an
audible dropout. Use arrays and hoist them into locals before the loop.

**`PitchShift` jumps by whole cycles of the note, and never re-tunes a filter that writes its line**
(2.5.0). Its search for the cycle advances a fixed amount every few frames, so no block costs more than
another; keep it that way rather than searching at the jump. Re-tuning the anti-fold filter as SHIFT
moved put a step of 0.29 into the line, so the filtered line is always written and the change over is a
fade. It is the one module whose delay reaches the player, up to 25 ms, and no `StreamFormat` figure
carries it. A `Parameter` with a `step` rounds in its setter, and the wheel moves it a step a notch.

**`Electric` is a guitar and not a rig** (2.5.0). The recording it was fitted to has a cabinet on it, and
that roll-off was left out because the board has its own; do not "improve the match" above 5 kHz. Its
made harmonics take their level from the whole note, since a nylon string's own top dies three times too
fast to follow. Its settings glide in steps of 32 frames, because a filter re-tuned in one step clicks.
PICKUP and VOICE are `Parameter.stops`, a knob with named places: a `Parameter.choice` becomes a header
dropdown built once with the pedal, so it cannot belong to one type of a slot.

**NAM runs block by block and must stay bit-identical to `ReferenceWaveNet` in the tests** (2.3.2).
Every inner loop in `WaveNet` is over time, because a sum over channels is a float reduction and the
JIT may not reorder one. Keep the additions in order, and change the reference only for a fault in it.

**Wrap a delay line's read index as an integer, never as a float.** `Chorus` and `Delay` read a
fraction of a sample behind the write head, and both once wrapped a negative read position with
`position += size` in float. A float near 2 646 cannot hold 2 645.9999, so a tiny negative position
rounded up to exactly `size`, the read threw, and — because the throw left the module's phase and
write head where they were — every block after it threw at the same sample: the chorus silenced the
program for good seven seconds after Start at 48 kHz, every time, and the delay did the same at a
knob value such as 350.00003 ms (2.1.2). Split into `floor` and fraction first, then wrap the whole
sample with an integer add. `ChorusTest` and `DelayTest` run both for twenty seconds at three rates
and expect them still to be sounding. A module that throws is said once on the status line and in
the log by `MainWindow.reportFault`, from `engine.faulted`, which nothing read before 2.1.2.

Chain order is deliberate and is `Board.pedals`, which reads gate -> compressor -> eq -> gain ->
overdrive -> amp -> nam -> ir -> fx1 -> delay -> reverb, then the board's own `level`, pinned. It matches
conventional pedal wiring: dynamics and tone shaping ahead of the distortion, the amp capture and
cabinet where an amp and a cabinet go, and **time-based effects last so repeats and tails are not
fed back into the clipper**. That last clause is the one worth keeping; the user can drag the rest
into any order they like.

**The master is after the boards, not before them.** It sat first until 1.2.0, which made it an
input trim — turning it down changed how hard the drive was hit. It now lives in the engine's `post`
chain, on the sum, and a `Preset` applies it on its own: it is in the outer preset's maps beside the
first board's pedals, and on no board.

### Split mode

A second `Board`, fed the same input and summed with the first. The rules it depends on:

- **The second board is always in the engine**, prepared and warmed with the first, whether or not
  split is on. Split is switched *while the stream runs*, and a board first prepared at that moment
  would be class loading against the deadline. Idle, it costs nothing: `AudioEngine` does not run it
  once its fade-out has finished.
- **Switching is a fade, not a switch.** `AudioEngine.split` is one volatile store; the engine ramps
  the second board's share over `BLEND_SECONDS` (the master's 11 ms) and snaps at -80 dB of the
  distance, so split on and settled is a plain add and split off reaches an exact zero. The engine
  test asserts the output never steps by more than a hundredth across either transition.
- **Each board ends in a `BoardLevel`**, a `VolumeStage` like the master with an `active` flag. Off,
  it ramps to unity and then returns without touching the buffer — asserted bit-for-bit — which is
  what lets it sit in the chain permanently under the "membership never changes while running" rule.
  Default 71 %, a gain of 0.504: two boards fed one guitar are correlated, and two at that gain sum
  back to one board's level.
- **A preset nests the second board** as `split`, a whole `Preset` with a blank name. Both boards
  carry the same module names, so a second set of entries in the same maps is impossible. Absent
  when split is off, so one-board presets are byte-identical to before; a nested board never nests a
  third. With split off the second board is not saved but keeps its state until the process ends.
- **Two NAM captures want 256 frames.** One capture measured at 97.7 % of a 64-frame period. The
  window says so in the status line — on switching split on, on loading the capture, on stream
  start — and enforces nothing; `realtimeRatio` is the arbiter.
- **The eye is one preference for both boards**, `Config.hideDisabledModules`, pressed on the
  strip above them. 1.4.2 gave each board its own; 1.5.0 put the toggles on the strip and went back
  to one, since a strip has one eye.
- **Nothing on a board is pinned to the viewport.** A board's name and its LEVEL are part of the
  board and scroll with it. The lane they sit in is there from the start: `ChainBoard.laneHeight`
  sizes it for the header's right end whether or not that is showing, so switching split on moves
  no pedal; the knob, the name and the second board fade in, and `BoardStack` scales each fading
  panel's room with its alpha so the first board's rows glide rather than jump. The scroll pane
  keeps its bar's column reserved (`VERTICAL_SCROLLBAR_ALWAYS`) and `SlimScrollBarUI` fades the
  thumb, because a bar added on demand narrows the viewport and the centred rows lurch sideways by
  half of it. The fork on the strip is the only way in and out — the second board has no ✕.

### Loop mode

A `Looper` of four `Lane`s, in the engine from the start like the second board, switched on and
off by the loop icon on the strip. The `LoopBoard` is a view of it: a row per lane — ✕, +, SAVE,
LOAD, REC, ORDER, KEY, ON as square buttons, a level knob, a waveform — and one horizontal
scrollbar under them for the minute. Pop-out moves that panel into a `LoopWindow`; close moves it
back. The rules it depends on:

- **Recording always takes the finished sound**, after the master and *before* the looper adds its
  own after-lanes, so a new lane never contains the ones already playing. ORDER is playback only:
  `AFTER` adds the lane under the live guitar; `THROUGH` adds it to the input ahead of both boards,
  so the pedals run over it again — record a riff with the overdrive, then put it through the delay.
  A through-lane that is playing is in the sum and so in anything recorded meanwhile; a real rig
  does the same, and it is documented rather than fought.
- **One loop length**, `Looper.loopLength`, set by the first lane recorded (or loaded) and free again
  when every lane is empty. A later lane is **armed** by REC and starts at the top of the loop,
  sample-accurately: `begin` knows where in the block the playhead wraps and `finish` copies from
  that sample. It stops by itself when it reaches the length. With no loop yet it starts at the next
  block from frame zero. Esc, Space and Enter stop a recording from anywhere in the app and cannot be
  bound to a lane.
- **Three calls a block, no allocation, no lock**: `begin(frames)`, `mixThrough(buffer)` before the
  chain, `finish(buffer)` after the master. Every lane's buffer is allocated in `prepare`, on the
  opening thread, a minute at the stream's rate — about 92 MB for four at 96 kHz. A rate change
  resamples the lanes offline with the chain's own `Resampler`; they are never dropped. The engine's
  allocation test runs with the looper playing and recording.
- **A click on a waveform is `Looper.seek`**: a request the audio thread applies at the top of the
  next block, where the playhead is read, and refuses during a recording. ✕ on the panel clears a
  lane with content and removes an empty one; the first lane is never removed.
- **Play and pause** are `Looper.playing`: paused, the lanes fade to silence and the playhead
  holds, so play resumes rather than restarts; REC while paused starts the transport. The box
  opens paused — switching loop mode on sets `playing` false — so the button reads PLAY until
  the user starts something. The tests and `--selftest` set it true themselves.
- **Lanes outlive everything but the process**: the panel being hidden, the pop-out, the stream
  stopping, the rate changing. Loop off stops playback with a fade and keeps the audio. The session
  stores only whether the board was on; `Config` keeps the key bindings, the popped-out window's
  placement — bounds and maximised, through `WindowPlacement` since 1.9.0 — and whether it was
  popped out at close. The pop-out's size is the user's: `LoopWindow.fitLanes`
  grows it only when a lane would not fit, never shrinks it, and leaves a maximised window alone
  (1.8.1; before that every lane change reset the height).
- **The warm-up runs the looper's paths on a throwaway instance** with tiny lanes, so the real lanes
  are untouched and the methods are compiled before the stream starts.
- **Lane files are mono float WAV** written by `LaneFiles`, the recorder's format; loading takes
  anything the JDK decodes, mixes to mono, keeps the first minute and resamples to the stream's rate
  off the audio thread. Nothing sampled ships; a lane is always the user's own audio.

### The tuner

`dsp/tuner/`, shown by `ui/TunerStrip` at the end of the rhythm row, right of the `⋮`: a `>` lamp,
the TUNE button, a `<` lamp, both pointing at the button. Added in 2.1.0. The rules it depends on:

- **The callback only copies.** `AudioEngine.render` calls `Tuner.feed` on the dry input, before the
  loop box's through-lanes and the boards, and that is a 64-float copy into a ring plus one volatile
  store, and nothing when the switch is off. The pitch is read by `Tuner.read` on `TunerStrip`'s own
  thread, twenty times a second: it takes the newest window out of the ring and hands it to
  `PitchTracker`, a normalised autocorrelation over about 180 ms with parabolic refinement, which
  must never run on the audio thread or the event thread. It works at three rates. The sweep over
  every lag from 360 Hz down to 28 Hz runs at about 8 kHz (`coarseFactor`, `COARSE_HZ`), because
  that sweep is nearly all the cost and grows with the rate squared — a five-string bass's B is
  still five periods of about 260 samples there (2.1.4; it ran at the analysis rate before, about
  8.5 ms a reading against 1.2 now). **The gate is not measured there**: averaging smooths the
  signal, and gated on the coarse correlation, mains hum under noise read as G at 96 kHz. The lag
  found and the coarse best are each refined at the analysis rate (`factor`, about 24-32 kHz), where
  `CLARITY_MIN` and `PEAK_SHARE` are applied exactly as they were; then the lag is refined at the
  full rate, which keeps the high E inside a cent. Any change here is checked against the previous
  version reading for reading, not only against the tests. The ring is four windows long and the
  reader can never fall three behind during one copy. The engine's allocation test runs with the
  tuner on.
- **One state per rate, swapped whole.** `Tuner.prepare` builds a new `State` — tracker, window,
  ring and write count together — and publishes it through one volatile reference, because a
  driver's format change re-prepares while the stream runs and the strip may be mid-read: before
  2.1.4 a rate change then threw out of bounds and ended the strip's thread. A read takes one state
  and finishes on it, and reads are synchronized among themselves (never with the callback), since
  an old strip thread can overlap a new one for a moment. `TunerStrip.listen` catches a failed
  reading and carries on. `TunerTest` races reads against rate changes and fails on the old code.
- **The dry input, not the output.** An overdrive's harmonics and a reverb's tail are what make a
  pitch hard to read; the guitar alone is easy. Nothing in the chain changes while it listens, and
  the sound carries on.
- **Standard tuning only, A at 440, nothing saved, and no instrument switch.** `GuitarString` is
  the six strings, named by **pitch class** (2.1.1): `cents` folds the note heard into the string's
  own octave, so a bass E, a five-string bass's B, a seven-string's B and a dropped D all read as
  the letter they are, and nobody says what they are holding. The pitch classes are two or three
  semitones apart, so the nearest is never more than 150 cents away; `GuitarString.choose` holds
  the previous name until another is nearer by `HOLD_CENTS`, so a string turned towards its
  neighbour does not flicker, and between the two Es the nearer octave is named. Silence forgets the
  name. The tuner always starts off; no session, preset or config knows it exists. A tuning, a
  reference pitch or a sixth-string bass under 28 Hz is a feature to be asked for, not added.
- **It pauses what it would otherwise listen over, and gives it back.** `MainWindow.setTuner` stops
  the metronome and loop playback on the way in and starts again on the way out whatever it stopped,
  unless the player started it themselves meanwhile — `tickTuner` clears the resume flag when it
  sees the thing running — or the stream stopped under it, which stops the transport anyway. It is
  refused while a take or a lane records, with the status line saying so; off is always allowed.
  Esc turns it off from anywhere, through a `KeyEventDispatcher` like the loop board's, never while
  typing in a field. Switched off by the player, the status line says "Tuner off."; switched off by
  the stream stopping, the stop's own line stands.
- **The display is the strip's business.** `TunerStrip.tick`, from the meter timer: the letter,
  the left `>` lit for flat and the right `<` for sharp — each points the string at the note; they
  faced outwards with sharp on the left until 2.1.3, which read as pushing away — always in
  `ACCENT`, full beyond `FAR_CENTS` and dimmer with distance inside it; the letter in `GOOD` after `IN_TUNE_RUN` readings inside `IN_TUNE_CENTS`, and
  TUNE again after `HOLD_NANOS` of nothing heard. Green means done and nothing else: a green lamp
  beside an orange one was tried and read as two verdicts. The lamps are chevrons painted in the
  beat lamps' colour and halo, not dots with glyphs beside them. `PushButton.ink` exists for the
  green letter.
- **The tests work from the tuning, not the code.** `PitchTrackerTest` synthesises each open
  string, the four bass strings, the five-string's B, the seven-string's B and a drop D, a string
  20 cents flat and 60 cents sharp, a sawtooth and a note whose second harmonic is louder than its
  fundamental, at 44.1, 48 and 96 kHz, and asserts within a cent and the right letter; silence, hum
  under the gate and noise read as nothing; a DC offset changes nothing. `TunerTest` drives the ring
  in blocks of 37, 64 and 1000. Add a tuning or a reference pitch and those are the tests to extend.

### Check for updates

`org.example.update`, built in 1.8.0 from `docs/update-check.md`. About has a **Check for updates**
button; pressing it fetches GitHub's release list, and a newer release shows its notes and an
**Update** button that downloads this platform's bundle, verifies it against the release's
`SHA256SUMS.txt`, and replaces the installed program. The rules it depends on:

- **Those two presses are the only times the program touches the internet.** Not at startup, not on
  a timer, not when a stream fails, not to fetch a logo. The promise is under the button
  (`UpdatePanel.PROMISE`), in README.md's *Network* section, in CONTRIBUTING.md, and in
  `NoNetworkOutsideUpdaterTest`, which fails on any file outside `org/example/update/` and
  `org/example/broadcast/` that names a JDK network type (`java.net.URI` is allowed — parsing opens
  nothing). The second package is Share to browser's loopback server, the promise's one
  exception, which never leaves the computer; see below. Inside the package only
  `GitHubSource` opens a socket, and only `Updater`, driven by the panel, calls it. The request
  carries nothing but the user agent GitHub requires, the program's name and version.
- **`HttpsURLConnection`, not `java.net.http`**, so the bundled runtime needs no extra module for
  the client — but it does need **`jdk.crypto.ec`**, in `portableModules`: GitHub's TLS needs
  elliptic curves, a separate module on Java 21. Without it the check works under `gradlew run`
  and fails in every bundle with a handshake error that reads like a network fault. `--check-update`
  in the workflows' smoke test is what pins it.
- **The releases list, not `releases/latest`**, because every release here is a pre-release and
  `latest` skips those. The list never contains drafts for an unauthenticated caller, so publishing
  the draft is the moment users are told. The newest is chosen **by version**, not by position, so a
  hot-fix published for an older line cannot win. `Versions` is numbers first, then no suffix beats
  a suffix, then suffixes as text.
- **Nothing of an old version stays.** `Leftovers.sweep` runs once, on a low-priority thread after
  the window is up and never on a diagnostic path: `--version` tests a new image and must change
  nothing. It removes `.Omega-Plugin-*.omega-download` (`Updater.partName`) and `.Omega-Plugin-*.new`
  untouched for ten minutes, so a second running copy keeps its download — never a bare `.part`,
  which in Downloads is a browser's, possibly a paused download of this program — and
  `appimage_extracted_<hash>` folders the runtime leaves in `TMPDIR` without FUSE, one per version at
  65 MB. Every AppImage uses that prefix, so one goes only with this program's desktop entry and jar
  in it, this user's ownership, not this process's, not any process's program, working folder, root
  or open file, and not unpacked in the last ten minutes, since a launch still unpacking one holds
  nothing open between files. Each of those rules has a test saying what must survive, and the
  tests run on Windows too, where Java names an owner `MACHINE\user`: the owner is compared by
  account name (2.0.4).
- **Nothing the program creates replaces anything.** Every file it makes on its own account takes a
  free name through `util/FileNames`: a recording and its drums copy (`freeBase`, and `Recorder.start`
  refuses an existing file outright, since opening one empties it), a preset file, and a Download
  that could not be installed (`free`, ` (2)` beside an existing copy). A name from a user or from a
  preset somebody sent goes through `FileNames.part` before it is part of a path, so `/`, `\` and `..`
  cannot steer a file out of its folder. Saving a lane asks before replacing when `.wav` was added
  after the dialog closed, because the dialog only checked the name typed. Quitting and updating ask
  when lanes hold recorded audio not yet saved (`Looper.unsavedLanes`; SAVE marks a lane saved).
  On Windows each update stages into a new `omega-update-*` folder with `STAGE_MARKER` in it, and
  `Leftovers.sweepStages` removes only those, and helpers that begin as the helper does.
- **What a user keeps carries no version.** `Omega-Plugin-Linux.AppImage`, the `OmegaPlugin` folder
  and `OmegaPlugin.jar` inside either bundle, since 2.0.0: a shortcut needs a path that survives an
  update, and a name that survives an update cannot truthfully state a version. The jar is on the
  list because unzipping by hand would otherwise leave the old one beside the new. Only `build/libs`
  and the Windows zip, thrown away once extracted, keep it. About, `--version` and the exe's Properties
  are where the version lives. `ShippedNamesTest` holds this, and `bundleJar` in `build.gradle.kts`
  says why. No migration was written, because nothing before 1.8.0 can update itself and 1.8.0 to
  1.9.x were never published: everyone arrives at 2.0.0 by hand.
- **Windows replaces in place.** `WindowsInstaller` expands the zip itself (`java.util.zip`), then
  writes `omega-update-<n>.cmd` beside its own stage folder — plain `cmd`: wait on the PID with `tasklist`,
  `robocopy` the new folder **into** the installed one, start the exe, clean up, delete itself —
  and starts it minimised. Into the folder rather than beside it because moving the exe breaks every
  shortcut and taskbar pin. `app` and `runtime` are mirrored with `/MIR`, so a file a version
  dropped does not stay for ever; the folder itself only gets `/E`, because `/MIR` there would delete
  what a user keeps beside the exe. Wine's `robocopy` fails on everything, so this cannot be tried
  off Windows; it was run on Windows in 2.0.4, where a planted stale jar and DLL went and a file
  kept beside the exe stayed. The installed
  folder is `jpackage.app-path`'s parent; writability is proved by writing, and a folder under
  `Program Files` fails that probe and gets download-only. The script is held against a golden copy
  in `src/test/resources/update/`. Two rules it learned on Windows in 1.9.2: it begins with
  `chcp 65001`, because `cmd` reads a batch file in the OEM code page and a UTF-8 path with an é in
  it was garbled into a failed copy and no restart; and every external command in it is named by
  its `System32` path, because with Git for Windows' Unix tools on the PATH a bare `find` is GNU
  find, the wait loop ended at once and the copy ran against the open program. Two more
  in 2.0.4: a `%` in a path is written `%%`, since `cmd` drops a lone one from a batch file and the
  helper would act on a name that is not the folder's; and `stage` refuses a bundle whose `app` or
  `runtime` is empty, because `robocopy /MIR` from an empty folder empties the other one and exits
  2, a success. A missing source folder is refused with 16 and purges nothing. Four more in 2.0.7,
  each measured on Windows 10: `robocopy /MIR` removes old files through a junction inside the destination
  and `/XJ` does not stop it, so a program folder with a link anywhere under `app` or `runtime` is
  download-only (`HAS_LINKS`, asked as About opens and again in `stage`); `Files.walk` descends into
  a junction, which Java reports as a directory, so `WindowsInstaller.deleteTree` goes down into
  real folders only and deletes a link as one entry, and `Leftovers.sweepStages` removes an
  abandoned stage through it; the helper runs `setlocal DisableDelayedExpansion` before its
  first `set`, because a `cmd` whose registry default expands late reads `D:\Music!\x` as
  `D:\Music\x`; and a program at a drive root is download-only (`AT_ROOT`), because `robocopy`
  reads `"D:\"` as an escaped quote and fails with 16. The same run found two things about the
  launch, `launchCommand`: the helper is started by its bare name from its own folder, because a
  `&` in `%TEMP%` (an account called `Tom & Jerry`) split the command and ended in a "Windows
  cannot find" box; and the script's last line ends with `exit`, because `start` runs a batch file
  under `cmd /K` and every update since 1.9.2 had left a minimised "Omega-Plugin update" console
  behind. `start "" /min cmd.exe /c <helper>` would dodge `/K` but ran nothing on Windows 10,
  with the working directory right and no error; do not go back to it without a marker test.
- **Linux replaces the AppImage at its own path, after running the new one.** `APPIMAGE` names the
  running image, resolved through any symlink. The download lands beside it under a hidden staged
  name (`Installer.stagedName`), so nothing watching the folder takes it for an install, and `stage`
  does the rest while the program is still open: mark it executable, **run it with `--version`**,
  rename it over the running image. A checksum proves the file is the one the release built, not
  that it starts here; deleting the old image on the strength of a launch was how 1.8.0 lost
  installs to an image that exited at once. **`--version` must stay a flag every release answers**:
  an image that does not know it opens its window, which fails the 60-second probe harmlessly but
  means nothing can update to it, and both workflows' smoke tests pin it. The same path whatever
  it is called because menu entries, AppImageLauncher integrations, symlinks and renamed files all
  point at the path. Both runs use
  `childEnvironment`: `APPIMAGE`, `APPDIR`, `OWD` and `ARGV0` removed, because they describe a mount
  about to vanish, and `APPIMAGELAUNCHER_DISABLE=1`, because AppImageLauncher is registered with
  binfmt_misc as the handler for every AppImage and meets an unknown one with a modal prompt. Any
  test that runs an image on a machine with it installed needs that variable too, or it hangs.
- **Save before launch.** The installer's last step, starting the new copy, runs inside `MainWindow.shutdown`, after the
  session and config are saved and the devices released and before the log closes — so the new
  process never reads a session the old one is still writing. Apply therefore ends the process;
  check and download do not and may run while the stream runs. A running stream gets a
  `ConfirmDialog` before the download starts.
- **`APPIMAGE` is only ours when our runtime is inside `APPDIR`** (`Updates.ownAppImage`). The
  runtime passes both to everything the program starts, so a copy started from inside another
  AppImage inherits that image's, and until 2.0.5 Update replaced the other program's file with this
  one. In both runtime modes `java.home` is inside `APPDIR` (the mount, or the extracted folder);
  an inherited `APPDIR` is not ours, and the copy gets Download.
- **Where it cannot apply** — no `jpackage.app-path` or `APPIMAGE`, a path the locale cannot
  represent (`UnreadablePathInstaller`, which `Updates.guarded` falls back to, because `UpdatePanel`
  builds the installer as About opens and a throw there means no dialog at all), an unwritable
  folder, or on Windows a drive root or a link under `app` or `runtime` — the
  button reads Download, the verified file goes to `Updates.downloadsFolder()` and the line says
  why. Never a silent no-op.
- **`-Domega.update.source=<folder>`** answers the requests and the download from canned files
  (`FileSource`), so the whole path can be driven against a release that does not exist. Nothing
  shipped sets it. The Windows path was run end to end that way from an extracted bundle.
- **The release workflow** publishes `SHA256SUMS.txt` beside the bundles and takes the release body
  from the version's CHANGELOG section — the text between its `## [` heading and the next `---` —
  so the release page and the dialog show the same human-written notes; `ReleaseNotes.plain` turns
  the markdown into what a plain text box can show, and is tested against every section of the file. A version without a
  section fails the publish job.

### Share to browser

`org.example.broadcast` plus `audio/BroadcastTap` and `ui/WindowMirror`, built in 2.4.0 from
`docs/browser-audio.md`. ☰ → Share to browser opens a tab that plays the finished sound and shows a
picture of the window, to be presented in a browser meeting. Everything in it is plain Java with no
OS branch beyond how the browser is opened (`Desktop.browse`, else `xdg-open`), so Linux needs a
test, not a port. The rules it depends on:

- **The player mutes the tab; nothing else works.** Measured in a real Meet call (B1, §0 of the
  doc): a muted tab still reaches the meeting, a page playing to no device (`setSinkId({type:
  'none'})`) does not. A page cannot mute itself or learn whether it is muted, so the status line
  carries the reminder for `SHARE_REMINDER_MILLIS` and then "Sharing to browser on". Do not try to
  silence the page from inside it.
- **The tap is the tuner's shape** at the other end of `renderBlock`: after the clamp and after the
  catch, so what goes to the device is what goes to the ring, a fault's silence included. One copy a
  block while on, nothing while off; the engine's allocation test runs with it on. The rate travels
  in every message and `epoch` moves on a rate change, so the reader skips rather than mislabel.
- **The server binds the loopback address and nothing else**, a token in every path, a `Host`
  check, GET only, three paths, one viewer per stream. `NoNetworkOutsideUpdaterTest` reads
  `BroadcastServer.kt` and fails on any other bind; `BroadcastServerTest` holds the routing without a
  socket. Port and token live in `Config` and stay the same between sessions (D10); whether it is on
  does not — every launch starts off.
- **The picture is painted, never modelled.** `WindowMirror` paints the frame's layered pane clipped
  to `root` on the event thread at 15 a second, plus any heavyweight popup window, and leaves out
  any popup whose invoker is outside `root` — which is how the ☰ menu stays out. The encoder thread
  skips a frame identical to the last, so a still window costs a comparison. A JSON model drawn
  again in HTML is the rejected option D; do not start one.
- **Still owed** (B8): `realtimeRatio` at 64 frames with the full chain and the share running, on
  Windows and on Linux, and the encoder's CPU.

### Adding to the rhythm section

`dsp/rhythm/` is a transport (`Transport`), a catalogue (`Feels`), a step table (`Pattern`) and five
synthesised voices (`Voices.kt`). A new click style or drum pattern is **data** — one entry in
`Feels.grooves` — and the dropdown, the session format and the warm-up all read that list. A pattern
is written as the grid it is, one character per step (`X` accent, `x` normal, `o` soft, `.` silent),
because a pattern nobody can check by eye does not get checked.

Adding a *voice* is code: one more entry in `Voice`, one more generator in `Voices.kt`, one more
element in `Transport.voices`.

**Nothing here is ever sampled.** A drum kit shipped as audio is an asset with its own copyright —
the same reasoning that keeps NAM captures and IRs out of the distribution. A user-supplied `.wav`
loader would be fine; a bundled kit is not.

Eight rules it depends on:

- **`Voice` is append-only and `Transport.voices` is indexed by its ordinal.** Nothing in the language
  enforces that they agree. Insert an entry in the middle and every pattern still plays, in time,
  with a kick coming out of the hi-hat — which is why `TransportTest` identifies each voice by its
  measured brightness rather than trusting the array.
- **Voice gains are the balance between instruments; `Transport.BUS_TRIM` is where the group sits.**
  Keep them separate, as a mixer does. Three oscillators landing on a downbeat all start from phase
  zero, so their peaks genuinely align: the 3/4 Waltz measured **1.71** before the trim existed. The
  bus is added to the guitar and only then clamped, so a pattern that reaches full scale alone leaves
  nothing for the instrument.
- **No `sin()` in a swept voice.** `Tick` can use the coupled recurrence because a tick's pitch never
  moves; the kick sweeps, so it reads `SineTable`. `Transport.prepare` touches that table
  deliberately — first use inside a callback is class loading against the deadline.

- **Tempo is the pulse, not always the quarter note.** `TimeSignature.beatsPerBar` is pulses: 2 for
  6/8 and 4 for 12/8, because a 6/8 bar is two dotted quarters and a musician who says "at 70" means
  70 of those. It is also the lamp count, which is what makes a wrong SIG visible.
- **The clock is fractional and the remainder carries.** 130 BPM at 44.1 kHz is 20 353.846 samples a
  pulse. Rounding per beat drifts ~0.85 samples a beat — 109 by the 130th. `TransportTest` pins the
  130th beat to within three samples of the arithmetic, which no rounding implementation passes.
- **The warm-up must reach every pattern.** `AudioEngine.warmUpRhythm` walks `Feels.all()`, because
  FEEL is a dropdown and a dropdown is changed *while the stream runs* — the same reason `FxSlot`
  has `alternates`. It also forces `Feels`' initialiser, which builds every step table.
- **`--selftest --chain` drives it**, Rock with the click layered over it at 240 BPM, silent, and
  **after `engine.start`** — the warm-up stops the transport in its `finally`, so a version placed
  above that line reports it is running and measures nothing. A full kit rather than a metronome:
  the scheduler costs the same either way and the voices are the part that adds up.
- **Swing is a timing value, not extra rows.** A shuffle is straight rock played unevenly —
  `Feels.grooves` has the two side by side differing only in that number. It lengthens the on-beat
  and shortens the off-beat equally, so the pulse never moves.

Pattern names are the session's storage key, so **renaming a feel silently resets anyone's saved
choice to the plain click**. That is the tolerated failure; changing what a name means is not.

`Session` stores the rhythm as plain strings and numbers. `preset/` is free of `dsp/` for the same
reason it is free of `audio/`.

### Adding an FX slot type, a drive, an amp voice or a cabinet

Write the `AudioProcessor` as above, then add one line to the `TYPES` list of `FxSlot`, `Overdrive`,
`Amp` or `Ir`. Nothing else changes — the dropdown, the preset format and the warm-up all read that
list. All four are a `TypedModule`: one instance of every type, the selected one running, a fade
across a switch, every type's knobs captured, and `compactParameters` following the selected type.
The slot is positional and numbered and goes in a preset's `fx` list; the other three have fixed
names and go in its `modules` map, keyed by them.

The amp voices and the cabinets are one class each, `AmpVoice` and `CabinetVoice`, parametrised by
a `Spec`: a new family is a new spec, not new code. They are voicings in the style of a family —
the amp runs at twice the device rate because clipping at the device rate aliases — and a NAM
capture or a loaded impulse is the real thing; the dropdowns put the file first on the IR pedal for
that reason. The IR pedal's LOAD and ✕ belong to its `Loaded IR` type; `Board.syncIrHeader` hides
them on the cabinets. A preset from before the
Overdrive had types carries flat `Overdrive.Drive` keys and no `modules` entry, and `Board.apply`
puts the pedal on its first type before `applyTo` so those keys land where they always did — which
is why **the first drive stays `Smooth`, the original algorithm, with the original knob names**.

The drives are voicings in the style of a family of pedal, not models: the clipping curve, what is
filtered out before it, what is done after. Each is tested at its loudest to stay inside full scale
and to be silent on silence; the biased ones subtract the clipper's resting value for that.

Three rules both depend on:

- **Append only.** A preset stores the selection twice: by name in its `fx` list, which is what is
  read back, and incidentally as the `Type` parameter's positional index. Reorder the list and those
  two disagree, which is worse than either being wrong alone.
- **The warm-up must reach it.** `AudioProcessor.alternates` is how; `AudioEngine.warmUp` walks it
  and deduplicates by class, since JIT compilation and class loading are per class. A type first
  reached by a dropdown change mid-stream would otherwise load and interpret against the deadline.
- **Slots are numbered, never named.** `FxSlot.label` is computed from board position and renumbers
  when the board changes, so it is a display string and never an identity. That is why `Preset.fx`
  is an ordered list rather than a map: deleting FX 2 renumbers FX 3 into its place, and any key
  naming either would then point at the wrong module.

Board membership only changes with the stream stopped — the same rule the drag handle follows.
`EffectChain.replaceAll` publishes atomically, but an arriving effect must already have been through
`prepare` and the warm-up, and a departing one has its tail cut wherever it happened to be.

`enabled = false` normally means **bypass** — `EffectChain` skips the effect entirely. `MasterVolume`
overrides `mutesWhenDisabled` to invert that: the chain keeps calling its `process()` while off so it
can ramp to silence, because a volume control whose switch passed audio straight through would be
backwards. Any effect whose switch should silence rather than bypass needs that same flag; a mute
implemented by zeroing the buffer in one step would click, so ramp it.

## Constraints and known limits

- **Java 21 from Temurin**, `omegaToolchain` in `build.gradle.kts` — see the collector note under
  Build and run. The foojay resolver in `settings.gradle.kts` downloads it where it is missing, so
  local `JAVA_HOME` need not be 21. The vendor is pinned (2.2.2) because the releases are Temurin
  and "any 21" on a machine with IntelliJ is the JetBrains Runtime: `gradlew run` then maximised
  the window to twice the screen at 200 % scaling while the release did not, and a local bundle
  would have shipped JBR. Every toolchain lookup — compile, run, jlink, jpackage, provenance — goes
  through that one spec; a new one must too.
- Kotlin 2.1.20, `mavenCentral()` only. **JNA is the one runtime dependency, taken under LGPL 2.1**
  rather than the Apache 2.0 it is also offered under — this project is GPLv3-or-later and either
  would do, but a dual licence has to be elected once and written down, and it is: in README.md, in
  `build.gradle.kts` and in `ui/Licences.kt`, which `LicencesTest` pins. Change all three or none.
  Never introduce the Steinberg ASIO SDK: it would add a native build step and vendored code under a
  licence of its own, and `IASIO` is already hand-declared from its published vtable layout.
- **Latency, measured on the interface this was developed against** (Sonicake, 44.1 kHz only, ASIO
  driver reporting min 8 / max 2048 / granularity powers-of-two):

  All verdicts are from 60 s with an allocation flood running (`--selftest --chain --stress`), which
  is the only version of the test worth quoting.

  | Backend | Buffer | Driver-reported round trip | Worst callback / period | Verdict |
  | --- | ---: | ---: | ---: | --- |
  | ASIO | 8 | 5.17 ms | 0.34 / 0.18 ms | **fails** — two callbacks overran their period |
  | ASIO | 16 | 5.35 ms | 0.19 / 0.36 ms | clean, but over half the period is spent |
  | ASIO | 32 | 5.71 ms | 0.25 / 0.73 ms | clean |
  | ASIO | 64 | 6.44 ms | 0.15 / 1.45 ms | **the low-latency recommendation** |
  | ASIO | 128 | 9.91 ms | 0.20 / 2.90 ms | clean; the comfortable recommendation |
  | WASAPI exclusive | 264 | 17.96 ms | — | clean; needs no third-party driver |
  | Java Sound | 7056 (160 ms line) | ~160-200 ms | — | the fallback tier |

  **The chain grew again on 2026-10-29** — the amp voice at twice the rate, a synthesised cabinet,
  a board LEVEL — and was measured over the virtual cable at 264 frames under `--stress`: worst
  callback 0.28 ms, against 0.30 ms for the chain before them, so the additions are inside the
  variation between runs. Not an ASIO-at-64 figure; the Sonicake was not attached. With `--split`
  the two-board chain measured the same 0.28 ms.

  **The ASIO rows were re-measured on 2026-08-12** against the widened `--chain` above — more DSP
  than the chain that produced the previous figures, and no worse. 16 frames passed where it had
  been marginal, which says the added cost is smaller than the variation between runs; read it as
  "not worse" rather than as an improvement, and note that a *pass* at 16 still spends 53 % of its
  period against 10 % at 64. The WASAPI and Java Sound rows are older and were not repeated.

  Caveat on all of them: the input was silent, so `Compressor`'s over-threshold branch — its one
  per-sample logarithm — never fired. Everything else in the chain costs the same either way.

  **These figures have no NAM capture in them, and that matters more than the caveat above.**
  `--chain` cannot load one. Measured from the running application at 64 frames with a capture in
  the chain: realtime 1.0000, 0 xruns, 0 deadline misses — and a **worst callback of 1417 µs against
  a 1451 µs period, 97.7 % of it**, against the 0.15 ms the table reports. It holds and it has
  nothing spare. **With NAM loaded, recommend 128 frames, not 64.**

  Note how little the buffer buys below 64 frames: the driver's fixed overhead is ~66 frames in and
  a 154-frame floor out, so halving the buffer from 32 to 16 saves 0.36 ms of a 5.7 ms round trip
  and costs most of the margin. The knee is at 32-64.
- **Sample rate is a latency lever too**, which is why RATE is a picker beside BUFFER rather than a
  constant. The period is frames over rate: 128 frames is 2.90 ms at 44.1 kHz, 2.67 at 48, 1.33 at
  96. `SampleRates` holds the negotiation and has tests; `dsp/` needed no change for any of it,
  because every coefficient already derives from the rate passed to `prepare`.
- **Two-clock pairings under WASAPI have limits worth knowing.** Input and output are separate
  `IAudioClient`s joined by a ring, and each negotiates its *own* buffer size — they need not match.
  Measured: the same device both directions runs clean (0 xruns at 264 frames), and two *different*
  physical devices drop out at the smallest periods as their crystals drift — a USB mic into a
  wireless headset gave 7.7 xruns/s at 144 frames and 3.9/s at 288. The remedy is a larger buffer,
  the same device both ways, or ASIO. The counter reports it rather than hiding it.
- **Some drivers cannot work in exclusive mode at all**, and only runtime measurement finds them.
  The AORUS HDMI output grants whatever buffer it is asked for and then fires its event every three
  quarters of it, so one-buffer-per-event outruns it by 33 % for ever. `WasapiStream` watches its own
  realtime ratio and stops with a named explanation rather than breaking up silently.

  ASIO figures are `ASIOGetLatencies`, which includes the driver's safety offsets and excludes the
  converters. **No true cable-to-cable measurement has been taken** — that needs a lead from output
  to input and `--measure`. Treat the driver's numbers as good estimates, not as the truth.
- `AsioBackend` funnels every driver call through a single COM-apartment thread (`ComWorker`). ASIO
  drivers are thread-affine and several crash if `createBuffers` arrives on a different thread from
  `init`. The realtime callback is the exception and arrives on the driver's own thread.
- **Latency vs. dropouts on the Java Sound backend only** is still tunable without a rebuild:
  `-Domega.audio.captureMs=`, `-Domega.audio.playbackMs=`, `-Domega.audio.cushionMs=`,
  `-Domega.audio.drift=false`. Verify any change with `--selftest`, not by ear.
- The engine is mono end to end; stereo output is the same signal duplicated across channels.
  `StreamRequest` already carries channel counts, so widening `AudioProcessor.process` to two buffers
  later would not reopen the seam.
- **Linux runs since 1.1.0, measured on one laptop** (Manjaro, PipeWire, HDA Intel PCH, no guitar
  interface). ALSA direct holds 256 frames under `--chain --stress`; 128 and 64 fail on that card,
  as does ALSA's own `alsaloop`, so the card is the limit. JACK has only met a dummy-driver jackd.
  `known-issues.md` §5 lists what is unverified. The seam needed no change beyond two defaulted
  members — `DeviceCapabilities.unusableReason` and `AudioStream.schedulingNote` — and nothing in
  `dsp/`.
- **The AppImage needs a vendor JDK as the build toolchain.** The image names its runtime's exact
  build from the JDK's `release` file, and a distribution JDK (Arch's, for one) leaves
  `IMPLEMENTOR_VERSION` out, so `appDirFiles` stops rather than ship a notice with a hole in it. CI
  uses Temurin through `setup-java`. `appimagetool` is not fetched by Gradle; pass
  `-Pappimagetool=`. CI pins 1.9.1 by SHA-256 in **both** workflows — change them together.
- **Realtime on Linux is an account setting, not ours.** rtkit grants it unprivileged on most desktops
  (priority 20 here, with `rtprio` 0), but only after the process caps `RLIMIT_RTTIME`; `LinuxRt`
  does that. `--list-backends` ends with a `Realtime:` line naming the fix per distribution family.
- A seam validated by one native implementation is probably the wrong seam. It now has two (ASIO,
  WASAPI) plus Java Sound, and the two natives have genuinely different shapes — one clock versus
  two — which is the useful kind of evidence.
- Nimbus is forced in `Theme.install()` because, unlike the native look-and-feels, it honours colour
  overrides on both Windows and Linux. `UIManager` colour keys must be set *before* the L&F is
  installed.

## Testing

617 tests in `src/test/kotlin/`, none of which needs an audio device and none of which opens a
socket. The update suites run through the seam against canned files in `src/test/resources/update/`:
`ReleasePickerTest` against a releases JSON shaped like GitHub's with the traps in it (a hot-fix
listed first, a tag that is not a version, a draft), `ChecksumsTest` against FIPS 180-4's own `abc`
digest, `InstallerTest` against temp folders with the launch injected, and
`NoNetworkOutsideUpdaterTest`, which is the promise on the About dialog as a test. `AlsaTest` covers the ALSA
codec and `/proc/asound` parsing against byte patterns worked out by hand; it touches no library, so
it runs on Windows too, and pins `clockOf`, the rule for which pairs share a clock;
`DriftFollowerTest` pins `joinFor` and simulates the follower against two clocks. The useful patterns are impulse
response (`DelayTest` checks an echo lands at an offset computed independently), boundedness under
extreme settings, and decay over time (`ReverbTest`).

`FxModulesTest` and `PresetFxTest` cover the EQ, the four new effects and the slot. Two habits there
worth keeping. **Every module claiming transparency is asserted bit-transparent**, with
`assertContentEquals` rather than a tolerance — a module you cannot leave in the chain at its default
settings is not transparent, and "close" hides that. And the numbers come from the filter order or
the decibel figure rather than from the implementation: a -12 dB bell reduces its own centre
frequency to a linear 0.251; a 2 Hz tremolo dips to silence exactly twice in a second; a 300 Hz low
cut attenuates 50 Hz identically at 44.1 and 96 kHz, which is the standing guard against the
hardcoded-44100 bug. The de-esser's band split was rewritten because a test written that way failed
before the module had ever run.

The low-latency work added three suites, all built on the same principle — assert against a number
you worked out yourself, not against what the code currently returns:

- **`LoopbackProbeTest`** puts a delay line of a known length between the probe's output and its
  input and checks it reports that length. It sweeps several delays (a probe returning a constant
  would pass a single case), runs at 96 kHz as well as 44.1, and — the two that caught real bugs —
  buries the burst under 0.25-amplitude broadband noise and under a loud 100 Hz tone. The noise case
  is why the onset walk-back has a learned floor: without one it walked straight through the noise
  and reported an onset hundreds of frames early.
- **`BackendSeamTest`** pins the registry's promises (never empty, never throws, ordered best first,
  every unavailable entry carries a usable reason) and `legalBufferSizes`, including the nasty cases:
  granularity -1 with a non-power-of-two minimum, granularity 0, a step of 1, and a driver returning
  nonsense.
- **`SampleRatesTest`** covers rate negotiation against the two real devices that exposed the bug —
  a 44.1 kHz-only USB interface and a 48 kHz-only HDMI output. It asserts the intersection, which
  rate is chosen and why, that the period shortens as the rate rises, and — as a regression guard —
  that the no-overlap message never again tells the user to change a Windows sound setting. Since
  1.6.0 it also pins the converter's side: a converting backend offers the output's rates, a native
  rate is recommended over a converted one, the capture rate agrees with the rate the sizes were
  probed at, and that same failing pair negotiates at 48 kHz with the input converted.
  `ResamplerTest` checks that uneven chunks give the same samples as one call, which is how a
  capture packet arrives.
- **`AudioEngineTest`** covers the callback body: silence in/silence out, the input buffer is never
  written to (several backends hand out a view onto driver memory), output is clamped, a chain that
  throws yields silence and a flag rather than noise, short blocks leave the buffer tail alone, and
  meter ballistics attack instantly and release slowly. It also asserts that `render` **allocates
  under 64 kB over 20 000 blocks**, measured with `getCurrentThreadAllocatedBytes` — a bytes
  assertion rather than a timing one, because allocation is what triggers the collection. **Read
  the counter through `org.example.Allocation` (in the tests), nowhere else.** Until 2.3.0 every
  such check read it by reflection, which Java 21's module system refuses; the helper returned -1,
  each test returned early on it, and all seven passed without measuring anything. The helper reads
  `com.sun.management.ThreadMXBean` directly, fails rather than skips if the counter is missing,
  and does its checks once at first use — a read inside the measured stretch must be the counter
  alone, since kotlin.test's assertions allocate. With a four-float array (32 bytes) planted in
  every block, the checks report 640 000 over 20 000 blocks. The split
  tests sit beside those: an idle second board is never run, the sum arrives by a fade and leaves by
  one, the post stage sees the sum, and the allocation bound holds with both boards running, and
  again with the looper playing three lanes and recording a fourth.
- **`LooperTest`** drives the loop box block by block as the engine does, against the rules rather
  than the code: a lane recorded over `n` blocks is `n × frames` long and plays back the samples it
  was given; the first lane sets the loop and a second waits for the top of it and stops at its
  length; a wrap inside a block starts the recording at that sample; a through-lane is halved by a
  chain that halves and an after-lane is not; off, the lanes fade and the playhead holds; a rate
  change keeps a 100 Hz tone at 100 Hz. `LaneFilesTest` round-trips a lane through a WAV, cuts a
  long file to a minute and converts a 48 kHz file to 96.

Swing and everything that touches a driver are not unit-tested. Verify those with `--selftest`
(add `--chain --stress` or the result means little), `--measure` if a lead is patched, and by
running the app. The number to watch is `realtimeRatio`, not `deadlineMisses`.
