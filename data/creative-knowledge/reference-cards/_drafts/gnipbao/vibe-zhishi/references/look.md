---
status: raw
title: The look pass: from lines on a dark ground to a lit place
source_repo: gnipbao/vibe-zhishi
source_path: references/look.md
source_revision: fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed
source_url: https://github.com/gnipbao/vibe-zhishi/blob/fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed/references/look.md
---

# The look pass: from lines on a dark ground to a lit place

The first full build of 《傅里叶变换》 told its story with thin lines on a near-black ground. The frame audit measured it: 52 of 322 sampled frames thin, 9 empty, and the hook's first second without a bright accent. In the user's words the story was fine but "画面主题、动效还差". The look pass is what fixed it: the same scenes, now in rooms with light, materials and depth. Do it once per episode, after the full build and before the motion pass (`motion.md`) and the sound pass (`sound.md`). All of it is in `assets/starter/js/look.js` (`VZ.L`).

## Contents
1. Halation: light that glows
2. Every world is a room
3. Atmosphere: shafts, motes, bokeh, mist
4. Materials
5. People
6. Documents
7. The hook's three seconds
8. Per-world recipes
9. Measure it

## 1. Halation: light that glows

Real light bleeds into the film around bright things. Without that, a hot line is a flat stroke; with it, the line burns.

- `VZ.L.post(g, cv, {near, far})` is the last call in every canvas scene's `draw`. It thresholds the frame (`contrast(2.4) brightness(0.9)`), blurs it at quarter and eighth size, and screens it back over the picture. Only the highlights bloom; the dark ground stays dark.
- Strengths: warm rooms `near 0.45–0.5, far 0.3–0.34`; the night sky `0.6 / 0.4` (stars want to glow); the sea in the dip `0.42 / 0.28`.
- It costs two small blurred draws per frame. Never use a full-size `filter: blur()` on a 1920×1080 canvas per frame.

## 2. Every world is a room

A mechanism floating in a void is a diagram. The same mechanism with a dim room behind it is a scene.

