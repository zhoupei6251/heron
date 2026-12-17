---
status: raw
title: The motion pass: making the mechanism move
source_repo: gnipbao/vibe-zhishi
source_path: references/motion.md
source_revision: fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed
source_url: https://github.com/gnipbao/vibe-zhishi/blob/fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed/references/motion.md
---

# The motion pass: making the mechanism move

After the full build passes `check`, the first cut usually tells the story but shows its mechanisms as finished pictures: a wave that is already square, a square that is already drawn, a curve that simply fades in. The user's note on 《傅里叶变换》 was "故事可以，但是动效还差一点不够生动". This is the pass that fixes that, done once per episode before the sound pass (`sound.md`). Framework rules for easing, cuts and transitions are in `hyperframes/references/motion.md`; this file is what they mean for our illustrated, canvas-drawn worlds.

## Contents
1. Show the mechanism changing, live
2. Memory, newcomers, cooling
3. Ambient life, per world
4. Transitions with a cause
5. Entrances and data
6. The canvas kit (`js/kit.js`)
7. Review

## 1. Show the mechanism changing, live

A mechanism scene must let the viewer watch the cause produce the effect in the same frame. Every "before → after" is a single continuous motion:

| Weak (first cut) | Strong (second pass) |
|---|---|
| A square wave switches between 1, 3, 10, 100 terms | A chain of brass circles turns on the left; the pen's height is dragged out as a scrolling trace on the right; a new circle grows out of the pen's tip and the trace bends in front of the viewer; the series `sin x + ⅓ sin 3x + …` writes itself one term per circle |
| The temperature curve appears beside the iron ring | A glowing thread peels off the ring, lifts in an arc, straightens into the curve; six waves fall out of it one by one into their rows; the quick ones go dark first |
| The tangle "becomes" strings by a cut | All waves start stacked in one plane (a tangle); as the view turns they pull apart in depth; each string is plucked, rings and decays; the axis caption changes from 时间 to 频率 |
| Hanson's square is drawn once | A few circles draw a rounded square first; then circles keep arriving and the same loop sharpens as it is being drawn, with the count beside it |
| "80 circles" while only one or two are big enough to see | Every circle has an arm from its centre to the next; a brass loupe beside the square follows the pen at ×5, and in it the small circles that make the corner spin (`VZ.L.loupe`) |
| A chord "arrives" at the cochlea and three bumps appear | The chord comes in from the middle ear and drives the stapes in the oval window; a travelling wave runs in from the narrow end, grows to each note's own place and dies past it (Békésy), then the peaks stand up as strings. The membrane is a material: a lit band with a comb of fibres, short at the narrow end and long at the wide end, glowing where the wave stands tall, over a brass ruler whose ticks sit where the ear really puts each frequency (`VZ.L.band`, `VZ.L.rule`), inside the uncoiled canal cut open (`VZ.L.cutaway`) |

The test: pause anywhere and the frame should show the mechanism mid-change, not a state.

When the part that does the work is too small to see (the high harmonics at a corner, the tip of a spring, the last digits of a number), magnify it in place: a loupe beside the subject, a marker circle where it looks and a leader line between them, the same drawing inside at ×4–×6. Never draw a different illustration inside the loupe; it is the same geometry, closer.

## 2. Memory, newcomers, cooling

- **Trace memory.** A trace that scrolls keeps the state each point was drawn with (`tipY(tb, NF(tb))`): the old part of the wave stays round while the new part is square. That is what makes "adding a term" visible.
- **Newcomer flash.** Anything that joins a system (a circle, a string, a block) flashes once as it arrives: a glow that rises and falls over its grow-in (`Math.sin(π·grow)`), paired with a tick in the stem.
- **Cooling.** Lines drawn in red-hot iron are white-hot at the nib and ember behind it; a finished drawing cools to a low glow. When the story turns cold (the sea after the workshop), the ember light and the trail cool toward blue over the last second (`cool` in `VZ.Epi.draw`).
- **Ring-out.** A plucked string vibrates with a decaying wobble along its length (`K.strings` with `pluck`), never a constant vibrato.
- **Nothing switches.** Every light, glow, nib, label and trail has an envelope: it fades in and out over 0.3–1.2 s (`K.win`, `VZ.smooth`), and a formula that changes at a threshold blends across it. Never draw a glow under `if (p < 1)`, `if (t < 108.8)` or `nib: t < 134.6`; never multiply an alpha by a constant from one frame on. Each of those is a one-frame pop that no still can show. In 傅里叶 the white-hot stretch of the pen's line now cools into the resting ember over 1.2 s once the drawing closes (`done` in `VZ.Epi.draw`), the nib fades with it, and the pen stays lit while it rests at the corner between two passes of the square.
- **Driven parts move with their cause.** When something is pushed, show the thing that pushes and the thing that gives: in the ear, the stapes pumps in the oval window with the chord and the round window bulges the other way, because the fluid cannot be squeezed.

