# REPL-driven development

This is the working method for building gtkiccup: change the UI **through the
running app**, see the result immediately, and only then write the proven code
back to the file. It is how `bb bmi` was built, one visible step at a time.
[repl.md](repl.md) is how the machinery works: starting `bb dev`, why a redef
needs a re-render, the threading rules, the `gtkiccup.dev` helpers. This
document is the hard-won detail on top of it — the traps and the verification
tricks.

The examples use `examples/todo.clj`, so you can try each one against the todo
app running in your REPL. A few FFI stories mention `GtkCalendar`; gtkiccup has
no `:calendar` tag yet, but the lessons hold for any widget.

The whole thing is worth one sentence up front: **a GTK call on the wrong
thread does not throw, it segfaults and kills the entire babashka process, nREPL
server included.** Most of the pain in this project is that one fact. Everything
below either follows from it or got discovered paying for it.

## The loop

For any UI change:

1. **Prototype in the REPL** — evaluate the new/changed view against the live
   app. No file edits, no restart.
2. **Verify it works** — inspect the rendered tree and screenshot it, and
   actually look. Do not assume it rendered.
3. **Persist to the `.clj` file** — write the now-proven code into the source.
4. **Refresh it back into the REPL** — `load-file` the file into the session so
   the running app matches the file, and verify once more.

```clojure
;; 1. prototype: redefine the view live, in its own namespace
(in-ns 'todo)
(require '[gtkiccup.core :as ui])
(defn home [] [:vbox {:margin 16} [:button {:label "Add Todo" :class "add-button"}]])

;; 2. verify
(ui/refresh!)
(Thread/sleep 400)                         ; the render is async; let it land
(:error @ui/current)                       ; nil, or the caught render exception
(:path (gtkiccup.dev/screenshot! "/tmp/x.png"))   ; then view the PNG

;; 3. write examples/todo.clj (by hand / edit tool)
;; 4. refresh the file back in and re-check
(load-file "examples/todo.clj")
(ui/refresh!)
```

If the change touches the **library** (a new tag/prop/signal), the order flips:
edit `src/`, `require :reload` it (see below), prototype the UI that uses it,
verify, and the `src/` edit is already persisted. The example still follows
steps 1–4.

## Driving the REPL