- **Plates** are static backdrops painted once at build time (`VZ.L.plate(key, w, h, blurPx, paint)`) with depth-of-field blur baked in. Paint dark silhouettes (`#070403`) on a slightly lighter wall (`#120B07`), each with a faint warm rim on its upper-left edge (the light comes from the scene). Keep the centre of the frame plain: shelves and windows go to the edges.
- **Parallax**: `VZ.L.drawPlate(g, plate, cam, anchor, par, dx, dy)` draws the plate as if it were further away than the subject. `par 0.5` moves it at half the camera's speed, which reads as depth in any push or pull. `VZ.L.plateSpace` sets the same transform so a window's light can be drawn in plate pixels.
- Plates in the starter, as templates: `atelier()` (shelves of books, a globe, an armillary sphere, a clock, a moonlit arched window, a cabinet with an hourglass), `forgeWall()` (bricks, a chimney hood, tongs and hammers on a rack, bellows), `hall()` (panelled wall, two tall windows, bookcases, a chandelier frame). Paint new ones per episode; reuse a plate across scenes that share a place, so cuts between them feel like one world.
- A scene that bursts into the next (`motion.md` §4) keeps the same plate at the same scale on both sides of the seam.
- **A world inside something** (an organ, a pipe, a mine, a cable) is that thing cut lengthwise: `VZ.L.cutaway({ x0, x1, top(x), bot(x), wall, cap, windows, cavity })` paints the vessel once (the mass around it, its walls' cut faces, the fluid inside, openings through the base, a round far end) and returns the plate with a `Path2D` of the inside to clip motes and light to. `VZ.L.wipe(g, plate, p, feather)` lets the place build itself around the subject, base first. In 傅里叶 the ear was a membrane on a dark ground with a grid; uncoiled and cut open, it became the cochlea: a bone canal tapering to its apex, the stapes in the oval window at the base, the round window below it.

## 3. Atmosphere: shafts, motes, bokeh, mist

- `VZ.L.shafts(g, t, {x, y, angle, len, n, gap, w0, w1, a, rgb, motes})`: beams from a window or a lamp, alpha 0.045–0.06, with dust motes drifting inside them. Moonlight is cool (`165,186,222`); a lamp is warm.
- `VZ.L.bokeh(g, t, {seed, n, rgb, a})`: big soft discs close to the lens, alpha 0.03–0.06, warm embers in the workshop, cool spray at sea. They give the frame a foreground.
- Mist: a horizontal glow squashed to a tenth of its height and drifting (`g.scale(1, 0.09); K.glow(...)`), three bands near the horizon.
- Every one of these is a pure function of `t`.

## 4. Materials

- **Brass** is a bevelled ring (dark outline, a three-stop gradient) whose highlight stays where the light is while the ring turns; spokes and teeth turn with it. On paper it needs its dark outline to read.
- **Hot iron** cools behind the pen: white-hot at the nib, ember behind (`K.hot`, `heat`), and the bloom makes it burn.
- **Paper** is a texture painted once: fibres, mottling, a deckled edge, a darker rim, a heading and lines of script in iron-gall ink (`VZ.L.page`). Under a candle it is the brightest large area in the film; ink on it is dark brown, the newest mark red (`VZ.L.PAGE.ink` / `.red`).
- **Wood and cloth**: a cabinet with brass corner plates; a table cloth with folds (alternating dark and faint light stripes) and a fringe.
- **Water**: swell lines that are sums of sines, a moon path of glints widening towards the viewer, a broken white band of foam on the break, wet sand that mirrors the moon.
- **Water at night** (`VZ.L.moonPath`): the dark sea is only as good as the moon on it. A column of light made of stacked horizontal gradient bands, narrow at the horizon and widening towards the viewer; glints crowding to its middle (the sum of two hashes gives a triangular spread); the brightest glints flare sideways (a glow scaled 3.2 × 0.55), never as round dots; swell lines silvered where they cross the column (a horizontal gradient stroke). Paint the sky palest low down under the moon, so ships and people on the horizon stand black against it, and catch the moon on their decks with thin light lines, strongest nearest the column. The dip in 傅里叶 went from a dim grey plate to a nocturne this way, still dark: struct over its first five seconds rose from 0.05–0.13 to 0.13–0.22, and its one empty frame was gone.
- **Membranes, ribbons, string beds** (`VZ.L.band`): a band between two polylines with a vertical gradient fill (lit top, dark bottom), a bright top edge and a dim bottom edge, and a comb of fibres across it, recoloured towards white-hot where the band moves most. A flat filled shape reads as a chart; the same shape with fibres and a lit edge reads as a thing.
- **Instruments of measure** (`VZ.L.rule`): an engraved brass rule under a quantity, ticks where the real scale puts them (on the cochlea they crowd towards the low end, by Greenwood's function), and only the two end values labelled. It makes the axis true without making the frame a chart; the values go in RESEARCH.md.
- **Bone and stone** (`VZ.L.cutaway`): a cut face is a dense, lighter lamina along the cut edge, then spongy cells that grow larger away from it, mottled, with each cell's far lip catching the light; the whole face is masked so the light from the cavity falls off and the material dissolves into the dark mass. Draw cells as soft-edged blobs; hard dark dots on a flat tan read as terrazzo, not bone.
- **Glass** (`VZ.L.loupe`): a brass-rimmed loupe beside the subject, dark glass with a sheen and a faint graticule, a thin circle where it looks and a leader line between them, a small "×5" engraved on the rim. Inside it, the scene's own geometry at ×4–×6 (`motion.md` §1). In 傅里叶 it follows the pen round Hanson's square, and the circles too small to see on the square spin in it.

## 5. People

Faces are still banned. People are lit volumes, not blobs.

- `VZ.L.figure(g, x, base, {hair, prop, shake, hot, flick})`: a seated person behind a table. Coat with lapels catching the candles, a standing collar and a cravat (period cues for c. 1800; change them per era), one of four hair silhouettes, forearms on the table, hands that catch the light.
- **Two-tone rim**: cool moonlight on the top of the head and shoulders from the windows behind, warm candlelight on the hands, cravat and lower coat from the table. The person the narration names gets a hot rim (`hot`).
- **Give each one a gesture**: hands clasped, holding a paper, chin on hand, holding a quill. Four people with four poses read as a room of individuals; four identical silhouettes read as a chart.

## 6. Documents

A page that matters in the story is a real page: `VZ.L.page(g, t, A)` with its title (`VZ.L.pageTitle`, e.g. the memoir's title in the original language), handwriting, a shadow on the desk and a candle's light moving across it. The scenes before and after a page seam draw the identical page, so the cut cannot be seen.

## 7. The hook's three seconds

What the hook must do (one subject, a change in 3 s, words and picture agreeing, the concept by 8.6 s) is in `hook.md`; this section is how to light it. The first narration line makes a promise ("这张脸，是一笔画出来的"). Pay it inside three seconds:

- Show the whole subject from frame 1, even if faintly. 傅里叶 engraves the full profile on the plate (a dark line with a light line one pixel off) and lets the hot pen burn it in; the engraving fades as the real line covers it.
- Start the pen on the most recognisable part (the brow and the nose of a profile), and pull the camera back so the whole subject is in frame by about 3 s.
- `frame_audit.py` flags `HOOK` when the first three seconds have little detail or no bright accent.

## 8. Per-world recipes (what 傅里叶 used)

| World | Plate | Light | Life |
|---|---|---|---|
| Workshop (hook, shadow, phone, end) | atelier | lamp pool on the machine, moon shafts from the window | dust in the pool, embers near the lens |
| Forge | forge wall | fire on the room and the hood, flickering | embers rising, coals glowing |
| Paris hall | hall | moon shafts behind, chandelier and table candles in front | flames, smoke wisps, the backlight breathing with the candles |
| Channel at night | painted live | moon, its column and glints on the water, the sky pale under it, silver on cloud edges and decks | ships and balloons bobbing, clouds crossing, glints flaring, foam, mist |
| Star chart | painted live | stars, nebula washes | twinkle, a shooting star, constellations, an engraved degree ring, a brass loupe following the pen |
| Inside the ear | the uncoiled cochlea cut lengthwise (`cutaway`): spongy bone walls, the stapes and the round window at the base, the helicotrema at the apex | a light pool under the membrane; each note lights the bone above and below its place | motes drifting in the fluid (clipped to the canal), fibres glowing where the wave stands tall, the stapes pumping with the chord, the round window bulging the other way |

## 9. Measure it

Run `scripts/frame_audit.py` on the render before and after the pass and keep both reports in `review/`. 傅里叶's numbers: median struct 0.169 → 0.200, thin frames 52 → 13, empty frames 9 → 1, HOOK flags 2 → 0. Then read the per-second table for the sparsest stretches that are not seams and give each a place and a material (night water, a loupe, a membrane over a rule): 0.200 → 0.208, thin frames 13 → 6, empty 1 → 0, no THIN run left. Cutting the ear open (`cutaway`) took its seconds from struct 0.15–0.21 to 0.41–0.48 and the film's median to 0.221. The targets are in `review.md`.
