---
status: raw
title: Script: narration on the beat map
source_repo: gnipbao/vibe-zhishi
source_path: references/script.md
source_revision: fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed
source_url: https://github.com/gnipbao/vibe-zhishi/blob/fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed/references/script.md
---

# Script: narration on the beat map

The narration is the voice. Viewers read it with no audio cue, so its rhythm must sit on the music and its lines must be short enough to read in one glance on a phone.

## Contents
1. Beat sheet on the BGM
2. Line rules
3. Hooks, twists, endings
4. narration.js format and checking
5. Publish kit (see publish.md)

## 1. Beat sheet on the BGM

| Time | Beat | Purpose | Example from 《道·十层宇宙》 |
|---|---|---|---|
| 0.09–17.1 (bars 0–3) | **Hook** (4 groups, one per bar) | A life moment or an instant question; the subject big from frame 0; the concept word big on bar 2 (8.59). Full rules: `hook.md` | 「如果世界是一座十层的塔，」「你觉得，自己在第几层？」「我们好像，一直在往上爬。」「两千多年前，有人用十三个字，写下了世界一层层的来历。」 (Built before hook.md; today 「道」 would land big on 8.59.) |
| 17.10–21 (bar 4) | **Title** on the lift | Title surfaces out of the hook's light; a caps line; a seal or glyph | 道 · 十层宇宙 / TEN STOREYS OF THE TAO |
| 21–37 | **Credible anchor** | A dated, sourced frame | the Axial Age, 800–200 BCE; 柏拉图 · 佛陀 · 老子 on a dotted globe |
| 37–78 | **Mechanism** shown as physical change | Explain the idea as a transformation of recognizable things; metaphor before terminology | 道生一…三生万物 → qi becomes sky, mountains, a person, then everything else → the tower condenses top-down |
| 76.6–93.6 | **Dip: the low point** | Hierarchy, loss, darkness: the problem at its starkest | the ranked tower; 「人，排在第七层。往上爬，成了一辈子的事。」 |
| 93.62 | **Twist** on the lift | The sourced "原来如此" | 「可老子自己说过：」 高以下为基 |
| 94–150 | **Develop and recap** | Second source, a word-level reveal, gather the threads; one mid-film question to the viewer is welcome | 庄子's dialogue; 每下愈况 → 每况愈下; water falls to the bottom |
| 140–157 | **Callback + 金句** (on a late downbeat: 148.89 or 153.14) | Return to the hook's question with the new view; a short parallel 金句 | 「那么，你在第几层？」「往上爬的人，看见的是塔；往下看的人，看见的是道。」 |
| 157.39–161 | **End card** | Title, caps line, optional dedication, the comment prompt; stays lit to the last frame | 「致每一个，爬累了的人。」「你在第几层？评论区，打一个数字。」 |

Aim for 38–42 groups and 50–65 lines in total, matching the references.

## 2. Line rules

- **Length:** ≤16 字 per line is the target and 18 is the hard cap. Two lines per group at most.
- **Time on screen:** a one-line group stays ≥2.2s, and a later line in a two-line group stays ≥1.4s. A group is read at ≤5.5 字/秒, and about 4–5 字/秒 overall.
- **Gold keyword:** at most one per line, marked `[关键词]`. It is the word the viewer should keep, often the 锚词.
- **Punctuation:**
  - 句号 and 逗号 are normal; the references use 句号 on 25–68% of lines.
  - Keep 破折号 to ≤3 per film. It reads as a dramatic pause, and overuse cheapens it.
  - Use 分号 only to join a parallel pair (「轻而清的……成了天；」「重而浊的……成了地。」). 「」 marks quoted speech.
- **Second voice:** in a dialogue, give the other speaker's lines `q: true` (dimmer). The 东郭子 lines in the 庄子 exchange used this.
- **Metaphor before the term:** show the thing, then name it with its source.
- **Plain words:** no 「赋能」-style jargon and no exclamation-heavy hype. The tone is calm, adult and a little poetic.

## 3. Hooks, twists, endings

