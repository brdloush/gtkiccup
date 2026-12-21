(ns gtkiccup.list-view
  "The :list-view tag: a virtualized list. It builds widgets only for the rows
   around the screen (about 30) and reuses them while it scrolls, so a list of
   thousands opens about as fast as a list of thirty. It is a GtkGridView of
   one column: GtkListView keeps 200 rows alive, which in hiccup costs too
   much.

     [:scrolled {}
      [:list-view {:items tracks :row :my/track-row}]]

   `:items` is a vector of plain data, one entry per row. `:row` says how an
   item becomes hiccup: a tag or alias keyword (`[row item]`, so an alias gets
   the item as its attrs) or a fn of the item. Keep `:row` stable -- a keyword
   or a top-level fn: a new value rebuilds every visible row.

   Each row is a small root of its own, rendered by the same reconcile as the
   window. When GTK reuses a row widget for another item, that item's hiccup
   is reconciled into the row's existing widgets, so only what differs
   changes -- usually a few labels. Event handlers, aliases and :ref work in a
   row as anywhere else.

   The model is a GtkStringList of empty strings, one per item: GTK only needs
   the count, and a row finds its item by position. When :items changes but
   keeps its count, the rows on screen whose item changed render again in
   place (same widgets: focus and hover stay). Items added at the end are
   appended to the model; any other change replaces the model's range, and
   GTK rebinds the rows it shows.

   The theme styles the grid's cells (`gridview > child`: padding, hover,
   selection); a list that should look like plain rows resets that in CSS.
   Focus that enters the list before GTK has laid it out leaves GTK 4.22
   unable to scroll it: do not make the list the first focusable widget of a
   window that opens with it.

   A row is not selectable, activatable or focusable as a whole: put buttons
   in it. The list must be the direct child of a :scrolled."
  (:require [babashka.ffi :as ffi]
            [gtkiccup.ffi :as g]
            [gtkiccup.hiccup :as h]
            [gtkiccup.renderer :as r]
            [gtkiccup.widgets :as w]))

(defn- connect-fn!
  "Connects `signal` on `target` to (f & args). The C callback gets its own
   arena, closed by w/free-notify when GTK drops the handler -- the same
   lifetime rule as every other gtkiccup signal. An exception is reported,
   never thrown back into C."
  [target signal f argtypes]
  (let [arena (ffi/shared-arena)
        cb    (ffi/callback arena
                            (fn [& args]
                              (try (apply f args)
                                   (catch Throwable t
                                     (w/report! (str ":list-view " signal " failed") t)))
                              nil)
                            argtypes :void)]
    (swap! w/arena->cb assoc cb arena)
    (g/signal-connect-data target signal cb cb @w/free-notify 0)
    nil))

(defn- with-strings
  "Calls (f strv): a NULL-terminated array of n empty strings, freed after;
   NULL when n is 0."
  [n f]
  (if (zero? n)
    (f ffi/null)
    (let [b (g/strv-builder-new)]
      (dotimes [_ n] (g/strv-builder-add b ""))
      (let [arr (g/strv-builder-end b)]
        (g/strv-builder-unref b)
        (try (f arr) (finally (g/strfreev arr)))))))

