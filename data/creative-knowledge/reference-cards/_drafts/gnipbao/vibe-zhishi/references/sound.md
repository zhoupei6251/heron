---
status: raw
title: Sound: the BGM plus a sound-effects stem
source_repo: gnipbao/vibe-zhishi
source_path: references/sound.md
source_revision: fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed
source_url: https://github.com/gnipbao/vibe-zhishi/blob/fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed/references/sound.md
---

# Sound: the BGM plus a sound-effects stem

The reference videos carry only the campaign BGM. Since 2026-10-22 (《傅里叶变换》) our episodes also carry a sound-effects stem: ambience for each world and exact sounds on the things the picture does. The BGM stays the clock; the stem never competes with it. This file is the house method: what to add, how loud, how to make it, and how to deliver it so the platforms that add the BGM themselves still get the effects.

## Contents
1. Rules
2. What gets a sound
3. Sourcing: recordings first, then the foley library
4. The cue sheet and the stem
5. Levels, measured
6. Delivery: two films
7. Checklist

## 1. Rules

- **Every sound has a cause on screen.** A viewer could point at what made it: the forge, the pen, a circle arriving, a string being plucked. Nothing decorative.
- **Few and exact.** Each world gets one or two ambience beds and a handful of hits. The 161-second 傅里叶 episode has about 100 cues and 220 placements, and most of them sit near the threshold of hearing.
- **The BGM is the clock.** Hits land on picture events, and the picture events sit on the BGM's grid (`beat.md`), so the hits fall on the beats too. Never add a hit on a beat where nothing happens on screen. Beds breathe with the BGM map (`format-dna.md`): they can come forward in the 76.6–93.6 s dip, and must drop under the lift at 93.6 s.
- **Instrument notes on the reveals.** A reveal (the concept word, a number, the title, the twist, the 金句) can carry one instrument note in the BGM's key, on its beat: `bell`, `pluck`, `soft_piano` in `sfxlib.py`, chosen by the world's material (`beat.md` §6). This is what makes 卡点 heard as well as seen.
- **Audible mathematics is allowed.** `hyperframes/references/sound.md` bans synthesised tones as UI accents. When the film is about waves, a sine on the BGM's key growing into a square wave as the picture adds circles, or a plucked wire tuned to the third harmonic, is the subject itself, not an accent. Keep such sounds in the BGM's key (measure it: a chroma analysis with numpy, see §3), under the music, and only while the picture shows the maths.
- **Rotate takes.** A repeated sound (ticks, clunks, plucks) is a different take each time (`rotate: true` in the cue sheet, which changes the seed per placement). The same tick on every hit is the most common tell.
- **Light before sound.** A hit's peak lands on or a frame after its picture, never before.
- **Deterministic.** Generated sounds are seeded; the cue sheet is computed from the same easings the picture uses, so a timing change in the scene is a one-line change in `make_cues.py`.

## 2. What gets a sound

| Kind | Examples from 《傅里叶变换》 | Level under the BGM |
|---|---|---|
| Room / world bed | workshop room tone; night surf and wind in the dip; the inner ear | 18–26 dB (beds are felt, not heard) |
| Mechanism bed | a watch recording filtered to a mechanism texture while the brass machine turns; the tide machine's hum | 20–28 dB |
| Pen and fire | the red-hot pen's hiss while a line is drawn; sparks; the forge | 14–20 dB |
| Ticks and clunks | a brass tick when a circle arrives; pulley clunks; the needle's snap | peaks 8–14 dB under the BGM's peaks |
| The maths | the sine→square tone (48–56 s); plucked harmonics (59 s, 146 s, 154 s); the chord that arrives in the ear | 4–8 dB |
| Reveals | air swells into the title, the stars and the burst out of the phone; a warm metal "settle" when a drawing completes | 10–16 dB |
| The one impact | a bass impact under the twist line (114 s), trimmed to 1.5 s so its sub tail does not drone | about 3 dB under the BGM's peak |
| Silence | the quick waves dying in the iron ring (34–37 s); Lagrange shaking his head | nothing: the absence is the point |

## 3. Sourcing: recordings first, then the foley library

1. **Recordings for anything that exists in the world.** `npx hyperframes media-use resolve --type sfx --intent "<concrete thing>" --project videos/<slug>` searches Openverse (Freesound) for CC0 / CC BY sounds and falls back to the bundled 21-file library. Name the thing (`fireplace fire crackling`, `clock mechanism gears ticking`), not the mood. Expect misses: "ocean waves" and "bellows" returned nothing, "paper slide" fell back to a whoosh. Copy the keepers into `assets/sfx/` with real names and write `assets/sfx/CREDITS.md` (title, creator, licence, link), which the B站 and 小红书 copy must carry for CC BY sounds.
2. **Probe every file before trusting it.** Decode with ffmpeg and read duration, peak, RMS, spectral centroid and where the loudest 50 ms windows sit. The "chimney wind" recording had a 30 Hz centroid (sub-bass only, useless as wind); the bundled `impact-bass-2` peaks at 0.36 s, not at the end its description implies. Numbers beat descriptions.
3. **The foley library for what follows the picture or is the maths.** `scripts/sfxlib.py` (numpy + scipy, run with `uv run --with numpy --with scipy python …`): `pen_hiss`, `sparks`, `fire`, `sea`, `wind`, `room_tone`, `brass_tick`, `pulley_clunk`, `settle`, `karplus` (a plucked wire), `additive` (a sine growing into a square wave on a schedule), `chord`, `swell`, `rumble`, `gliss_noise`, `hum`, `dust`, `scratch`, `modal`. All seeded, all return float32 at 48 kHz; the mixer normalises them.
4. **The key and the grid of the BGM.** `uv run --with numpy python scripts/bgm_key.py assets/bgm.m4a` decodes it and runs a chroma analysis against Krumhansl key profiles per BGM section. The campaign BGM is F major, with F minor colour in the intro and the 76.6–93.6 s dip. Its grid (`scripts/beat_grid.py grid`): a beat every 1.0628 s (≈ 56.5 BPM), a bar every 4.2514 s, from 0.092 s. Tuned sounds use F3 = 174.61 Hz and its harmonics; notes by name with `sfxlib.note_hz("C5")`; F, C and G are safe anywhere, A and D only in the main sections.
5. **Bundled impacts** (`~/.claude/skills/media-use/audio/assets/sfx/`, Pixabay licence) are fine for the one impact; the risers and whooshes there are cinematic-trailer sounds and do not belong in this genre.

