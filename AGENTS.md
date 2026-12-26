# AGENTS.md

Notes for coding agents working on gtkiccup: hiccup to native GTK4 widgets, in
babashka, through `babashka.ffi`. The diffing is Replicant's; this repo is the
GTK side. Early work: APIs change freely, so fix things properly rather than
around them.

## Layout

| path | what it is |
| --- | --- |
| `src/gtkiccup/core.clj` | public API: `run`, `refresh!`, `close!`, `later!`, `load-css!`, re-exports |
| `src/gtkiccup/widgets.clj` | the tag and signal tables, common props, `connect!` |
| `src/gtkiccup/hiccup.clj` | `normalize` (validation, text children) and `->replicant` (translation) |
| `src/gtkiccup/renderer.clj` | Replicant's `IRender` protocol for GTK |
| `src/gtkiccup/ffi.clj` | raw `defcfn` bindings |
| `src/gtkiccup/list_view.clj` | `:list-view`, the virtualized list |
| `src/gtkiccup/menu_button.clj` | `:menu-button`'s `:popover` prop: a popover built on the first press |
| `src/gtkiccup/ratom.clj` | reactive atom |
| `src/gtkiccup/alias.clj` | components as data: namespaced-keyword tags, expanded late and cached on their attrs |
| `src/gtkiccup/refs.clj` | named widget references (`:ref`), for APIs that link two widgets |
| `src/gtkiccup/adw.clj` | optional libadwaita tags. Core must not depend on it |
| `src/gtkiccup/dev.clj` | dev-only helpers: auto-refresh, var/file watching, screenshots |
| `examples/` | example apps (counter, todo, monitor, weather, bmi, deck, gallery) and their pure models |
| `test/` | one script per file, run against real GTK |
| `docs/` | the long-form documentation; `docs/images/` holds the screenshots |
| `scripts/` | `headless` (the cage wrapper), `wl_output.clj` (sizes the headless output for `bb shot`), `wl_pointer.clj` (a virtual mouse for tests, headless only), `examples-docs-check.clj` (a doc check) |
| `dev/enum.clj` | reads enum values out of a GIR typelib: `bb dev/enum.clj Adw ViewSwitcherPolicy` |

## Running things

```bash
bb tasks                 # every task
bb test                  # all test files, inside a private headless cage
bb tests-direct          # the same suite, on your own display
bb test/keyed_test.clj   # one test file
bb counter               # an example (also: todo, monitor, weather, bmi, deck, gallery)
bb shot monitor          # rewrite docs/images/monitor.png, headless at scale 2 (also: weather, deck, gallery, bmi)
```

