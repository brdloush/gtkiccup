# Examples

Five examples have a picture here: the deck, the weather app, the system
monitor, the widget gallery and the BMI calculator. (`bb counter` and `bb todo`
run too, but they prove the basics rather than the look.) Each of the five
renders its own screenshot via `bb shot`, inside a private headless compositor
set to the window's size at scale 2 -- so the PNG is twice the window's size,
and the same on any machine. That is why the images here have a fixed display
width. `bb shot-direct` takes the picture on your own display instead, at its
scale.

Deck, weather, monitor, counter and todo are built the same way: one reactive
atom of state, the UI as a pure function of it, repeated rows registered as
**late-bound aliases** and every event emitted as a **data handler** dispatched
by a single `ui/set-dispatch!` fn. `counter` and `todo` show that pattern at its
smallest; deck, weather and monitor put it to work on real screens. See
[Components as aliases](widgets.md#components-as-aliases) and
[Handlers as data](widgets.md#handlers-as-data). (`bb gallery` and `bb bmi` follow
the one-atom, pure-page shape too, but register no aliases: the gallery demos
tags, not the pattern, and the calculator is one screen with no repeated rows
to alias. The gallery still sends data handlers to one dispatch fn; the
calculator uses plain closures.)

## Deck

`bb deck examples/talk.md` -- a markdown presenter, driven entirely by the
keyboard.

<img src="images/deck.png" alt="Deck" width="600">

Slides animate between each other, and the animation is **declarative**: the
view sets `:page` on a `:carousel` and the spec turns that into
`adw_carousel_scroll_to`. So the app stays a pure function of state even though
it moves.

Edit the markdown while it is on screen and the slides reload, keeping your
place.

210 MB, and about 0.4% of a core idle, measured over thirty seconds: it
re-renders once a second so the elapsed clock moves. The animation itself is
what costs the frames. (The old line here said "213 MB, 0.33% and a steady
62 fps" -- those were the monitor's numbers, not deck's, and nothing in the
repo measured either.)

`examples/deckmd.clj` is the parser (pure, and the only place that knows about
Pango escaping), `examples/deck.clj` the app.

## Weather

`bb weather` -- Open-Meteo, so there is no API key and nothing to sign up for.

<img src="images/weather.png" alt="Weather" width="360">

The colour is the point: weather code plus day/night picks one of 14 gradients,
and changing conditions only swaps a CSS class. Big light type, an hourly strip
that scrolls, a 7-day list, and a details group.

It **idles at 0.03% of a core** (measured over thirty seconds -- it has no
clock to tick), 223 MB. It refreshes every 15 minutes, so the
blocking main loop genuinely does nothing in between. Works offline too: the
last response is cached, so the window opens with real content and an honest
banner saying how old it is -- that path is what `test/weather_test.clj` steps
4 and 5 drive: no fetch, rendered from the cache, with the age label computed.

**English and Czech.** The language starts from `LANG` and a menu in the header
switches it; the choice is saved next to the place and the units. Switching costs no
network call: `openmeteo` builds the view model in whatever language is in
force, so a switch is a rebuild from the response already cached. The
geocoding search sends the language too, so a Czech search for Prague answers
`Praha, Česko`.

![the same app with `LANG=cs_CZ.UTF-8`](images/weather-cs.png)

Every string in the window, the header menu included, comes from
`examples/weather_i18n.clj` -- that picture is the whole point of keeping them
there, and `test/i18n_test.clj` counts the Czech shapes rather than trusting
them. Run `LANG=cs_CZ.UTF-8 bb shot weather docs/images/weather-cs.png` to
redraw it.

`examples/weather.clj` is the UI, `examples/openmeteo.clj` the data,
`examples/weather_css.clj` the stylesheet and `examples/weather_i18n.clj` the
strings -- kept apart because a translator should not have to read the app,
and because the stylesheet is the whole reason it looks designed rather than
assembled.

## System monitor

`bb monitor` -- a libadwaita dashboard reading `/proc`, live:

<img src="images/monitor.png" alt="System Monitor" width="500">

Look at the row it highlights. An idle window built this way costs **0.00% of a
core** -- measured over six seconds on a running `bb counter`, whose only
wakeup is the main loop blocking. The monitor measures about 1.5% over thirty
seconds, and all of that is its own work: it re-reads `/proc` -- the memory of
every process, some 630 of them on this machine -- and repaints fourteen rows
every second. Everything in the picture is a live one-second sample, so its
figures are this machine's, taken at this moment -- the self-highlighting row
and the top-process list below it are what the shot is for, not any particular
number.

The UI is one pure function of one map. `examples/monitor.clj` is 185 lines,
`examples/sysinfo.clj` (all the `/proc` reading) is 215, and the libadwaita
bindings are 671. Core did not have to change much to allow it -- see
[Extension points](internals.md#extension-points).

## Widget gallery

`bb gallery` -- every tag ported from PR #1 (and the basics around them), live
and interactive: 58 distinct tags (55 of them the showcase set its test pins),
the five adw ones among them, in fourteen sections under six sidebar headings
(Input, Display, Layout, Collections, Navigation & Windows, libadwaita). It is
the ported intent of the stale PR #1, rebuilt onto today's renderer rather than
merged.

<img src="images/gallery.png" alt="Widget gallery" width="600">

The sidebar is one `:list-box` with the navigation-sidebar style: the headings
are rows that cannot be selected, activated or focused, and show no hover
highlight. Each section is a namespace under `examples/gallery/sections/` with
an `initial-state` and a `page`; `examples/gallery/main.clj` holds the section
table, the sidebar, the page chrome (title and Reset) and the one dispatch. The
picture is the pickers section: `:color-dialog-button`, `:font-dialog-button`,
two `:popover`s (a menu that closes on a click, a slider that stays open), a
`:menu-button` that opens an `:emoji-chooser`, and the
`:about-dialog` (never embedded -- the button presents it).

Built like the rest: one atom of plain values, the page derefs it once at the
edge, and every section's `page` gets its own slice of the map -- no atom
crosses into a child. `test/gallery_gallery_test.clj` builds every section
headless against real GTK, asserts each section's tags land in the rendered
tree, and checks that the sidebar headings are out of reach; the tags' own
behavior is pinned by the six
batch files, `test/gallery_containers_test.clj` through
`test/gallery_pickers_test.clj`. The five adw tags mean `bb gallery` requires
`gtkiccup.adw` -- core still does not know it exists.

## BMI calculator

`bb bmi` -- a one-screen BMI calculator: height and weight on sliders (with
-/+ for exact steps), the BMI as one big number, its band in its own colour,
a line of advice ("Lose 5 kg to reach a healthy weight") and a gauge with a
marker. Metric or imperial from the header.

<img src="images/bmi.png" alt="BMI calculator" width="460">

The math and the words are in `examples/bmicalc.clj`, pure and tested by
`test/bmi_test.clj`; `examples/bmi.clj` is only the page. The state is always
metric. Imperial is a way to show and enter it, converted at the edge, so
switching back and forth never drifts. The gauge is plain boxes: four bands of
fixed width, and a marker floating over them in an `:overlay` that moves by
its `:margin-start`. The label colours are libadwaita's named ones
(`@warning_color` and friends), so they stay readable in the light theme and
the dark one.

It was built REPL-first, one visible step at a time. That found a library
bug: the `:scale` constructor binding left out GTK's first argument, the
orientation, so every new slider printed a GLib warning about a garbage
`GtkOrientation`. The slider looked right only because the orientation was
set again just after. `test/leaf_widgets_test.clj` now checks a vertical
scale is born vertical.

## Keeping it small

`-Xmx96m` takes the monitor from 249 MB to 212 -- 37 MB, measured by starting
it with `bb -m monitor` and with `bb -Xmx96m -m monitor` and reading `VmRSS`
from `/proc/<pid>/status` once the window is up. (Earlier runs of the same
comparison came out 255 to 218 and 239 to 216; the delta moves around, the
shape does not.)
bb is a GraalVM native image and **does** honour `-Xmx`, which is why the flag
has any effect at all: `-Xmx32m` and `-Xmx2000m` both start, so it is not a
value that is ignored. It has to be on the command line, so the app tasks
re-exec babashka with it via `babashka.process/exec`, which keeps it to one
process.

`-Xmx64m` saves about another 10 MB (196 to 202 over three runs) and still
runs, and 48 does too (194 to 198); so does 32 -- the app no longer falls over
below some floor. The remaining ~200 MB is mostly the babashka binary itself,
69 MB resident doing nothing, plus GTK, libadwaita and the theme.

### The renderer, and a mistake worth keeping

`GSK_RENDERER=cairo` saves about 50 MB by not mapping the GPU (Vulkan/GL, mesa)
stack -- 213 MB idle on the default renderer against 159 MB under cairo, both
on this machine, read from `/proc/<pid>/status` once the window is up. For a
UI that never animates the output is the same. Two of these apps used to force
it.

They no longer do, and the reason is worth writing down. Counting real frames
with a GTK tick callback while a carousel animated:

| renderer | animating | monitor RSS | monitor CPU |
| --- | --- | --- | --- |
| `cairo` | **36 fps** | 165 MB | 1.00% |
| default | 62 fps | 213 MB | **0.83%** |
| `vulkan` | 65 fps | 211 MB | 1.33% |

The fps column is the one nothing in the repo reproduces: it came from a tick
callback that is not in `examples/` any more, so it is a 2025 measurement
rather than something `bb shot` regenerates. The RSS column is reproducible
with the recipe above. Idle readings taken now: 213 MB default, 159 MB cairo,
212 MB vulkan, all three idling around 1.5% of a core -- which is the monitor's
own second-by-second `/proc` work, not rendering. (GTK 4.22 picks its Vulkan
renderer when nothing is forced, so today the default and `vulkan` rows are
the same renderer.)

Software rendering cannot repaint a full-screen window at 60 Hz, so the deck was
visibly choppy. But look at the CPU column: cairo does not even win there --
the default is *cheaper*. So cairo buys 50 MB and nothing else, at the cost of a
per-app trap that has to be remembered.

All three now use whatever GTK picks, which is what every other GTK app on the
machine does. `vulkan` is no better on memory, mixed on CPU, and depends on
drivers that may not be present, so it is not worth forcing either.

If you want the 50 MB on a static UI of your own, set `GSK_RENDERER=cairo` in
the environment and measure your own animation cost first.

## Run it

```bash
bb deck examples/talk.md   # the markdown presenter
bb weather    # the Open-Meteo weather app
bb bmi        # the BMI calculator
bb monitor    # the libadwaita system monitor
bb counter    # the glimmer counter
bb todo       # dynamic list, entry, check buttons
bb gallery    # the widget gallery: 58 tags, live

bb shot weather   # regenerate a screenshot (the app shoots itself, headless, at scale 2)
LANG=cs_CZ.UTF-8 bb shot weather docs/images/weather-cs.png   # the same, in Czech
bb shot monitor
bb shot deck
bb shot gallery
bb shot bmi
bb test       # all forty-three test files, in a headless cage (see testing.md)
bb dev        # nREPL server on 1667, for editor-driven work

bb install-desktop     # Linux: make the apps look native in the switcher and app grid
bb uninstall-desktop   # and undo it

bb tasks      # list them
```

Needs babashka >= 1.13.220 and GTK4 (`libgtk-4.so.1`). `bb deck`, `bb weather`,
`bb monitor`, `bb gallery`, `bb bmi` and `bb shot` also need libadwaita
(`libadwaita-1.so.0`, 1.9 here), and `bb monitor` reads `/proc`, so it is
Linux-only. `bb weather` needs the network on first run only. Six tasks
(`weather`, `bmi`, `monitor`, `deck`, `shot`, `shot-direct`) re-exec babashka
with `-Xmx96m`, for the reason in [Keeping it small](#keeping-it-small).
