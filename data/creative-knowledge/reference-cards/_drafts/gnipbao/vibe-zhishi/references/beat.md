---
status: raw
title: 卡点: the picture on the BGM's beats
source_repo: gnipbao/vibe-zhishi
source_path: references/beat.md
source_revision: fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed
source_url: https://github.com/gnipbao/vibe-zhishi/blob/fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed/references/beat.md
---

# 卡点: the picture on the BGM's beats

The tutorial that breaks down the genre (`教程拆解/`, 2026-10-22) names 卡点 as one of four levers of traffic: in the hot films "每次画面的切换都能踩在音乐的节奏上", which makes them hard to stop watching. Its method: analyse the music, mark the strong beats, put every change of the picture on one. We measured whether that holds, then built the grid into the starter and the checks.

## Contents
1. The evidence
2. The grid
3. What goes where
4. In code
5. How a change lands on a beat
6. Musical hits: instrument notes in key
7. Check it

## 1. The evidence

`scripts/beat_grid.py video` takes the 40 biggest picture changes of a render (cuts, entrances, reveals: peaks of the frame-difference curve) and counts how many sit within 150 ms of a downbeat (the 重拍, every 4.25 s, chance 7%) or a half-bar (every 2.13 s, chance 14%).

| Films | On the downbeat | On the half-bar |
|---|---|---|
| 比特新语's six hits (涌现, 文明, 剃刀, 意外, 熵增, 光遗传) | 12–28%, mean 17% (×2.4 chance) | 15–32%, mean 25% |
| 叁号暗房's four hits | 5–10%, ~chance | 12–22% |
| Our four episodes | 0–8%, chance or below | 5–18% |

So 比特新语 does lock its big changes to the strong beats, loosely; 叁号暗房 does not; we never did. Ten films is a small sample, so treat the numbers as direction, not law. 卡点 is one lever, not the whole answer: the hook (`hook.md`) and the cover (`publish.md` §3) carry at least as much. But it is the cheapest one, because our films are code and every change can sit exactly on a beat.

## 2. The grid

The campaign BGM is rock steady (measured with librosa: a grid fitted to the onset envelope over the whole track, the period to 0.02 ms and the offset to 2 ms):

| Unit | Length | Count from | Use |
|---|---|---|---|
| eighth | 0.53142 s | 0.092 s | the finest grid: mechanism ticks, a series of arrivals |
| beat (拍) | 1.0628 s | 0.092 s | what a listener taps (≈ 56.5 BPM): narration groups, lines |
| half-bar | 2.1257 s | 0.092 s | a secondary accent |
| bar | 4.2514 s | 0.092 s | its first beat is the 重拍 (the kick sits there): scene changes, the big entrances |
| phrase | 2 bars, 8.50 s | 0.092 s | the music's sentences |

Every section change of the music sits exactly on a downbeat:

| Bar | Time | Music | Film |
|---|---|---|---|
| 0–3 | 0.09–17.10 | intro, quiet | the hook (`hook.md` §4) |
| 4 | **17.10** | lift, +5.7 dB | the title |
| 4–17 | 17.10–76.62 | main A (bars 4–11 alternate loud and soft) | anchor, mechanism |
| 18 | **76.62** | dip, −4 dB | the low point |
| 22 | **93.62** | lift | the twist |
| 22–36 | 93.62–157.39 | main B | develop, recap, 金句 |
| 37 | **157.39** | the music stops | end card |

`python3 scripts/beat_grid.py grid` prints every bar with its beats and loudness; `snap 17,94.1` gives the nearest grid points for any times.

## 3. What goes where

| Event | On |
|---|---|
| A scene change (the centre of a crossfade, a zoom-through seam, a cut) | a downbeat; the big ones on a phrase start |
| The title bloom, the concept word, the twist line, the 金句, the end card | the section's downbeat (17.10, 8.59, 93.62, …) |
| A narration group's start (`t`) | a beat; the hook's groups, the concept, the twist and the 金句 on downbeats |
| A later line in a group (`at`), a keyword's glow | a beat, or an eighth |
| Mechanism events: a circle arrives, a counter ticks, a floor flashes, a seal stamps, a string is plucked | beats or eighths; a series of N arrivals one per beat, speeding to one per eighth if it should accelerate |
| A camera move | starts on a beat, ends on a downbeat; its length is a whole number of beats (`VZ.G.beats(n)`) |
| Ambient life (water, motes, smoke) | free: it is continuous. Its accents (a shooting star, a flare, a bird crossing) on beats |
| Sound hits | on their picture event, which is on the grid (`sound.md` §1) |