## 4. The cue sheet and the stem

- `videos/<slug>/sound/make_cues.py` writes `sound/cues.json`. It replicates the kit's easings (`K.io`, `K.out`, `K.hash`) in Python and computes every placement from the scene code's own numbers: the time a circle arrives is the inverse of the easing that grows it, the plucks fall on `59.1 + i·0.3` because the strings do.
- `scripts/sfx_mix.py cues.json assets/sfx-mix.wav --report sound/REPORT.md` renders generators, decodes files, trims, fades, filters, pans, places, limits the sum to `headroom_db` and writes one stereo WAV the length of the film plus a report with every placement's peak.
- `index.html` carries it as one track next to the BGM, and the root gets a true-peak ceiling (the master bus):

```html
<div id="root" data-composition-id="main" … data-fx-chain="{&quot;version&quot;:1,&quot;nodes&quot;:[{&quot;type&quot;:&quot;truepeak&quot;,&quot;id&quot;:&quot;m1&quot;,&quot;label&quot;:&quot;Delivery ceiling&quot;,&quot;params&quot;:{&quot;ceiling&quot;:-1.5,&quot;lookahead&quot;:3,&quot;release&quot;:80}}]}">
  …
  <audio id="bgm" src="assets/bgm.m4a" data-start="0" data-duration="161" data-track-index="10" data-volume="0.62" data-automation='…fade from 158.2…'></audio>
  <audio id="sfx" src="assets/sfx-mix.wav" data-start="0" data-duration="161" data-track-index="11" data-volume="1"></audio>
```

One premixed stem rather than a hundred `<audio>` tags: the cue sheet is the editable source, Studio shows one lane, and the same file is what the BGM-less delivery muxes (§6). Per-cue tags are for films the user edits in Studio.

## 5. Levels, measured

Nobody here listens before the user does, so levels are set by numbers and the user's ear fixes the last few dB.

- **The BGM is a brickwalled master**: decoded true peak +3.7 dBFS, integrated loudness about −8 LUFS. At the old `data-volume="0.92"` it clipped the AAC encoder. Use **0.62** with the −1.5 dBTP ceiling: about −12 LUFS integrated, peaks under the ceiling, and room for the stem.
- **Stem targets** (RMS per scene, measured with ffmpeg + numpy against the BGM at 0.62): beds 18–26 dB under the BGM's RMS in that scene; the maths and the plucks within 6–10 dB; the twist impact's peak within 3 dB of the BGM's peak. `sfx_mix.py` keeps the stem's true peak at `headroom_db` (−4 dBTP) and the report lists each placement's peak, so a cue that is too hot shows up as a number.
- **After the render**: `ffmpeg -i render.mp4 -af ebur128=peak=true -f null -` for integrated LUFS and true peak, and `npx hyperframes audio render.mp4 --json` to confirm hits land where the picture does. Say in the delivery note that the mix was measured, not heard.

## 6. Delivery: two films

抖音, 快手 and 视频号 are published with the campaign BGM chosen from the platform's music library from 0 s (the user's practice; the campaign track is in the library). Before the stem, that meant turning the original audio off. Now the original audio carries the effects, so:

| File | Audio | For |
|---|---|---|
| `renders/<slug>_<date>.mp4` | BGM + stem, mastered | B站, 小红书, YouTube, 西瓜 |
| `renders/<slug>_<date>_sfx-only.mp4` | the stem alone (no BGM) | 抖音, 快手, 视频号: keep 原声 **on**, add the library BGM from 0 s |

On a song made for the episode (`song.md` §8) there is nothing to pick from a library: the full mix goes up everywhere with 原声 on, and the SFX-only film is a spare. The stem under a song stays light: only what the picture does, and the song's quiet moments left alone (`song.md` §7).

The second file is a remux, not a second render: `ffmpeg -i full.mp4 -i assets/sfx-mix.wav -map 0:v -map 1:a -c:v copy -c:a aac -b:a 192k -shortest out.mp4`. Tell the user which file goes where in `publish/发布文案.md`.

## 7. Checklist

- [ ] Every cue names its cause; nothing on silence or on the music's beats
- [ ] Recordings probed (peak, centroid, loudest windows); CC BY credits in `assets/sfx/CREDITS.md` and in the B站 / 小红书 copy
- [ ] Tuned sounds in the BGM's key; the sine→square and the plucks only while the picture shows them
- [ ] BGM at 0.62 with the master true-peak ceiling; stem under −4 dBTP; per-scene RMS table read
- [ ] `hyperframes check` passes with the audio attributes
- [ ] Render measured: LUFS, true peak, hits on the picture
- [ ] Both films delivered, with the platform table in the publish copy