Tests open real windows. `bb test` runs them inside a fresh, windowless
headless [cage](https://github.com/cage-kiosk/cage) (`scripts/headless`), so
nothing maps on the desktop and nothing steals focus; it needs `cage`
installed, but no display of its own. `bb tests-direct` runs the same files on
your display instead. Both run every file and end with `SUITE OK files=N` or
`SUITE FAILED ...` naming the failures. `bb shot` is headless too; the
examples and `bb dev` open on the desktop.
A test file is a plain script: it prints numbered steps, asserts, and ends
with `ALL OK`. A new test file must also be added to the file list in the
`tests-direct` task in `bb.edn` (a file not listed there silently never runs)
and to `docs/testing.md`.

Needs the dynamically linked babashka >= 1.13.220 and GTK4. From 1.13.221 on,
dependencies resolve without a JVM.

A binding from a library not yet in `gtk-libraries` (the delay at the top of
`ffi.clj`) needs its own `load-gtk-library` line there. Linux finds such a
symbol anyway, through GTK's own dependencies; Windows does not, and fails with
`symbol not found`. Keep loading free of native work: a library opens inside a
delay, and a C callback kept in a `def` is a delay too (`free-notify`,
`drain-cb`). `test/lazy_load_test.clj` loads every namespace with those calls
refused; a GraalVM native image needs it. Bind with `defcfn`/`defcfn-in` (or
`lazy-cfn`), never `babashka.ffi/defcfn` directly: compiled on the JVM they
make the binding on its first call, which a native image needs too.

## REPL workflow

**Work REPL-first: change the UI through the running app, verify it live, then
persist the proven code to the file and refresh it back in.** This is the
expected way to develop gtkiccup, not an optional shortcut -- see
**[docs/repl-driven-dev.md](docs/repl-driven-dev.md)** for the full method and
the traps (SCI eval gotchas, the threading/segfault rules, verifying a render,
binding FFI safely). `bb dev` starts an nREPL server on port 1667 with this
project's classpath, and `clj-nrepl-eval -p 1667` sends code to it. **Always
start `bb dev` as a background job** (it blocks forever; a foreground call hangs
the session) -- then poll the port with `ss -ltnp | grep 1667` until it
listens. A window can stay open while you change it:

```clojure
(require '[gtkiccup.core :as ui] '[gtkiccup.ratom :as r])
(def n (r/atom 1))
(defn view [] [:vbox {:margin 16} [:label "n = " @n]])
(def app (future (ui/run #'view :title "scratch")))   ; run blocks: own thread

(swap! n inc)            ; state changes re-render by themselves
(defn view [] ...)       ; a redefinition does not ...
(ui/refresh!)            ; ... until something re-renders
(:tree @ui/current)      ; the rendered tree: {:tag :props :widget :children}
(ui/close!)              ; the clean way out
```

- Pass `#'view`, not `view`, or the running window keeps the old fn.
- `(require 'some.ns :reload)` after editing a file. A new tag/prop/signal in
  `widgets.clj` hot-reloads this way (the renderer looks the tag up at
  construction); only changes to `run` itself, or the render/main-loop machinery,
  need the window restarted.
- **GTK calls only on the GTK thread** -- the thread running `ui/run`. From the
  REPL, wrap widget reads in `(ui/on-gtk-thread! #(...))`. A GTK call from the
  wrong thread does not throw; it segfaults and takes the REPL with it.
- `refresh!`, `close!` and `swap!` on a ratom are safe from any thread.
- One window at a time: `ui/current` is a single atom.
- `docs/repl.md` has the full story, including `gtkiccup.dev`'s auto-refresh and
  file watching; **`docs/repl-driven-dev.md`** has the day-to-day loop and the
  gotchas that bite (SCI `intern`/`in-ns`/nested `#()`, per-namespace aliases,
  `defonce` stickiness, the swallow-and-keep-old-tree render behaviour, an alias
  that keeps its old body, CSS that fails without an error, and verifying an FFI
  signature before you bind it).

## Babashka gotchas that bite

- A `defn` cannot call a later `defn` without `(declare ...)`. SCI resolves at
  load time, unlike JVM Clojure.
- A C NULL pointer is not `nil`: it is a live segment at address 0. Use
  `gtkiccup.ffi/null?`, never `nil?` or `some?`.
- `clojure.string/split` and `replace` need a regex (`#"\."`), not a string.
- A docstring inside a heredoc or a Python edit loses its `\"` escapes easily;
  the namespace then fails to load with a confusing error.

## The renderer's invariants

`docs/internals.md` explains these. Do not undo them without reading it first.

- Prop values travel boxed in a one-element vector through Replicant, so
  `false` and `nil` survive its HTML attribute rules. The renderer unboxes.
- Widgets are constructed late (on first use), ref-sunk at construction, and
  unref'd only when Replicant really removes them.
- `IRender` operations only record: changed props, and child lists in a
  mirror. GTK is touched once per render, at the end: props (batched per
  widget), then structure, then `:after-children`, then unrefs, then
  lifecycle hooks. Calling GTK live from an `IRender` op breaks one-child
  containers and specs whose `:apply` reads sibling props.

## Keep the docs in step

The README and `docs/*.md` describe the code in detail: tag and prop tables,
API tables, namespace line counts, test descriptions, measured numbers. They go
stale silently. **Whenever you change how the library behaves, or what it
offers, update the docs in the same change.**

| if you change | check |
| --- | --- |
| a widget, prop or signal (`widgets.clj`, `adw.clj`) | `docs/widgets.md` |
| a public fn in any namespace | `docs/api.md` |
| hiccup handling, the renderer, the main loop, an extension point | `docs/internals.md` (also its namespace/line-count table) |
| `run`, threads, `gtkiccup.dev` | `docs/repl.md` |
| the REPL-first dev loop, a threading/SCI/FFI-binding gotcha | `docs/repl-driven-dev.md` |
| app id, icons, `examples/desktop.clj` | `docs/desktop-integration.md` |
| an example's behaviour or look | `docs/examples.md`, and `bb shot <app>` for its picture |
| a test file | `docs/testing.md`, and the `test` task in `bb.edn` |
| something gets fixed or found missing | `docs/limitations.md` |
| install needs, footprint, the pitch | `README.md` |

Re-measure a number before you repeat it (memory, CPU, timings). Do not copy
it from an older doc.

## Style

- Comments explain *why*: the GTK quirk, the trap, the measured reason. Match
  the existing density; most namespaces open with a docstring that explains
  the design.
- Prefer a pure function plus a test over logic inside a view. The examples
  keep their models (`openmeteo`, `sysinfo`, `deckmd`) apart from the UI so
  they can be tested without a window.