(defn- splice!
  "Replaces n-remove model entries at pos by n-add new ones; GTK rebinds the
   rows on screen in that range."
  [model pos n-remove n-add]
  (with-strings n-add #(g/string-list-splice model pos n-remove %)))

;; a row's root: one vertical box per row widget, holding the row's hiccup
(def ^:private host-spec
  {:append (fn [host child _props] (g/box-append host child))
   :remove (fn [host child _props] (g/box-remove host child))})

(defn- row-hiccup [row item]
  (if (fn? row) (row item) [row item]))

(defn- setup!
  "A new row widget: its host box becomes the list item's child. The list
   keeps its own reference to the host: by teardown GTK has dropped the item's,
   and the row's widgets must still come out of a live box."
  [st li]
  (let [host (g/object-ref-sink (g/box-new 1 0))]
    ;; a grid cell is at least 1/30 of the view high: in a tall window a
    ;; short row keeps its height and sits at the top of its cell
    (g/widget-set-valign host 1)
    (g/list-item-set-activatable li 0)
    (g/list-item-set-selectable li 0)
    ;; GTK 4.12+; without it the row itself also takes focus, which is harmless
    (try (g/list-item-set-focusable li 0) (catch Throwable _ nil))
    (g/list-item-set-child li host)
    (swap! st assoc-in [:rows (ffi/address li)] {:li li :host host :tree nil})))

(defn- bind!
  "Renders the item at the row's position into the row, diffing against what
   the row showed last."
  [st li]
  (let [k (ffi/address li)]
    ;; gone already: a bind deferred past the row's teardown
    (when-let [{:keys [host tree]} (get-in @st [:rows k])]
      (let [{:keys [items row]} @st
            pos (g/list-item-get-position li)]
        (when (< -1 pos (count items))
          (let [t (r/reconcile host-spec host tree
                               (h/normalize (row-hiccup row (nth items pos)))
                               (:opts @st))]
            (swap! st assoc-in [:rows k :tree] t)))))))

(defn- render-row!
  "Binds now, or -- inside a render (GTK binds while :apply changes the model,
   say) -- at the end of it: one reconcile at a time."
  [st li]
  (if-let [defer h/*defer-hook*]
    (defer #(bind! st li))
    (bind! st li)))

(defn- teardown!
  "Unmounts a row widget GTK is dropping: its widgets are released and its
   :refs dropped, as for any removed subtree; then the host goes."
  [st li]
  (let [k (ffi/address li)]
    (when-let [{:keys [host tree]} (get-in @st [:rows k])]
      (swap! st update :rows dissoc k)
      (try (when tree (r/reconcile host-spec host tree nil (:opts @st)))
           (finally (g/object-unref host))))))

(defn- update-items!
  "New :items or :row. Same count: the rows on screen whose item changed are
   rendered again in place -- the same widgets, so focus and hover stay -- and
   a row bound later reads the new items anyway. Items added at the end are
   appended to the model; anything else replaces the model's whole range,
   and GTK rebinds what it shows."
  [st items row]
  (let [{old :items old-row :row model :model rows :rows} @st
        items (vec items)
        n-old (count old)
        n-new (count items)]
    (swap! st assoc :items items :row row)
    (cond
      (not= old-row row)
      (splice! model 0 n-old n-new)

      (= n-old n-new)
      (doseq [{:keys [li]} (vals rows)
              :let [pos (g/list-item-get-position li)]
              :when (and (< -1 pos n-new) (not= (nth old pos) (nth items pos)))]
        (render-row! st li))

      (and (< n-old n-new) (= old (subvec items 0 n-old)))
      (splice! model n-old 0 (- n-new n-old))

      :else
      (splice! model 0 n-old n-new))))

;; list-view address -> its state atom, for :apply. Dropped on destroy.
(defonce ^:private states (atom {}))

(defn list-state
  "The state behind a live :list-view widget, for tests and a REPL:
   {:items .. :row .. :rows {list-item-address {:li .. :host .. :tree ..}}}."
  [lv]
  (some-> (@states (ffi/address lv)) deref))

(defn- ctor [p]
  (let [items (vec (:items p))
        ;; the app's :alias-data, for the row renders
        st    (atom {:items items :row (:row p) :rows {} :opts r/*render-opts*})
        model (with-strings (count items) g/string-list-new)
        fac   (g/signal-list-item-factory-new)
        args  [:pointer :pointer :pointer]]
    (connect-fn! fac "setup" (fn [_ li _] (setup! st li)) args)
    (connect-fn! fac "bind" (fn [_ li _] (render-row! st li)) args)
    ;; never deferred: the row widget is about to go
    (connect-fn! fac "teardown" (fn [_ li _] (teardown! st li)) args)
    ;; a GtkGridView of one column, not a GtkListView: GtkListView keeps 200
    ;; rows alive around the scroll position (GTK_LIST_VIEW_MAX_LIST_ITEMS),
    ;; so a list of 194 would still build all 194; a grid keeps 30 per column
    ;; plus one above and below. A hiccup row costs about a millisecond to
    ;; build, so the 30 is what makes a long list open fast.
    (let [lv (doto (g/grid-view-new (g/no-selection-new model) fac)
               (g/grid-view-set-max-columns 1))
          k  (ffi/address lv)]
      (swap! st assoc :model model)
      (swap! states assoc k st)
      (connect-fn! lv "destroy" (fn [_ _] (swap! states dissoc k)) [:pointer :pointer])
      lv)))

(w/register-widget!
 :list-view
 {:ctor  ctor
  :apply (fn [lv p changed]
           (when (or (contains? changed :items) (contains? changed :row))
             (when-let [st (@states (ffi/address lv))]
               (update-items! st (:items p) (:row p)))))})
