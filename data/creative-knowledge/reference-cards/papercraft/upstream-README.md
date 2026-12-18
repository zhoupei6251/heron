# papercraft

An agent skill for building games, interactive scenes, web pages, animations and videos in one handcrafted
**pop-up papercraft style**, for any subject: printed cardstock pieces with thin cut edges that fold up on hinges from
a printed ground, soft layered shadows coloured by the world, a tilt-shift macro lens looking down into the world,
calm hinge motion and soft paper sounds.

[![An atlas opens into a paper stage and a whale lifts out of the page](skills/papercraft/assets/gallery/motion/atlas.webp)](skills/papercraft/references/gallery.md#10-paper-in-motion)

*The Library Below the Tide* · [Play the 10.2-second excerpt](skills/papercraft/assets/gallery/motion/atlas.mp4) · [See all six transitions](skills/papercraft/references/gallery.md#10-paper-in-motion)

It teaches the method and carries the hard-won numbers from a shipped three.js pop-up game: what makes a frame read as
a photographed paper model (matte paper, every print a small layered paper collage with contrasting accents, a thin
dark cut edge with a pale highlight on the lit side, soft shadows tinted by the world, a dense world of chunky pieces,
a tilt-shift macro lens), how to build any piece from a set of structure types you can extend (slotted crosses,
layered flats, folded boxes and prisms, domes, printed water, and built decks, bridges and stairs for anything walked
on), how paper moves, lives and sounds, how to build a character whose cards never cut into each other, and a
measure-and-critique loop.

Your prompt and your references decide the world: its palette, ground, buildings, creatures and weather. References
are one way to set the direction: a shot of a paper model can be the look target itself, while photos, sketches or a
moodboard give the theme and the designs, which the agent rebuilds in paper. Everything can be made in code.
The gallery pairs five worlds from the source game with their prompts. Sixteen more studies range from a
reef and a space station to a figure sheet and a working paper interface. The agent designs the pieces for
each new brief. The kit supplies the paper, layered print, hinges, light, lens, walking and life.

The same world renders in any frame: a 16:9 film, a 9:16 Reel, a square or 4:5 post, a 4K master, an ultrawide still
or a phone page. The lens keeps to the frame's short side, a vertical frame comes closer and keeps the subject clear
of the platform's captions, and prints and blur follow the resolution. `capture.py` renders stills and MP4 clips at
the standard sizes (`--size reel`, `square`, `4k`, ...).

## Install

```bash
npx skills add xikhar/papercraft
```

Or copy `skills/papercraft/` into your agent's skills folder. Works with any agent that supports
[Agent Skills](https://agentskills.io) (Claude Code, Codex, Cursor, Gemini CLI, OpenCode, ...). Then just ask for
something paper:

- "make our bakery landing page feel like a pop-up storybook"
- "a small three.js scene of a harbour town that folds up out of the ground"
- "a dome on Mars as a paper diorama, with a rover that pops up"
- "a 20-second paper diorama animation of a city waking up, rendered to mp4"
- "a night market on stilts over a lagoon, in the colours of the photos I attached"
- "a forest shrine from this moodboard; generate a few concept frames first and let me pick one"
- "an 8-second vertical Reel of a paper lighthouse town waking up at dawn"

## See how a scene unfolds

Open `skills/papercraft/assets/gallery/index.html` from a local copy. The album works offline.
Use **Motion** to step through four poses or play a short film excerpt with sound. In **Worlds**, compare
the play camera with a close-up. **Studies** shows materials, character parts, interiors and UI.
Open **Index** to browse each collection, or use the left and right arrow keys to turn the page.

[![The local Papercraft album with the whale, four keyframes and playback controls](skills/papercraft/assets/gallery/range/paper-ui.jpg)](skills/papercraft/references/gallery.md)

## Working with your own media or a generator

Papercraft works without a model account. Bring your own files, use a local or hosted model, or ask for fal
through its plugin, MCP or API. The [media guide](skills/papercraft/references/media-generation.md) explains
when images, video, 3D and sound help, how to use the results, and where to find fal's current instructions.

- "Build a folding harbour in code. Use my video for the timing of the drawbridge. Keep all files local."
- "Use my local image model to make a sheet of six paper boats, then mount them on hinged cards."
- "Use fal for one motion study of a clock unfolding. Build the final animation as an editable three.js scene."
- "Use this 3D tower as a guide for the silhouette. Build the roof from two printed panels that open on a crease."

## What is inside

```
skills/papercraft/
|-- SKILL.md                 the material model, direction from references, the paper spec, routing, workflow, checks
|-- references/              loaded on demand: gallery, structures (the structure types), look, palettes,
|                            mechanisms, motion, worlds, procedural art, formats (sizes, safe areas, export),
|                            media-generation (optional), image-gen (art direction and cutouts), sound, paper UI,
|                            three.js, 2D web, engines, process
|-- assets/
|   |-- lib/                 the plumbing, import as is:
|   |                        paperkit-2d.js (paper sheets, cut outlines, ngon/roundedRect/cloud, outline validation,
|   |                        layered print, upright and right-to-left lettering, drawing-to-cut, 2D decks)
|   |                        paperkit-3d.js (paper material, cards with thickness, laminated imageCard cutouts,
|   |                        extrudedLayerStack reliefs, hinges, the cross family, fan pairs, box folds, prism folds
|   |                        on any plan, platforms, PCSS soft shadows, macro lens, checkSightlines for film staging)
|   |                        paper-motion.js (latched paper spring, wind sway, fixed clock, walk field, glideSchedule,
|   |                        polarCameraPos, checkContinuity with cuts and loop seams)
|   |                        paper-sound.js (procedural paper foley, warm/crisp/soft presets, collector, WAV export)
|   |                        paper-music.js (procedural felt-piano, wooden-hall reverb, harp & bells, live + offline)
|   |                        paper-life.js (weather, flyers, smoke, bursts, cloud shadows, terrain-aware creatures)
|   |-- examples/            worked examples to read, not parts to assemble: countryside.js (one world's pieces and
|   |                        prints), built-ground.js (a bridge, stairs on stringers, a ramp, a masonry terrace, a
|   |                        cottage)
|   |-- templates/           popup-3d (three.js: a fixed harness; the hero is optional, and a film scripts its
|   |                        rises, camera, light over time and score) and popup-2d (Canvas 2D: a walking hero's world), each with
|   |                        an example scene to replace; popup-3d/structures.html: the hinged structure types in
|   |                        plain placeholders
|   |-- gallery/             index.html (offline album), five worlds from the source game, range/ (14 direction
|   |                        frames and two captures), motion/ (six four-frame strips and short clips with sound)
|   `-- lights.json          light presets by light condition (key, fill, shadow colour, haze)
`-- scripts/                 capture.py (headless frames and colour-checked MP4s at any format size, timeline=,
                             time= stills of a film, --audio mix, --loop, --verify-frames, walks, build report),
                             review_video.py (time-labelled contact sheets, action and loop checks),
                             extract_cutouts.py (chroma-key cutout splitter and despill), measure.py (look metrics),
                             ab_sheet.py, paper_textures.py
tests/                       node tests/unit.mjs (the kit's engine-free parts)
                             python tests/ab_sheet.py (blind comparisons and revealed RTL labels)
                             python tests/cutouts.py (the cutout splitter on drawn sheets with known answers)
                             python tests/review_video.py (sampling, timestamps and loop comparisons)
                             python tests/capture_server.py (module types, HTTP reuse and upload retries)
                             python tests/browser.py (offline album, page errors, lettering, sightlines, look gates,
                             hero clipping, video frames and sound in Chrome)
```

The 3D and 2D templates each have a replaceable scene. To run them, serve `skills/papercraft/assets/` over HTTP
(`npx serve skills/papercraft/assets` or `python -m http.server -d skills/papercraft/assets 8000`) and open
`/templates/popup-3d/` or `/templates/popup-2d/`. Open `/templates/popup-3d/structures.html` for a sampler
of the hinged structure types. In either example, walk the hero with WASD or arrows. Use `?still` for the
fixed overview. The 3D harness also runs with no hero for dioramas and films.

In your own project, copy `assets/lib/` and the template's harness (`harness.js` for 3D, `harness-2d.js` for 2D),
write your own `scene.js`, and point `"papercraft/"` in the page's import map at the folder that holds `lib/`.
Add `?size=1080x1920` or `?aspect=9:16` to see another format.

For review frames, `python skills/papercraft/scripts/capture.py <project folder> overview "walk=x,z;x,z"`
renders them headless with Playwright and Chrome. It reports build time, slow prints, hero clipping and
page errors. With ffmpeg and ffprobe, `--size reel "clip:timeline=8,30" --audio` renders a vertical MP4
with sound from the 3D template.

To review an existing clip, run `python skills/papercraft/scripts/review_video.py film.mp4 --out proofs/film`.
Add `--at 3.2` for consecutive frames around a reveal or `--loop` for the join. This uses Pillow, ffmpeg and
ffprobe. See [video export and review](skills/papercraft/references/formats.md#7-video-export).

## License

MIT
