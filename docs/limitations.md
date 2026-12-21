# Limitations

Young. Missing: more widgets, more than one window from a single `run`, a
proper `GtkApplication` lifecycle, and a tagged release. Of the examples only
the gallery uses keys -- the monitor's rows, and todo's, are still ranks rather
than identities, which is what keys now make possible.

The window limitation is narrower than it sounds, and worth stating precisely:
`run` owns exactly one window (`current` is a single atom, and closing that
window ends the loop), but `(adw/application-window id)` does hand you a real
application window that another call can render into -- `test/application_test.clj`
builds two of them under one app. What is still missing is the lifecycle part:
gtkiccup keeps pumping its own main loop rather than letting
`g_application_run` own it, so the app is registered and activated but not
driven the way a packaged GNOME app would be.

Events are not checked against the widget. `[:label {:on-click f}]` connects
`clicked` to a `GtkLabel`, which has no such signal: GLib prints a `CRITICAL`
to stderr, the handler never fires, and nothing else breaks. The per-widget
table in [widgets.md](widgets.md) is the only thing telling you which events
are real.

An `:on-key` listener outlives the widget it was declared on: it is attached to
the window and never removed. Declared on a page that is mounted twice, it
fires twice. Keep it on the root -- see
[Keyboard input](widgets.md#keyboard-input).

Loading gtkiccup does nothing native (see
[Nothing native at load](internals.md#nothing-native-at-load)), which a GraalVM
native image needs. babatidal builds as one (Oracle GraalVM 25, babashka.ffi
with libffi linked); no example in this repo does yet, and the suite proves
only the load (`test/lazy_load_test.clj`). Build the image with
`-H:+SharedArenaSupport`: every signal handler owns an `Arena.ofShared` that
`free-notify!` closes when GTK drops the handler (a widget torn down, a page
left), and without the flag that close ends the process. Found while doing it:
`GTKICCUP_MEMO_BUDGET_KB` was taken as bytes, not KB. Fixed.

No error is shown *in* the window -- it goes to stderr, so with no terminal in
view a broken render looks like nothing happened.

`gtkiccup.dev` is dev-only and unpolished too: `watch-files!` polls rather than using
inotify, and there is no `require`-graph awareness, so reloading a file does not
reload the files that depend on it.

Window size is a suggestion. Under a tiling window manager (PaperWM here)
`:height` is simply ignored -- `gtk_window_get_default_size` reports the tiled
value back. Nothing to fix on our side.

A few documented behaviours are GTK's, not ours, and are not going to change:

- Both scrollbars report `get_visible` true under `:never`, `:always`,
  `:automatic` and `:external` alike, so visibility says nothing about the
  scrollbar policy. The policy *value* does read back, through
  `gtk_scrolled_window_get_policy`, but no test reads it yet: `:hscroll`/
  `:vscroll` (and their `:h`/`:v` twins on `:scroll`) are documented rather
  than asserted, and `test/scrolled_test.clj` checks only that every documented
  shape builds.
- Core `:clamp` is a centred box with `:max` turned into a size request, which
  means a page with a clamp cannot be dragged narrower than `:max`. That is
  plain GTK4 having no maximum-width layout; `gtkiccup.adw`'s `AdwClamp` is what
  fixes it. It is also applied at construction only, so raising `:max` on a
  re-render does nothing until the widget is rebuilt.
- Nothing in this repo measures frame rate any more. The renderer table in
  [examples.md](examples.md) keeps its fps column as a dated 2025 measurement,
  and its memory column is the part a command reproduces.
- `:grid` cells (`:column` `:row` `:column-span` `:row-span`) and `:fixed`
  positions (`:x` `:y`) are child props read at append time: the renderer has
  no child-prop-change path, so moving an already-attached child needs a
  rebuild -- the same build-time-only rule as `:clamp`'s `:max`. And `:x`/`:y`
  are proven by parenting only (`test/gallery_containers_test.clj`), never by
  reading the number back, although `gtk_fixed_get_child_position` would read
  it.
- The same append-time rule covers `:stack` pages (`:name` `:title` `:icon` on
  the child) and `:notebook` tabs (`:tab-label`): renaming a page or a tab on
  a re-render does nothing until the element is rebuilt -- the visible-page
  props (`:visible-child`, `:page`) do update live, only the labels are stuck.
- `:list-box`/`:flow-box` `:selected` is applied in `:apply` (on change) and in
  `:after-children` (at build), and the renderer touches props before
  structure. A single render that both re-adds the children and moves
  `:selected` past the old child count therefore selects nothing, and a later
  render with the same `:selected` does not fix it: `:apply` sees no change.
  The index lands only when `:selected` changes again or the list is rebuilt.
  Moving the selection alone, or changing children alone, both work (proven in
  `test/gallery_lists_test.clj`).
- `:dropdown` `:strings` replaces the whole model (a fresh `GtkStringList` each
  time), and GTK resets the selection on a model swap -- the tag re-asserts
  `:selected` after the change, but the model never carries a selection across
  on its own. The old strings are gone with the old model; there is no
  incremental edit.
- `:about-dialog` never renders a visible child of the tree: the tag builds a
  placeholder box and the real dialog lives beside it, modal and
  destroy-with-parent. The suite proves every prop by reading it back off the
  stashed dialog and proves the X path by emitting `close-request` with a
  return location -- it never *presents* the dialog, which needs a mapped
  toplevel (`test/gallery_pickers_test.clj`).

## :list-view

Focus that enters a `:list-view` before GTK has laid it out leaves GTK 4.22
unable to scroll it: when a window opens, GTK gives the first focusable widget
the focus before the first layout, and if that widget is in the list, GTK
computes the scroll anchor as `(0 - 0) / 0` (`gtk_list_base_compute_scroll_align`)
and the anchor stays on the first row. The list then shows nothing past its
first screen. Do not make the list the first focusable widget of a window that
opens with it; a list built later, or one with a focusable widget before it,
is not affected.

A grid cell is at least a thirtieth of the list's height. A row that is
shorter keeps its own height at the top of its cell; the rest of the cell
stays empty. In a window that tall, rows of 30 px get gaps.
