# Gallery port -- Phase 1 survey

Reference material (read-only, stale by design): PR #1
(https://github.com/brdloush/gtkiccup/pull/1); `gh pr diff 1` fetches it. The
PR is from the old state/renderer model: use it only to see which
props/signals/FFI calls a tag needs. Current contracts
(`docs/internals.md`, the `:ctor` first-frame rule, boxed props, record-only
IRender ops) always win.

Measured at survey time, before the port (from the code, not a doc): core 18
tags, adw 22 specs, 38
total after loading `gtkiccup.adw` (adw replaces core's `:bin`/`:clamp`,
adds 20). The tag table below is the agreed list.

## Tag table

| tag | target | GTK class | overlap / note | batch |
| --- | --- | --- | --- | --- |
| `:box` | core | GtkBox | alongside `:hbox`/`:vbox`; takes `:orientation` | containers/grid |
| `:frame` | core | GtkFrame | `:label`; one child | containers/grid |
| `:grid` | core | GtkGrid | child attrs `:column :row :width :height` | containers/grid |
| `:fixed` | core | GtkFixed | child attrs `:x :y` | containers/grid |
| `:paned` | core | GtkPaned | `:orientation` `:position`; two children | containers/grid |
| `:expander` | core | GtkExpander | `:label` `:expanded`, `:on-toggle` | containers/grid |
| `:viewport` | core | GtkViewport | one child; usually under `:scrolled` | containers/grid |
| `:scrollbar` | core | GtkScrollbar | needs an adjustment -- decide attrs shape (see Decisions) | containers/grid |
| `:list-box` | core | GtkListBox | `:selection-mode`, `:on-row-activated` | lists |
| `:list-box-row` | core | GtkListBoxRow | `:activatable` `:selectable` `:index` | lists |
| `:flow-box` | core | GtkFlowBox | `:max-children-per-line`, `:selection-mode` | lists |
| `:flow-box-child` | core | GtkFlowBoxChild | child element of `:flow-box` | lists |
| `:stack` | core | GtkStack | `:visible-child` (name), `:on-switch` | stack/notebook |
| `:stack-page` | core | GtkStackPage | child element: `:name` `:title` `:icon` | stack/notebook |
| `:stack-switcher` | core | GtkStackSwitcher | `:stack` reference (needs `refs` story -- see Decisions) | stack/notebook |
| `:stack-sidebar` | core | GtkStackSidebar | same `:stack` reference question | stack/notebook |
| `:notebook` | core | GtkNotebook | `:tab-pos` `:page` (index), `:on-switch-page` | stack/notebook |
| `:notebook-page` | core | GtkNotebookPage | child element: `:tab-label` | stack/notebook |
| `:toggle` | core | GtkToggleButton | `:active`, `:on-toggle`; distinct from `:check` | buttons/toggles |
| `:switch` | core | GtkSwitch | `:active`, `:on-toggle` | buttons/toggles |
| `:scale-button` | core | GtkScaleButton | PR used the volume-button subclass -- confirm | buttons/toggles |
| `:action-bar` | core | GtkActionBar | start/center/end child placement | buttons/toggles |
| `:window-controls` | core | GtkWindowControls | `:side` | buttons/toggles |
| `:window-handle` | core | GtkWindowHandle | one child | buttons/toggles |
| `:password-entry` | core | GtkPasswordEntry | `:on-activate`, visibility icon | entries |
| `:search-entry` | core | GtkSearchEntry | `:on-activate`, `:placeholder` | entries |
| `:editable-label` | core | GtkEditableLabel | `:editing`, `:on-editing` | entries |
| `:inscription` | core | GtkInscription | `:text` `:min-lines` `:xalign` | entries |
| `:spin-button` | core | GtkSpinButton | `:min` `:max` `:step` `:value` `:digits`, `:on-value-changed` -- added during batch 5 (the signed-off list carries it; the table row was an oversight, the prop set follows the PR) | entries |
| `:dropdown` | core | GtkDropDown | `:strings` or `:model`, `:selected`, `:on-selected` | pickers/dialogs |
| `:color-dialog-button` | core | GtkColorDialogButton | `:rgba` prop question (see Decisions) | pickers/dialogs |
| `:font-dialog-button` | core | GtkFontDialogButton | `:font` string | pickers/dialogs |
| `:emoji-chooser` | core | GtkEmojiChooser | popup-ish; `:on-emoji-picked` | pickers/dialogs |
| `:about-dialog` | core | GtkAboutDialog | not embeddable -- present()/show window; see Decisions | pickers/dialogs |
| `:search-bar` | core | GtkSearchBar | `:search-mode`, key capture | pickers/dialogs |
| `:progress-bar` | core | GtkProgressBar | `:fraction` `:text` `:show-text` | status |
| `:link` | core | GtkLinkButton | `:uri` `:visited` | status |
| `:header-bar` | adw | AdwHeaderBar | already registered by `gtkiccup.adw` -- reuse, exercise in gallery | adw/existing |
| `:level` | adw | (adw.clj `:level`) | already registered -- reuse | adw/existing |
| `:picture` | adw | (adw.clj `:picture`) | already registered with `:content-fit` | adw/existing |
| `:revealer` | adw | (adw.clj `:revealer`) | already registered | adw/existing |
| `:spinner` | adw | (adw.clj `:spinner`) | already registered; `:spinning` | adw/existing |

## Batches

Each batch = FFI bindings (`load-gtk-library` line for any lib not loaded at
the top of `ffi.clj`) + specs in `widgets.clj` (`:ctor` applies every prop
`:apply` sees) + signals via the `signals` table / `register-signal!` +
gallery section + numbered test steps, verified live through the REPL in the
cage, then one commit. Order = table order; each batch is independently
shippable, so the owner can stop the port after any batch.

1. containers/grid (8 tags)
2. lists (4)
3. stack/notebook (6)
4. buttons/toggles/chrome (6)
5. entries (5 -- :spin-button joined here; the tag table row for it was an
   oversight at sign-off time, fixed during this batch)
6. pickers/dialogs (6)
7. status (2)
8. gallery assembly + `gallery` task + tests/docs pass (exercises all of the
   above incl. the five adw tags)

## Decisions

Proposed; each needs the owner's sign-off (or a counter-proposal):

1. **adw overlaps stay adw.** `:header-bar :level :picture :revealer :spinner`
   are already registered by `gtkiccup.adw` and stay there; the gallery
   `require`s adw (like `monitor` does) and exercises them. No core duplicates
   of GtkHeaderBar/GtkLevelBar etc. are added.
2. **`:box` is added** as the orientation-taking GtkBox (the GTK-faithful
   name); `:hbox`/`:vbox` remain the ergonomic ones.
3. **`:toggle` maps to GtkToggleButton** (push-button that stays down), not to
   a check-button alias; `:check` stays GtkCheckButton.
4. **`:scrollbar`** takes an `:adjustment` only inside `:scrolled` (where the
   renderer already manages scroll policy); a standalone `:scrollbar` without
   a value source is documented as build-only in `limitations.md` unless the
   PR proves a clean attrs story.
5. **`:stack-switcher`/`:stack-sidebar` reference a `:stack`** -- proposed:
   accept the stack's `:ref` name (`:stack :my-stack`), resolved through
   `gtkiccup.refs/resolve` exactly as `:view-switcher` binds its stack today;
   if that turns out to need a renderer change, stop and discuss (out of
   scope guard).
6. **`:about-dialog` is a presented window, not an embedded widget.** Proposed:
   support it as a tag that builds the widget, with the gallery opening it via
   a button through `gtk_window_present`; test builds it and asserts props on
   the GTK thread without presenting.
7. **Pre-existing WIP** (`:calendar` in `ffi.clj`/`widgets.clj`, the `todo`
   date-picker, `docs/state.md` citations): owner to commit or stash before
   batch 1, so batch commits contain only port work. The port does not touch
   these files' calendar content.

## Outcome

The port is done. The survey above is the record as it was signed off; where
the code went another way:

- Batches 1-6 and the gallery landed in order, but the two status tags
  (`:progress-bar` `:link`) joined batch 4, so there was no batch 7. The
  gallery was later rebuilt into fourteen sections, one namespace each under
  `examples/gallery/sections/`.
- `:grid` cells are `:column` `:row` `:column-span` `:row-span`; `:width` and
  `:height` stay the common size request.
- `:stack-page` and `:notebook-page` are `GtkBox` content holders. GTK makes
  the `GtkStackPage` itself, and the stack and notebook read `:name` `:title`
  `:icon` and `:tab-label` off the child at append.
- `:scale-button` is a plain `GtkScaleButton`, not the volume-button subclass.
- `:scrollbar` (Decision 4) stands alone: `:orientation` `:min` `:max`
  `:value` and `:on-value-changed`, on the adjustment GTK makes for it. It
  takes no `:adjustment`, and `limitations.md` has no build-only entry for it.
- `:about-dialog` (Decision 6) builds a placeholder `GtkBox` and keeps the real
  dialog beside it; `:open true` presents it, which is how the gallery's button
  opens it.
- The `:calendar` WIP (Decision 7) never landed: there is no `:calendar` tag.

[widgets.md](widgets.md) has the props as they are now.