**Hook patterns** (each speaks to 你). The eight shapes the hot films use, with the bar-by-bar layout and the four-question test, are in `hook.md`; write three hooks in three shapes and keep the fastest. The first line carries the film's contrarian point, not a set-up for it.
- What DOU+ flagged (2026-10-23, both C 级, most viewers gone in 2–4 s): 「凌晨一点，你还没睡。」→ 37 windows → 「这个世界，到底是怎么回事？」 (a mood, then an abstract question); 「如果世界是一座十层的塔，你觉得，自己在第几层？」 (a hypothetical; the real point came at 94 s).
- What replaced them: 「丢了 100 块，又捡回 100 块。」→「你以为扯平了，心里却还在亏。」 (a lived moment that sounds wrong, on a scale that stays tipped); 「人人都在往上爬。」→「老子，却让你往下走。」 (the twist's claim, moved to bar 0).
- Familiar phrase, unfamiliar truth: 「你一定说过"每况愈下"。但它原本的意思，正好相反。」

**锚词.** Choose it before writing, 2–4 字: 灯, 第几层. Introduce it in the hook, return to it in the middle, and re-answer it at the end. It also becomes the title and the search keyword.

**Twist.** Land it on the 93.62 s downbeat (the lift), preceded by a short setup line ending in a colon (「可老子自己说过：」), then the quote as a big classical line with a cite. A word-level twist deserves its own kinetic-type moment, like 每下愈况 swapping into 每况愈下.

**Endings:**
- The 金句 is short, parallel and concrete: 「往上爬的人，看见的是塔；往下看的人，看见的是道。」
- Optional dedication, the series sign-off: 「致每一个，……的人。」 Write it from the theme: 「还在夜里提灯赶路的人」, 「爬累了的人」.
- **A comment prompt on the end card**, below the dedication, that anyone can answer with a number or one word, tied to the hook: 「你在第几层？评论区，打一个数字。」, 「丢 100 块，你得捡回多少才扯平？评论区，报个数。」 DOU+ marked both early episodes down for having no 互动引导. Keep the last frame lit (no full fade to black), so the prompt is what the replay starts from. Repeat the question as the caption's last line.
- Skip "明天做一件小事" action items on philosophy topics; they turn it into 鸡汤.

## 4. narration.js format and checking

```js
window.NARRATION = [
  { t: 0.09, out: 4.14, in: 0.35, lines: [{ text: "如果世界是一座[十层]的塔，" }] },
  { t: 11.6, out: 15.6, lines: [{ text: "两千多年前，有人用[十三个字]，" }, { at: 13.3, text: "写下了世界一层层的来历。" }] },
  { t: 104.8, out: 107.1, lines: [{ text: "「说个具体的。」", q: true }, { at: 105.6, text: "「在[蚂蚁]身上。」" }] },
  // pos: "top" | "center"; size: "big" for a centered quote moment
];
```

- `t` is when the group starts and `at` is when each later line enters. `out` is when the group leaves (its fade starts 0.55s earlier).
- Every `t` and `at` sits on the BGM grid (`beat.md`): groups on beats, the hook's lines, the concept, the twist and the 金句 on downbeats. `in: 0.35` makes a line hit its beat (the default is a 0.9 s blur-in).
- Keep a ≥0.2s gap between one group's `out` and the next `t`.
- Text that belongs to the picture (big classical quotes, the 13 characters, the end card) lives in the scene code, not in NARRATION. Leave a comment where it would sit.

Run the checker after every edit:

```bash
python3 .claude/skills/vibe-zhishi/scripts/check_narration.py videos/<slug>/js/narration.js
```

It reports per-line length, the reading speed of each group, overlaps, total groups and lines, and the 破折号 count. Fix every ERROR; judge each WARN.

Then put it on the beat:

```bash
python3 .claude/skills/vibe-zhishi/scripts/beat_grid.py narration videos/<slug>/js/narration.js --write
python3 .claude/skills/vibe-zhishi/scripts/check_narration.py videos/<slug>/js/narration.snapped.js
```

Read the changes, then replace `narration.js` with the snapped file.

## 5. Publish kit

Moved to `references/publish.md`. It covers covers for every platform, the user's caption voice and the per-platform titles and tags.
