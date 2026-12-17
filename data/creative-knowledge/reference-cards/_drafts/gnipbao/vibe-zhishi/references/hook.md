---
status: raw
title: The hook: the first 17 seconds, and above all the first 3
source_repo: gnipbao/vibe-zhishi
source_path: references/hook.md
source_revision: fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed
source_url: https://github.com/gnipbao/vibe-zhishi/blob/fb813f0bcdfd8ee2ea546b7b5cfd565644e181ed/references/hook.md
---

# The hook: the first 17 seconds, and above all the first 3

Our first four episodes were beautiful and still got little traffic. Douyin decides who stays in the first seconds: the 2-second and 5-second swipe-away rates feed every later decision about how widely the film is shown. So the hook is worth more care per second than any other part. This file is what the hot films do in those seconds, measured, and how to build ours to match. The look of the hook (light, materials) is in `look.md` §7; the timing grid is in `beat.md`.

## Contents
1. What the hot films do that ours did not (measured)
2. The picture: six rules
3. The words: formulas
4. The hook on the grid
5. Gate C: the hook strip and four questions
6. Our four openings, diagnosed

## 1. What the hot films do that ours did not

Source: the first 8.6 s of the 10 reference hits in `参考/` and our four renders, six frames each (`scripts/hook_strip.sh`), plus a tutorial that breaks down the genre (`教程拆解/`, 2026-10-22). Its advice on the hook: the first picture must grab, with "一个酷炫特效或者一个让眼睛落点的锚点"; and the words must be about the viewer — no terms up front, start from something they have lived.

| | The hot films (10) | Ours (世界的本质, 道, 落款, 傅里叶) |
|---|---|---|
| Frame 0 | One big subject in the middle, recognisable in a glance: an eye filling the frame, a 「我爱你」 chat bubble, one lit window in a dark room, a red running track, friends on a sofa after a party, a head in profile with a red line from its mouth, a phone chat | A block of small windows; three deities and a stack of worlds; a Latin manuscript page; a brass ring with an arm |
| First line readable | by 1.0 s, often from frame 0 | 1.3–1.6 s (start at 0.6–0.8 s, then a 0.9 s blur-in) |
| A change in 0–3 s the eye can follow | always: an information count falling 9.95 → 0.27 → 0 bit; a push into the pupil; dust settling as the window dims; a chat tree branching into a hundred readings; a head on a pedestal over a crowd | 世界的本质: nothing moves for 15 s. 傅里叶: an arm turns; the face is readable at about 5 s |
| Picture and words say the same thing | yes, muted you still get it | 落款: the words say "the first time you saw AI write", the picture shows a page from 1454 |
| The topic named | 7.5–8.6 s, as a big word: 傲慢, 权力意志, 虚无主义 | 16–21 s, with the title |

None of these needs a bigger budget. They are choices.

## 2. The picture: six rules

1. **One subject, big, in the middle, from frame 0.** It fills at least a third of the frame and is the brightest thing on screen, so the eye lands on it without searching (the 眼睛落点). Choose it from daily life (a phone, a window, a cup, a hand, an eye) or the topic's single most famous image. A wide establishing shot, a crowd of small things, a page of foreign script or a part of a mechanism all fail. Why: on a phone a 16:9 film plays as a strip across the middle of a tall screen, at about a third of its height; small things vanish.
2. **Something changes in the first 3 s, and it is the line's promise happening.** A counter running, a push into the subject, a light going out, a crack spreading, a number on a scale climbing, a drawing completing. Cause and effect in one shot. A pretty still with ambient drift is not a change. Put the change's turning point on a beat (`beat.md`).
3. **Muted, the picture says the line.** If the line names a phone, show a phone. If it names "you", show a person's hands, a desk, a screen at night — the viewer's world, not the 18th century. The historical world comes in on bar 1 or 2, as an answer.
4. **Text readable by 0.5 s.** The first group starts on the first downbeat (0.09 s) with `in: 0.35`, or is already set in frame 0 (the 「我爱你」 film does this). The concept word on bar 2 is big type in the scene, entered on its downbeat with a hit.
5. **The money shot within the first 8.6 s.** The most spectacular state of the spine image must appear before the concept word, not after the title. It is also the cover (`publish.md` §3), so the profile grid and the feed look like the same film.
6. **No slow open.** No fade from black longer than 0.3 s, no title card, no date, no name, no definition, no "两千多年前" in the first 4 s. Those come after the viewer has a reason to stay.

## 3. The words: formulas

Every hot hook is one of these shapes. They are listed with the film that used each so the pattern is clear; never reuse their lines.

