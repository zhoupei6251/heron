---
status: raw
title: Format DNA — measured, not guessed
source_repo: gnipbao/vibe-zhishi
source_path: references/format-dna.md
source_revision: fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed
source_url: https://github.com/gnipbao/vibe-zhishi/blob/fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed/references/format-dna.md
---

# Format DNA — measured, not guessed

Source: 10 reference videos in `参考/`. 叁号暗房 ×4 (叔本华 / 尼采 / 傲慢 / 虚无主义) and 比特新语 ×6 (涌现 / 熵增 / 微醺 / 趋光 / 剃刀 / 意外). Raw data is in `analysis/`: contact sheets, OCR timelines in `analysis/onscreen_scripts/`, and `bgm_energy_map.txt`.

## What the genre is

| Item | Measured | How |
|---|---|---|
| Voice | None in all 10. On-screen text is the narration | whisper found only music |
| Music | The same track in all 10 (both accounts), always from 0s | waveform cross-correlation 0.77–0.999, lag 0–48 ms |
| 卡点 | 比特新语's six put 17% of their 40 biggest picture changes on a downbeat (chance 7%); 叁号暗房's four do not; our first four did not | `scripts/beat_grid.py video`, `beat.md` §1 |
| Length | 87–170s; the full track is 170.5s | ffprobe |
| Text volume | 50–65 lines per video, median 10–13 字 per line, 2–3.5s per line, ≈4–5 字/秒 (600–800 字 total) | OCR timelines |
| Punctuation | 句号 on 25–68% of narration lines; 破折号 0–4 per video | OCR big/TITLE lines |
| Color | Near-black ground tinted toward the accent (e.g. #05060F, #0C0604). The accent covers only 0.1–3.4% of pixels | per-frame pixel stats |
| Accents seen | 涌现 #BAD44C · 意外 #FB6444 · 微醺 #EDA73F · 熵 #C6A562/#FFE67C · 趋光 #64A6DE + gold · 尼采 #964C43 · 傲慢 #B56C3E + red | same |

## The BGM beat map

Measured twice: by loudness (`scripts/bgm_map.py`, 2 s windows) and by beat tracking (librosa, a grid fitted over the whole track). The track is rock steady: a beat every 1.0628 s (≈ 56.5 BPM, the kick on the first beat of each 4.2514 s bar) counted from 0.092 s, and every section change falls exactly on a downbeat. `python3 scripts/beat_grid.py grid` prints the full table; `beat.md` says what goes on which beat.

| Bar | Time | Music | Use it for |
|---|---|---|---|
| 0–3 | 0.09–17.10 | intro, mid-low energy | the hook: line 1 on 0.09, the turn on 4.34, the concept word on 8.59, the promise on 12.85 (`hook.md` §4) |
| 4 | 17.10 | lift, +5.7 dB | the title blooms out of the hook's light |
| 4–17 | 17.10–76.62 | main section | credible anchor → mechanism, shown as physical change |
| 18–21 | 76.62–93.62 | dip (−4 dB) | the darkest or quietest beat: the problem, the hierarchy, "人还剩下什么" |
| 22 | 93.62 | lift back | the twist: the "原来如此" with its source, the film's hardest hit |
| 22–36 | 93.62–157.39 | second main section | develop the twist, recap images, callback to the hook; the 金句 on a late downbeat (148.89 or 153.14) |
| 37 | 157.39 | the music stops | end card: title, caps line, optional dedication; fade to black 160–161s |

The references name their topic by 7.5–8.6 s (叁号暗房: 傲慢, 权力意志, 虚无主义 as big words), often put a "现在，回到……" turn at 73–80s, and set the title at 8–20s. Our episodes used the dip for the low point and the 93.6 s lift for the twist; both work.

## Our two episodes (for calibration)

- 《世界的本质》 (`videos/world-essence`):
  - Accent: amber #F2B44C on #070A12.
  - Spine image: 37 lit windows, which become lamps and then stars.
  - Twist: Pascal's thinking reed at 94s.
  - 40 narration groups. Rendered and approved.
- 《道·十层宇宙》 (`videos/dao-ten-layers`):
  - Palette: 玄黄 — #06070C ground; gold #E8C277 belongs only to 道.
  - Spine image: the illustrated ten-world tower.
  - Dip: the ranked hierarchy. Twists: 高以下为基 at 94s, then 庄子 每下愈况.
  - Ending: the reflection.
  - Opens with a dive from 三清 into the fire of 地狱.
