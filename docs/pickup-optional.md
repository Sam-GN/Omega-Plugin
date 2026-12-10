# Electric — a nylon or acoustic guitar turned towards an electric

**Status: built in 2.5.0, as the FX slot type `Electric`** (`dsp/Electric.kt`). Written 2026-08-12 as
a proposal for a pickup-position comb alone, and rewritten on 2026-12-10 when that comb became one
part of five. The file keeps its old name because other documents point at it. Companion to
`profile-optional.md`, which is still a proposal and holds the first measurements of the instrument.

**Not yet done: nobody has played through it live.** Everything below was measured offline on one
recording. See §6.

---

## 1. What it is for

A nylon-string or acoustic guitar with a pickup under the saddle, made to sound like a solid-body
electric *before* any amp. What leaves the module is meant to be what an electric's jack gives: no
cabinet, no reverb, no drive. The rest of the board does those, as it would for a real one.

It is in the style of a two-humbucker, 24-fret electric with a five-way selector. It is not a model of
any particular guitar and nothing in the program says it is.

---

## 2. What separates the two instruments, measured

One recording, 2026-12-10: the same riff played on a solid-body electric and then on a nylon-string,
about twelve seconds each. Both takes are finished sounds with some processing on
them, so they are a guide and not a target; §3 says what was left out because of it.

Levels relative to each take's own 200 Hz to 800 Hz, 0.1 s after each note that was left to ring:

| | 500 Hz | 800 Hz | 1.6 kHz | 2.5 kHz | 3.15 kHz | 4 kHz | 6.3 kHz |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Electric | -11.9 | -17.7 | -23.7 | -17.6 | **-14.2** | **-18.0** | -51.8 |
| Nylon | -17.5 | -22.5 | -21.7 | -22.7 | **-27.4** | **-29.9** | -40.9 |

How fast a ringing note falls, the median over every stretch where it only falls:

| | 300-900 Hz | 900-2500 Hz | 2.5-5 kHz |
| --- | ---: | ---: | ---: |
| Electric | -11 dB/s | -16 dB/s | **-27 dB/s** |
| Nylon | -27 dB/s | -40 dB/s | **-84 dB/s** |

The second table is the important one. The top of a nylon note is gone three times as fast, so there is
nothing for a filter to raise: boost 3 kHz and only the pick gets louder. This agrees with
`profile-optional.md` §2.2, found on a different recording.

---

## 3. What was deliberately not copied

The electric take falls off a cliff above 5 kHz: 33 dB between 4 and 6.3 kHz, and 25 more by 10 kHz.
That is a speaker cabinet, not a guitar, and this module must not have one, because the board does. Its
own top falls at the 12 dB an octave a pickup has. Some of the electric's peak at 3 to 4 kHz is probably
the same cabinet, which is why STEEL's default stops short of matching it. The reverb and the note
lengths were left alone too.

---

## 4. The five parts, in order

1. **The body** (BODY). Two dips, at 110 and 210 Hz, where a hollow box has its air and top
   resonances. HOLLOW leaves them in. A fixed 3 dB dip at 1.8 kHz takes out some of the hardness of a
   saddle pickup whatever BODY says.
2. **The pick** (PICK). The part above 2 kHz is turned down while it is rising, by how fast it rises
   against itself, so it works the same at any playing level. A held note is left alone, which needed a
   dead zone: the two level followers never quite agree on a steady tone, and without it PICK dulled
   every sustained note by 1 dB. A test holds that.
3. **The steel** (STEEL). The middle of the note, 400 Hz to 1.8 kHz, is brought to a constant size, bent
   into harmonics, kept only above 2.8 kHz, and given the size of the *whole* note. That last step is
   what makes it work: the bottom of the note is the part that rings, so the top now rings with it.
4. **Where the pickup is** (PICKUP), §5.
5. **What the pickup is** (VOICE and TONE). A coil and its cable are a second-order low-pass with a peak
   at the corner: 3.4 kHz for MODERN, 4 kHz for VINTAGE, 5.5 kHz for SINGLE. TONE takes the corner down
   to 600 Hz, as the capacitor in a guitar does.

---

## 5. The pickup's position

A magnetic pickup senses the string at one point, a distance *d* from the bridge, and cannot hear a
harmonic that is still there. For harmonic *n* on a string of length *L* it hears `|sin(n · π · d / L)|`,
which is a comb with its nulls at

```
f = m · c / (2d)
```

where *c* is the speed of a wave on the string. *L* cancels, so **on one string the notches do not move
as you fret up the neck**, and a fixed delay is the right model:

```
y[n] = x[n] - g · x[n - D]        D = 2d / c
```

A pickup under the saddle is close to the point every harmonic shares, so it has almost no comb of its
own, and the module supplies one. There are four coils, 36 and 54 mm from the bridge and 138 and
156 mm, and a position is a mix of them:

| PICKUP | Coils |
| --- | --- |
| BRIDGE | both bridge coils |
| INNER | the two coils that face each other, one from each pickup |
| BOTH | all four |
| OUTER | the bridge coil nearest the bridge and the neck coil nearest the neck |
| NECK | both neck coils |

SINGLE uses one coil of each pickup instead of two, on the positions where there is a choice. What the
selector of any particular guitar does in its in-between positions was not checked; this is a common
arrangement.

**One delay for six strings is the compromise.** The first draft of this document missed it: *c* does
not change along a string but it differs four to one between the outer strings, and they arrive mixed.
So *c* is a middle string's, 340 m/s, chosen between the G and the B, and the delayed copy is dulled above 4 kHz,
which keeps the first notch and blurs the later ones. The consequence is that the low strings sound as
if the pickup were nearer the bridge than it says, and the top string the other way. Only a pickup per
string would fix that.

The five positions are matched in level, within 4 dB on plucked notes, so the knob changes the colour.

---

## 6. How close it gets, and what is open

The nylon take through the module at its defaults, NECK and MODERN, on the same measure as §2:

| | 500 Hz | 800 Hz | 1.6 kHz | 2.5 kHz | 3.15 kHz | 4 kHz | 6.3 kHz |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Electric | -11.9 | -17.7 | -23.7 | -17.6 | -14.2 | -18.0 | -51.8 |
| Nylon through the module | -13.0 | -18.6 | -21.4 | -18.9 | -15.9 | -22.1 | -43.8 |

The largest miss in the band that matters is 1.25 kHz, 8 dB too low, where the neck's notch is deeper than the
real one. The fall of 2.5 to 5 kHz went from -84 to -60 dB/s, against the electric's -27: better and not
there. **The low and middle of the note still die as a nylon string does**, and the module does not
pretend otherwise; a compressor after it is the tool for that.

- **Chords get rougher as STEEL goes up.** Bending two notes at once makes tones that belong to
  neither. On synthesised steady chords of three and six notes they sit about 22 dB below the sound at
  the default and 16 to 17 dB below with STEEL full. Single notes have none.
- **The guitar is still in the room.** Headphones, or enough volume to cover it.
- **Not tried live**, on any guitar. The recording is finished sound and not a bare pickup, so a dry one
  of the instrument it is meant for is the next thing to measure.
- **Touch is not corrected**: string tension, bends and a tremolo arm are the player's and the guitar's.