Density follows the music: in main A and main B a change every half-bar to beat; in the dip (bars 18–21) one change per bar, slower and darker; the twist on 93.62 is the hardest hit of the film (fast entrance, the impact sound, a flash of light).

## 4. In code

- **Scene code** writes times from the grid, never as decimals: `VZ.G.bar(9)` (38.35), `VZ.G.beat(37)` (39.42), `VZ.G.e8(n)`, a duration `VZ.G.beats(4)`, and `VZ.G.snap(t, "beat" | "bar" | "half" | "e8")`. The helpers are in the starter `lib.js`.
- **Handoffs** in `main.js`: `VZ.xfade(tl, a, b, VZ.G.bar(n), {d: 1.0})` centres the crossfade on the downbeat.
- **Narration**: write it, then `python3 scripts/beat_grid.py narration js/narration.js --write`. It snaps each `t` to the nearest downbeat or half-bar when close, else to the nearest beat, moves each `at` with it, keeps each group's length and the 0.2 s gap, and writes `js/narration.snapped.js` next to it. Run `check_narration.py` on that file, read the changes, then replace `narration.js`. On 傅里叶 it took 7 of 36 groups on the grid to 36 of 36 with no new errors.
- **Cue sheet**: `make_cues.py` uses the same constants (E8 = 0.53142, B0 = 0.092), so a hit computed from the scene's own easing lands where the picture does.
- **Another track or a song** (`song.md`): `scripts/song_map.py` writes the beats measured in it to `js/beats.js`, loaded before `lib.js`, and the same calls read them: `bar(0)` is the first downbeat, `beat(-1)` a pickup before it, `VZ.G.S.chorus` a section named after the lyric tag. Sung lines follow the singing, so `beat_grid.py narration` has nothing to snap there.

## 5. How a change lands on a beat

The beat is the moment the viewer feels the change, so put the start of the fastest part of the motion on it:
- An entrance with an ease-out (`expo.out`, `power2.out`) starts on the beat; most of the change happens in its first frames. Narration groups that should hit use `in: 0.35` (`VZ.narrate` then uses `expo.out`); soft lines keep the default 0.9 s blur-in, still starting on a beat.
- A crossfade is centred on the beat (`VZ.xfade` does this).
- A cut or a zoom-through seam is on the frame of the beat.
- An arrival with an ease-in (a falling drop, a stamp) ends on the beat: start it `duration` earlier.
- Never anticipate by more than a frame; light before sound (`sound.md` §1).

## 6. Musical hits: instrument notes in key

The tutorial's other half of 卡点: the hot films carry instrument sounds on their key moments, which make the picture feel played by the music. Ours can do this exactly, in the BGM's key:

- The BGM is F major with F-minor colour in the intro and the dip (`scripts/bgm_key.py`, `sound.md` §3). F, C and G belong to both, so they are safe anywhere; add A and D (the major pentatonic F G A C D) only in main A and main B. A note in key on a beat sounds like part of the music; play the candidate over the BGM at its time before keeping it.
- `sfxlib.py`: `bell(note)` (celesta or music box: a number, a star, a reveal), `pluck(note)` (a plucked string: low and dark like a 古琴 for Chinese classics, high and bright like a harp), `soft_piano(note)` (intimate moments, the 你 lines), plus `karplus`, `modal`, `chord`. Notes by name: `{"gen": "bell", "args": {"note": "C5"}}`.
- Choose the instrument by the world's material: 古琴 pluck for 道 and the classics, celesta for childhood and memory, felt piano for the viewer's own life, a bell for science and machines, a low pluck for the dip.
- One note per reveal, on its beat, 8–12 dB under the BGM; a rising run (F A C D F) for a series of arrivals; never on an empty beat. They sit in the stem with the rest of the foley, so the BGM-less delivery keeps them.

## 7. Check it

- `python3 scripts/beat_grid.py narration js/narration.js`: all groups on the grid.
- After a render: `uv run --with numpy python scripts/beat_grid.py video renders/<film>.mp4`. Targets: ≥ 25% of the 40 biggest changes on a downbeat and ≥ 35% on the half-bar (above the best reference hit). It lists the biggest changes that are off the grid, with the nearest beat, so the fix is a one-line change.
- On a song, add `--beatmap assets/beatmap.json` to `grid`, `snap` and `video`. Our four song films: 68–82% of the biggest changes on the beat, 30–35% on the bar; target ≥ 60% and ≥ 30%.
- Put both numbers in the review (`review.md`, 节奏).
