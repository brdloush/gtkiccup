# Widgets and props

## Widgets

The core tags. Each row lists what only that widget takes; every widget also
takes the common props below. `gtkiccup.adw` adds more -- see
[libadwaita](#libadwaita).

| tag | own props | events | children |
| --- | --- | --- | --- |
| `:vbox` | `:spacing` (default 0), `:homogeneous` | -- | any number |
| `:hbox` | `:spacing` (default 0), `:homogeneous` | -- | any number |
| `:label` | `:label` `:markup` `:wrap` `:wrap-mode` `:natural-wrap` `:lines` `:ellipsize` `:xalign` `:yalign` `:justify` `:selectable` `:width-chars` `:max-width-chars` | -- | text only |
| `:button` | `:label` `:icon` `:has-frame` (default true) | `:on-click` | text, or one child -- and once a child is set, GTK stops showing `:label` |
| `:check` | `:label` `:active` | `:on-toggle` | text only |
| `:entry` | `:value` `:placeholder` `:editable` (default true; false keeps the text selectable but refuses typing) | `:on-change` `:on-activate` | text only |
| `:text-view` | `:text`, `:editable` (default false: display text, no caret), `:wrap-mode` (default `:word`), `:justify`, `:margin` (also sets the left and right text margins, at build only) | `:on-change` -- the whole text, from the view's `GtkTextBuffer` | text only. With `:editable true` it is the multi-line editor; `:text` is written only when it differs from the buffer, so the typed text coming back does not move the caret |
| `:bin` | -- | -- | one child, given the whole allocation |
| `:clamp` | `:max` width (default -1, i.e. unset; `gtkiccup.adw`'s swap sets 600) | -- | one child, centred, and in plain GTK4 it is a centred `GtkBox` rather than a `GtkClamp`: `:max` becomes a size *request*, so a clamp is also why a window cannot be dragged narrower than that. `:min` is read by nobody -- not here, and not by `gtkiccup.adw`'s `AdwClamp`, which has no minimum. `:max` is applied once, at construction, so raising it on a re-render does nothing until the widget is rebuilt. `test/clamp_test.clj` |
| `:overlay` | -- | -- | one child, plus any number with `:slot :over` floating on top, placed by their `:halign`/`:valign` and margins; a changed align moves them. `test/overlay_test.clj` |
| `:icon` | `:icon` (theme name), `:file` (a path, SVG included; a bitmap file is loaded as pixels, like `:texture`) or `:texture` (a path to a bitmap, loaded as pixels), `:size` (default -1, GTK's own choice) | -- | text: the icon name itself, so `[:icon "gtk-ok"]` |
| `:scrolled` | `:hscroll` `:vscroll`: `:never` `:automatic` `:always` `:external` (default never/automatic). Size it with CSS `min-height` or `:height`; GTK's CSS has no `max-height` (the parser rejects it). `:wheel-scroll`: `true` (both axes) `:vertical` `:horizontal` `:both`. All three are read at construction only. `:vscroll-to` (pixels): scroll down to there -- a request, not a binding: it acts when the window is built or the value changes, waits (up to `vscroll-to-ms`, 1.5 s) for content that is not tall enough yet, stops at the end of content that never is, and gives way when the user scrolls. The same value again does nothing; `:key` the window to scroll a rebuilt page. `test/vscroll_to_test.clj` | -- | one child |
| `:center-box` | -- | -- | children with `:slot :start` / `:end` at the sides, anything else centred; one widget per slot |
| `:separator` | `:orientation` -- `:vertical` makes it a vertical line, anything else a horizontal one, so a typo reads as `:horizontal` rather than failing | -- | -- |
| `:scale` | `:min` `:max` `:step` `:value` `:draw-value` `:digits` (default: GTK derives it from `:step`, so 0 for the default step of 1) `:inverted` `:orientation` | `:on-change-value` | -- |
| `:aspect-frame` | `:ratio` (1.0 = square), `:obey-child` (default true), `:xalign` `:yalign` (default 0.5, read at construction only) | -- | one child |
| `:menu-button` | `:icon` `:label` `:has-frame` (default false, unlike `:button`) `:primary`, `:popover` (hiccup: the popover to open, built when the button is first pressed; see [Menus](#menus)) | -- | one child: a `GtkPopover` (a `:popover` or an `:emoji-chooser`) becomes the popover the button opens; anything else is the button's content, and replaces the icon or label |
| `:popover` | `:close-on-click` (default false) -- a click on a widget inside closes it, once that widget's `:on-click` has run | -- | one child, shown when the `:menu-button` around it is clicked. Only a `:menu-button` can hold it. See [Menus](#menus). `test/popover_test.clj` |
| `:box` | `:orientation` (default `:horizontal`), `:spacing` (default 0), `:homogeneous` | -- | any number. The same widget as `:hbox`/`:vbox` with the orientation as data |
| `:frame` | `:label` (a string in the top border; nil or absent means none) | -- | one child |
| `:grid` | `:row-spacing` `:column-spacing` `:row-homogeneous` `:column-homogeneous` | -- | children carry their cell: `:column` `:row` `:column-span` `:row-span` (defaults 0/0/1/1), read when appended -- see [limitations](limitations.md). `test/gallery_containers_test.clj` |
| `:fixed` | -- | -- | children carry `:x` `:y` in pixels, also read at append only |
| `:paned` | `:orientation` `:position` (pixels; -1 = natural) `:wide-handle` | `:on-position` | two children; `:slot :end` picks the far side |
| `:expander` | `:label` `:expanded` | `:on-expanded` | one child |
| `:viewport` | `:scroll-to-focus` (default true) | -- | one child, usually inside a `:scrolled` |
| `:scrollbar` | `:orientation` `:min` `:max` `:value` -- GTK creates the adjustment at 0..0, so `:min`/`:max` (default 0/100) name the range a `:value` can live in | `:on-value-changed` | -- |
| `:list-box` | `:selection-mode` (`:none` `:single` `:browse` `:multiple`, default `:single`), `:show-separators` (default true), `:selected` -- a row index, or nil/absent for none. Applied at build and on change; if the same render both re-adds children and moves `:selected`, see [limitations](limitations.md) | `:on-selected` -- the new row index, nil when nothing is selected | `:list-box-row` children. `test/gallery_lists_test.clj` |
| `:list-box-row` | `:selectable` (default true), `:activatable` (default true) | -- | one child. A bare widget is auto-wrapped, but only a real row can carry these props |
| `:list-view` | `:items` -- a vector of plain data, one entry per row; `:row` -- how an item becomes hiccup: a tag or alias keyword (`[row item]`, so an alias gets the item as its attrs) or a fn of the item. Keep `:row` stable: a new value rebuilds every row. A **virtualized** list: GTK builds widgets only for about 30 rows around the screen and reuses them as the list scrolls. Each row is reconciled on its own, so only what differs between two items changes; an item that changes while its row is on screen renders again in place. Rows are not selectable, activatable or focusable as a whole -- put buttons in them. The theme styles the cells (`gridview > child`: padding, hover, selection); reset that in CSS for plain rows. See [limitations](limitations.md#list-view) | -- (handlers go in the rows) | none: the rows come from `:items`. Must be the direct child of a `:scrolled`. `test/list_view_test.clj` |
| `:flow-box` | `:selection-mode` (default `:single`), `:selected` -- one index or a vector of indices (with `:multiple`), `:min-children-per-line` (default 0), `:max-children-per-line` (default 7 -- GTK's own), `:row-spacing` `:column-spacing` (default 0), `:homogeneous` | `:on-selected` -- the index, or the vector of indices in `:multiple` mode | children flow into columns, each auto-wrapped in a `:flow-box-child` |
| `:flow-box-child` | -- | -- | one child. Needed when the cell itself carries props |
| `:stack` | `:transition-type` (`:none` `:crossfade` `:slide-right` `:slide-left` `:slide-up` `:slide-down` `:slide-left-right` `:slide-up-down`; default `:none`, and any other keyword falls back to `:none`), `:transition-duration` (ms, default 200), `:hhomogeneous` `:vhomogeneous` (default true), `:visible-child` -- the page's name; an unknown name is skipped, not an error | `:on-switch` -- the new visible name; `:on-transition-running` -- see [Page transitions](#page-transitions) | children are pages by their `:name`; `:title`/`:icon` (read at append -- see [limitations](limitations.md)). `test/gallery_stack_test.clj` |
| `:stack-page` | -- | -- | any number of children; the content holder for one `:stack` page (`:name`/`:title`/`:icon` live on this element's props, read by the stack) |
| `:stack-switcher` | `:stack` -- the stack's `:ref` name (see [refs](api.md#gtkiccuprefs)), or a kept pointer | -- | --. A row of pills; binding is retried after the children are in, so order in the tree is free |
| `:stack-sidebar` | `:stack` -- same reference rule | -- | --. The list beside the stack |
| `:notebook` | `:tab-pos` (`:top` `:bottom` `:left` `:right`, default `:top`), `:page` -- index of the visible tab; out-of-range values are ignored by GTK | `:on-switch-page` -- the new page index | children are tabs by their `:tab-label` |
| `:notebook-page` | -- | -- | any number of children; the content holder for one tab (`:tab-label` lives here, read at append) |
| `:toggle` | `:label` `:active` `:icon` `:has-frame` (default true) | `:on-toggle` | text only; a `GtkToggleButton` -- press stays down (`:check` is the checkbox form) |
| `:switch` | `:active` | `:on-toggle` | the slider; pair it with a `:label` sibling, the switch shows no text |
| `:scale-button` | `:min` `:max` `:step` `:value` `:icons` | `:on-value-changed` | the popup-slider button; `:icons` is a vector of icon names (a zero `:step` is coerced to 1, GTK asserts on it); `:on-value-changed` gets the double |
| `:action-bar` | `:revealed` | -- | children pick their slot with `:slot` (`:start` default, `:center`, `:end`) |
| `:window-controls` | `:side` `:decoration-layout` | -- | the min/max/close cluster; `:side` `:start`/`:end`, `:decoration-layout` like `"close:"` |
| `:window-handle` | -- | -- | exactly one child; makes it drag/resize the window (client-side decorations) |
| `:progress-bar` | `:fraction` `:text` `:show-text` | -- | `:fraction` is 0.0--1.0; the `:text` caption shows only with `:show-text` |
| `:link` | `:uri` `:label` `:visited` | -- | a button that opens a URI, and shows it when there is no `:label`; the label is the button's own `label` property (this GTK's `new_with_label` C form takes uri first, so a label-only call reads back garbage through the FFI) |
| `:password-entry` | `:value` `:placeholder` `:editable` `:show-peek-icon` | `:on-change` `:on-activate` | the secret field; `:show-peek-icon` toggles the eye that reveals the text |
| `:search-entry` | `:value` `:placeholder` `:editable` | `:on-change` `:on-activate` `:on-search-changed` | the magnifier entry; `:on-search-changed` delivers the live text once typing pauses (GTK's `search-delay`, 150 ms), and at once when the text is cleared |
| `:editable-label` | `:value` `:editable` `:editing` | `:on-editing` | the label that becomes an entry where it is; `:editing true` enters the mode, leaving commits the text |
| `:inscription` | `:text` `:min-chars` `:nat-chars` `:nat-lines` `:text-overflow` `:wrap-mode` `:xalign` | -- | the fill-the-space text: rewraps on every allocation, so a narrow one grows taller; `:text-overflow` `:clip`/`:ellipsize-start`/`:ellipsize-middle`/`:ellipsize-end` |
| `:spin-button` | `:min` `:max` `:step` `:value` `:digits` `:numeric` `:wrap` | `:on-value-changed` | the number entry; with `:digits 0` the handler gets an integer, otherwise the double. Without `:digits`, GTK derives it from `:step`: 0 for the default step of 1, but 1 for a step of 0.5; bounds changes keep a value in range (GTK clamps) |
| `:dropdown` | `:strings` (a vector of strings), `:selected` (an index) | `:on-selected` -- the new index, nil when none | the combo box; a `:strings` change builds a fresh model and re-asserts `:selected`, because GTK resets the selection on a model swap. `test/gallery_pickers_test.clj` |
| `:color-dialog-button` | `:rgba` (vector of four 0..1 floats), `:dialog` (map: `:title` `:alpha`, tuning the dialog the button carries) | `:on-rgba` -- the four values as a vector | the swatch that opens a `GtkColorDialog`; writing the same vector back is skipped, so the notify never echoes state |
| `:font-dialog-button` | `:font` (a pango string, `"Sans Bold 12"`; GTK's default is "Sans 12"), `:dialog` (map: `:title`) | `:on-font-desc` -- the new pango string | the swatch that opens a `GtkFontDialog` |
| `:emoji-chooser` | -- | `:on-emoji-picked` -- the picked emoji as a string | the emoji grid, usually inside a popover; the `emoji-picked` signal was verified with `g_signal_lookup` before wiring |
| `:about-dialog` | `:program-name` `:version` `:comments` `:website` `:authors` (vector of strings) `:license-type` (keywords per `gtkiccup.ffi/license-type`, e.g. `:mit-x11`) `:open` | `:on-close` -- no args | renders a placeholder box; the real dialog is stashed on it -- modal, transient for the app window, destroyed with it. Never presented as an embedded child. `:open` true shows it, the X hides it for the next open |
| `:search-bar` | `:search-mode` (default false), `:show-close-button` (default true) | `:on-search-mode` -- the new boolean | exactly one child (the entry); the sliding strip for keyboard-driven search |

Common props, on every widget:

| prop | value | default when absent |
| --- | --- | --- |
| `:margin` | pixels, applied to all four sides | `0` |
| `:sensitive` | truthy = clickable | enabled |
| `:tooltip` | string | none |
| `:hexpand` `:vexpand` | truthy = take spare space | `false` |
| `:halign` `:valign` | `:fill` `:start` `:end` `:center` `:baseline` | `:fill` |
| `:width` `:height` | a size *request*, i.e. a minimum. Enough to build a bar chart out of boxes | `-1` (natural) |
| `:margin-start` `:margin-end` `:margin-top` `:margin-bottom` | individual margins, which win over `:margin`. How you place a widget at a measured pixel offset inside an `:overlay` | `0` |
| `:focusable` | `false` keeps a widget out of the Tab chain, so it cannot steal a keystroke | unset means no call: the widget's own GTK default stands (a button is focusable; a label, a box, or the `GtkEntry` shell around its text is not), and removing it goes back to that default |
| `:class` | a CSS class name, or a collection of them | none |
| `:visible` | `false` hides it. The widget stays alive, so its state survives | `true` |
| `:overflow` | `:visible` `:hidden` -- `:hidden` is what lets `border-radius` clip what is inside, which CSS alone cannot do: a rounded cover picture shows square corners without it | `:visible` |
| `:direction` | `:ltr` / `:rtl` text direction, or `:none` to follow the default | unset means **no call**, so GTK's locale-derived direction stands; removing it goes back to `:none` |
| `:ref` | a name other widgets can find this widget by -- see [gtkiccup.refs](api.md#gtkiccuprefs) | none |

`:markup` is Pango markup and wins over `:label`. Whatever builds it **must
escape first** -- a bare `&` or `<` breaks the label. `deckmd/escape` shows the
shape.

A `GtkBox` child takes its **natural** size unless you set `:hexpand`/`:vexpand`.
A scrolled window's natural height is tiny, so a `:scrolled` (or `gtkiccup.adw`'s
`:scroll`) inside a box without `:vexpand true` collapses to a sliver -- nothing
errors, it just looks broken.

A size request is a minimum, not a size: `:width`/`:height` set a floor. For an
image of a fixed size use `:icon` with `:size` (a real pixel size); a
`:picture` holding a 512px texture asks for 512px and gets it.

Two traps with SVG files. `GdkTexture` rasterises an SVG at its intrinsic
`width`/`height`, not at the size you draw it, so a 128px raster scaled down to
a 38pt logo looks soft: set the intrinsic size large and keep the `viewBox`
small. And keep `<svg>` near the top of the file: GdkPixbuf sniffs the first
bytes to choose a loader, so a long header comment before the element gets the
whole file rejected as "Unrecognized image file format".

A `:homogeneous` box gives every child the same size. Like `:spacing` it is set
at construction -- the renderer applies props of a freshly built widget once,
so a build-time prop also holds on a page that never re-renders.

`GtkScrolledWindow` is supposed to move on the mouse wheel, and on some setups
it does not: the page scrolls with Page Down but the wheel does nothing, because
the window's own scroll controller never fires. Set `:wheel-scroll` and
gtkiccup drives the adjustment from its own capture-phase controller, which sees
the wheel over the whole content -- including over any nested strip -- and
reports *handled* only when it actually moved, so it never swallows a scroll
the rest of the UI could have used.

A label's shape comes from the props that decide how much of a string fits:
`:ellipsize` truncates (card titles use `:middle` -- the middle of a title is
the part you can afford to lose), `:lines` caps the height of wrapped text, and
`:width-chars` *asks for* a width while `:max-width-chars` *caps* one.
`:selectable` makes it copyable.

With `:wrap true`, `:wrap-mode` picks where a line breaks: `:word` (the
default), `:char`, `:word-char`, or `:none` (Pango 1.56 and later).
`:natural-wrap` changes only the size the label *asks for*, never the wrapping:
`:inherit` (GTK's default) follows `:wrap-mode`, `:none` asks for the whole
string on one line, `:word` asks for a width wrapped at word boundaries.
Removing it goes back to `:inherit`.

A `:text-view` is the other way to show wrapped text. It is a `GtkTextView`
that, by default, cannot be edited and shows no caret; `:editable true` turns
it into the multi-line editor, and `:on-change` then delivers the whole text.
Its natural width is small, so in
a pane whose width is negotiated -- a split view's sidebar -- a long line
makes the row taller, not the pane wider. gtkiccup sets `vexpand` false on
every text view it builds, so a list of them never shares out spare height;
`:vexpand true` still opts back in. (A plain `GtkTextView` does not expand on
GTK 4.22 either: measured in a box, its `vexpand` and computed expand are both
false.) `:wrap-mode` takes the same keywords as on a label, but GTK numbers
the modes differently for the two widgets, so they have separate tables in
`gtkiccup.ffi` (`wrap-mode`, `tv-wrap-mode`).

Handler arguments: `:on-click` gets none, `:on-change` and `:on-activate` get
the entry's current text (a `:text-view`'s `:on-change`, its whole text), `:on-toggle` gets the new boolean, and
`:on-change-value` gets the new value of a `:scale` -- returning nothing from
it means *not handled*, so GTK moves the knob itself and the state catches up
on the next render. A drag is never fought by the app, and the value is written
back only when it really differs.
`:on-toggle` is the press signal for all three pressables (`:check`, `:toggle`,
`:switch`): the handler binds to `toggled` on a `:check` or `:toggle` and to
the `active` notify on a `:switch` (which has no `toggled`), and reads the
matching getter. `:on-value-changed` likewise serves all three value
holders: a `:scrollbar` listens on its adjustment, a `:scale-button` on
itself, a `:spin-button` on itself -- and reports the integer when its digits
are zero, so the common case behaves like an integer control.
`:on-search-changed` gets the live text of a `:search-entry` once typing
pauses, and `:on-editing` the new editing mode of an `:editable-label` as a
boolean.
`:on-selected` likewise serves three selection surfaces: a `:list-box` (row
index), a `:flow-box` (one index, or a vector in `:multiple` mode) and a
`:dropdown` (item index, nil when nothing is selected). `:on-rgba` and
`:on-font-desc` hand the dialog buttons' new values over as plain Clojure
values -- a vector of four doubles, the pango font string; `:on-emoji-picked`
the picked emoji string; `:on-search-mode` the `:search-bar`'s open/closed
boolean. `:on-close` gets no arguments: it fires when the about dialog's X
is pressed, and the tag hides the dialog and reports the event handled, so
the same dialog can be opened again.

One trap belongs to the tag rather than to the handler: `gtk_scale_new_with_range`
asserts that the step is not zero and hands back NULL if it is, so a `:step 0` is
coerced to 1.0 at construction. Dropping the prop later is not the same thing --
`:apply` writes whatever is in the props, so removing `:step` sets the keyboard
increments to zero, which is GTK's own "no stepping" rather than the 1.0 the
scale started with.

## Keyboard input

`:on-key` works on any widget, but always listens at the **toplevel**, in the
**capture** phase.

Both details are load-bearing. A controller on a widget that never takes focus
would never fire; and in the default *bubble* phase the focused widget sees the
key first -- so a focused button swallows the space bar and activates itself,
which in a typing test silently restarts the run. Buttons that sit next to a
keyboard-driven surface are also worth marking `:focusable false`. The handler gets
a map, and returning truthy stops the key going any further:

```clojure
[:bin {:on-key (fn [{:keys [key ctrl? shift?]}]
                 (case key
                   "Right" (do (next-slide!) true)
                   "Escape" (do (ui/close!) true)
                   nil))}
 ...]
```

The key is a **name**, from `gdk_keyval_name`: `"Right"`, `"space"`, `"Escape"`,
`"Page_Down"`, `"F5"`, `"a"`. No table to maintain. `:char` carries the typed
character for keys that produce one, and is `nil` otherwise.

That `nil` matters: Escape, Tab and BackSpace map to unicode **27, 9 and 8** --
real control characters, not zero. A `(pos? uni)` test would type an Escape into
your document, so `gtkiccup.ffi/keyval-char` requires `>= 32` (and not 127,
which is Delete).

Keys are not an ordinary signal: they arrive through a `GtkEventController`,
with a different callback signature and a return value. That is why entries in
`gtkiccup.core/signals` may carry `:argtypes`, `:rettype`, `:controller`,
`:attach` and `:phase` -- see [Extension points](internals.md#extension-points).

## Page transitions

`:stack` animates a page switch with `:transition-type`, the `:view-stack` from
`gtkiccup.adw` with `:enable-transitions true` (a crossfade). On both,
`:on-transition-running` gets `true` when the animation starts and `false` when
it ends:

```clojure
[:stack {:visible-child page :transition-type :crossfade :transition-duration 150
         :on-transition-running (fn [running?] (when-not running? (drop-old-page!)))}
 ...]
```

The end is when the page that was left is no longer drawn, so that is the time
to drop its content. A stack animates only while it is on screen: a switch
before that may report nothing. A `:view-stack` with the crossfade off reports
both, one right after the other (`test/transition_test.clj`).

## Menus

A menu is a `:popover` inside a `:menu-button`:

```clojure
[:menu-button {:ref "more" :icon "view-more-symbolic" :tooltip "More"}
 [:popover {:close-on-click true}
  [:vbox {}
   [:button {:has-frame false :on-click [:album/open]} "Go to album"]
   [:button {:has-frame false :on-click [:artist/open]} "Go to artist"]]]]
```

GTK closes a popover on Escape and on a click outside it, but not on a click
inside. `:close-on-click true` adds that: any `:on-click` in the popover closes
it, by mouse or keyboard. The handler runs first, and the popover closes even
when the handler throws. A click on something with no `:on-click` leaves it
open. Leave the prop off for a popover that holds controls -- a volume slider,
a form.

To close one from code, use `(ui/popdown! "more")`, with the `:ref` of the
button or of the popover.

A popover takes **one** child. Put rows in a `:vbox`: a second child would
replace the first.

A popover that is a child is built together with its button, open or not. In a
list where every row has a menu, that can be more than half of the widgets.
There, give the popover as the `:popover` prop: the same hiccup, built when the
button is first pressed.

```clojure
[:menu-button {:icon "view-more-symbolic" :tooltip "More"
               :popover [:popover {:close-on-click true}
                         [:vbox {} ...]]}]
```

It is kept after that, so only the first press builds. A change to the prop
shows at once while the popover is open, and at the next press while it is
closed. Handlers, aliases, `:ref`s and hooks work in it as anywhere else, but
they exist only after the first press: until then a `:ref` in it is unknown,
and a mistake in its hiccup is not reported. An alias or a component fn
(`:popover [:app/row-menu {:i 3}]`) also keeps its body from running until the
press. Use the prop or a child, not both (`test/lazy_popover_test.clj`).

## Mouse buttons

`:on-click` is a button's own signal: a left click, or Enter. For any other
mouse button, on any widget, there is `:on-mouse-press`:

```clojure
[:vbox {:on-mouse-press (fn [{:keys [button n-press x y]}]
                          (when (= 3 button) (select-row!)))}
 ...]
```

`:button` is GTK's number: 1 left, 2 middle, 3 right, 8 back, 9 forward.
`:n-press` is 2 for the second press of a double click, and `:x` `:y` are in
the widget's own coordinates.

It listens on the widget it is on, and goes when that widget goes, unlike
`:on-key`. A press reaches the innermost widget first and then every one around
it, and a handler cannot stop it. That includes a **left press on a button**:
GTK gives a button its click only at the release, so a row that acts on
`:button 1` also hears presses on the buttons inside it. Use `:on-click` for a
plain left click.

A **text entry keeps every press** for itself, so nothing around it hears one.
For a button that must work everywhere, such as Back, put
`:on-mouse-press-capture` on the root. It gets the same map, but the outermost
widget comes first, before the widget under the pointer:

```clojure
[:vbox {:on-mouse-press-capture (fn [{:keys [button]}]
                                  (when (= 8 button) (go-back!)))}
 ...]
```

It does not take the press away: the widget under the pointer still gets it.

## Clipboard and links

Two calls for a handler, both on the GTK thread:

```clojure
[:button {:on-click #(ui/copy-text! "WXYZ-1234")} "Copy code"]
[:button {:on-click #(ui/open-uri! "https://gtk.org")} "Open website"]
```

`copy-text!` shows nothing by itself, so tell the user it worked, for example
with a toast (`examples/monitor.clj`). `open-uri!` needs the scheme, returns at
once, and does not report a uri that nothing can open. For a plain link in the
page there is the `:link` tag.

## Text children

Strings and numbers in the body fold into the widget's text prop, so these are
the same thing:

```clojure
[:label "Count: " @n]
[:label {:label (str "Count: " @n)}]
```

The target prop is `:label` for `:label`, `:button`, `:check`, `:toggle`,
`:link` and `:menu-button`; `:value` for `:entry`, `:password-entry`,
`:search-entry` and `:editable-label`; `:text` for `:text-view` and
`:inscription`; `:icon` for `:icon` and `:icon-button`; `:title` for
`:window-title`, `:row`, `:status-page` and `:banner`; `:file` for
`:picture`. It is declared per widget as `:text-prop`, and it
behaves like any other prop -- diffed, patched, reactive.

Four things are refused, each saying what to do instead: text on a container
(`[:vbox {} "oops"]`), a prop and text children at once (`[:label {:label "a"}
"b"]`), widget children under a leaf (`[:label "hi" [:button "no"]]`), and a
child that is neither a vector, string, number, seq nor nil.
`test/text_children_test.clj` covers all of it.

Adding a widget is one entry in `gtkiccup.core/widgets`. `:text-prop` is what makes
text children work, so do not leave it out:

```clojure
(ui/register-widget! :label
  {:text-prop :label                                   ; [:label "hi"] fills this
   :ctor  (fn [p] (g/label-new (str (:label p ""))))
   :apply (fn [w p changed]
            (when (contains? changed :label)
              (g/label-set-text w (str (:label p "")))))})
```

A container adds `:append` and `:remove`, each `(fn [parent child-ptr
child-props])`. The child's props are passed so a container can honour a
`:slot` -- see [gtkiccup.adw](#libadwaita).


## Keyed children

A `:key` makes a child an identity rather than a position. Reorder a keyed list
and the widgets move; without keys they stay put and are relabelled.

```clojure
[:vbox {}
 (for [p procs]
   [:label {:key (:pid p)} (:name p)])]
```

The props map is yours: `:pid` is not a gtkiccup prop, just a key your own data
carries. The renderer only reads `:key`, and uses it to keep the right widget
when the list's order changes.

Keys must be unique among siblings. `:key` is shorthand for Replicant's
`:replicant/key`.

## Lifecycle hooks

Replicant's hooks work on any widget: `:replicant/on-mount`,
`:replicant/on-update`, `:replicant/on-unmount` and `:replicant/on-render`.
The `:replicant/` prefix is part of the name -- a bare `:on-mount` is not a hook
at all, it is an unknown prop that is silently dropped, so the handler never
runs and nothing says so. (Like `:replicant/key` for `:key`, except that `:key`
is translated for you.) They run after GTK is in sync, so the widget is
already in its parent. `ui/widget` gets the widget out of the event:

```clojure
[:label {:replicant/on-mount (fn [e] (remember-label! (ui/widget e)))} "hi"]
```

In parent, but not yet laid out: GTK sizes widgets later, in its own frame, so
a hook on the first render reads a width and height of zero. To measure laid-out
widgets -- text geometry, say -- use `run`'s `:on-layout`, which runs after each
painted frame.

## Components as aliases

A plain `defn` component re-runs its body on every render, even when nothing it
shows has changed -- a 200-row list rebuilds 200 subtrees once a second while a
track plays. To opt out, register the component once as a **late-bound alias**: a
namespaced keyword plus an expansion fn. The page then emits it as *data*, and
Replicant expands it lazily inside `reconcile` -- only when the node (its attrs
or its children) differs.

```clojure
(ns myapp
  (:require [gtkiccup.core :as ui]
            [gtkiccup.alias :as ga]))

;; Register the expansion once, at load. `attrs` is plain data and is BOTH the
;; cache key and the body's whole input; `children` is any emitted children.
(ga/register-alias! :app/row
  (fn [{:keys [i label on-click]} _children]
    [:button {:class "row" :on-click on-click} (str i ". " label)]))

;; The page emits DATA nodes, not a call. A row whose attrs are unchanged (`=`)
;; does not re-run the body -- and `on-click` is DATA (a vector), so the row
;; stays =-stable rather than re-keying on a fresh closure every render.
(defn view []
  (let [items (:items @state)]
    [:vbox
     (for [[i item] (map-indexed vector items)]
       [:app/row {:i i :label (:name item)
                  :on-click [:item/select (:id item)]}])]))

;; Data handlers and data hooks land in one dispatch fn, set once.
(ui/set-dispatch!
  (fn [_event [action id]]
    (case action :item/select (select! id))))
```

Three rules make the cache behave:

- **The attrs map is the cache key and the body's entire input.** It must be
  `=`-comparable data -- no fresh closures (use data handlers, [below](#handlers-as-data)).
  A value the body reads from live state goes stale, so the *page* (which does
  run every render) reads state and passes it in as attrs.
- **Near-static config** (theme, country, client id) rides `:alias-data` on
  `run`, merged into every expansion as `:replicant/alias-data`. It is not for
  live state: `run` reads it once, and it is not part of the cache key, so an
  alias that has expanded keeps the value it saw.
- **A body may throw safely** -- Replicant catches it and calls
  `:on-alias-exception` (gtkiccup logs it, puts an empty `:label` with the class
  `alias-error` in the alias's place, and renders the rest of the frame) rather
  than corrupting the tree. `(ga/alias-stats)` exposes per-alias cold-expansion
  counters, so a cache that never fires is observable, not silent.

The body's result runs through the normal `normalize` + `->replicant` pipeline at
expansion time, so signals, value boxing, data handlers and lifecycle hooks all
still apply -- a hook inside an alias body fires exactly once, on mount. See
[internals](internals.md#rendering) for the data-flow contract and
`test/alias_test.clj` for the behaviour. This replaces the hand-written
`gtkiccup.hiccup/memoized`, removed in goal 11.

Working, test-covered references to copy live in `examples/`: `todo.clj`
(`:todo/row` -- the shape above at its smallest), `monitor.clj` (`:monitor/metric`,
`:monitor/process`), `weather.clj` (`:weather/hour`, `:weather/day`,
`:weather/detail`), and `deck.clj` (`:deck/slide`, `:deck/bullet`). The deck is the
clearest case for the cache: its chrome clock re-renders the page once a second while
the slide maps stay `=`-equal, so a tick re-expands nothing. For the full
"deref once at the page, pass narrow sub-states down, bodies pure over their attrs"
contract -- including the near-static-config exception -- see
[Working with a page](state.md).

## Handlers as data

A handler can be a fn, or data that is sent to one dispatch fn:

```clojure
(ui/set-dispatch!
 (fn [{:gtkiccup/keys [event args]} [action & params]]
   (case action
     :counter/inc (swap! n + (first params)))))

[:button {:on-click [:counter/inc 1]} "+1"]
```

Data compares equal across renders and can be logged, tested and replayed. A
data handler with no dispatch fn set is refused when the view renders.

The canonical form is the positional `[action & args]` vector -- `[:todo/toggle 3]`,
`[:monitor/copy-pid name pid]`, `[:weather/units]`, `[:deck/key]` -- each routed by a
single `ui/set-dispatch!` fn in the matching `examples/` app. The value a signal
*produces* (an `:on-change`'s text, an `:on-toggle`'s bool, an `:on-key`'s event map) arrives in
`:gtkiccup/args`, since GTK has no JS event object to interpolate placeholders from. A
handler that must return a value still can: the deck's `:on-key` dispatch returns truthy
only when it consumed the key, so unknown keys fall through to GTK.

## Classes in the tag

`[:label.title.dim "x"]` is a `:label` with the classes `title` and `dim`,
alongside or instead of `:class`.

## libadwaita

`(require '[gtkiccup.adw :as adw])` calls `adw_init` and registers these tags. Pass
`:window adw/window` to `ui/run`.

For a real application window, pass `(adw/application-window "cz.brdloush.MyApp")`
instead: an `AdwApplicationWindow` under an `AdwApplication`. The app is
registered and activated -- startup is emitted, which is what windows need
before they can be added -- but never `g_application_run`: gtkiccup keeps
pumping its own loop, so `later!`, `wake!` and the REPL story are unchanged.
The app registers **non-unique**, so a stuck instance cannot claim the D-Bus
name and hand the next launch's window to a zombie; `app-id` may be nil for a
local app that only parents windows. The app id is a different identity from
`run`'s `:app-id` -- see [Desktop integration](desktop-integration.md).

| tag | own props | slots for children |
| --- | --- | --- |
| `:toolbar-view` | -- | `:top`, `:bottom`, else content |
| `:header-bar` | -- | `:start`, `:end`, else the title widget |
| `:window-title` | `:title` `:subtitle` | -- |
| `:page` | -- | groups |
| `:group` | `:title` `:description` | rows |
| `:row` | `:title` `:subtitle` | `:prefix`, else `:suffix` |
| `:status-page` | `:title` `:description` `:icon` | one child. All three land at construction, which is worth saying: the ctor used to apply only `:title`, so an empty state that asked for a description or an icon showed neither until something *changed* them (`test/adw_test.clj` step 6). Leaving `:icon` unset makes no call, and shows no icon: AdwStatusPage has no default one |
| `:toast-overlay` | -- | one child |
| `:bin` `:clamp` | `:clamp` takes `:max` (default **600**, where core's `:clamp` leaves it unset at -1 -- so swapping the tag changes the default too). Both **replace** the plain-GTK4 tags of the same name with AdwBin and AdwClamp | one child |
| `:scroll` | `:h` `:v` scrollbar policy: `:automatic` `:never` `:always` `:external`, both defaulting to `:automatic` | one child |
| `:banner` | `:title` `:revealed` (default `true` -- it is shown until you hide it) | -- |
| `:spinner` | -- | -- |
| `:carousel` | `:page` (an index -- changing it **animates**; the starting page is shown from the first frame with a size), `:animate` (default `true`), `:drag` and `:wheel` (both `false`: dragging is not free) | pages |
| `:revealer` | `:revealed` (default `true`), `:duration` (default 250 ms) | one child |
| `:level` | `:value` `:min` `:max` (defaults 0 / 0 / 1, centred vertically) | -- |
| `:picture` | `:file` (`:texture` / `:paintable` are synonyms), `:content-fit` (`:fill` `:contain` `:cover` `:scale-down`, default `:contain`; `:cover` fills a card without letterboxing), `:can-shrink` (default `true`) | -- |
| `:icon-button` | `:icon` | -- |
| `:adw-window` | -- | one child |
| `:overlay-split-view` | `:show-sidebar` (default `true`), `:sidebar-width-fraction` (default 0.4), `:min-sidebar-width` / `:max-sidebar-width` (defaults 320/420, where libadwaita's own are 180/280; in the split view's width unit, which is sp by default. The C setters take doubles, and gtkiccup converts) | `:slot :sidebar` for the pane that floats over, everything else is the content |
| `:view-stack` | `:visible-child-name` (by name; an unknown name is skipped until that page exists), `:h-homogeneous` (default `true`), `:v-homogeneous` (default `false`), `:enable-transitions` (crossfade between pages, default `false`) and `:transition-duration` (ms, default 200), both libadwaita 1.7 | pages are children with a `:name`; `:title` / `:icon` show on a switcher. `:on-switch` fires with the visible page's name -- including once when the first page is picked at build, which is not a switch, so a handler that counts user switches has to notice that first call (`test/view_stack_test.clj` step 5). `:on-transition-running` as on [`:stack`](#page-transitions) |
| `:view-switcher` | `:stack` -- a `:ref` name or a kept pointer --, `:policy` `:wide` (the pill bar, the default) / `:narrow` (the icon row) | -- |

A slot is a plain `:slot` prop on the **child**, which the parent's `:append`
reads:

```clojure
[:row {:title "firefox" :subtitle "412 MB"}
 [:icon  {:slot :prefix :icon "application-x-executable-symbolic"}]
 [:level {:slot :suffix :value 0.42}]]
```

Pages and their switcher pair through a `:ref` name, because a hiccup tree has
no other way to point one node at another:

```clojure
[:view-stack {:ref "pages" :visible-child-name "player"}
 [:bin {:name "player" :title "Player" :icon "media-playback-start-symbolic"} ...]
 [:bin {:name "queue"  :title "Queue"  :icon "view-list-symbolic"}          ...]]

[:view-switcher {:stack "pages" :policy :wide}]
```

The stack may be built after the switcher -- construction order follows the
tree -- so the ref is resolved again in `:after-children`, once the container's
children are all in. See [gtkiccup.refs](api.md#gtkiccuprefs).

`(adw/toast! overlay "message")` posts a toast. libadwaita's own style classes
work through `:class` with no CSS of your own -- `"flat"`, `"dim-label"`,
`"title-1"`, `"pill"`, `"card"`, `"success"`.