From a shell or an agent session, start `bb dev` (an nREPL server on **1667**,
see [repl.md](repl.md#starting-a-repl)) as a background job, wait for the port,
then send code with `clj-nrepl-eval`:

```bash
bb dev &                                   # or your tool's background-job option
until ss -ltn | grep -q 1667; do sleep 0.5; done
clj-nrepl-eval -p 1667 '(+ 41 1)'          # one expression
clj-nrepl-eval -p 1667 <<'EOF'             # multiline: prefer a heredoc on stdin
(do
  (in-ns 'todo)
  (require '[gtkiccup.core :as ui])
  ...)
EOF
```

- **Sessions are persistent per `host:port`** — `def`s, loaded namespaces and
  `*ns*` survive across separate `clj-nrepl-eval` calls until the server
  restarts. You build state up over many calls.
- `--reset-session` clears `*1`/`*e` and puts you back in `user`. Your `def`s
  and namespaces stay.
- Use a **quoted require vector**: `(require '[gtkiccup.core :as ui])`.
  `(require 'gtkiccup.core :as 'ui)` is read wrong and fails.
- **Open every batch with its `(in-ns ...)` and its `require`s.** `*ns*`
  usually survives, but not a `--reset-session` or a restart; aliases belong to
  one namespace only; and a batch that fails part-way may not have run its
  `require`s (see the gotchas below). Each of these makes the *next* batch fail
  on an alias that looks like it should be there. Requiring again is cheap and
  idempotent, so pay for it every time and the question never comes up.
- **The server's classpath is fixed when it starts.** It cannot `require` from
  a source directory that did not exist then; a fresh `bb` in the same
  directory can, and the server says `Could not locate foo/bar.clj on
  classpath`. `(load-file "/abs/path/src/foo/bar.clj")` gets around it: it
  reads the file instead of looking it up, and the namespaces it declares can
  then be required. Otherwise only a server restart helps — and the window dies
  with the server.
- Check it's alive before assuming a failure is your code:
  `ss -ltnp | grep 1667`. If nothing is listening, the server segfaulted or was
  simply stopped (it ends with the terminal or agent session that started it).
  Either way, see [Recovering from a crash](#recovering-from-a-crash).

## SCI / babashka eval gotchas

The nREPL evaluates under babashka's SCI, which is stricter than a JVM REPL and
surprises you in a few specific ways.

- **`(def todo/home (fn ...))` fails** with *"Var name should be simple
  symbol."* To (re)define a var in another namespace from `user`, use
  **`intern`**:
  ```clojure
  (intern 'todo 'home (fn [] [:vbox [:label "hi"]]))
  ```
- **`in-ns` works and persists.** `(in-ns 'todo)` makes subsequent `defn`/`def`
  land in `todo`, so their bodies resolve unqualified names there. This is
  cleaner than `intern` for redefining a whole view with several helpers: do
  `(in-ns 'todo)`, then plain `defn`s.
- **Aliases do not cross an `in-ns`.** `require` registers its `:as` aliases in
  the *current* namespace. `(require '[gtkiccup.core :as ui])` followed by
  `(in-ns 'my.app)` leaves `my.app` with no `ui/` (unless its own `ns` form
  made one), and the next `(ui/run ...)` fails with *"Unable to resolve symbol:
  ui/run"*. Switch namespace **first**, then require into it:
  ```clojure
  (in-ns 'my.app)
  (require '[gtkiccup.core :as ui] '[gtkiccup.ratom :as r])   ; right order
  ```
- **Nested `#(...)` reader literals are illegal** — *"Nested fn literals not
  allowed."* Use a real `(fn [] ...)` as the outer form, or move the inner one
  into a named fn:
  ```clojure
  ;; BAD:  #(let [w (f)] #(... w))
  (let [w (f)] (fn [] (... w)))                         ; GOOD
  ;; BAD:  #(swap! s update :n #(max 1 (dec %)))
  (defn- dec-floor-1 [n] (max 1 (dec n)))
  #(swap! s update :n dec-floor-1)                      ; GOOD
  ```
- **How much of a batch ran depends on how it failed.** A `(do ...)` batch is
  one form, read whole before any of it runs:
  - A **read error** — a nested `#()`, an unbalanced paren — means **none** of
    it runs: no `def`, no `require`.
  - A **failure while it runs** — a symbol that does not resolve, an exception —
    stops it there: the forms before it ran, the ones after it did not.
  - **Bare forms** sent in one message (no `do`) run one by one, and a failing
    one does **not** stop the rest, so later forms run on top of the gap.

  Either way the *next* batch then fails with *"Unable to resolve symbol"*, on a
  helper you thought you had just defined or on an alias. The alias case reads
  like a broken `require` and is not one. Fix the error and re-send the whole
  batch.
- **`defonce` keeps its old value across `load-file`/`require :reload`.** Great
  for preserving app state (the todo `items` survive hot reload), but it also
  means a **newly added key won't appear** in the live atom until you `swap!` it
  in — a fresh `bb todo` initialises it, the hot session doesn't. Add a
  `:filter` key to `todo/state`, say, and the running session needs
  `(swap! state assoc :filter :all)` by hand.
- **A fn passed as a value keeps the old fn** after a reload — in a `def`, in a
  table of sections. [repl.md](repl.md#gotchas) has the gallery case.
- **Relaunching through `-main` is not a cold start.** `(ui/close!)` then
  `(future (todo/-main))` opens a fresh `GtkWindow`, so `:css` and the first
  render are proven again. But the process never restarted, so every `defonce`
  keeps its value. Only a new process (`bb todo`) starts from the initial state.
- **No forward references.** A `defn` can't call a later `defn` (SCI resolves at
  load). This bites when a helper feeds a `defonce`'s initial value — order them:
  ```clojure
  (defn- today [] (str (java.time.LocalDate/now)))     ;; used by state's :day
  (defonce state (r/atom {:items [] :day (today)}))    ;; must come after today
  ```

## Threading traps

The rules are in [repl.md](repl.md#threads): every GTK call on the GTK thread
(the one running `ui/run`); `ui/refresh!`, `ui/close!` and `swap!` from
anywhere; everything else through `ui/on-gtk-thread!`, which runs the fn there
and returns its value:

```clojure
(ui/on-gtk-thread! (fn [] (gtkiccup.ffi/label-get-text w)))   ; w: a live :label widget
```

Two traps on top of the rules:

**`on-gtk-thread!` needs a running main loop**, so it cannot be used *before*
`ui/run` has started — it blocks and eventually throws *"timed out waiting for
the GTK thread"*. In particular, to install CSS at startup do **not** call
`load-css!` via `on-gtk-thread!` before launching; pass `:css` to `run`, which
installs it on the GTK thread before the first render:

```clojure
;; WRONG before run: (ui/on-gtk-thread! #(ui/load-css! css))   ; -> timeout
(future (ui/run #'home :title "todo" :css css))                ; RIGHT
```

**A quick test at the top level is a wrong-thread call.** Running
`(gtkiccup.ffi/label-new "x")` at the top level of an eval, just to see what it
returns, can segfault the whole process. When you want to poke a GTK object
directly from the REPL, always go through `on-gtk-thread!`.

## Verifying what actually rendered

`refresh!` only sets a dirty flag; the GTK thread renders inside the loop, so a
read **immediately after** `swap!`/`refresh!` can still show the previous frame.
Sleep a beat, then look.

**0. Did the body run at all?** This failure comes before every check below,
and it is the quietest. An alias (see [gtkiccup.alias](api.md#gtkiccupalias))
re-runs its body only when its attrs change. `:todo/row` is cached on
`{:i :text :done?}`: re-register its body, or redefine a helper the body
calls, and every existing row keeps its old widgets. There is no render error,
the tree looks plausible, and the window shows the old rows. Something in the
attrs has to differ. A version counter passed in from `home` is the cheap fix,
because `home` runs on every render and the row does not:

```clojure
(map-indexed (fn [i {:keys [text done?]}]
               [:todo/row {:i i :text text :done? done? :v 2}])
             items)
;;                                                  ^ bump it after each body change
```

Then the checks that separate "my change worked" from "the process silently
kept the old screen":

**1. The rendered tree.** `(:tree @ui/current)` is nested `{:tag :props :widget
:children}`. Walk it with `tree-seq`, guarding for non-map children:

```clojure
(let [tree (:tree @ui/current)
      nodes (filter map? (tree-seq (fn [x] (and (map? x) (:children x))) :children tree))]
  {:tags   (frequencies (map :tag nodes))          ; e.g. {:entry 1, :check 2, ...}
   :labels (for [n nodes :when (= :label (:tag n))] (:label (:props n)))})
```

If your new widget is absent from `:tags`, the render did not use your view.

**2. The error the renderer swallowed.** `render!` catches any `Throwable`,
keeps the *last good* tree, and records the failure. So a stale-looking tree
usually means your new view threw during **reconcile/construct** (often a GTK
call), not that the redefinition didn't take. Read it:

```clojure
(:error @ui/current)
;; => {:what "render failed",
;;     :message "babashka.ffi: symbol not found: gtk_calendar_set_date",
;;     :data {:symbol "gtk_calendar_set_date"}}
```

That message names the exact FFI symbol, which sends you straight to its
signature — far faster than staring at a blank window.

**3. Screenshots.** `dev/screenshot!` returns `{:path :scale :width :height}`
(real pixels, at the widget's scale factor). Screenshot, then open the PNG and
look at it — colour, layout and empty widgets are invisible to the tree check.
Pass a
widget as the second argument to shoot only that widget, which also works for
one scrolled out of view: `(dev/screenshot! "/tmp/o.png" (:widget node))`. A
popover is a surface of its own and is never in a window shot; to check that it
opened, ask GTK: `gtk_widget_get_mapped` is 1 while it is on screen.

**4. A view that throws is still callable.** If `home` looks right in the tree
but you want to rule out the render path, call it directly — pure hiccup, no
GTK, no crash risk: `(todo/home)` and read the returned vector.

**Print little.** `swap!` returns the whole new state, so a batch that ends in
`(swap! state ...)` prints every item in the app into your transcript — data
you already had, and possibly a lot of it. End such a batch with `nil`, or
return only the keys you want to check:

```clojure
(swap! state assoc :draft "milk")
nil
{:draft (:draft @state) :error (:error @ui/current)}
```

## Testing a signal without clicking

Value-producing signals (`:on-change`, `:on-toggle`, `:on-selected`, …) deliver
their payload by having the signal's `:invoke` call the handler with the value.
You can't move the mouse from the REPL, but you can call `:invoke` yourself with
the live widget and confirm what it would send:

```clojure
;; with `bb todo`'s view running, and "milk" as the draft
(let [w   (:widget (first (filter #(= :entry (:tag %)) nodes)))   ; nodes: as above
      sig (@gtkiccup.widgets/signals :on-change)]
  (ui/on-gtk-thread!
    (fn []
      (let [seen (atom :unset)]
        ((:invoke sig) (fn [v] (reset! seen v)) w [])   ; f, widget, raw-args
        @seen))))                                        ; => "milk"
```

Some signals carry their value in `raw-args` instead of on the widget
(`:on-change-value` reads the third one); the table in `widgets.clj` shows
which. The actual emission on a real keystroke or click is GTK's job; this
proves your handler-to-args wiring and the property reads.

Pure model logic needs no window at all — set state, call the helper, read
`@state`. (In `todo`: `(swap! state assoc :draft "milk")`, then `(add-item!)`,
then read `(last (:items @state))`.)

To test the real path, emit the signal, and first ask GTK whether the pointer
would hit the button at all -- an overlay on top of it would swallow a click
that a bare emit happily delivers:

```clojure
(require '[babashka.ffi :refer [defcfn]])
(defcfn pick "gtk_widget_pick" [:pointer :double :double :int] :pointer)
(defcfn emit "g_signal_emit_by_name" [:pointer :string :&] :void)

(ui/on-gtk-thread! #(pick (:window @ui/current) x y 0))   ; the widget under x y
(ui/on-gtk-thread! #(emit button "clicked"))
```

An emit runs the signal and nothing around it. A real click on an emoji in an
`:emoji-chooser` closes the popover; an emitted `emoji-picked` delivers the
emoji and leaves the popover open. That is not a bug in your code.

A widget with a setter of its own is better still: the setter emits the same
signal a user would, so GTK's side runs too, and the value goes all the way
through your dispatch fn into the state:

```clojure
;; entry, check: live widgets taken from the tree, as above
(ui/on-gtk-thread! #(gtkiccup.ffi/editable-set-text entry "milk"))   ; as if typed
(:draft @state)                                                      ; => "milk"
(ui/on-gtk-thread! #(gtkiccup.ffi/check-button-set-active check 1)) ; as if clicked
```

`:invoke` alone can hide a bug here: it proves the wiring and hands back a
plausible value, while the dispatch fn that consumes it reads the value from the
wrong place. The handler fires, does nothing, and reports no error.

**Where the value lands.** A signal's value arrives in the event map's
`:gtkiccup/args`. The handler vector carries only the arguments you wrote into
it. `todo`'s dispatch fn uses both:

```clojure
[:entry {:on-change [:todo/draft]}]      ;; the text is not in the vector
[:check {:on-toggle [:todo/toggle i]}]   ;; i is; the new bool is not

(fn [{:gtkiccup/keys [args]} [action i]]
  (case action
    :todo/draft  (swap! state assoc :draft (first args))                   ;; text: args
    :todo/toggle (swap! state assoc-in [:items i :done?] (first args))))   ;; i: vector, bool: args
```

Read a signal's value from the vector instead and you get `nil`: the handler
fires, nothing happens, and nothing says so. To see what really reaches your
dispatch fn, wrap the one that is set:

```clojure
(def seen (atom []))
(let [orig @gtkiccup.hiccup/dispatch]
  (ui/set-dispatch! (fn [ev h] (swap! seen conj [h (:gtkiccup/args ev)]) (orig ev h))))
;; click around, then read @seen; (ui/set-dispatch! orig) puts it back
```

## Changing the stylesheet live

`load-css!` stacks: each call adds a provider, and a rule you deleted lives on
in the older ones. Keep the provider it returns and load the new text into
that one; GTK restyles the window at once:

```clojure
(def provider (ui/on-gtk-thread! #(ui/load-css! css)))
(ui/on-gtk-thread! #(gtkiccup.ffi/css-provider-load-from-string provider new-css))
```

Three stylesheet failures are invisible unless you go looking. All three leave
`(:error @ui/current)` nil:

**Parse errors go only to the process's stderr.** GTK drops what it cannot
parse and keeps rendering. If the server runs as a background job, its output
is the only place you see it:

```
Gtk-WARNING **: Theme parser error: <data>:11:21-22: Expected a valid selector
```

So read the job's output after you load CSS. One cause to look for: a
stylesheet built with `str/join` over a vector that holds a lazy seq. `str`
does not expand the seq, so that line becomes `clojure.lang.LazySeq@…`, and
every rule inside it is gone.

**A rule that matches nothing is not an error either.** The widget keeps its
default look, the tree is fine, and only the screenshot shows it. A class
emitted as `item0` never matches a rule written `.item-0`. When colours, icons
or tints are missing, compare the class name with the rule before you change the
CSS.

**Reloading the file does not reload the stylesheet.** `load-file` re-runs the
top-level forms, but the provider still holds the text you loaded last time.
After you edit the CSS in the file, load the new text into the provider again
(as above), or the window keeps the old look.

## Adding a new widget tag from the live REPL

You can add a tag to `widgets.clj`, `require :reload` it, and build that tag
from a re-render **without restarting the window** — the renderer looks up
`(@widgets tag)` at *construction* time, so once the namespace is reloaded a new
widget in the tree resolves:

```clojure
(require 'gtkiccup.ffi :reload)
(require 'gtkiccup.widgets :reload)
(contains? @gtkiccup.widgets/widgets :my-tag)   ; => true, live
```

A restart is only forced when you change `run` itself, or the main-loop/render
machinery. Adding data to the tag/signal tables hot-reloads.

One trap: `(require 'gtkiccup.widgets :reload)` rebuilds the tag table from
scratch, and `gtkiccup.adw` registers its tags inside a `defonce`, so reloading
it does **not** put them back. The next render then fails with *"unknown widget
:toolbar-view"*. Re-register them by hand after a widgets reload:

```clojure
(doseq [[t s] gtkiccup.adw/specs] (ui/register-widget! t s))
```

## Before you bind an FFI symbol

**Look before you bind.** `gtkiccup.ffi` may already have it: search for the C
name first. A second binding of the same symbol works, but it is one more
signature to get right, and the two can drift apart.

```bash
grep -n '"gtk_editable_get_editable"' src/gtkiccup/ffi.clj
```

**The GTK libraries open on first use.** Requiring gtkiccup opens nothing; the
first gtkiccup binding call does (in a running app, `run`'s `gtk_init`). A
`defcfn` of your own with no `:library` searches only the libraries opened so
far, so calling it before gtkiccup's first call fails with `symbol not found`.
Deref `gtkiccup.ffi/gtk-libraries` first, or bind it with
`(gtkiccup.ffi/defcfn ...)`, which opens them itself. At a REPL where a window
already ran, they are open and nothing changes. In an app that may become a
native image, bind with `gtkiccup.ffi/lazy-cfn` rather than
`babashka.ffi/defcfn` at load (see [internals](internals.md#nothing-native-at-load)).

`defcfn` trusts you. A wrong symbol name throws (`symbol not found`), but a
**wrong argument list** does not: at best GTK reads garbage, at worst it
segfaults, and each segfault costs a full server restart. So verify the C
signature *first*, two ways:

```bash
# 1. does the symbol exist in YOUR build, and is the name spelled right?
nm -D /usr/lib/x86_64-linux-gnu/libgtk-4.so.1 | grep -i scale_new

# 2. what are the REAL parameter types?
#    https://docs.gtk.org/gtk4/ctor.Scale.new_with_range.html
```

**A NULL pointer from C is not `nil`.** It arrives as a live MemorySegment at
address 0, so `nil?` and `some?` both lie about it. Use `gtkiccup.ffi/null?`.
Walking a sibling chain with `nil?` runs off the end, and GTK starts printing
CRITICALs.

**The quiet failure.** `gtk_scale_new_with_range` takes `(orientation, min,
max, step)`, and our binding had only the three doubles. Nothing crashed and
the slider looked right, because the orientation was set again just after. The
only sign was a `GLib-GObject-CRITICAL` about an invalid `GtkOrientation` in the
**`bb dev` output**, which nobody sees from the REPL. Look there after trying a
new binding.

**The loud failure.** `gtk_calendar_set_date` *looks* like `(calendar, year,
month, day)`, but it is `(calendar, GDate*)` and only exists in GTK 4.20+.
Bound as four ints, it segfaults the process. `gtk_calendar_set_year`,
`set_month` and `set_day` take plain `int` and do the job. `nm` also shows
there is no `gtk_calendar_select_month` at all. `dev/enum.clj` shows how to
introspect a GIR typelib when the docs aren't enough.

**The missing symbol.** Docs, blog posts and AI answers name functions that
your installed GTK does not export: a newer API, or one that never existed.
Only `nm -D` tells you. A worse case is a call that exists and does nothing:
setting `gtk-application-prefer-dark-theme` on `GtkSettings` succeeds, and some
themes ignore it. Setting `gtk-theme-name` (for example to `"Adwaita-dark"`)
switches the theme. Both kinds are found the same way: `nm -D`, then a
screenshot.

**Variadic functions** such as `g_object_set` and `g_signal_emit_by_name` take
`:&` before their variable part, and you pass the `NULL` terminator yourself.
`gtkiccup.ffi/object-set-string` is the model to copy:

```clojure
(require '[babashka.ffi :refer [defcfn]])
(defcfn settings-get-for-display "gtk_settings_get_for_display" [:pointer] :pointer)
(ui/on-gtk-thread!
  #(gtkiccup.ffi/object-set-string
     (settings-get-for-display (gtkiccup.ffi/display-get-default))
     "gtk-theme-name" "Adwaita-dark" nil))                 ; nil: the NULL terminator
```

When a widget crashes the render, isolate it: open a **minimal window** with
just the new tag, then add one thing at a time (props, then the signal). A
segfault then points at a single operation instead of the whole feature.

```clojure
(def cv (fn [] [:vbox {:margin 16} [:my-tag {}]]))   ; bare first
(def cwin (future (ui/run #'cv :title "tag-test" :width 380 :height 320)))
;; survives? add one prop; survives? add the signal
```

## Recovering from a crash

A segfault kills `bb dev` and every window it owned. (The steps are the same when
the server was just stopped.)

```bash
ss -ltnp | grep 1667          # empty => server is dead
pgrep -af 'bb nrepl-server'   # a zombie holding the port causes
                              # "Address already in use" on the next `bb dev`
bb dev &                      # background it again
```

After a restart, nothing is loaded and the window is gone: `require` the
namespace again and relaunch with `(future (ui/run #'view ...))`. (Because a
segfault throws away all REPL state, keeping your prototype in a copyable form —
or just in the file — means recovery is a paste, not a reconstruction.)

## What REPL-first does *not* save you

- **`run` itself** and the renderer's lifecycle still need a fresh window.
- **`defonce`** state is sticky — a schema change needs a manual `swap!` in the
  live session, and only a new process proves the initial value.
- **An alias** whose attrs did not change shows its old body, with no error.
- A clean screenshot of the last good frame can hide a swallowed render error;
  always check `(:error @ui/current)` too. CSS parse errors are not there at
  all: they are only in the server's output.
