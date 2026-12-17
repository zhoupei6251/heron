---
status: raw
title: Visual design: stunning and intuitive
source_repo: gnipbao/vibe-zhishi
source_path: references/visual.md
source_revision: fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed
source_url: https://github.com/gnipbao/vibe-zhishi/blob/fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed/references/visual.md
---

# Visual design: stunning and intuitive

Read this before designing any scene. Everything here was learned the hard way on 《道·十层宇宙》. Its first cut was clean but abstract: thin rings, colored discs, particle bands. The user's verdict was "不够惊艳，不够直观". The second cut made each named thing visible and the camera travel through one world, and that one landed.

## Contents
1. Seven principles (with the why)
2. The muted-viewer test
3. Technique catalog (what exists, where, how to reuse)
4. Three directions (Gate B)
5. Palette and light
6. Typography and text on screen
7. Bans

## 1. Seven principles

1. **Open on the money shot, as one subject.**
   - Frame 1 should already be the most spectacular, recognizable image of the topic, and it should be *one* thing, big and in the middle, so the eye lands on it at once (`hook.md` §2).
   - Douyin decides in about 3 seconds, and an abstract, busy or empty opening loses that. On a phone a 16:9 film is a strip a third of the screen high.
   - In 道 v2, the film opens inside the halos of the Three Pure Ones, then dives through all ten worlds into the fire. Only then does it pull back to the whole tower and ask 「你在第几层？」.
2. **One spine image that transforms.**
   - Choose one world the film keeps returning to, and change it at every act. It makes 160 seconds feel like one place, and each return pays off the last.
   - 世界的本质: 37 windows → the lamps inside them → stars.
   - 道: the tower (dive) → condensing top-down → ranked with names → a drop of water falling through every floor → its reflection threaded with gold.
3. **Every named thing gets a concrete picture.**
   - When the narration names 三清, the viewer should see three crowned seated figures in halos, holding a pearl, a ruyi and a fan.
   - When it names 凡人, they see a town with lit windows, chimney smoke and people walking.
   - A colored disc with a label is a diagram, not a picture.
4. **Mechanisms become physical transformations of recognizable things.**
   - 「轻而清的往上飘成了天」 → particles rise and condense into mist clouds and a star field. 「重而浊的往下沉成了地」 → particles sink and fill a mountain range. Then a person appears on a hill, then pines, golden deer, a river of light and birds.
   - 「越往下越重」 → the islands condense from the top down; the high ones float and bob, the low ones sit still.
5. **A continuous camera through one world, moving on the music.**
   - Use dives, push-ins and pull-backs rather than slide-like cuts, so the viewer feels like they are traveling.
   - Moves start on a beat and arrive on a downbeat; scene changes are centred on downbeats (`beat.md` §3).
   - Between scenes, use soft blur crossfades (`VZ.xfade`), or a light bloom when the title comes out of the hook.
6. **Designed light.**
   - A near-black ground, and one accent color that belongs to the key concept (gold = 道).
   - Backlit silhouettes: dark shapes on lit platforms, with a colored glow behind each world.
   - A few small bright accents: windows, halos, ghost fire, flames.
   - Light leads the eye; the accent should cover only about 0.1–3% of the frame.
7. **Ambient life.**
   - Something always moves: rays turn, cranes flap, smoke rises, flames flicker, water flows, rim dots orbit, embers rise, ships bob, clouds cross the moon, one shooting star.
   - A frozen frame reads as a slide; gentle motion reads as a world.
   - Every motion is a pure function of `t` so seeking and rendering stay deterministic.

## 2. The muted-viewer test

For each scene, look at the snapshot with the narration covered and ask: could someone say what this shows? 「天宫」「一座城」「地狱的火」 pass; 「一些彩色的椭圆」 fails. Also check:
- **Frame 1:** is it beautiful on its own, with no text?
- **Readability:** is any text sitting on a bright area? Fix it with a scrim, by reframing, or with the narration halo (built into the starter CSS).
- **Phone size:** at about 1/3 scale, can the key words and the spine image still be read? Key text is ≥48px at 1080p.