| Shape | Pattern | Seen in |
|---|---|---|
| A lived moment, then "congratulations" | 「〈某个场景〉，你是否〈某种感觉〉？」→「如果是，那么恭喜你，」→「你撞上了〈概念〉。」 | 叔本华 (after a party), 尼采 (the second lap of a 1000 m) |
| Why do we… | 「为什么〈某个处境〉时，我们的第一反应，是〈某反应〉？」→「这，就是〈概念〉。」 | 傲慢 |
| A fact that sounds wrong | 「在〈更早的事〉之前，我们就已经〈某事〉了。」 | 微醺 (we drank before we walked upright) |
| One person and a miracle | 「他已经很多年，〈失去了什么〉。」→「〈某年〉，他重新〈做到了什么〉。」 | 光遗传学 |
| An everyday thing and a number | 「这句〈话〉，你已经说了〈N〉遍。」→「它现在带来的〈量〉，几乎是零。」 | 意外 (information theory) |
| Three everyday decays, the third one is you | 「〈物〉不〈管〉，就会〈坏〉。」×2 →「一段感情，不去管它，就会——」 | 熵增 |
| A screen moment | 「他三个小时，没回消息。」→「你的脑子，已经替他想好了一百种解释。」 | 剃刀 |
| You think X; it never was (认知反差) | 「你以为，〈常识〉。」→ 4 s 后「但它从来不是。」→「它是〈真相〉。」 The picture acts the words out: one line drawn straight, then bending into a network | 丝绸之路 (52.7 万赞; one glowing line on a dark map, nothing else) |

Rules for the words:
- Speak to 你 or to a person; no terms before the concept word.
- Line 1 is a full picture in ≤ 14 字 with one sensory or numeric detail (喉咙里泛起血腥味, 1000 遍, 三个小时).
- By bar 1 the viewer has a question in their head they want answered.
- Write three versions of the hook in three different shapes, read each aloud with the first frame in mind, and keep the one a stranger would answer in their head fastest. Put all three in the script for Gate B.

## 4. The hook on the grid

The intro of the BGM is four bars long (0.09–17.10 s). Use them like this:

| Bar | Time | Words | Picture |
|---|---|---|---|
| 0 | 0.09 | line 1, `in: 0.35`, readable by 0.5 s | the subject, big; the change already under way |
| 1 | 4.34 | the turn or the question | the change pays off; first cut or push on this downbeat |
| 2 | 8.59 | the concept word, big, in the scene (「这，就是〈概念〉」) | the money shot: the spine image at its most spectacular |
| 3 | 12.85 | the promise: why it matters to you, or the dated anchor | the world opens; the camera starts its first long move |
| 4 | 17.10 | (title lockup) | the title blooms out of the hook's light on the lift |

The full title still lands on the lift at 17.10 s; what moves earlier is the concept word, so nobody leaves not knowing what the film is about.

## 5. Gate C: the hook strip and four questions

Build the first 17 s, render or export it, and make the strip with the closest reference hit under it:

```bash
.claude/skills/vibe-zhishi/scripts/hook_strip.sh videos/<slug>/review/hook.jpg videos/<slug>/renders/<pilot>.mp4 "参考/<a hit>.mp4"
```

Answer the four questions honestly, on the strip and once on a phone at real size:
1. At 0.3 s, can you name the subject in one word?
2. At 1 s, can you read the line, and does the picture show what it says?
3. Between 1 and 3 s, did something change that you would wait to see finish?
4. At 8.6 s, do you know the topic's word?

Four yeses or rework before the full build. Show the strip to the user with the pilot.

## 6. Our four openings, diagnosed (and what would have fixed them)

**What the platform said (2026-10-23).** DOU+ 内容诊断 graded 道 and 世界的本质 C 级. Both retention curves drop to about a tenth within the first 2–5 s. The diagnosis, in its words: 前 4 秒流失最多，开头铺垫冗长，未立刻抛出核心观点 (道); 前 2 秒流失过半，开头太晦涩，无具象钩子 (世界的本质). It also flagged covers without a conflict and films with no call to comment. It suggested the hit 《丝绸之路》 as the model; that film's picture is plain, and its first line already states a misconception that the next line overturns. So the first line has to carry the contrarian point, not a mood or a hypothetical. On 2026-10-24 both openings were rebuilt that way (`script.md` §3; each project's `publish/发布文案.md` says what changed). The diagnosis's own example lines can come from its reference video (「早熟果子易烂」); take the structure, not the line.

| Episode | What happened | The fix |
|---|---|---|
| 世界的本质 | A block of small windows; for 15 s the picture barely moves (frame difference under the audit's threshold); the question at 11.6 s | One window close, a desk lamp, the counter 1 → 37 as windows light on the beats; the question on bar 1 |
| 道·十层宇宙 | A spectacular dive, but busy, small text, the topic at 11.6–16 s | Hold on the three halos for one bar as one subject; 「你在第几层？」 on bar 1; 「道」 big on bar 2 |
| 落款 | Words about AI over a 1454 manuscript | A screen pouring out AI text on bar 0; match-cut to the scribe's page on bar 1; 「落款」 on bar 2 |
| 傅里叶 | An abstract ring and arm; the face readable at 5 s | The finished, glowing face at frame 0; on bar 1 the circles take it apart and start drawing it again |
