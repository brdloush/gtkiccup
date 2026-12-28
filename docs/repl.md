# REPL workflow and dev helpers

You can keep the window open and reshape it while it runs. Two kinds of change,
and they behave differently.

**State changes are automatic.** That is the whole point of the reactive atom:
its watch marks the tree dirty, the loop notices, and only the props that
actually changed get pushed into GTK.

**Code changes are not, on their own.** Redefining a function touches no atom,
so nothing marks the tree dirty and the window keeps showing the old render,
even though the new code is already loaded.

Turn on one of the [dev helpers](#dev-helpers) and that goes away -- they watch
the vars, or just re-render on a timer. The rest of this section is what happens
*without* them, which is worth knowing because it explains what those helpers
are actually doing.

You do *not* need `#'home` for this. A plain call like `(home @state)` resolves
through the var at call time in babashka, exactly as on the JVM, so a redef is
picked up on the next render. All that is missing is the render. (One
exception, an alias body, is in the [gotchas](#gotchas).)

So a redef sits pending until *something* re-renders. Type into an entry, tick a
checkbox, click a button -- the resulting `swap!` marks the tree dirty, and the
very next render already uses your new code. `ui/refresh!` is just "re-render
now, without touching the UI".

This document is how the machinery works. [REPL-driven
development](repl-driven-dev.md) is the working method on top of it, and the
traps: driving the REPL from a shell, verifying a render, testing a signal,
binding FFI.

## Starting a REPL

`bb dev` starts an nREPL server on port **1667** with this project's classpath.
It never returns, so give it its own terminal (or run it as a background job).
Then connect your editor to port 1667, or send code from a shell:

```bash
clj-nrepl-eval -p 1667 '(+ 41 1)'
```

The server's classpath is fixed when it starts, and a segfault takes the server
down with the window. [REPL-driven
development](repl-driven-dev.md#driving-the-repl) has what follows from both.

## Setting it up

Structure the app so the view is a plain fn of state:

```clojure
(defn home [{:keys [draft items]}]
  [:vbox {:spacing 10 :margin 16}
   [:label "items: " (count items)]
   ...])

(defn app []
  (let [state (r/atom {:draft "" :items []})]
    ;; the one deref, at the page edge: `home` and everything under it get plain
    ;; data, never the atom. See docs/state.md for the contract and why.
    (fn [] (home @state))))
```

`run` blocks, so start it on its own thread and keep the handle:

```clojure
(def app-thread (future (ui/run (app) :title "todo" :width 420 :height 320)))
```

Now edit `home`, re-evaluate just that form, and:

```clojure
(ui/refresh!)
```

The window repaints in place. Widgets are patched, not rebuilt, so focus and
the caret in a half-typed entry survive.

That `refresh!` is the step the [dev helpers](#dev-helpers) remove. One
`(dev/auto-refresh!)` at the start of a session and you never type it again.

## Inspecting and stopping

```clojure
(:window @ui/current)                 ; the live GtkWindow pointer
(-> @ui/current :tree :children)      ; the reconciled tree

(ui/close!)                           ; shut the window, let the loop return
```

`ui/close!` is the way out: it asks the loop to stop, and the window is
destroyed by the loop itself on the thread GTK expects. Closing the window with
the mouse ends the loop too. `future-cancel` does **not**: the loop blocks
inside `g_main_context_iteration`, a C call that never sees the interrupt. The
future reports itself cancelled while the window stays up and keeps rendering,
and `close!` is still what ends it.

## Threads

Every GTK call happens on the thread that ran `gtk_init` -- the future's thread
-- which is what GTK requires, and `(:thread @ui/current)` records which one it
is.

| call | safe from another thread? |
| --- | --- |
| `ui/refresh!`, `ui/close!`, `swap!`/`reset!` on a ratom | **yes** -- they set a flag and call `g_main_context_wakeup`, both safe off-thread |
| `gtkiccup.dev/screenshot!` | **yes** -- it marshals to the GTK thread itself |
| any other widget call, raw `gtkiccup.ffi/*` bindings included | **no** -- hand it over with `ui/later!` or `ui/on-gtk-thread!` |

`ui/later!` queues a fn on the GTK thread (through `g_idle_add_full`) and returns at
once; `ui/on-gtk-thread!` runs it there and waits for its value:

```clojure
(future
  (let [rows (slow-query)]                    ; off-thread is fine
    (ui/later! #(reset! state rows))))        ; widgets only over there

(ui/on-gtk-thread! #(gtkiccup.ffi/label-get-text w))   ; read a live widget
```

Calling a widget function from the wrong thread does not raise -- it segfaults,
and the nREPL server goes with it. [REPL-driven
development](repl-driven-dev.md#threading-traps) has the traps around this.

## Gotchas

- Calling a fn never captures it, so redefining works. Passing it as a **value**
  does capture: `(def v home)` or `(map home xs)` freeze the fn as it is now.
  So does a table of fns: `gallery.main/sections` stores each section's `page`
  fn, so after `(require 'gallery.sections.pickers :reload)` the window still
  renders the old page. Reload the namespace that builds the table too
  (`(require 'gallery.main :reload)`), or store vars (`#'page`) in it.
- **An alias body runs only when its attrs change.** An alias
  ([gtkiccup.alias](api.md#gtkiccupalias)) is cached on its attrs, so
  re-registering its body -- or redefining a helper the body calls -- changes
  nothing on screen for rows whose attrs stay the same. No re-render fixes that,
  `refresh!` and `auto-refresh!` included. Change the attrs: a version counter
  passed in from the page is the cheap way
  ([how](repl-driven-dev.md#verifying-what-actually-rendered)).
- Re-evaluating `(ui/run (app) ...)` calls `(app)` again, which builds a **fresh**
  `r/atom`, so your state resets. To keep state across restarts, move it to a
  top-level `defonce`.
- One window at a time. `ui/current` is a single atom, so `refresh!` and `close!`
  act on the most recently started window.
- `(ui/run view ...)` captures the fn value. Pass `#'view` if you intend to
  redefine it and have the running window notice.

`test/repl_reload_test.clj` drives this whole loop end to end -- redefines a view,
calls `refresh!`, then reads the text back out of the real `GtkLabel`:

```
1) initial: old 7
2) after swap!, no refresh needed: old 8
3) after redef, before refresh! (stale, as expected): old 8
4) after ui/refresh!: NEW 8 123
```

## Dev helpers

`gtkiccup.dev` removes the manual `refresh!`. Four mechanisms; pick one, or compose
them. Nothing here is needed at runtime.

| | what it catches | you must | cost |
| --- | --- | --- | --- |
| `(dev/auto-refresh!)` | everything but an alias body with unchanged attrs | keep views pure | ~2% of a core |
| `(dev/watch-ns! 'todo)` | fns already interned when it ran | re-run it after adding a fn | none |
| `(dev/defview home [st] ...)` | that one var | use `defview` instead of `defn` | none |
| `(dev/watch-files! "src" "examples")` | anything saved to disk | `defonce` for state | one stat per file, every 300ms |

None of them re-expands an alias whose attrs did not change -- see the
[gotchas](#gotchas).

```clojure
(require '[gtkiccup.dev :as dev])

(dev/auto-refresh!)        ; re-render on a timer. no registration at all
(dev/watch-ns! 'todo)      ; event-driven, no wasted renders
(dev/watch-files! "src")   ; edit and save, no REPL attached

(dev/status)               ; what is running
(dev/stop!)                ; stop all of it (leaves the window up)
```

### auto-refresh!

Re-renders on a timer whether anything changed or not. A no-op re-render of 91
widgets measures **0.24 ms** in a tight loop, but a render every 100 ms costs
about seven times that: the timer thread, waking the main loop, and a render
that starts cold each time. A 91-widget window measured **about 2% of a core**
with `auto-refresh!` on, against under 0.1% without it (`/proc/<pid>/stat`,
over 30 s). Fine for a dev session, and a reason to leave it off otherwise.

Nothing to register and nothing to remember. It catches a redefined view, a
redefined nested component, a whole namespace reload, a changed top-level value
-- everything that a re-render picks up. A new alias body is not one of those.

The one rule: **views must be pure.** They now run 10 times a second, so a
`println` or a `swap!` inside one fires continuously.

### watch-ns! and defview

Babashka vars support `add-watch`, and a plain `(defn home ...)` redef fires it --
repeatedly, because the watch survives the redef. So these are event-driven: no
polling and no wasted renders.

`watch-ns!` arms every fn currently interned in a namespace. A fn you define
*afterwards* is not covered, since there was nothing to watch at the time. Either
re-run it, or declare views with `defview`, which arms itself:

```clojure
(dev/defview home [{:keys [items]}]
  [:vbox {} [:label "items: " (count items)]])
```

The ordering works out: a redef fires the watch armed by the previous definition,
then re-arms under the same key. So the first eval arms it, and every later eval
both refreshes and re-arms. Forget `defview` on one view and that view silently
stops live-updating -- which is the trade against `auto-refresh!`.

### watch-files!

Polls `.clj` mtimes, `load-file`s what changed, then re-renders. The only option
that needs no REPL: save in your editor and the window updates. A syntax error in
a half-saved file is reported and the watcher keeps going.

`load-file` re-runs the file's top-level forms, so a top-level `(def state
(r/atom ...))` is rebuilt on every save. Use `defonce` -- the todo example's
`(defonce state ...)` is why its items survive a save -- or keep state inside
the fn `run` closes over. Keep `ui/run` out of the top level or a save opens a
second window.

`test/dev_test.clj` drives all four against a live window and reads the results
out of the real `GtkLabel`.

### Enum introspection: `bb dev/enum.clj`

Enum values are not in any header, and guessing one is quietly wrong:
`AdwViewSwitcherPolicy` is `:narrow 0 / :wide 1` in this libadwaita -- the
responsive pair, not the old always/never triple. `dev/enum.clj` reads the
values out of the GIR typelib instead:

```bash
bb dev/enum.clj Adw ViewSwitcherPolicy   # narrow 0, wide 1
bb dev/enum.clj Gtk ContentFit 4.0       # fill 0, contain 1, cover 2, scale_down 3
```

The last argument is the typelib version, defaulting to `1` -- `Gtk` needs
`4.0`. This is how the enum maps in `gtkiccup.ffi` and
`gtkiccup.adw/VIEW-SWITCHER-POLICY` get found rather than made up.
