# Tests

`bb test` runs all of them, against real GTK. Most read their results back out
of real widgets with GTK getters rather than trusting the reconciler's own tree;
`reconcile_test` and most of `text_children_test` are the exceptions, since they
are checking pointer identity and hiccup normalization respectively.

`bb test` runs every file inside its own private, windowless
[cage](https://github.com/cage-kiosk/cage) compositor (`scripts/headless`).
cage uses the wlroots *headless* backend: it needs no DRM master and maps no
host window, so test windows never appear on your desktop and never steal
focus. Each run boots a fresh compositor (about 30 ms) and tears it down at
the end, so there is no server to start, stop or clean up. The whole suite
takes about 35 s.

```bash
bb test                  # the whole suite, in a private headless cage
bb tests-direct          # the same files, on the display you are on now
bb test/keyed_test.clj   # one file, on your display
scripts/headless bb test/keyed_test.clj   # one file, headless
```

Both tasks run the same files. A failing file does not stop the run: the
runner collects the failures and ends with either `SUITE OK files=52` or
`SUITE FAILED n of 50 -- [...]` and exit 1. `bb.edn`'s `tests-direct` task
holds the file list; `test` is that task wrapped in `scripts/headless`. A new
test file that is not in that list silently never runs.

`scripts/headless` owns its environment: it clears `DISPLAY` and sets
`WLR_BACKENDS=headless`, `WLR_HEADLESS_OUTPUTS=1` and
`WLR_LIBINPUT_NO_DEVICES=1` before it runs `cage -- <command>`. It also sets
`GTKICCUP_HEADLESS=1`, which tells the child it is inside: `bb shot` resizes
the output only then. Setting those
variables without `cage --` does nothing: the child then inherits the shell's
`WAYLAND_DISPLAY` and runs on your desktop. The proof that a run really was
headless is cage's log line `Creating headless backend`. cage passes the
child's exit status through, so a failing suite fails the task. Two variables
change it: `GTKICCUP_CAGE_BACKENDS=wayland` nests cage under your compositor
instead (one host window appears), and `GTKICCUP_CAGE_OUTPUTS` sets the number
of virtual outputs. The INFO line `unable to lock lockfile .../wayland-0.lock`
at startup is wlroots probing, not an error.

The headless output has scale 1, so a test that depends on the display scale
sees 1 under `bb test`. cage is a kiosk: it sizes every window to the output,
1280x720 unless something changes it, whatever size the window asked for.

`bb shot` uses the same wrapper. Before it opens the app, `examples/shot.clj`
sets the output to the target's `:size` times 2, at scale 2, through
`scripts/wl_output.clj` -- a small client for the wlroots output-management
protocol, the one `wlr-randr` speaks. The kiosk then gives the window exactly
`:size`, rendered at HiDPI. `GTKICCUP_SHOT_SCALE` changes the factor. The
weather shot reads an empty config in a temp dir, never your
`~/.config/bb-weather.edn`, so its language comes from `LANG` and its place is
the default (Prague). Two
differences from a desktop shot: the window is maximized, so the header bar's
maximize button shows its "restore" glyph, and content taller than `:size`
scrolls instead of growing the window. `bb shot-direct` takes the picture on
your own display, at its scale. The examples and `bb dev` always open their
windows on the desktop: those windows are meant to be seen.

| file | what it pins down |
| --- | --- |
| `reconcile_test.clj` | a patched widget keeps its pointer; children grow, shrink; a changed tag replaces |
| `alias_test.clj` | a late-bound alias expands once for equal attrs and again only for the rows whose attrs changed; `alias-stats` counts it; nested aliases stay lazy; hooks fire once and not on a cache hit; an unregistered alias keyword fails at emit time; `:on-alias-exception` logs and the frame survives; `:replicant/alias-data` reaches the attrs; `:key` keys an alias node, so a reorder moves its widgets and expands nothing |
| `keyed_test.clj` | keyed reorders and inserts move the same widgets; a removed widget is really finalized; a tag change keeps its position, also in a one-child container; a container with no positional insert still ends in the right order; hooks run once, with the widget already parented, and after `:after-children` -- a hook on a fresh `:list-box` sees its `:selected` row; data handlers dispatch, and are refused with nothing to dispatch to; classes in the tag; the tree snapshot carries classes under `:class` |
| `signals_test.clj` | clicks fire; a handler re-supplied by a later render replaces the stale one; and after 40 widget swaps the callback arenas come back -- the leak `connect!`'s `free-notify` was written for; an entry's `:on-change` fires from real typing alone, and `:on-activate` hands over the same text |
| `props_test.clj` | an explicit nil differs from an absent key; removal restores GTK defaults; css classes come off; a handler gained after creation connects; a `:margin` change keeps an individual side, and a removed side falls back to `:margin`; removing `:focusable` goes back to the type's own value (button 1, label 0); `:direction` reaches GtkTextDirection's real numbers, and removing it follows the default direction |
| `memo_test.clj` | a data handler resolves to the same fn across renders for the same `[prop data]`, a different fn for different data, and still dispatches at click time; an fn handler passes through; a plain fn component re-runs every render. No window |
| `memo_budget_test.clj` | with a tiny byte budget the data-handler cache stays bounded while distinct handlers churn; handlers used every render keep the same fn; a cold handler is really evicted. No window |
| `lazy_load_test.clj` | every namespace loads while `load-library`, `load-system-library` and `callback` throw, so loading does nothing native (what a GraalVM native image needs); the first binding call opens the GTK libraries, an adw binding opens libadwaita, `adw_init` waits for first use, and the memo budget reads `GTKICCUP_MEMO_BUDGET_KB` on first use. No window |
| `text_children_test.clj` | text children fold into the text prop; the four refusals |
| `error_recovery_test.clj` | a bad view and a throwing handler leave the loop alive, and it recovers |
| `later_busy_test.clj` | `later!` still runs while GTK always has something to draw, and the two take turns |
| `repl_reload_test.clj` | redefine a view, `refresh!`, see it on screen |
| `dev_test.clj` | all four `gtkiccup.dev` mechanisms against a live window |
| `extension_test.clj` | the extension points: registration, child props on `:append`, a pluggable window, `load-css!`, `:on-ready` firing exactly once, `:app-id`, `g_setenv` round-tripping, and `:on-layout` seeing a real height on the first frame (where `:on-render` reads zero) and not running in a loop while nothing paints -- the window still gets 0-15 frames a second here from the desktop around it, so the bound rules out a repaint loop rather than counting to zero, and `:css` styling a label that the first `:on-render` already measured |
| `adw_test.clj` | every Adw spec builds the GObject type it claims; each slot lands under the right parent; props reach real Adw setters and stay reactive; a `[:row "text"]` normalizes to its title; `adw/toast!` posts a toast; `:status-page` takes its title, description and icon at build, not only on a change, and holds a child (a spinner); `:spinner` is an `AdwSpinner`; `:group` takes its description at build |
| `splice_test.clj` | vector runs splice as children: the `(mapv ...)` shape, computed versus literal, nested runs, empty and nil runs dropped cleanly |
| `center_box_test.clj` | the slots fill at build; removing a slotted child clears only the slot it was really in; a stable re-render; keyed children keep their slots across a reorder |
| `leaf_widgets_test.clj` | separator orientation, aspect-frame ratio and child, scale bounds with the value written only when it differs, a vertical scale born vertical, `:digits` landing at build, the menu-button look, a popover child (an `:emoji-chooser`) that the menu button opens rather than shows, and that goes when the child goes, child-on-a-button -- at build time and after a re-render; a `:text-view` is read-only by default, wraps by word, keeps `vexpand` off, and patches its text, wrap mode and justification in place; with `:editable true` it takes a caret, `:on-change` delivers the whole text from its buffer, and that text coming back as `:text` does not rewrite the buffer; an `:entry` with `:editable false` refuses typing, and dropping the prop restores it |
| `label_props_test.clj` | every shape prop arrives where GTK reads it, `:wrap-mode` and `:natural-wrap` included, with the Pango and GTK enum numbers; the defaults are GTK's own; the props are reactive; removed props fall back |
| `picture_props_test.clj` | `:file` loads a texture; the defaults are the useful ones; `:content-fit` is reactive; `:can-shrink false` sets a floor; one render pass decodes each file once, and the shared texture outlives the pass |
| `gallery_containers_test.clj` | gallery port batch 1: `:box` spacing/homogeneous/orientation at build and after a re-render; `:frame` label set and cleared; `:grid` container spacing plus children occupying their declared cells, with `get_child_at` proving a `:column-span` covers the cell it reaches; `:fixed` parents its children; `:paned` slots, position and `:on-position` driven through the real setter; `:expander` label/expanded and `:on-expanded`; `:viewport` child and `:scroll-to-focus`; `:scrollbar` where `:min`/`:max` make `:value` land (GTK's own adjustment starts 0..0) and `:on-value-changed` fires |
| `gallery_lists_test.clj` | gallery port batch 2: `:list-box` rows indexed, `:selection-mode` and separators land; `:selected` at build selects the row and delivers the index through `:on-selected`, a re-render moves it, nil and out-of-range clear and deliver nil; `:list-box-row` per-row `:selectable`/`:activatable`; `:flow-box` spacing/min/max children and homogeneous, bare children wrapped; `:multiple` with `:selected [0 2]` delivers the vector and selects exactly those children; single mode delivers the index and clears the stale one; bare children removed from a `:list-box` really leave it -- GTK wraps them in rows, and removing the child itself used to leave the row behind -- while real `:list-box-row`s still go as themselves |
| `gallery_buttons_test.clj` | gallery port batch 4: `:toggle` type, label and `:active`, the real setter driving `:on-toggle` and a re-render moving it back without a fight; `:switch` active at build with the notify delivering false; `:scale-button` range 10..90 with `:value` landing and `:on-value-changed` delivering the double; `:action-bar` start/center/end packing (center via the slot getter, sides by ancestor walk) and `:revealed`; `:window-controls` `:side` and `:decoration-layout`; `:window-handle` parenting; `:progress-bar` fraction/text/show-text; `:link` uri, label through the button's `label` property (the FFI string read of its internal child is garbage, measured) and `:visited`, and the URI as its label when there is none |
| `gallery_entries_test.clj` | gallery port batch 5: `:password-entry` value at build, `:on-change` driven through the editable interface with no emit at all, `:placeholder` read back off the property, `:show-peek-icon`, `:on-activate` from a real emit; `:search-entry` value/placeholder and `:on-search-changed`; `:editable-label` ctor text, `:editing` at build entering through `:after-children` (the ctor would fire the notify before the signal exists) and leaving committed through the guarded prop change with `:on-editing` delivering both edges; `:inscription` with all seven size props read back through `g_object_get` (setters only on the widget); `:spin-button` range at build, `:on-value-changed` as an integer at digits 0, bounds moving via `adjustment-configure` on a re-render while digits 2 reports doubles |
| `gallery_stack_test.clj` | gallery port batch 3: `:stack` titled pages with `:transition-type`/duration/homogeneities, page title and icon on the minted `GtkStackPage`; `:visible-child` at build selects and delivers the name through `:on-switch`, a re-render switches, an unknown name is a silent no-op; `:stack-switcher` binds the stack by its `:ref` even when built first; `:stack-sidebar` binds and unbinds with the prop; `:notebook` page count, `:tab-pos`, wrapper pages parented, `:page` at build and on change delivers the index through `:on-switch-page` |
| `gallery_pickers_test.clj` | gallery port batch 6: `:dropdown` model built from `:strings` with `:selected` landing, `:on-selected` driven by both the real setter and a prop move, a `:strings` change re-asserting the index after GTK's model reset; `:color-dialog-button` carrying its dialog with title and with-alpha tuned through `:dialog`, `:rgba` read back as four floats and the guarded change delivering the vector through `:on-rgba`; `:font-dialog-button` dialog title and `:font` landing as the pango string, `:on-font-desc` on a guarded change; `:emoji-chooser` with `:on-emoji-picked` from a real `emoji-picked` emit (signal existence verified with `g_signal_lookup`; the callback hands the char* through as a raw address, decoded with `ffi/segment` + `ffi/ptr->string`); `:about-dialog` placeholder box carrying the stashed dialog with every prop read back off the real dialog (license-type measured: `:mit-x11` is 7, not the PR's 8) and `close-request` emitted with a return location hiding the dialog (not the placeholder box) and running `:on-close`; `:search-bar` holding its child, `:show-close-button` off, `:search-mode` opening the bar and delivering the boolean through `:on-search-mode` |
| `gallery_gallery_test.clj` | the gallery example: builds all fourteen sections of `examples/gallery/` (six groups) against real GTK in one window, asserts each section's tags are in the rendered tree (`:scrollbar` among them, which a rebuild had dropped) (54 distinct tags, the five adw ones `:header-bar` `:level` `:picture` `:revealer` `:spinner` among them), spot-checks the built GTypes (`AdwHeaderBar` `AdwSpinner` `GtkLevelBar` `GtkPicture` `GtkRevealer` `GtkLinkButton` ...), round-trips back to a section to prove the window stays usable, and checks the sidebar: the six heading rows cannot be selected, activated or focused, and the list draws no separators |
| `popover_test.clj` | a real window: a `:popover` opens from its `:menu-button`; with `:close-on-click` a click inside closes it after the handler ran, also when the click's render replaces the row and when the handler throws; `popdown!` works by either `:ref`; without the prop it stays open; one removed while open goes; in the headless cage, a real mouse click on a row does the same as the emitted ones |
| `lazy_popover_test.clj` | a real window: the `:popover` prop of `:menu-button`: nothing is built (no `:ref`, no alias body) before the first press, yet the button can be pressed; the press builds and opens it; a second press reuses it; a change shows in the same widgets while it is open and waits for the next press while closed; switching to a child popover and back; something that is not a popover is reported and the button can be pressed again; when the button goes, its refs, hooks and state go too |
| `refs_test.clj` | `:ref` registers the widget and resolves by name, keyword or vector; moving it points the name at the new widget; an unknown or dropped name is nil, not dangling; two live widgets sharing a name warn exactly ONCE, while a rebuild handing the name to a fresh widget stays silent |
| `application_test.clj` | the application-window ctor builds a real application window; the app carries the id; content is exactly one widget; the title behaves like any window's; two windows under one app; `run`'s reconcile path renders into it; and a presented one is both realized and mapped |
| `scrolled_test.clj` | `:scrolled` is the real `GtkScrolledWindow` with its child parented and its adjustment present; all six documented policy/wheel shapes build; `install-wheel-scroll!` returns a controller and survives a second call. The policy *values* themselves are GObject properties, not widget state, so they stay documented rather than asserted |
| `vscroll_to_test.clj` | a real window: `:vscroll-to` opens a just-built `:scrolled` at the target; follows content that grows later; stops at the end of content that is too short; gives way when the user scrolls first; acts again on a new value but not on the same one; stops waiting after `vscroll-to-ms` |
| `list_view_test.clj` | a real window: a 1000-item `:list-view` builds about 33 row widgets; scrolled far down, the reused rows show the right items in order; a changed item renders again in the same row widget; items added at the end show; a shorter list tears down the extra rows; a row's handler gets that row's item; when the list goes away its rows' refs and its state go too |
| `overlay_test.clj` | a real window: a floating `:slot :over` child starts in the corner its `:halign`/`:valign` name, and moving it to another corner moves it on screen, read back with `gtk_widget_compute_bounds` -- GtkOverlay places floating children from their align, so a bare property change left it where it was |
| `overlay_split_view_test.clj` | both slots fill; the width props (fraction, min, max) land where GTK reads them and stay reactive; swapping slots keeps one widget per slot |
| `view_stack_test.clj` | pages are added by `:name` and titled by `:title` / `:icon`; the starting page is picked once the children are in; switching by name works; a removed page leaves the stack; `:on-switch` reports the page by name -- for the page chosen at build as well as for a switch |
| `transition_test.clj` | a real window: a switch in a `:view-stack` with `:enable-transitions` and in a `:stack` with a `:transition-type` reports true, then false, through `:on-transition-running`; without the prop a `:view-stack` still reports both, with nothing to see in between; the crossfade props land at build, on a change, and go back to their defaults |
| `clamp_test.clj` | core `:clamp` is a centred box and turns `:max` into a width request, `:min` is read by nobody, and a changed `:max` on an existing clamp is not re-applied; loading `gtkiccup.adw` swaps in the real `AdwClamp` with its documented 600 default |
| `view_switcher_test.clj` | bound to the stack by its `:ref` name, resolved even when the stack was built later; `:policy` reactive; dropping `:stack` unbinds |
| `sysinfo_test.clj` | the `/proc` readings, formatting, and a machine with no swap |
| `screenshot_test.clj` | a PNG really is written, at the display's scale rather than the logical size; a single widget too; `later!` runs on the GTK thread, and `screenshot!` marshals itself there |
| `openmeteo_test.clj` | all 28 WMO codes map to a label, icon and sky, day and night; formatting; the view model; the staleness banner's thresholds |
| `bmi_test.clj` | the BMI calculator's model and page, no window: the formula and its zero guards, the band edges (18.5 healthy, 25 overweight, 30 obese) with the shown number never rounded into the next band, the healthy range with both printed ends healthy at every height, exact metric/imperial round-trips and formats (72 inches is 6′ 0″, not 5′ 12″), advice that never says "Lose 0 kg", agrees with the label and lands in the healthy band from every slider position, the gauge clamped at both ends, the page's words and colour class in both unit systems, and the handlers -- the unit switch, a slider in pounds and the -/+ steps, which never move the wrong way at the ends -- keeping the state in metric |
| `weather_test.clj` | config defaults, round-trip and recovery from a corrupt file; the offline path builds a whole tree from cached data and the real temperature appears on screen |
| `i18n_test.clj` | the locale is read from the environment and survives nonsense; the Czech dictionary covers every English key; a missing string falls back to English; one response renders in both languages with the numbers and icons untouched; Czech counts in six shapes (nil, `45 minut`, `3 hodiny`, `8 hodin`, `3 dny`,
`9 dní`); the header switch rebuilds from the cache and is written to disk |
| `input_test.clj` | keys arrive as names with modifiers; the return value decides whether the event stops; a throwing handler is contained and reports "not handled"; ordinary signals still work |
| `mouse_test.clj` | `:on-mouse-press` is a click gesture on the widget itself, in the bubble phase, and hands over a map; `:on-mouse-press-capture` is the same in the capture phase, and hears a press over a text entry, which the first does not. In the headless cage a real virtual mouse (`scripts/wl_pointer.clj`) then presses: left, middle, right, back and forward are 1, 2, 3, 8 and 9, the inner widget hears it first, a left press on a button reaches the row around it too, and the gesture goes with its widget. `bb tests-direct` skips the virtual mouse: it would click on your desktop |
| `desktop_calls_test.clj` | `copy-text!` text comes back through a real paste, twice, non-ASCII included; `open-uri!` hands the exact uri to the app registered for its scheme, a fake one in a temp `XDG_DATA_HOME`, and a scheme nobody handles harms nothing. Never your browser |
| `whole_letters_test.clj` | `run`'s `:whole-letters`: by default the top bar of a 13 px E is as thick as its bottom bar, read from a 2x screenshot's pixels; `false` leaves GTK's font settings alone; a manual font rendering that is already on stays as it is |
| `motion_test.clj` | changing `:page` really animates rather than jumping, `:animate false` jumps, an unrelated re-render does not re-animate, a `:revealer` really opens and closes, `nth-child` stops at the end of the sibling chain, and a carousel built with a starting `:page` is on that page once the window has a size |
| `deckmd_test.clj` | markdown to slides, Pango escaping (including an injection attempt), and every key-to-action transition |
| `desktop_test.clj` | the `.desktop` entry has every key a compositor needs, install/uninstall/re-install are exact and reversible, and a missing `icons/` fails loudly rather than writing half an install. Writes into a temp `XDG_DATA_HOME`, never the real one |