## 3. Ambient life, per world

Something moves in every frame, and it belongs to that world:

- workshop: dust drifting in the light pool; sparks off the nib; embers rising off the coals; a mechanism ticking
- a hall at night: candle flames flicker, smoke wisps rise, the backlight on the wall breathes with the flames (`flick`), a slow 6 px camera drift over 7 s
- the sea: swell lines; ships bobbing 2 px; clouds crossing the moon; glints on the water under the moon
- the sky: stars twinkle (phase per star); one shooting star, once; stardust ticks
- the inner ear: a soft swell of light, the membrane's travelling wave

All of it is a pure function of `t` (`K.hash`, `VZ.rng`), never `Math.random` or a clock.

## 4. Transitions with a cause

Blur crossfades (`VZ.xfade`) are the house default between worlds, but each film needs three to five seams that mean something. From 《傅里叶变换》:

| Seam | Mechanism |
|---|---|
| hook → title | the drawing's heat floods the frame (`#bloom`) and the title surfaces from the light |
| examiners → their page | the page pushes toward the camera; the next scene opens on the same page (an invisible cut, `blur: 0`) |
| the face → the sea | the ember light cools to blue before the crossfade (colour flood) |
| the tide → the stars | the predicted curve draws itself, then lifts into the sky and turns to starlight as the stars fade in (carry across) |
| the square → 1965 | the finished square drops out of frame as the seismograph's needle starts |
| the phone → the ear | the face inside the phone bursts out of it: one scale function (`VZ.BURST`) drives both the last frames of s09 and the first of s10, so the seam is invisible (object becomes the world) |
| the head → the cochlea | the glowing spiral in the head is the same spiral the membrane uncoils from: same screen size (34 px × the push's 4.2 zoom), same centre, same 2¾ turns, so the crossfade shows one spiral, not two; it grows as it uncoils. A motion strip showed the mismatch (a small spiral inside a larger ghost) that no single still did |

The rule for the invisible ones: both sides draw the same picture from the same function at the seam, then the camera keeps moving.

## 5. Entrances and data

- Stagger things that arrive together: names 120 ms apart, blocks 4 ms apart in reading order, list items 40–80 ms. Labels at 34–40 px, bold, in the accent or the brass.
- Data pops: a point that the sweep reaches pops from 30% to full with a brief glow (`K.out` over 0.25 s); a photo's blocks scan in row by row before the crisp image fades over them.
- Arrivals on long tails (`K.out`, `expo`-like), exits shorter than entrances; the same in-out ease on everything reads as generated, so camera moves use `K.io`, arrivals `K.out`, countdowns `K.lin`.
- Titles land and hold dead still; the motion moves to the world behind them.

## 6. The canvas kit (`js/kit.js`, in the starter)

Scenes after the hook are one `<canvas>` redrawn from global time: `K.scene`, `K.drive(tl, t0, t1, draw)`, `K.clear`, `K.cam(g, px, py, s, sx, sy)`. Drawing helpers: `K.glow`, `K.hot` (red-hot polyline), `K.line`, `K.brass`, `K.ticks`, `K.hub`, `K.nib`, `K.text` (canvas text in the house fonts; respects the caller's `globalAlpha`), `K.stars` / `K.drawStars`, and `K.strings(g, t, comps, {yaw, spread, flow, pluck, labels})`. Easings: `K.io`, `K.out`, `K.lin`, `K.win(a, b, c, d, t)` (in, then out), `K.hash` (seeded jitter). The epicycle machine (`js/epicycle.js`: sample a path → DFT → a chain of circles, `VZ.Epi.draw` with `lit`, `cool`, `ringA`, `nib`, `sparks`) is episode-specific but reusable for any "circles draw a shape" idea.

## 7. Review

- Snapshot in batches of at most 8 frames; a larger batch times out and comes back black, which looks like a broken film.
- Snapshot each new seam at −0.4, 0 and +0.4 s; after the render, read it as a strip and run `scripts/motion_audit.py` (`review.md` §2) for pops, holds and jolts.
- For each mechanism, snapshot three moments mid-change and ask whether the cause and the effect are both visible.
- `hyperframes check` at 0 errors after every pass; keep the narration band (y ≈ 822–980) clear of world text.
