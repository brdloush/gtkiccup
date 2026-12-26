# gtkiccup

**Native GTK4 desktop apps from a [babashka](https://babashka.org) script.**
You write hiccup and keep your state in an atom. gtkiccup turns that into real
GTK widgets, and keeps them up to date as the state changes.

> [!WARNING]
> **This is very early work.** It started as an experiment and is closer to a
> proof of concept than to a library. The API will change, sometimes heavily,
> with no deprecation period. There is no release yet. Use it for fun and for
> experiments, not for anything you must maintain.

```clojure
(ns counter
  (:require [gtkiccup.core :as ui]
            [gtkiccup.ratom :as r]))

(defonce n (r/atom 0))

;; Handlers are DATA -- one dispatch fn receives every [:counter/*] action.
(ui/set-dispatch!
  (fn [_ [action]]
    (case action
      :counter/dec   (swap! n dec)
      :counter/inc   (swap! n inc)
      :counter/reset (reset! n 0))))

(defn counter []
  [:vbox {:spacing 12 :margin 16}
   [:label "Count: " @n]
   [:hbox {:spacing 8}
    [:button {:label "- 1" :on-click [:counter/dec]}]
    [:button {:label "+ 1" :on-click [:counter/inc]}]
    [:button {:label "reset" :on-click [:counter/reset]
              :sensitive (not= 0 @n)}]]])

(defn -main [& _]
  (ui/run counter :title "counter" :width 320 :height 160))
```

<p>
  <img src="docs/images/monitor.png" alt="System monitor example" width="49%">
  <img src="docs/images/weather.png" alt="Weather example" width="35%">
</p>

## Why you might care

- **Real native widgets.** Not a web view and not a canvas: GTK buttons,
  labels and lists, with GTK's look, keyboard handling and accessibility.
  Style them with CSS. libadwaita is optional, for a GNOME look.
- **No JVM, no build step, no generated bindings.** babashka calls the GTK C
  library directly through its FFI. A `.clj` file is the whole app.
- **Starts fast, idles at zero.** A window renders about 30 ms after `run` is
  called, and the whole process -- start, first frame, exit -- takes under a
  fifth of a second. An idle app uses 0.00% of a core: the main loop blocks
  until GTK or your state has something to do.
- **The REPL works on a live window.** Change state or redefine a view and the
  open window updates. Widgets are patched in place, so focus and half-typed
  text survive.
- **A proven diff.** The diffing is done by
  [Replicant](https://github.com/cjohansen/replicant), with keyed children,
  lifecycle hooks and handlers as data. gtkiccup is the GTK side of it.
- **Late-bound aliases.** Register a component once with
  `gtkiccup.alias/register-alias! :app/row (fn [attrs children] ...)`, emit
  `[:app/row {...}]` as data, and the body re-runs only when its attrs change --
  an unchanged row in a 200-row list short-circuits on `=` with no re-expansion.
  Handlers written as data (`{:on-click [:play {:i 3}]}`) are cached on
  `[prop data]`, so an unchanged row renders the identical handler fn every
  tick. Supersedes the removed `gtkiccup.hiccup/memoized`. See
  `docs/internals.md`.
- **Long lists stay fast.** `[:list-view {:items tracks :row :app/row}]` is a
  virtualized list: GTK builds widgets only for the rows around the screen
  (about 30) and reuses them as the list scrolls, so a list of 1,000 opens
  about as fast as a list of 30. A menu given as `[:menu-button {:popover ...}]`
  is built when it is first opened, so a menu in every row costs nothing.

## Background

Two posts made this possible, and are worth reading first:

- [babashka FFI](https://blog.michielborkent.nl/babashka-ffi.html), by
  Michiel Borkent (borkdude). babashka can call C libraries directly, which is
  what lets a script drive GTK at all.
- [glimmer-ui](https://yogthos.net/posts/2026-08-29-glimmer-ui.html), by
  Dmitri Sotnikov (yogthos). Declarative, Reagent-style GTK4 apps on
  [Jolt](https://github.com/jolt-lang/jolt). gtkiccup is the same idea on stock
  babashka. [glitter](https://github.com/jlt-commons/glitter) is its
  Replicant-style sibling, also on Jolt.

## Footprint

| | |
| --- | --- |
| library | about 5,500 lines of Clojure, libadwaita support and dev tools included (`wc -l src/gtkiccup/*.clj`) |
| dependencies | one: Replicant, pure `.cljc` with no dependencies of its own |
| memory | about 225 MB resident for a small app (`bb counter`, read out of `/proc`). Most of it is the babashka binary and GTK itself -- bare `bb` sits at 69 MB. `bb -Xmx96m` saved 37 MB on the monitor |
| CPU when idle | 0.00% of a core (`bb counter`, sampled over six seconds from `/proc/<pid>/stat`) |
| time to a window | 31 ms from `run` to the first render; about 185 ms for the whole process, from start to the first painted frame to exit |

Measured on Linux x86-64 with GTK 4.22 and babashka 1.13.232, inside the
headless cage (`scripts/headless`).

## Install

You need:

- **babashka 1.13.220 or later.** On Linux, the dynamically linked build: the
  static (musl) build cannot load system libraries, so FFI does not work with
  it.
- **GTK4** (`libgtk-4.so.1`). On Debian/Ubuntu: `apt install libgtk-4-1`. On
  macOS: `brew install borkdude/brew/babashka gtk4`. On Windows: the
  `GTK4_Gvsbuild_*_x64.zip` from [gvsbuild's
  releases](https://github.com/wingtk/gvsbuild/releases), with its `bin` on
  `PATH`.
- Optional: **libadwaita** (`libadwaita-1.so.0`), for `gtkiccup.adw`.
- `git`, to fetch the dependency. Java is not needed: babashka resolves
  dependencies without a JVM since 1.13.221.

It runs on Linux and macOS. The macOS part was first tried by
[@jirkapenzes](https://github.com/jirkapenzes), who ran
[Babatype](https://github.com/brdloush/babatype) on a Mac with Homebrew's
babashka and GTK4 — thank you! libadwaita on macOS is not tried yet.

On Windows 11 it runs with gvsbuild's GTK4 and the `windows-amd64` babashka.
GTK from MSYS2, [gtk.org](https://www.gtk.org/docs/installations/windows/)'s
first choice, should work too, but is not tried; nor is libadwaita on Windows.
If `bb.exe` exits at once and prints nothing, install the [Microsoft Visual
C++ Redistributable](https://aka.ms/vc14/vc_redist.x64.exe): a fresh Windows
does not have it.

There is no tagged release yet. Point your `bb.edn` at a checkout:

```clojure
{:deps {io.github.brdloush/gtkiccup {:local/root "../gtkiccup"}}}
```

When a release exists, this will become a git dependency:

```clojure
{:deps {io.github.brdloush/gtkiccup {:git/tag "v0.1.0" :git/sha "..."}}}
```

To try the examples, in a checkout of this repo:

```bash
bb counter    # the counter above
bb monitor    # a live system monitor
bb weather    # a weather app, no API key
bb bmi        # a BMI calculator
bb deck examples/talk.md   # a markdown slide presenter
bb tasks      # everything else
```

## Documentation

| | |
| --- | --- |
| [Examples](docs/examples.md) | the example apps, what each one proves, and what they cost to run |
| [Widgets and props](docs/widgets.md) | every tag and prop, keyboard input, text children, keys, lifecycle hooks, data handlers, libadwaita |
| [REPL workflow and dev helpers](docs/repl.md) | reshaping a running window, threads, gotchas, auto-refresh and file watching |
| [REPL-driven development](docs/repl-driven-dev.md) | the day-to-day loop: try it live, check it, save it; and the traps, from wrong-thread crashes to FFI signatures |
| [Working with a page](docs/state.md) | where the atom is deref-ed, pure children, the near-static exception |
| [Desktop integration](docs/desktop-integration.md) | app id, name and icon, so the window is not just "bb" |
| [How it works](docs/internals.md) | the namespaces, the renderer, the main loop, error recovery, extension points |
| [API](docs/api.md) | every public function |
| [Tests](docs/testing.md) | what each test file checks |
| [Limitations](docs/limitations.md) | what is missing and what is known to be rough |

## License

[MIT](LICENSE)