## 3. Technique catalog

All of these exist in the two episodes. Reuse the code rather than rewriting it.

| Technique | Where | Notes |
|---|---|---|
| Silhouette primitives: roofs, halls, pavilions, pines, trees, willows, dead trees, figures, seated figures, crowned deities, lotus, clouds, mountains, cranes, birds, ox/horse/deer/dog, ghosts, gates, judge, guards, houses, banners, cauldron, spikes, flames | `assets/starter/js/silhouettes.js` (`VZ.P`) | Draw in a fixed "scenery space" (100 units = 50px) so objects keep the same size everywhere. Retint for light-drawn scenes with a fill swap. |
| Illustrated stacked worlds (floating islands with undersides, backdrop glows, scenery, rims, ambient anim) | `videos/dao-ten-layers/js/cosmos.js` | Geometry lessons: a gap of ≥112px between islands, flat discs (ry = 0.09·rx), shallow undersides (≤16px). Otherwise the island above hides the scenery below. |
| Camera through a world | `VZ.camera(tl, worldDiv, keys)` in the starter | Keys are `{t, d, px, py, s, sx, sy, ease}`, meaning "put world point (px,py) at screen (sx,sy) at scale s". Make the world div tall (`style.height`) when the scene is taller than 1080. |
| Particles that become shapes | `videos/dao-ten-layers/js/scenes-a.js` (s05) | Canvas, closed-form positions. Sample targets inside shapes (cloud circles, the area under a mountain ridge, points along a figure's strokes), lerp chaos → target with `VZ.smooth`, then fade in a solid silhouette over them. |
| Dotted globe | `videos/dao-ten-layers/js/globe-dots.js` + s03 | Natural Earth land sampled on a Fibonacci sphere, orthographic projection, labels that follow rotating cities. |
| Falling column of characters | dao s01 | One proxy drives a whole column; each floor flashes gold as the head passes. |
| Kinetic word swap | dao s10 | Characters on arcs swap places (下 ↔ 况), then the color drains to grey as the meaning flips. |
| Water drop + ripples + pool | dao s11 | The drop falls with `power2.in`; each floor ripples as it passes. |
| Reflection | dao s12 | A mirrored copy (`scale(1,-1)` about the water line), masked to fade with depth, with a gold axis and aura. |
| Title from light | dao s01 → s02 | The top glow swells into a full-screen bloom, the title ink-blooms out of it, and a seal stamps down (no bounce). |
| Narration halo, scrims | starter CSS / dao s06 | `.narr .ln` has a soft dark radial background. Add a bottom gradient scrim when the camera zooms onto bright areas. |
| Night sky | `VZ.paintSky` | A static canvas: gradient, mist and seeded stars. |
| Component test harness | `videos/dao-ten-layers/review/test/cosmos-test.html` + `scripts/still.sh` | Render a component zoomed per part to judge the art before wiring it into scenes. |
| The look layer | `assets/starter/js/look.js` (`VZ.L`) | `post` (halation), `plate`/`drawPlate`/`plateSpace` (painted backdrops with parallax: `atelier`, `forgeWall`, `hall`), `shafts` (beams with motes), `bokeh`, `figure` (a seated person, period cues, two-tone rim, a gesture), `page` (a candle-lit manuscript), `moonPath` (the moon's column and glints on night water), `loupe` (a brass magnifier showing the same drawing closer), `band` (a membrane or ribbon with a comb of fibres that glow where it moves), `rule` (an engraved brass rule, true ticks, ends labelled), `cutaway` (a vessel cut lengthwise: bone or stone walls, fluid, windows, a round end) and `wipe` (a place that builds itself around the subject). See `look.md`. |
| Canvas scenes from global time | `assets/starter/js/kit.js` (`VZ.K`) | One `<canvas>` per scene redrawn from `t` (`K.drive`), a camera (`K.cam`), glows, red-hot lines that cool behind the nib (`K.hot`), brass rings and ticks, canvas text in the house fonts, seeded stars. Every frame renders on its own. |
| Epicycle machine | `videos/fourier/js/epicycle.js` (`VZ.Epi`) | Sample any closed path → DFT → a chain of brass circles whose pen draws it in red-hot iron (`draw(m, g, phase, {lit, cool, ringA, nib, sparks})`). The 300-circle face and Hanson's square. Reusable for any "circles draw a shape". |
| Waves in depth → plucked strings | `K.strings(g, t, comps, {yaw, spread, flow, pluck, labels})` | The same components seen from the front (a tangle) or the side (a row of strings); `spread` pulls them apart in depth as the view turns; `pluck` rings each string out. |
| Zoom-through seam | `VZ.BURST` in `videos/fourier/js/scenes-c.js` | One scale function drives the last frames of one scene and the first of the next (the face bursts out of the phone), so the cut is invisible. |
| Travelling wave | `videos/fourier/js/scenes-c.js` s10 | A disturbance that runs in from one end, grows to its own place and dies past it (Békésy's cochlea). |

## 4. Three directions (Gate B)

Before building, make three stills of the opening shot. Each should be a genuinely different direction, not three tints of one idea. For each, choose:
- **Rendering style:** backlit silhouettes on lit platforms, ink wash, line art on dark, light-painting, paper-cut, or diagram plus illustration.
- **Palette:** ground, one accent and its meaning, and supporting hues.
- **Spine-image treatment:** how the world looks, and how it will transform in each act (one line per act).
- **Opening move:** what the camera does in the first 3 seconds.

Build each still as a small HTML page using the starter lib and silhouettes (no timeline needed). Render it with `scripts/still.sh page.html out.png`, then show the three images side by side with a 3-line description each. Let the user pick or mix. Don't default to the previous episode's look: 世界的本质 was amber night streets and 道 was 玄黄 silhouette worlds.

## 5. Palette and light

- **Ground:** near-black, tinted toward the accent (#06070C, #070A12, #0C0604).
- **Accent:** belongs to one concept (道 = gold #E8C277; 灯/思想 = amber #F2B44C). Use it for that concept's keywords, its glow and its axis, and nothing else.
- **Supporting pair:** for 道 this was cool vs warm, 清 #BFD6D9 vs 浊 #8A6B48.
- **Seal red (#C23B2A)** appears only on a seal stamp.
- Backdrops are radial glows, not flat fills. Silhouettes are #08090E with small bright accents. Pick per-floor or per-world tints from one family so the whole frame reads as one designed light.
- Avoid neon cyan and magenta, rainbow gradients and gradient text.

## 6. Typography and text on screen

| Role | Font | Notes |
|---|---|---|
| Narration | Songti SC 700, 52px | Halo background; bottom: 100px; max 2 lines |
| Classical text (big quotes, the 13 characters, 每下愈况) | Kaiti SC 700/900 | Ink-bloom entrance (`VZ.ink`) |
| Titles | Kaiti SC 900 for a single big glyph; Songti SC 900 with wide tracking for words | |
| Cites | Kaiti SC 400, 27px, dim | 「——《书名》篇名」 |
| Footnotes | Songti SC 400, 22px, #85837C | 「＊…」 in a corner |
| Caps line | Baskerville, uppercase, 0.34em tracking | |
| Numbers / HUD | IBM Plex Mono (bundled woff2) | |

All Chinese fonts load with `local()` @font-face in the starter `index.html`. Kaiti/Songti ship with macOS and work in headless Chrome; on other systems, map these families to fonts you have. Keep world-space labels out of the narration band (y ≈ 822–980 at 1080p), because `hyperframes check` fails on overlapping text.

## 7. Bans

- Abstract stand-ins for named things: dots, rings, swatches, labels alone.
- Slide-show pacing: one static card per beat; 大字轮播.
- Bouncy or elastic easing, typewriter narration, shaking text.
- Faces on gods or people. Silhouettes only.
- The 提灯人 brand character or the lantern-to-star ritual.
- The reference infographic itself, or any mention of it.
- Reusing the previous episode's palette or spine image without a reason.
