# API

## gtkiccup.core

| | |
| --- | --- |
| `(run component & opts)` | Opens a window and drives the main loop. Blocks. Opts: `:title` (`"babashka + gtk4"`), `:width` (360), `:height` (200), `:window` (`default-window`), `:css` (a stylesheet, installed before the first render), `:on-ready` (`(f window root-node)`, once), `:on-render` (`(f window root-node)`, after every render), `:on-layout` (`(f window root-node)`, after every painted frame, once sizes are real), `:whole-letters` (true: font hinting off, because GTK 4.22 cuts the top off some letters with it on a 2x screen; `false` leaves GTK's font rendering alone), `:app-id`, `:app-name` (see [Desktop integration](desktop-integration.md#desktop-integration)), `:alias-data` (a map merged into every late-bound alias expansion's attrs as `:replicant/alias-data` -- fixed for the life of the run, so static config only, see [gtkiccup.alias](#gtkiccupalias)). `component` is a fn of no args returning hiccup. Returns nil once the window is gone. |
| `(refresh!)` | Re-render on the next loop turn. For code changes; state changes do it themselves. |
| `(close!)` | Close the window and let `run` return. Safe from any thread. |
| `current` | Atom, while a window is up: `{:window ptr :tree node :thread id :stop! f :error e}`. nil otherwise. A tree node is `{:tag :props :widget :children}`; its classes, from `:class` and the tag alike, are under `:props :class` as a vector. |
| `last-error` | Atom: the last reported failure -- a render, a handler, a `later!` fn, `:on-layout` -- as `{:what :message :data}`. `nil` after a good render. |
| `(load-css! css)` / `(load-css! css priority)` | Installs a `GtkCssProvider` for the display, so `:class` means something, and returns the provider. Priority defaults to 800 (`GTK_STYLE_PROVIDER_PRIORITY_USER`); later calls stack. Needs a display, and is a GTK call: from the REPL, go through `on-gtk-thread!`. For an app's own stylesheet, pass `:css` to `run` instead: it is installed before the first render, so no widget is ever measured unstyled. |
| `(register-widget! tag spec)` | Adds or replaces a widget tag. Returns the tag. |
| `(register-signal! prop signal invoke)` / `(register-signal! prop signal invoke opts)` | Adds an `:on-*` prop. `invoke` is `(fn [user-fn widget raw-args])` and decides what the handler receives. `opts` is merged into the signal spec. It carries what the callback's C signature has to be: `:argtypes` (default the two pointers every signal starts with) and `:rettype` (default `:void`) -- signals that pass more than an instance and an event, the `change-value` of a range say, need them, because a closure reads its arguments by position and cannot guess them. Any other spec key (`:target`, `:controller`, `:attach`, `:phase`, see `gtkiccup.widgets/signals`) rides along the same way. Returns the prop. |
| `widgets` `signals` | The tables themselves, as atoms. |
| `controllers` | Atom: the event controllers made for `:on-key` and friends, as `{:prop :controller :host}`, newest last. For tests and the REPL; rendering never reads it. |
| `(root-spec window-map)` | The container spec of the window itself, made from a `:window` map. Tests pass it to `gtkiccup.renderer/reconcile` to render without a main loop. |
| `default-window` | `{:ctor :set-content}` for a plain `GtkWindow`. |
| `chromeless-window` | The same, undecorated, for an app that draws its own top edge. |
| `(widget x)` | The GTK widget behind a lifecycle hook's event, a renderer element, or a node of `(:tree @current)`. |
| `(set-dispatch! f)` | Where data handlers and data lifecycle hooks go. `nil` turns it off. |
| `(popdown! x)` | Closes a popover. `x` is the `:ref` name (or the pointer) of the `:popover`, or of the `:menu-button` that opens it. An unknown name or a closed popover is a no-op. A GTK call. |
| `(copy-text! text)` | Puts text on the desktop's clipboard. See [Clipboard and links](widgets.md#clipboard-and-links). Throws when there is no display. A GTK call. |
| `(open-uri! uri)` | Opens a uri in the user's app for it: `"https://..."` in the browser. The scheme is required. Returns at once; a uri nothing can open is not reported back. Needs GTK 4.10. A GTK call. |
| `(later! f)` | Runs f on the GTK thread, soon. Safe from any thread. |
| `(on-gtk-thread! f)` / `(on-gtk-thread! f ms)` | Same, but waits for the value and rethrows. Runs inline if already there. Waits up to `ms` (default 20000), then throws; it needs a running loop, so before `run` it can only time out. |
| `(on-gtk-thread?)` | Whether the caller is on the loop's thread. |

## gtkiccup.alias

Components as **data**: a namespaced keyword plus a registered expansion fn,
emitted by the page as `[:ns/tag {attrs}]` and expanded by Replicant *lazily*
inside `reconcile` -- only when the node changes: its attrs, or its children.
The attrs map (with the children) is the cache key and the expansion's whole
input, so it must be plain `=`-comparable data (no fresh closures; use data
handlers). See [internals](internals.md#rendering) for the data-flow contract.
Supersedes the removed `gtkiccup.hiccup/memoized`.

| | |
| --- | --- |
| `(register-alias! k f)` / `(register-alias! k opts f)` | Registers `f` as the expansion for namespaced keyword `k`, and returns `k`. `f` is `(fn [attrs children] -> hiccup-or-string)`; `attrs` is the emitted attrs map as plain data (plus `:replicant/alias-data` when `run` was given `:alias-data`), `children` a flattened seq of any emitted children. `opts` may carry `{:purity :pure}` or `{:purity :deps}` (advisory; `alias-stats` reports it). Re-registering swaps the fn, and the next expansion uses it; a node whose attrs and children did not change keeps its old expansion, re-render or not (see [repl.md](repl.md#gotchas)). |
| `(registered? k)` | Whether `k` is a registered alias. `normalize` uses it to decide pass-through vs unknown-widget error. |
| `(clear-aliases!)` | Empties the registry, options and stats. |
| `(alias-stats)` | `{keyword {:expansions n :registered b :purity p}}` for every alias that is registered or has expanded -- per-alias cold-expansion counters, so a cache that never fires is observable. `:purity` is there only when the alias was registered with one. |
| `(reset-stats!)` | Zeroes the expansion counters without touching the registry. |
| `(on-alias-exception e [tag attrs children])` | The handler `reconcile` gives Replicant for a throwing expansion: logs it to `*err*` and returns `[:label {:label "" :class "alias-error"}]`, the placeholder that stands in until the next good expansion. |
| `aliases` `opts` `stats` | The atoms behind the above: keyword -> fn, keyword -> opts, keyword -> `{:expansions n}`. |

The expansion result runs through `normalize` + `->replicant` at expansion time
(so signals, value boxing, data handlers and lifecycle hooks all still apply),
and a throwing expansion -- or one that returns neither a vector nor a string --
is logged via `on-alias-exception` rather than corrupting the tree.

## gtkiccup.ratom

| | |
| --- | --- |
| `(atom init)` | Like `clojure.core/atom`, but a change marks the UI dirty. A `swap!` or `reset!` that leaves an `=` value is not a change and does not re-render. |
| `(invalidate!)` | Mark dirty by hand. `gtkiccup.core/refresh!` is this. |
| `(set-invalidate! f)` | Wiring, called by `run`. You should not need it. |

## gtkiccup.refs

Named widget references. Some GTK APIs connect two widgets --
`AdwViewSwitcher.set_stack`, a popover's parent, a size group -- and a hiccup
tree has no way to point one node at another. A `:ref` prop names a widget, so
another node can find it by name; the renderer registers the name when it
builds the widget and drops it when the element is released, so the table only
ever holds live widgets (and the end of `run` clears it). Names are strings; a
keyword or a vector (`["row-menu" 3]`) is accepted and folded to one.

| | |
| --- | --- |
| `(register! name widget)` | Points `name` at `widget`. Returns the widget, so it composes into a spec. If that displaces another live widget, it records a pending collision for `render-done!`. |
| `(unregister! name widget)` | Drops `name`, but only while it still points at `widget`: if a newer registration took the name over, that one is the truth and stays. Releasing the displaced widget also cancels its pending collision. |
| `(resolve name)` | The widget `name` refers to, or nil. A string, a keyword or a vector is a name; anything else is taken to be a widget already, so props like `:stack` also accept a kept pointer. |
| `(clear!)` | Forgets everything: the names, pending collisions, and which names were already warned about. `run` calls it when its window goes, and tests between cases. |
| `(names)` | The live ref names, sorted, for debugging. |
| `(render-done!)` | End-of-render hook, called by `reconcile`: warns (once per name) about `:ref` collisions that survived the render -- two widgets live under one name. |
| `refs` `collisions` `warned` | The atoms behind the above. |

A spec that resolves a ref while it is being constructed may find its sibling
is not built yet -- construction order follows the tree. That is why
`:view-switcher` resolves in both `:apply` and `:after-children`.

Uniqueness is the caller's job. A name points at ONE widget and `register!`
is last-write-wins, so two live widgets sharing a name silently lose one of
them: `resolve` only ever finds the widget that registered last, and the
earlier one never receives anything done through the name -- an image that
stays a placeholder ("why is my image not rendering!?"), a value that never
lands. The renderer DETECTS this and logs a warning once per name at the end
of the render (rebuild handovers -- where the displaced widget is released in
the same render -- are cancelled and stay silent), but the warning names the
problem; it does not fix it. The classic way to hit it is deriving the name
from item data and rendering the same item twice (one album in two strips):
deterministic names collide, and a rebuild does not heal it. Include what
makes the occurrence unique in the name (the section it lives in; an index
when duplicates are possible within one scope), or pass a kept pointer
instead of a name.

## gtkiccup.dev

| | |
| --- | --- |
| `(auto-refresh!)` / `(auto-refresh! ms)` | Re-render on a timer, default every 100ms. |
| `(stop-auto-refresh!)` | Stop it. |
| `(watch-ns! ns)` | Watch every fn currently interned in `ns`. Returns how many. |
| `(defview name & body)` | `defn` that watches its own var. |
| `(watch-var! v)` / `(unwatch-var! v)` | One var at a time. |
| `(unwatch-all!)` | Drop every var watch. |
| `(watch-files! & paths)` | Poll `.clj` mtimes every 300ms, reload, re-render. Defaults to `"src"` and `"examples"`. |
| `(stop-watching-files!)` | Stop it. |
| `(status)` | What is running, and whether a window is up. |
| `(stop!)` | Stop every dev helper. Leaves the window up. |
| `later!` `on-gtk-thread!` `on-gtk-thread?` | Moved to `gtkiccup.core`; still here so old calls work. |
| `(screenshot! path)` / `(screenshot! path widget)` / `(screenshot! path widget scale)` | Renders a widget to PNG through GSK, marshalling itself onto the GTK thread. No widget means the running window. Needs a realized widget, but no help from the compositor (no screenshot API). Renders at the widget's scale factor by default, so a 2x screen gives twice the pixels instead of a soft upscale. Returns `{:path :scale :width :height}`, in real pixels. |

## gtkiccup.adw

| | |
| --- | --- |
| `window` | Pass as `(ui/run view :window adw/window)`. |
| `(application-window app-id)` / `(application-window)` | Pass to `run`'s `:window`: an `AdwApplicationWindow` under an `AdwApplication`. Registered non-unique, so a stuck instance cannot claim the D-Bus name; activated -- startup is emitted, which is what windows need before they can be added -- but never `g_application_run`: gtkiccup keeps pumping its own loop. `app-id` may be nil. The map carries `:app`, the app object as a lazy deref, for tests or callers wanting the pointer. |
| `(toast! overlay msg)` / `(toast! overlay msg seconds)` | Posts a toast into a `:toast-overlay`. `seconds` defaults to 3. |
| `specs` | The tag -> spec map, registered on load. Each `:ctor` derefs `initialized` first, so a spec an app derives from one of these inits libadwaita too. |
| `initialized` | A delay: deref it for `{:version "<major>.<minor>" :widgets [...]}`, the version read back out of the loaded library -- here, not in the repo, it happens to be 1.9. The first deref runs `adw_init`. Requiring the namespace does not: the first `window`, `application-window` or spec-built widget derefs it, so deref it yourself only to init earlier. |
| `VIEW-SWITCHER-POLICY`, `ALIGN-CENTER`, and 121 `defcfn` bindings | Public too, as raw material for the specs: enum values, and the `adw_*` (plus a few GTK) C functions. Not a stable API. |

## gtkiccup.list-view

Loaded by `gtkiccup.core`, which is what registers the `:list-view` tag.

| | |
| --- | --- |
| `(list-state lv)` | The state behind a live `:list-view` widget, for tests and a REPL: `{:items .. :row .. :rows {list-item-address {:li .. :host .. :tree ..}}}` -- `:rows` holds one entry per row widget GTK keeps. |

## gtkiccup.menu-button

Loaded by `gtkiccup.core`; it adds the `:popover` prop to `:menu-button`.

| | |
| --- | --- |
| `(popover-tree button)` | The tree snapshot of the popover a live `:menu-button` built from its `:popover` prop, for tests and a REPL; nil until the first press. It is not part of the window's own tree. |

## gtkiccup.widgets

What `gtkiccup.core` re-exports (`current`, `last-error`, `widgets`, `signals`,
`controllers`, `register-widget!`, `register-signal!`) lives here, and so do
these:

| | |
| --- | --- |
| `(each-frame-until! widget f)` | Calls `(f)` once per frame the widget draws, on the GTK thread and before that frame's layout, until it returns truthy. For a spec whose GTK call is dropped while the widget has no size yet -- `:carousel` sets its starting page this way. It keeps frames coming while it waits, so `f` must become true soon. A throwing `f` is reported and stops it. Not re-exported by `gtkiccup.core`. |
| `(scroll-to-y! sw y)` | What `:vscroll-to` runs: once per frame (`each-frame-until!`) moves the scrolled window `sw` as far toward `y` as its content allows, until it gets there, the user scrolls, or `vscroll-to-ms` passes. GTK thread only. |
| `vscroll-to-ms` | How long a `:vscroll-to` request waits for its content, in ms (1500). Read when the request starts. |
| `(connect! widget prop holder)` | Connects the signal behind `prop` to one C callback that calls whatever fn the atom `holder` holds now. Returns what it connected to (the widget, a `:target`, or a new controller). See [internals](internals.md#signals-and-the-stale-closure-trap). |
| `(apply-common! widget props changed)` | Pushes the props every widget takes (`:sensitive`, `:margin`, `:hexpand`, ...) that are in the `changed` set. A removed prop falls back to its GTK default -- the widget type's own one for `:focusable` -- and a removed side margin to `:margin`. |
| `(report! what t)` | Prints a failure to `*err*` as `[gtk] what: message` and stores it in `last-error`, skipping a repeat of the last message. |
| `(text-view-text widget)` | The whole text of a `:text-view`, read out of its buffer. |
| `(install-wheel-scroll! scrolled axes)` | What `:wheel-scroll` does: a capture-phase scroll controller that moves the adjustments by hand. Returns the controller. |
| `arena->cb` `free-notify` `destroy-notify` | The plumbing that frees a signal callback's arena when GTK drops the connection. `free-notify` and `destroy-notify` are delays of the C callback (made on first use, never at load): pass `@free-notify`. |

## gtkiccup.hiccup

| | |
| --- | --- |
| `(normalize form)` / `(normalize form parent)` | Validates the whole tree, expands fn components, splices runs of children, folds text children into the text prop. Returns `{:tag :props :children}` or nil; throws `ex-info` on a malformed view. A registered alias passes through unexpanded. |
| `(->replicant node)` | A normalized node -> the hiccup Replicant diffs, every prop value boxed in a one-element vector. |
| `dispatch` | Atom: the fn data handlers and data hooks go to. Set it with `gtkiccup.core/set-dispatch!`. |
| `*defer-hook*` | Bound by the renderer for one render, so lifecycle hooks wait until GTK is in sync. |
| `(aliases-for-render)` | The `:aliases` map `reconcile` hands Replicant: every registered fn, wrapped so its result goes through `normalize` + `->replicant`. |
| `(clear-memo!)` / `(memo-stats)` | Empty the data-handler cache / `{:handler-entries :handler-cost :budget-bytes}`. |
| `memo-budget-bytes` `memo-cache-max` | The cache's bounds: 16 MB of estimated bytes and 4000 entries. `memo-budget-bytes` is nil by default, which means `GTKICCUP_MEMO_BUDGET_KB` (read on first use, in KB) or else 16 MB; a test sets a byte count with `alter-var-root`. |

## gtkiccup.ffi

The raw bindings themselves are not a stable API. What is: nothing native
happens while the namespace loads (see [internals](internals.md#nothing-native-at-load)),
so an app built on gtkiccup can be a GraalVM native image.

| | |
| --- | --- |
| `gtk-libraries` | A delay of the library maps the bindings come from (gtk-4, gobject-2.0, glib-2.0, pango-1.0). The first binding call derefs it, which opens them and adds them to babashka.ffi's global search. Deref it yourself before calling a `defcfn` of your own (no `:library`) ahead of gtkiccup's first call. |
| `(load-gtk-library short abi)` | Opens one GNOME library by its short name; on Windows it tries `<short>-<abi>.dll` and `lib<short>-<abi>.dll`. |
| `(defcfn name sym argtypes rettype)` | babashka.ffi's plain `defcfn`, bound to `gtk-libraries`: opened on first call. Compiled on the JVM (and so in a native image), the binding itself is also made on its first call, behind a fn of the C function's arity. |
| `(defcfn-in libs name sym argtypes rettype)` | The same for another delay of libraries -- `gtkiccup.adw` binds libadwaita this way. |
| `(bind libs sym argtypes rettype)` | The function behind `defcfn-in` in babashka: `babashka.ffi/cfn`, with the library that holds `sym` looked up in `libs` on the first call. |
| `(lazy-cfn lib sym argtypes rettype)` | `babashka.ffi/cfn` made on its first call: the way to bind a C function in code that a native image may initialize at build time. In babashka it is `ffi/cfn` itself. On Windows it also looks in GTK's other libraries when `lib` does not hold the symbol, and uses gdk-pixbuf's `_utf8` names. |
| `(texture-file path)` | A new `GdkTexture` reference for the image file at `path` (nil when it is missing or does not decode); the caller owns the reference. Inside a render pass each path is decoded once, and later calls share that texture. A reconcile run inside another (a `:list-view` row bound during the page's render) is part of the outer pass. |
| `*pass-textures*` | The dynamic var `reconcile` binds to that pass's table (a volatile map, path to texture). Nil outside a render. |
| `(release-pass-textures! table)` | Drops the table's own references; `reconcile` calls it when the pass ends. |
| `(library-holding libs sym)` | The library in `libs` that holds the C symbol `sym` (else the first one), as a `:library` value. |

## gtkiccup.renderer

| | |
| --- | --- |
| `(reconcile root-spec window old-tree vnode)` / `(reconcile root-spec window old-tree vnode opts)` | Renders a normalized `vnode` into `window`, diffing against `old-tree` (nil the first time). Returns the new tree snapshot, which carries Replicant's state in its metadata for the next call. `opts` carries `:alias-data`. This is what `run` calls each render; tests call it directly, with no main loop. |
| `renderer` | Replicant's `IRender` protocol for GTK, as a map extended through metadata. |
| `(root-element spec window)` | The element for the window itself. |
| `*render-opts*` | The `opts` of the reconcile in progress, nil outside one. `:list-view` keeps them from the render that built it, for the row renders it runs later. |
| `(widget x)` | What `gtkiccup.core/widget` is. |
