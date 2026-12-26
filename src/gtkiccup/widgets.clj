(ns gtkiccup.widgets
  "What a tag means in GTK terms: the widget table, the signal table, and the
   props every widget takes. Nothing here knows how a tree is diffed -- that is
   Replicant's job, driven through gtkiccup.renderer.

   Both tables are atoms, so an optional namespace (gtkiccup.adw, say) can add
   tags and events without this one knowing it exists."
  (:require [babashka.ffi :as ffi]
            [gtkiccup.ffi :as g]
            [gtkiccup.refs :as refs]))

(defonce ^{:doc "The running app, for REPL poking:
  {:window ptr :tree node :thread id :stop! f :error e}. nil when no window is
  up. Single window, so a single atom is enough."}
  current
  (atom nil))

;; ---------------------------------------------------------------------------
;; signals
;; ---------------------------------------------------------------------------

(def ^{:doc "Last thing that blew up, so a REPL can look at it."} last-error
  (atom nil))

(defn report!
  "Prints what went wrong without killing the caller. Deduplicated, because
   with dev/auto-refresh! a broken view would otherwise print 10x a second."
  [what ^Throwable t]
  (let [msg (or (ex-message t) (str t))]
    (when (not= msg (:message @last-error))
      (reset! last-error {:what what :message msg :data (ex-data t)})
      (binding [*out* *err*]
        (println (str "\n[gtk] " what ": " msg))
        (when-let [d (ex-data t)] (println "      " (pr-str d)))))
    nil))

(defn- select-list-row!
  "Apply :selected to a GtkListBox. nil, a negative or an out-of-range index
   all mean \"nothing selected\" -- unselect-all then fires row-selected with
   a NULL row, which is how :on-selected delivers nil. The row list is
   authoritative because :after-children runs only once the children are in."
  [w p]
  (let [idx (when-let [i (:selected p)]
              (when (and (int? i) (>= i 0)) i))
        row (when idx (g/list-box-get-row-at-index w idx))]
    (if (and row (not (g/null? row)))
      (g/list-box-select-row w row)
      (g/list-box-unselect-all w))))

(defn- select-flow-children!
  "Apply :selected to a GtkFlowBox: an index or a collection of indices
   (:multiple mode). Clear first -- a stale selection from a previous render
   must not survive. Invalid indices are skipped rather than selected."
  [w p]
  (g/flow-box-unselect-all w)
  (doseq [idx (let [s (:selected p)] (if (coll? s) s [s]))
          :when (and (int? idx) (>= idx 0))
          :let  [c (g/flow-box-get-child-at-index w idx)]
          :when (not (g/null? c))]
    (g/flow-box-select-child w c)))

(defn- flow-selection
  "The selected child indices of a GtkFlowBox, read live: a vector in
   :multiple mode, the first index (or nil) otherwise. Children are counted
   until get-child-at-index returns NULL -- the box has no count getter."
  [w]
  (let [n (loop [i 0]
            (if (g/null? (g/flow-box-get-child-at-index w i)) i (recur (inc i))))]
    (if (= 3 (g/flow-box-get-selection-mode w))
      (loop [i 0 acc []]
        (if (>= i n)
          acc
          (let [c (g/flow-box-get-child-at-index w i)]
            (recur (inc i)
                   (if (and (not (g/null? c))
                            (= 1 (g/flow-box-child-is-selected c)))
                     (conj acc i)
                     acc)))))
      (loop [i 0]
        (if (>= i n)
          nil
          (let [c (g/flow-box-get-child-at-index w i)]
            (if (and (not (g/null? c))
                     (= 1 (g/flow-box-child-is-selected c)))
              i
              (recur (inc i)))))))))

(defn- stack-of-ref
  "What a :stack prop points at -- the name the stack carries via :ref (see
   gtkiccup.refs), or a pointer kept from earlier. nil when the ref is not
   resolved yet: a late sibling is normal, and :after-children tries again.
   Same rule :view-switcher follows in gtkiccup.adw."
  [x]
  (when-let [w (refs/resolve x)]
    (when-not (g/null? w) w)))

;; -- batch 6 helpers (before the signals atom: SCI resolves at load time) ----
(defn- rgba-vec
  "A color-dialog-button's GdkRGBA as a vector of four doubles. get-rgba
   returns a pointer into the button's own struct, valid while the button
   lives -- 16 bytes, read immediately."
  [w]
  (let [p (g/color-dialog-button-get-rgba w)]
    (when-not (g/null? p)
      (mapv double (ffi/read (ffi/reinterpret p 16) [:array :float 4])))))

(defn- set-rgba!
  [w rgba]
  (with-open [a (ffi/confined-arena)]
    (let [seg (ffi/alloc a [:array :float 4])]
      (dotimes [i 4]
        (ffi/write seg :float (float (nth rgba i 0.0)) (* i 4)))
      (g/color-dialog-button-set-rgba w seg))))

(defn- font-string
  "A font-dialog-button's font as the pango description string it carries
   (\"Sans Bold 12\"); to_string copies, so the result is g_free'd here."
  [w]
  (let [d (g/font-dialog-button-get-font-desc w)]
    (when-not (g/null? d)
      (let [s (g/font-desc-to-string d)]
        (try (ffi/ptr->string s)
             (finally (g/free s)))))))

(defn- text-view?
  [w]
  (= "GtkTextView" (g/type-name-from-instance w)))

(defn popover?
  "Any GtkPopover subclass, not just GtkPopover itself: a GtkEmojiChooser is one."
  [w]
  (= 1 (g/type-check-instance-is-a w (g/popover-get-type))))

(defn- set-close-on-click!
  "Marks a popover that closes after a click inside it (:close-on-click). The
   mark is object data on the popover, so :on-click finds it from the clicked
   widget alone. Any non-NULL pointer will do; the popover's own is at hand."
  [pop on?]
  (g/object-set-data pop "gtkiccup-close-on-click" (when on? pop)))

(defn- closing-popover
  "The popover around `w` when it is marked :close-on-click, else nil. Only the
   nearest popover counts: a click in a popover opened from inside another one
   is not a click in the outer one."
  [w]
  (let [pop (g/widget-get-ancestor w (g/popover-get-type))]
    (when-not (or (g/null? pop)
                  (g/null? (g/object-get-data pop "gtkiccup-close-on-click")))
      pop)))

(defn popdown!
  "See gtkiccup.core/popdown!."
  [x]
  (when-let [w (refs/resolve x)]
    (cond
      (g/null? w)  nil
      (popover? w) (g/popover-popdown w)
      (= "GtkMenuButton" (g/type-name-from-instance w)) (g/menu-button-popdown w)))
  nil)

(defn text-view-text
  "The whole text of a :text-view. It lives in the view's GtkTextBuffer, and
   reading it takes a start and an end GtkTextIter: 80-byte stack structs on
   64-bit, so 128 bytes each leaves room. get_text copies; we g_free it."
  [w]
  (let [buf (g/text-view-get-buffer w)]
    (with-open [a (ffi/confined-arena)]
      (let [start (ffi/alloc a [:array :byte 128])
            end   (ffi/alloc a [:array :byte 128])]
        (g/text-buffer-get-start-iter buf start)
        (g/text-buffer-get-end-iter buf end)
        (let [p (g/text-buffer-get-text buf start end 0)]
          (try (ffi/ptr->string p)
               (finally (g/free p))))))))

(defn- set-font!
  [w font]
  (let [d (g/font-desc-from-string (str font))]
    (try (g/font-dialog-button-set-font-desc w d)
         (finally (g/font-desc-free d)))))

(defn- set-drop-down-strings!
  "Give a GtkDropDown a fresh GtkStringList of strings. The list is a plain
   GObject (not floating), so the ref new returns is ours: set-model took its
   own and we unref immediately. Re-setting the model resets :selected --
   callers re-assert it."
  [w strings]
  (let [sl (g/string-list-new nil)]
    (doseq [s strings] (g/string-list-append sl (str s)))
    (g/drop-down-set-model w sl)
    (g/object-unref sl)))

(def ^:private about-key "gtkiccup/about-dialog")

(defn- about-dialog-of
  "The dialog stashed on the :about-dialog placeholder box, or nil."
  [w]
  (let [d (g/object-get-data w about-key)]
    (when-not (g/null? d) d)))

(def ^:private unref-notify
  ;; destroy-notify for the stashed dialog: drops the ref we took at
  ;; construction when the placeholder is finalized. The dialog itself dies
  ;; with its transient-for window (destroy-with-parent), so no destroy call
  ;; is needed here -- unref alone is the honest release. A delay: a C
  ;; callback is made on first use, never at load (see gtkiccup.ffi).
  (delay
    (ffi/callback (ffi/global-arena)
                  (fn [data]
                    (try (g/object-unref data)
                         (catch Throwable t
                           (report! "about-dialog unref notify failed" t))))
                  [:pointer] :void)))

(defn- apply-color-dialog-map!
  "The :dialog map of the color/font buttons: only given keys are written --
   unset means GTK's own default (title \"Select a Color\"/\"Select a Font\",
   alpha on)."
  [dlg d]
  (when (and dlg (not (g/null? dlg)) d)
    (when-let [t (:title d)] (g/color-dialog-set-title dlg (str t)))
    (when (contains? d :alpha)
      (g/color-dialog-set-with-alpha dlg (g/->gbool (:alpha d))))))

(defn- set-authors!
  "The strv pattern again (cf set-scale-icons!): the builder's end hands back
   a malloc'd char** that set-authors copies, so free it right here."
  [dlg authors]
  (let [b   (g/strv-builder-new)
        arr (do (doseq [a authors] (g/strv-builder-add b (str a)))
                (g/strv-builder-end b))]
    (g/strv-builder-unref b)
    (g/about-dialog-set-authors dlg arr)
    (g/strfreev arr)))

(defn- apply-about!
  "Every :about-dialog prop, from a changed-set -- the ctor calls it with the
   full key set (the first-frame rule)."
  [dlg p changed]
  (when (contains? changed :program-name)
    (g/about-dialog-set-program-name dlg (str (:program-name p ""))))
  (when (contains? changed :version)
    (g/about-dialog-set-version dlg (str (:version p ""))))
  (when (contains? changed :comments)
    (g/about-dialog-set-comments dlg (str (:comments p ""))))
  (when (contains? changed :website)
    (g/about-dialog-set-website dlg (str (:website p ""))))
  (when (contains? changed :authors)
    (if-let [a (:authors p)]
      (set-authors! dlg a)
      (set-authors! dlg [])))
  (when (contains? changed :license-type)
    (g/about-dialog-set-license-type dlg (get g/license-type (:license-type p) 0))))

(defn- mouse-press
  "The signal spec of :on-mouse-press and its -capture twin: a click gesture
   for any button, in propagation phase `phase`."
  [phase]
  {:signal "pressed"
   :controller #(doto (g/gesture-click-new)
                  (g/gesture-single-set-button 0))
   :phase phase
   :argtypes [:pointer :int :double :double :pointer]
   :invoke (fn [f _w [gesture n-press x y _data]]
             (f {:button  (g/gesture-single-get-current-button gesture)
                 :n-press n-press :x x :y y}))})

(def signals
  "hiccup prop -> how to wire it up. An atom so an optional namespace can add
   its own.

     :signal    the GTK signal name. May be (fn [widget] ...) to dispatch on
                the widget's GType when one prop serves two widgets
     :invoke    (fn [user-fn widget raw-args] ...) -- raw-args is what C passed,
                including the instance and the user-data pointer
     :argtypes  the callback's signature. Default [:pointer :pointer]. May
                also be (fn [widget] ...), paired with a fn :signal
     :rettype   default :void. With :int, a truthy handler return becomes 1
     :target    (fn [widget] ptr) -- connect on a helper object instead of the
                widget itself, for signals that live elsewhere: a scrollbar's
                value-changed is on its adjustment
     :controller (fn [] ptr) for input that arrives through a
                GtkEventController rather than a signal on the widget
     :attach    :window to add the controller to the toplevel instead of the
                widget, which is what key handling wants
     :phase     the controller's propagation phase, a key of
                gtkiccup.ffi/phase. Default :capture, also for keys"
  (atom
  ;; GTK closes a popover on a click outside it, never on one inside, so a menu
  ;; row would leave its menu open. In a :close-on-click popover the click
  ;; closes it here: on "clicked", so Enter and Space count too, and after the
  ;; handler, so the handler still sees the menu open. Closed even when the
  ;; handler throws.
  {:on-click  {:signal "clicked"
               :invoke (fn [f w _args]
                         (if-let [pop (closing-popover w)]
                           (try (f) (finally (g/popover-popdown pop)))
                           (f)))}
   ;; The GtkEditables (:entry and friends) emit "changed" themselves; a
   ;; GtkTextView's text, and its "changed", live on its GtkTextBuffer.
   :on-change {:signal "changed"
               :target (fn [w] (if (text-view? w) (g/text-view-get-buffer w) w))
               :invoke (fn [f w _args]
                         (f (if (text-view? w) (text-view-text w) (g/editable-get-text w))))}
   ;; Three widgets, one prop, like :on-selected: GtkToggleButton and
   ;; GtkCheckButton emit "toggled" (both descend from GtkToggleButton, so one
   ;; getter reads both); GtkSwitch has no such signal -- its state arrives as
   ;; a notify::active property notification. :signal/:argtypes dispatch on the
   ;; real GType.
   :on-toggle {:signal   (fn [w]
                           (if (= "GtkSwitch" (g/type-name-from-instance w))
                             "notify::active"
                             "toggled"))
               :argtypes (fn [w]
                           (if (= "GtkSwitch" (g/type-name-from-instance w))
                             [:pointer :pointer :pointer]
                             [:pointer :pointer]))
               :invoke   (fn [f w _args]
                           (let [t (g/type-name-from-instance w)]
                             (f (g/<-gbool
                                  (cond
                                    (= "GtkSwitch" t) (g/switch-get-active w)
                                    (= "GtkCheckButton" t) (g/check-button-get-active w)
                                    :else (g/toggle-button-get-active w))))))}
   :on-activate {:signal "activate"
                 :invoke (fn [f w _args] (f (g/editable-get-text w)))}

   ;; The search entry's live text while typing: GtkSearchEntry emits this on
   ;; every edit (its "changed" is the same, but this is the signal search UIs
   ;; are built on, so it gets its own prop).
   :on-search-changed {:signal "search-changed"
                       :invoke (fn [f w _args] (f (g/editable-get-text w)))}

   ;; The divider's new pixel position, read off the paned when the property
   ;; notification lands. Property notifications take three args (instance,
   ;; GParamSpec, user_data) -- driving one through a real setter is safe,
   ;; unlike emitting controller signals by hand.
   :on-position {:signal "notify::position"
                 :argtypes [:pointer :pointer :pointer]
                 :invoke (fn [f w _args] (f (g/paned-get-position w)))}

   ;; The disclosure row's open/closed boolean.
   :on-expanded {:signal "notify::expanded"
                 :argtypes [:pointer :pointer :pointer]
                 :invoke (fn [f w _args] (f (g/<-gbool (g/expander-get-expanded w))))}

   ;; The editable label entering or leaving its editing mode, as a property
   ;; notification; the handler gets the new mode read live off the widget.
   :on-editing {:signal "notify::editing"
                :argtypes [:pointer :pointer :pointer]
                :invoke (fn [f w _args] (f (g/<-gbool (g/editable-label-get-editing w))))}

   ;; A bare scrollbar's value: the signal is on the adjustment, which GTK
   ;; created for us and hands back through get-adjustment -- hence :target.
   ;; A :scale-button emits value-changed on the widget itself (with the new
   ;; value as a double argument), and a :spin-button on itself without the
   ;; value (a spin button with no digits reports the integer, the PR's trick
   ;; for making it an integer control). GType dispatch again.
   :on-value-changed {:signal "value-changed"
                      :target (fn [w]
                                (case (g/type-name-from-instance w)
                                  "GtkScaleButton" w
                                  "GtkSpinButton"  w
                                  (g/scrollbar-get-adjustment w)))
                      :argtypes (fn [w]
                                  (case (g/type-name-from-instance w)
                                    "GtkScaleButton" [:pointer :double :pointer]
                                    "GtkSpinButton"  [:pointer :pointer]
                                    [:pointer :pointer]))
                      :invoke (fn [f w _args]
                                (f (case (g/type-name-from-instance w)
                                     "GtkScaleButton" (g/scale-button-get-value w)
                                     "GtkSpinButton"  (if (zero? (g/spin-button-get-digits w))
                                                        (g/spin-button-get-value-as-int w)
                                                        (g/spin-button-get-value w))
                                     (g/adjustment-get-value
                                       (g/scrollbar-get-adjustment w)))))}

   ;; One prop, three widgets: GtkListBox reports selection through
   ;; row-selected (instance, row, data), GtkFlowBox through
   ;; selected-children-changed (instance, data) -- no row argument at all --
   ;; and GtkDropDown through notify::selected, where the index is read back
   ;; (-1 means none selected, delivered as nil).
   ;; So :signal and :argtypes dispatch on the widget's real GType. The
   ;; handler gets the selected row index from a list box (nil when nothing
   ;; is selected -- unselect-all fires row-selected with a NULL row), and
   ;; for a flow box the single index, or a vector of indices in :multiple
   ;; mode read live off the children.
   :on-selected {:signal   (fn [w]
                             (case (g/type-name-from-instance w)
                               "GtkListBox"   "row-selected"
                               "GtkDropDown"  "notify::selected"
                               "selected-children-changed"))
                 :argtypes (fn [w]
                             (case (g/type-name-from-instance w)
                               "GtkListBox"   [:pointer :pointer :pointer]
                               "GtkDropDown"  [:pointer :pointer :pointer]
                               [:pointer :pointer]))
                 :invoke   (fn [f w args]
                             (case (g/type-name-from-instance w)
                               "GtkListBox"  (let [row (second args)]
                                               (f (when (not (g/null? row))
                                                    (g/list-box-row-get-index row))))
                               "GtkDropDown" (let [i (g/drop-down-get-selected w)]
                                               (f (when (>= i 0) i)))
                               (f (flow-selection w))))}

   ;; The visible :stack page's name, as a property notification. The
   ;; sanctioned way to drive it is the :visible-child prop through the real
   ;; setter -- never an emit by hand.
   :on-switch {:signal "notify::visible-child-name"
               :argtypes [:pointer :pointer :pointer]
               :invoke (fn [f w _args] (f (g/stack-get-visible-child-name w)))}

   ;; The page animation starting (true) or ending (false), as a property
   ;; notification. A stack animates only while it is mapped, so a switch
   ;; before the window shows reports nothing. gtkiccup.adw widens this one to
   ;; its :view-stack, like :on-switch.
   :on-transition-running
   {:signal "notify::transition-running"
    :argtypes [:pointer :pointer :pointer]
    :invoke (fn [f w _args] (f (g/<-gbool (g/stack-get-transition-running w))))}

   ;; Notebook tab switches. The C callback is (instance, page-widget,
   ;; page-num, data), and the handler gets just the index.
   :on-switch-page {:signal "switch-page"
                    :argtypes [:pointer :pointer :int :pointer]
                    :invoke (fn [f _w [_inst _page n _data]] (f n))}

   ;; The search bar opening or closing. The prop is :search-mode (the
   ;; signed-off name); the real property underneath is search-mode-enabled.
   :on-search-mode {:signal "notify::search-mode-enabled"
                    :argtypes [:pointer :pointer :pointer]
                    :invoke (fn [f w _args] (f (g/<-gbool (g/search-bar-get-search-mode w))))}

   ;; The two dialog buttons report their value as a property notification,
   ;; and the handler gets a plain Clojure value: a vector of four doubles,
   ;; or the pango font string.
   :on-rgba {:signal "notify::rgba"
             :argtypes [:pointer :pointer :pointer]
             :invoke (fn [f w _args] (f (rgba-vec w)))}
   :on-font-desc {:signal "notify::font-desc"
                  :argtypes [:pointer :pointer :pointer]
                  :invoke (fn [f w _args] (f (font-string w)))}

   ;; The emoji grid's pick. The signal's existence and (self, gchar* text,
   ;; data) signature were verified before wiring: g_signal_lookup on a real
   ;; GtkEmojiChooser gave it an id, the docs give the string argument.
   :on-emoji-picked {:signal "emoji-picked"
                     :argtypes [:pointer :string :pointer]
                     :invoke (fn [f _w [_self text _data]]
                               ;; the callback hands the char* through as a raw
                               ;; address (measured), so rebuild the segment
                               ;; with ffi/segment before decoding it
                               (f (when (and text (pos? text))
                                    (ffi/ptr->string (ffi/segment text)))))}

   ;; The about dialog's X: hide, report handled, keep the dialog alive for
   ;; the next :open true. :target connects on the stashed dialog rather than
   ;; the placeholder box the tag renders.
   :on-close {:signal "close-request"
              :target (fn [w] (or (about-dialog-of w) w))
              :argtypes [:pointer :pointer]
              :rettype :int
              :invoke (fn [f w _args]
                        ;; gtk_window_hide does not exist in this GTK (4.22);
                        ;; a window hides as any widget does. w is the
                        ;; placeholder box the tag renders, not the dialog.
                        (g/widget-set-visible (or (about-dialog-of w) w) (g/->gbool false))
                        (f)
                        true)}

   ;; Keys are not a signal on a widget: you make a controller, connect to it,
   ;; and add it to the widget. Added to the toplevel, because a controller on a
   ;; widget that never takes focus would never see anything.
   :on-key    {:signal "key-pressed"
               :controller g/event-controller-key-new
               :attach :window
               :argtypes [:pointer :int :int :int :pointer]
               :rettype :int
               :invoke (fn [f _w [_ctrl keyval _keycode state _data]]
                         (when-let [name (g/keyval-name keyval)]
                           (f (assoc (g/modifiers state)
                                     :key name
                                     ;; nil unless the key actually types
                                     ;; something printable
                                     :char (g/keyval-char keyval)))))}

   ;; Any mouse button, on any widget. On the widget and not the window, so it
   ;; goes with the widget. In the bubble phase, unlike a key: the innermost
   ;; widget comes first. Every widget around it hears the press as well, also
   ;; when it is a left press on a button: GtkButton claims a click only at its
   ;; release (measured with a real mouse, test/mouse_test.clj). A text entry
   ;; claims every press at once, so nothing around it hears one.
   :on-mouse-press (mouse-press :bubble)

   ;; The same, but the outermost widget first, before the widget under the
   ;; pointer: what an app-wide Back button needs, to work over an entry too.
   :on-mouse-press-capture (mouse-press :capture)}))

(defonce ^{:doc "Controllers created for :on-key and friends, newest last.
  Kept so tests and a REPL can reach them; nothing in rendering reads this."}
  controllers
  (atom []))

;; cb-pointer -> the arena owning that callback's trampoline. free-notify looks
;; a connection up here so it can close the arena when GTK drops the handler.
(def arena->cb (atom {}))

(defn- free-notify!
  "The destroy-notify handed to g_signal_connect_data. GTK calls it when the
   connection is removed -- on explicit disconnect or when the instance is
   finalized -- as (data closure). `data` is the user_data we passed, which is
   the callback pointer, so it maps back to the arena that owns this callback.
   Closing that arena releases the trampoline and the closure's captures, which
   is what stops connections accumulating across navigation churn."
  [data _closure]
  (when-let [arena (get @arena->cb data)]
    (swap! arena->cb dissoc data)
    (.close ^java.lang.AutoCloseable arena))
  nil)

;; The single GClosureNotify trampoline: global-arena so it is valid for the
;; whole process; per-connection identity lives in `arena->cb`, not in extra
;; callbacks. Must not be freed -- GTK may fire it long after any given connect.
;; A delay, like every C callback gtkiccup keeps: made on first use, never at
;; load (see gtkiccup.ffi).
(def free-notify
  (delay (ffi/callback (ffi/global-arena) free-notify! [:pointer :pointer] :void)))

;; The same cleanup as a plain GDestroyNotify, which takes only the user_data.
(def destroy-notify
  (delay (ffi/callback (ffi/global-arena) (fn [data] (free-notify! data nil)) [:pointer] :void)))

(defn each-frame-until!
  "Calls (f) once per frame `widget` draws, until it returns truthy, and then
   stops. For work that has to wait for GTK: a widget has no size until the
   frame after it is first laid out, and some calls are silently dropped until
   then. Runs on the GTK thread, before that frame's layout. A throwing `f` is
   reported and stops the callback.

   While it waits it keeps frames coming, like a running animation does, so `f`
   must become true soon. The trampoline gets its own arena, closed by GTK's
   destroy-notify once the callback is removed or the widget is finalized."
  [widget f]
  (let [arena (ffi/shared-arena)
        cb    (ffi/callback arena
                            (fn [_widget _clock _data]
                              (try (if (f) 0 1)   ; G_SOURCE_REMOVE / CONTINUE
                                   (catch Throwable t
                                     (report! "each-frame-until! fn failed" t)
                                     0)))
                            [:pointer :pointer :pointer] :int)]
    (swap! arena->cb assoc cb arena)
    (g/widget-add-tick-callback widget cb cb @destroy-notify)
    nil))

(def vscroll-to-ms
  "How long a :vscroll-to request waits for the content to grow tall enough,
   in ms. Read when the request starts."
  1500)

(defn scroll-to-y!
  "Scrolls the scrolled window `sw` down to `y` pixels -- the :vscroll-to prop.

   A page that was just built has no height yet, and GTK clamps the value to
   what the content allows, so setting it once would leave the page at the
   top. Instead, once per frame (each-frame-until!) this moves as far toward
   `y` as the content allows, so it follows content that arrives a little
   later. It stops when it reaches `y`, when the user scrolls (the value is
   no longer the one it set), or after `vscroll-to-ms`; content that never
   gets tall enough is left scrolled to its end. A shrinking page that clamps
   the value is not taken for the user."
  [sw y]
  (let [target   (max 0.0 (double y))
        deadline (+ (System/currentTimeMillis) vscroll-to-ms)
        adj      #(g/scrolled-window-get-vadjustment sw)
        last-set (volatile! (double (g/adjustment-get-value (adj))))]
    (each-frame-until!
      sw
      (fn []
        (let [a     (adj)
              v     (double (g/adjustment-get-value a))
              was   (double @last-set)
              reach (max 0.0 (- (double (g/adjustment-get-upper a))
                                (double (g/adjustment-get-page-size a))))
              moved (> (Math/abs (- v was)) 0.5)
              clamp (and (< v was) (<= (Math/abs (- v reach)) 0.5))]
          (if (and moved (not clamp))
            true                                  ; the user scrolled: theirs now
            (let [nv (min target reach)]
              (when (> (Math/abs (- nv v)) 0.5)
                (g/adjustment-set-value a nv))
              (vreset! last-set (double (g/adjustment-get-value a)))
              (or (>= nv target)
                  (> (System/currentTimeMillis) deadline)))))))))

(defn connect!
  "Connects one signal to a stable C callback that reads the current handler out
   of `holder`. The closure captured at creation time therefore never goes stale
   when a later render supplies a new handler fn.

   The callback lives in a dedicated arena and g_signal_connect_data is handed
   `free-notify` as its destroy-notify. When the widget is torn down (finalized
   via release!'s unref, or an explicit disconnect) GTK invokes the notify,
   which closes the arena and frees the callback + closure. That is what stops
   connections piling up across navigation churn -- the leak that exhausted
   -Xmx. The callback stays valid until then, since GTK fires the notify only
   after it has stopped calling back.

   A spec's :target is a (fn [widget] ptr) for signals that live on a helper
   object rather than the widget itself -- a scrollbar's value-changed is on
   its adjustment. The helper is owned by the widget, so it cannot outlive the
   connection's destroy-notify by more than a finalizer pass."
  [widget prop holder]
  (let [sig      (@signals prop)
        {:keys [signal invoke argtypes rettype controller attach phase]
         :or   {argtypes [:pointer :pointer] rettype :void phase :capture}} sig
        ;; :signal and :argtypes may be (fn [widget] ...) when the wiring
        ;; depends on the widget's actual GType -- :on-selected serves both
        ;; GtkListBox and GtkFlowBox from one prop.
        signal   (if (fn? signal) (signal widget) signal)
        argtypes (if (fn? argtypes) (argtypes widget) argtypes)
        void?   (= :void rettype)
        target  (cond controller (controller)
                      (:target sig) ((:target sig) widget)
                      :else widget)
        ;; a handler that returns nothing means "not handled", which for a
        ;; :rettype :int signal like key-pressed has to be 0, not nil
        ->ret   (fn [v] (cond void?      nil
                              (number? v) v
                              v           1
                              :else       0))
        arena (ffi/shared-arena)
        cb (ffi/callback arena
                         (fn [& args]
                           ;; never let an exception cross back into C
                           (try
                             (->ret (when-let [f @holder]
                                      (invoke f widget (vec args))))
                             (catch Throwable t
                               (report! (str prop " handler failed") t)
                               (->ret nil))))
                         argtypes rettype)]
    ;; Register before connecting so a teardown fired during connect still finds
    ;; it. user_data = cb lets free-notify locate this exact connection.
    (swap! arena->cb assoc cb arena)
    (g/signal-connect-data target signal cb cb @free-notify 0)
    (when controller
      ;; :window because key events go to the toplevel; a controller on a
      ;; widget that never takes focus would never fire
      (let [host (if (= :window attach) (:window @current) widget)]
        ;; Capture unless the signal asks otherwise, not GTK's default bubble.
        ;; In the bubble phase the focused widget sees the key first, so a
        ;; focused button would swallow space and activate itself -- which in a
        ;; typing test restarts the whole run.
        (g/event-controller-set-phase target (phase g/phase))
        (g/widget-add-controller host target)
        (swap! controllers conj {:prop prop :controller target :host host})))
    target))


;; ---------------------------------------------------------------------------
;; common props
;; ---------------------------------------------------------------------------

(defonce ^:private focusable-defaults (atom {}))

(defn- default-focusable
  "GTK's own `focusable` for the type of w. Each class sets it in its own init,
   so no property default says it; one throwaway instance per type does."
  [w]
  (let [tn (g/type-name-from-instance w)]
    (or (get @focusable-defaults tn)
        (let [tmp (g/object-ref-sink
                   (g/object-new-with-properties (g/type-from-name tn) 0 nil nil))
              v   (g/widget-get-focusable tmp)]
          ;; a window is also held by GTK's list of toplevels
          (when (= 1 (g/type-check-instance-is-a tmp (g/window-get-type)))
            (g/window-destroy tmp))
          (g/object-unref tmp)
          (swap! focusable-defaults assoc tn v)
          v))))

(defn apply-common!
  "Pushes the common props. A prop that has been *removed* falls back to its
   GTK default rather than to nil, so dropping :sensitive re-enables the widget
   instead of disabling it. CSS classes are not here: Replicant diffs them and
   the renderer adds and removes them one at a time."
  [w props changed]
  (when (contains? changed :sensitive)
    (g/widget-set-sensitive w (g/->gbool (get props :sensitive true))))
  (when (contains? changed :tooltip)
    (g/widget-set-tooltip-text w (:tooltip props)))
  (when (contains? changed :hexpand)
    (g/widget-set-hexpand w (g/->gbool (get props :hexpand false))))
  (when (contains? changed :vexpand)
    (g/widget-set-vexpand w (g/->gbool (get props :vexpand false))))
  ;; :margin is the base and an individual side wins over it -- also when only
  ;; :margin changes, or a :margin-start that stayed the same would be wiped
  (when (contains? changed :margin)
    (let [m (int (get props :margin 0))]
      (g/widget-set-margin-top w (int (get props :margin-top m)))
      (g/widget-set-margin-bottom w (int (get props :margin-bottom m)))
      (g/widget-set-margin-start w (int (get props :margin-start m)))
      (g/widget-set-margin-end w (int (get props :margin-end m)))))
  ;; a size *request* is a minimum, not a fixed size: -1 means "whatever you
  ;; need". Enough to build a bar chart out of plain boxes.
  (when (or (contains? changed :width) (contains? changed :height))
    (g/widget-set-size-request w (int (get props :width -1)) (int (get props :height -1))))
  ;; individual margins win over the uniform one, so :margin can set a base and
  ;; :margin-start override it. A removed side falls back to that base.
  (when (contains? changed :margin-start)
    (g/widget-set-margin-start w (int (get props :margin-start (get props :margin 0)))))
  (when (contains? changed :margin-end)
    (g/widget-set-margin-end w (int (get props :margin-end (get props :margin 0)))))
  (when (contains? changed :margin-top)
    (g/widget-set-margin-top w (int (get props :margin-top (get props :margin 0)))))
  (when (contains? changed :margin-bottom)
    (g/widget-set-margin-bottom w (int (get props :margin-bottom (get props :margin 0)))))
  ;; :focusable false keeps a widget out of the Tab chain, so it can never
  ;; steal a keystroke meant for the app. Removing it goes back to the type's
  ;; own value, which differs: a button is focusable, a label is not.
  (when (contains? changed :focusable)
    (g/widget-set-focusable w (if (contains? props :focusable)
                                (g/->gbool (:focusable props))
                                (default-focusable w))))
  ;; A new align only re-allocates the widget inside the rectangle its parent
  ;; gave it last time. In a box that is enough, but a GtkOverlay computes a
  ;; floating child's rectangle FROM its align, so a badge moved to another
  ;; corner stayed in the old one. A resize makes the parent lay out again.
  (when (or (contains? changed :halign) (contains? changed :valign))
    (when (contains? changed :halign)
      (g/widget-set-halign w (get g/align (get props :halign :fill) 0)))
    (when (contains? changed :valign)
      (g/widget-set-valign w (get g/align (get props :valign :fill) 0)))
    (g/widget-queue-resize w))
  ;; :overflow hidden is what lets border-radius clip a picture -- CSS cannot
  ;; do it on its own, so a rounded cover needs this.
  (when (contains? changed :overflow)
    (g/widget-set-overflow w (get g/overflow (get props :overflow :visible) 0)))
  (when (contains? changed :visible)
    (g/widget-set-visible w (g/->gbool (get props :visible true))))
  ;; removing it goes back to :none, the default direction -- not to :ltr,
  ;; which would pin a right-to-left locale to left-to-right
  (when (contains? changed :direction)
    (g/widget-set-direction w (get g/direction (get props :direction :none) 0))))

;; ---------------------------------------------------------------------------
;; widget specs
;; ---------------------------------------------------------------------------

(defn- box-spec [orientation]
  ;; :homogeneous is set at construction, like :spacing: the renderer calls
  ;; :apply with changed = #{} on a freshly built widget, so a build-time
  ;; prop that is only handled in :apply never lands on a static page.
  {:ctor      (fn [p] (doto (g/box-new orientation (or (:spacing p) 0))
                       (g/box-set-homogeneous (g/->gbool (:homogeneous p false)))))
   :apply     (fn [w p changed]
                (when (contains? changed :spacing)
                  (g/box-set-spacing w (or (:spacing p) 0)))
                (when (contains? changed :homogeneous)
                  (g/box-set-homogeneous w (g/->gbool (:homogeneous p false))))
                )
   :append    (fn [parent child _props] (g/box-append parent child))
   ;; positional insert, so a keyed move is one call instead of re-appending
   ;; every sibling after it. sibling nil = first.
   :insert-after (fn [parent child sibling _props]
                   (g/box-insert-child-after parent child sibling))
   :remove    (fn [parent child _props] (g/box-remove parent child))
   :container true})

(defn- image-texture!
  "Puts the pixels from `path` into `image` as a GdkTexture, and returns the
   image so it composes into a constructor's doto. The image takes its own
   reference, so the one from the loader goes straight away. A file that is not
   there leaves the image empty rather than raising: a missing picture is
   decoration, not a reason to fail to start."
  [image path]
  (if-let [tex (g/texture-file path)]
    (do (g/image-set-from-paintable image tex)
        (g/object-unref tex))
    (g/image-set-from-paintable image ffi/null))
  image)

(defn- raster-file?
  "Whether an :icon :file is a bitmap (PNG, JPEG, ...), which loads as a
   texture -- one decode per file per render pass, see gtkiccup.ffi/texture-file.
   An SVG is not: GTK's own file loader draws it at whatever size it is shown."
  [f]
  (and f (not (re-find #"(?i)\.svgz?$" (str f)))))

(defn- menu-button-props!
  "The look of a menu button in one pass: icon or label (the same slot), the
   frame, the primary look. Called when the widget is built and again whenever
   one of those changes; re-setting all of them is cheaper than tracking which
   moved, and keeps the prop list in one place."
  [w p]
  (g/menu-button-set-has-frame w (g/->gbool (:has-frame p false)))
  (g/menu-button-set-primary w (g/->gbool (:primary p false)))
  (when-let [i (:icon p)]
    (g/menu-button-set-icon-name w i))
  (when-let [l (:label p)]
    (g/menu-button-set-label w (str l)))
  w)

(defn- set-scale-icons!
  "Replace a GtkScaleButton's popup icon row. The strv builder ends with a
   malloc'd char**; set-icons copies it, so the array is freed right here --
   forgetting that leaks on every :icons change."
  [w icons]
  (let [b   (g/strv-builder-new)
        arr (do (doseq [i icons] (g/strv-builder-add b (str i)))
                (g/strv-builder-end b))]
    (g/strv-builder-unref b)
    (g/scale-button-set-icons w arr)
    (g/strfreev arr)))

(defn install-wheel-scroll!
  "Makes a scrolled window respond to the mouse wheel by driving its
   adjustment by hand. :wheel-scroll takes the axes -- true, :vertical (the
   usual, a page that scrolls up and down), :horizontal, or :both.

   GtkScrolledWindow is supposed to do this itself, and on some setups it
   does not: the page scrolls with Page Down but the wheel does nothing,
   because the window's own scroll controller never fires. An explicit
   capture-phase controller sees the wheel over the whole content -- including
   over any nested strip -- and moves the adjustment when there is somewhere
   to go. It reports 'handled' only when it actually moved, so it never
   swallows a scroll the rest of the UI could have used."
  [sw axes]
  (let [want-v (some? (#{true :vertical :both} axes))
        want-h (some? (#{true :horizontal :both} axes))
        flags  (cond (and want-v want-h) 3 want-v 1 want-h 2 :else 3)
        ctrl   (g/event-controller-scroll-new flags)]
    (g/event-controller-set-phase ctrl (:capture g/phase))
    (letfn [(scroll [adj dy]
              (when-not (g/null? adj)
                (let [up   (g/adjustment-get-upper adj)
                      page (g/adjustment-get-page-size adj)
                      v    (g/adjustment-get-value adj)
                      step (* dy (max 32 (* page 0.1)))
                      nv   (max 0.0 (min (- up page) (+ v step)))]
                  (when (not= nv v)
                    (g/adjustment-set-value adj nv)
                    true))))]
      (g/signal-connect-data
        ctrl "scroll"
        (ffi/callback
          (ffi/global-arena)
          (fn [_self dx dy _data]
            (let [moved (boolean
                          (or (and want-v (scroll (g/scrolled-window-get-vadjustment sw) dy))
                              (and want-h (scroll (g/scrolled-window-get-hadjustment sw) dx))))]
              (if moved 1 0)))
          [:pointer :double :double :pointer]
          :int)
        nil nil 0))
    (g/widget-add-controller sw ctrl)
    ctrl))

(def widgets
  "tag -> widget spec. An atom so an optional namespace -- gtk.adw, say -- can
   register its own tags without core knowing they exist.

   A spec is:
     :ctor       (fn [props] ptr)
     :apply      (fn [widget props changed-key-set] ...)
     :text-prop  which prop string/number children fold into  (optional)
     :append     (fn [parent child-ptr child-props] ...)       (containers only)
     :remove     (fn [parent child-ptr child-props] ...)       (containers only)
     :insert-after (fn [parent child-ptr sibling-ptr-or-nil child-props] ...)
                 (optional) put a child right after a sibling. Without it, an
                 insert in the middle re-appends the children that follow
     :after-children (fn [widget props] ...)  (optional) run once at creation,
                 after the children are in place -- for a container whose props
                 refer to its children, like a carousel's initial page

   `child-props` is there so a container can honour a :slot prop, which is how
   libadwaita's prefix/suffix/top-bar slots are addressed."
  (atom
  {:vbox   (box-spec g/VERTICAL)
   :hbox   (box-spec g/HORIZONTAL)

   ;; The orientation-taking GtkBox itself. :hbox/:vbox stay the ergonomic
   ;; names; :box is the GTK-faithful one for when orientation is data.
   ;; Same construction rule as box-spec: spacing/homogeneous/orientation all
   ;; land in :ctor, because :apply never sees build-time props.
   :box     (let [b (box-spec g/HORIZONTAL)]
              {:ctor  (fn [p]
                        (doto ((:ctor b) p)
                          (g/orientable-set-orientation
                            (if (= :vertical (:orientation p)) 1 0))))
               :apply (fn [w p changed]
                        ((:apply b) w p changed)
                        (when (contains? changed :orientation)
                          (g/orientable-set-orientation w
                            (if (= :vertical (:orientation p)) 1 0))))
               :append (:append b)
               :remove (:remove b)
               :insert-after (:insert-after b)})

   ;; A single-child holder that hands the child its whole allocation, so a
   ;; child with :valign :center really does sit in the middle. A one-child
   ;; GtkBox would not: a box gives its child the natural height and no more.
   ;; gtk.adw replaces this with AdwBin, which is the same idea.
   :bin    {:ctor   (fn [_] (g/overlay-new))
            :apply  (fn [_ _ _] nil)
            :append (fn [parent child _props] (g/overlay-set-child parent child))
            :remove (fn [parent _child _props] (g/overlay-set-child parent nil))}

   ;; Keeps content a readable width, centred. Plain GTK4 has no maximum-width
   ;; layout, so :max becomes a width request instead: the child is exactly
   ;; :max wide and centred, which is what AdwClamp does whenever there is room
   ;; for it. The difference is at the bottom end -- a size request is a
   ;; minimum, so the window cannot be resized narrower than :max, where a real
   ;; AdwClamp would let the content shrink. gtk.adw replaces it with the real
   ;; AdwClamp, which is what runs on a GNOME desktop.
   :clamp  (merge (box-spec g/VERTICAL)
                  {:ctor (fn [p]
                           (doto (g/box-new g/VERTICAL 0)
                             (g/widget-set-halign (get g/align :center 0))
                             (g/widget-set-size-request (int (:max p -1)) -1)))
                   :apply (fn [_ _ _] nil)})

   ;; A scrollable region for a single child -- a box, usually. The scrollbar
   ;; policy props are :hscroll/:vscroll with the GtkPolicyType names, default
   ;; never/automatic: content scrolls vertically when taller than the cap and
   ;; never sideways, which is what a list of rows wants. Give it a height with
   ;; :height or CSS min-height: GTK CSS has no max-height. The policies are
   ;; read here only, so a later change to them does nothing.
   :scrolled {:ctor   (fn [p]
                        (let [sw (g/scrolled-window-new)]
                          (g/scrolled-window-set-policy
                            sw
                            (get g/policy (or (:hscroll p) :never) 2)
                            (get g/policy (or (:vscroll p) :automatic) 1))
                          ;; GtkScrolledWindow's own wheel handling does not
                          ;; reliably fire here, so when :wheel-scroll is set we
                          ;; drive the vadjustment from our own scroll
                          ;; controller. Capture phase: the window is an
                          ;; ancestor of the content, so it sees the wheel over
                          ;; the strips too.
                          (when-let [wheels (:wheel-scroll p)]
                            (install-wheel-scroll! sw wheels))
                          (when-let [y (:vscroll-to p)]
                            (scroll-to-y! sw y))
                          sw))
              ;; :vscroll-to is a request, not a binding: it acts when it is
              ;; set (here and at construction) and the user scrolls freely
              ;; after. The same value again does nothing; to scroll a page
              ;; again, change the value or :key the window so it is rebuilt.
              :apply  (fn [w p changed]
                        (when (and (contains? changed :vscroll-to) (some? (:vscroll-to p)))
                          (scroll-to-y! w (:vscroll-to p))))
              :append (fn [parent child _props] (g/scrolled-window-set-child parent child))
              :remove (fn [parent _child _props] (g/scrolled-window-set-child parent nil))}

   ;; One child underneath, any number floating on top. A child with
   ;; :slot :over floats; anything else is the content. Overlaid children are
   ;; positioned with :halign/:valign plus margins, which is how you put a
   ;; caret at a measured pixel offset.
   :overlay {:ctor   (fn [_] (g/overlay-new))
             :apply  (fn [_ _ _] nil)
             :append (fn [parent child props]
                       (if (= :over (:slot props :content))
                         (g/overlay-add-overlay parent child)
                         (g/overlay-set-child parent child)))
             :remove (fn [parent child props]
                       (if (= :over (:slot props :content))
                         (g/overlay-remove-overlay parent child)
                         (g/overlay-set-child parent nil)))}

   ;; A bar with something at each end and something centred. :slot :start and
   ;; :slot :end pin the sides, anything else (no :slot) is the centred child.
   ;; GtkCenterBox allows one widget per slot, so a second child in a slot
   ;; replaces the first -- a box inside is how you pack more.
   :center-box {:ctor   (fn [_] (g/center-box-new))
                :apply  (fn [_ _ _] nil)
                :append (fn [parent child props]
                          (case (:slot props :center)
                            :start (g/center-box-set-start-widget parent child)
                            :end   (g/center-box-set-end-widget parent child)
                            (g/center-box-set-center-widget parent child)))
                :remove (fn [parent child props]
                          (case (:slot props :center)
                            :start (g/center-box-set-start-widget parent nil)
                            :end   (g/center-box-set-end-widget parent nil)
                            (g/center-box-set-center-widget parent nil)))}

   ;; A titled border. :label is the string in the top edge; nil or absent
   ;; clears it. One child.
   :frame   {:ctor   (fn [p] (doto (g/frame-new nil) (g/frame-set-label (:label p))))
             :apply  (fn [w p changed]
                       (when (contains? changed :label)
                         (g/frame-set-label w (:label p))))
             :append (fn [parent child _props] (g/frame-set-child parent child))
             :remove (fn [parent _child _props] (g/frame-set-child parent nil))}

   ;; Cells live on the CHILD's props -- :column :row :column-span :row-span --
   ;; read when the child is appended. The renderer has no child-prop-change
   ;; path, so moving an already-attached child needs a re-build; this is the
   ;; same build-time-only rule as :clamp's :max (limitations.md).
   :grid    {:ctor   (fn [p]
                       (doto (g/grid-new)
                         (g/grid-set-row-spacing (int (:row-spacing p 0)))
                         (g/grid-set-column-spacing (int (:column-spacing p 0)))
                         (g/grid-set-row-homogeneous (g/->gbool (:row-homogeneous p false)))
                         (g/grid-set-column-homogeneous (g/->gbool (:column-homogeneous p false)))))
             :apply  (fn [w p changed]
                       (when (contains? changed :row-spacing)
                         (g/grid-set-row-spacing w (int (:row-spacing p 0))))
                       (when (contains? changed :column-spacing)
                         (g/grid-set-column-spacing w (int (:column-spacing p 0))))
                       (when (contains? changed :row-homogeneous)
                         (g/grid-set-row-homogeneous w (g/->gbool (:row-homogeneous p false))))
                       (when (contains? changed :column-homogeneous)
                         (g/grid-set-column-homogeneous w (g/->gbool (:column-homogeneous p false)))))
             :append (fn [parent child props]
                       (g/grid-attach parent child
                         (int (:column props 0)) (int (:row props 0))
                         (int (:column-span props 1)) (int (:row-span props 1))))
             :remove (fn [parent child _props] (g/grid-remove parent child))}

   ;; Absolute positioning: :x/:y on the child, in pixels, read at append
   ;; (same build-time-only rule as :grid cells).
   :fixed   {:ctor   (fn [_] (g/fixed-new))
             :apply  (fn [_ _ _] nil)
             :append (fn [parent child props]
                       (g/fixed-put parent child
                         (double (:x props 0)) (double (:y props 0))))
             :remove (fn [parent child _props] (g/fixed-remove parent child))}

   ;; Two children with a draggable divider. :slot :end picks the far side;
   ;; :position is pixels, -1 (the default) means natural. :on-position is a
   ;; property notification, driven through the real setter -- never by
   ;; emitting controller signals.
   :paned   {:ctor   (fn [p]
                       (doto (g/paned-new (if (= :vertical (:orientation p)) 1 0))
                         (g/paned-set-position (int (:position p -1)))
                         (g/paned-set-wide-handle (g/->gbool (:wide-handle p false)))))
             :apply  (fn [w p changed]
                       (when (contains? changed :orientation)
                         (g/orientable-set-orientation w
                           (if (= :vertical (:orientation p)) 1 0)))
                       (when (contains? changed :position)
                         (g/paned-set-position w (int (:position p -1))))
                       (when (contains? changed :wide-handle)
                         (g/paned-set-wide-handle w (g/->gbool (:wide-handle p false)))))
             :append (fn [parent child props]
                       (if (= :end (:slot props :start))
                         (g/paned-set-end-child parent child)
                         (g/paned-set-start-child parent child)))
             :remove (fn [parent _child props]
                       (if (= :end (:slot props :start))
                         (g/paned-set-end-child parent nil)
                         (g/paned-set-start-child parent nil)))}

   ;; A disclosure row: a label that toggles its single child. The arrow is
   ;; GTK's; :label is the string beside it, :expanded the open/closed bool.
   :expander {:ctor   (fn [p]
                        (doto (g/expander-new nil)
                          (g/expander-set-label (str (:label p "")))
                          (g/expander-set-expanded (g/->gbool (:expanded p false)))))
              :apply  (fn [w p changed]
                        (when (contains? changed :label)
                          (g/expander-set-label w (str (:label p ""))))
                        (when (contains? changed :expanded)
                          (g/expander-set-expanded w (g/->gbool (:expanded p false)))))
              :append (fn [parent child _props] (g/expander-set-child parent child))
              :remove (fn [parent _child _props] (g/expander-set-child parent nil))}

   ;; The scrollable surface under a :scrolled window when CSS sizing alone is
   ;; not enough. NULL adjustments in the ctor: GTK creates its own and adopts
   ;; the scrolled window's when nested.
   :viewport {:ctor   (fn [p]
                        (doto (g/viewport-new nil nil)
                          (g/viewport-set-scroll-to-focus
                            (g/->gbool (get p :scroll-to-focus true)))))
              :apply  (fn [w p changed]
                        (when (contains? changed :scroll-to-focus)
                          (g/viewport-set-scroll-to-focus w
                            (g/->gbool (get p :scroll-to-focus true)))))
              :append (fn [parent child _props] (g/viewport-set-child parent child))
              :remove (fn [parent _child _props] (g/viewport-set-child parent nil))}

   ;; A bare scrollbar: the drag strip without a scrolled window. Its value
   ;; lives on an adjustment GTK creates for you -- and creates at 0..0, which
   ;; would clamp any :value back to zero, so :min/:max name the range (same
   ;; names as :scale) before the value is written. :value is applied only
   ;; when it really differs, so a thumb drag is not fought; :on-value-changed
   ;; connects on the adjustment via :target.
   :scrollbar {:ctor  (fn [p]
                        (let [w (g/scrollbar-new
                                   (if (= :vertical (:orientation p)) 1 0) nil)
                              adj (g/scrollbar-get-adjustment w)]
                          (g/adjustment-set-lower adj (double (:min p 0)))
                          (g/adjustment-set-upper adj (double (:max p 100)))
                          (when-let [v (:value p)]
                            (g/adjustment-set-value adj (double v)))
                          w))
               :apply (fn [w p changed]
                        (when (contains? changed :orientation)
                          (g/orientable-set-orientation w
                            (if (= :vertical (:orientation p)) 1 0)))
                        (when (or (contains? changed :min) (contains? changed :max))
                          (let [adj (g/scrollbar-get-adjustment w)]
                            (g/adjustment-set-lower adj (double (:min p 0)))
                            (g/adjustment-set-upper adj (double (:max p 100)))))
                        (when (contains? changed :value)
                          (let [adj (g/scrollbar-get-adjustment w)
                                v (double (:value p 0))]
                            (when (not= v (g/adjustment-get-value adj))
                              (g/adjustment-set-value adj v)))))}

   ;; :icon takes a theme name, :file takes a path -- an SVG works either way.
   ;; GtkImage's pixel-size is an actual size, not a minimum, so it scales a
   ;; high-resolution source down cleanly.
   ;; :icon is a theme name, :file a path -- both go through the same loaders.
   ;; :texture is a bitmap: it is loaded into a GdkTexture and handed to the
   ;; image as a paintable, which is how a cropped screenshot cover shows up
   ;; at any size the layout asks for. The image takes its own reference, so
   ;; the pixels live as long as the widget that shows them.
   :icon   {:text-prop :icon
            :ctor  (fn [p]
                     (doto (cond (:texture p) (image-texture! (g/image-new) (:texture p))
                                 (raster-file? (:file p)) (image-texture! (g/image-new) (:file p))
                                 (:file p) (g/image-new-from-file (str (:file p)))
                                 :else   (g/image-new-from-icon (:icon p)))
                       (g/image-set-pixel-size (int (:size p -1)))))
            :apply (fn [w p changed]
                     (when (or (contains? changed :file) (contains? changed :texture))
                       (cond (:texture p)             (image-texture! w (:texture p))
                             (raster-file? (:file p)) (image-texture! w (:file p))
                             :else                    (g/image-set-from-file w (str (:file p)))))
                     (when (and (contains? changed :icon) (not (:file p)) (not (:texture p)))
                       (g/image-set-from-icon w (:icon p)))
                     (when (contains? changed :size)
                       (g/image-set-pixel-size w (int (:size p -1)))))}

   ;; :markup is Pango markup and wins over :label when both are given. Whatever
   ;; builds it must escape first -- see the deck example's `escape`.
   ;; A label's shape is set by the props that decide how much of a string fits
   ;; and what happens when it does not: :ellipsize (a title is more useful
   ;; truncated than wrapped twice), :lines (a two-line card title),
   ;; :max-width-chars (:width-chars asks for a width, :max-width-chars caps
   ;; one), plus alignment, justification and wrapping.
   :label  {:text-prop :label
            :ctor  (fn [p]
                     (let [w (g/label-new nil)]
                       (if (:markup p)
                         (g/label-set-markup w (:markup p))
                         (g/label-set-text w (str (:label p ""))))
                       (g/label-set-wrap w (g/->gbool (:wrap p)))
                       (when-let [x (:xalign p)] (g/label-set-xalign w (float x)))
                       (when-let [y (:yalign p)] (g/label-set-yalign w (float y)))
                       (g/label-set-ellipsize w (get g/ellipsize (:ellipsize p :none) 0))
                       (g/label-set-lines w (int (:lines p -1)))
                       (g/label-set-max-width-chars w (int (:max-width-chars p -1)))
                       (g/label-set-width-chars w (int (:width-chars p -1)))
                       (g/label-set-justify w (get g/justify (:justify p :left) 0))
                       (g/label-set-wrap-mode w (get g/wrap-mode (:wrap-mode p :word) 0))
                       (when-let [nw (:natural-wrap p)]
                         (g/label-set-natural-wrap-mode w (get g/natural-wrap nw 0)))
                       (g/label-set-selectable w (g/->gbool (:selectable p)))
                       w))
            :apply (fn [w p changed]
                     (when (or (contains? changed :markup) (contains? changed :label))
                       (if (:markup p)
                         (g/label-set-markup w (:markup p))
                         (g/label-set-text w (str (:label p "")))))
                     (when (contains? changed :wrap)
                       (g/label-set-wrap w (g/->gbool (:wrap p))))
                     (when (contains? changed :xalign)
                       (g/label-set-xalign w (float (:xalign p 0.5))))
                     (when (contains? changed :yalign)
                       (g/label-set-yalign w (float (:yalign p 0.5))))
                     (when (contains? changed :ellipsize)
                       (g/label-set-ellipsize w (get g/ellipsize (:ellipsize p :none) 0)))
                     (when (contains? changed :lines)
                       (g/label-set-lines w (int (:lines p -1))))
                     (when (contains? changed :max-width-chars)
                       (g/label-set-max-width-chars w (int (:max-width-chars p -1))))
                     (when (contains? changed :width-chars)
                       (g/label-set-width-chars w (int (:width-chars p -1))))
                     (when (contains? changed :justify)
                       (g/label-set-justify w (get g/justify (:justify p :left) 0)))
                     (when (contains? changed :wrap-mode)
                       (g/label-set-wrap-mode w (get g/wrap-mode (:wrap-mode p :word) 0)))
                     (when (contains? changed :natural-wrap)
                       (if-let [nw (:natural-wrap p)]
                         (g/label-set-natural-wrap-mode w (get g/natural-wrap nw 0))
                         (g/label-set-natural-wrap-mode w 0)))
                     (when (contains? changed :selectable)
                       (g/label-set-selectable w (g/->gbool (:selectable p)))))}

   ;; A button is either a label or one child: an icon with a caption under
   ;; it, a cover with a play badge over it, a row of controls. When it has a
   ;; child the :label prop is not shown -- that is GTK's rule, not ours.
   :button {:text-prop :label
            :ctor  (fn [p]
                     (let [w (g/button-new-with-label (str (:label p "")))]
                       (g/button-set-has-frame w (g/->gbool (:has-frame p true)))
                       ;; an icon is the other way to say what a button is --
                       ;; and must be set on the way in, because :apply is not
                       ;; told about props the widget was built with
                       (when-let [i (:icon p)] (g/button-set-icon-name w i))
                       w))
            :apply (fn [w p changed]
                     (when (contains? changed :label)
                       (g/button-set-label w (str (:label p ""))))
                     (when (contains? changed :icon)
                       (g/button-set-icon-name w (:icon p)))
                     (when (contains? changed :has-frame)
                       (g/button-set-has-frame w (g/->gbool (:has-frame p true)))))
            :append (fn [parent child _props] (g/button-set-child parent child))
            :remove (fn [parent _child _props] (g/button-set-child parent nil))}

   ;; :editable false keeps the text selectable and copyable but refuses
   ;; typing; it rides the GtkEditable interface, like :password-entry's.
   :entry  {:text-prop :value
            :ctor  (fn [p]
                     (doto (g/entry-new)
                       (g/entry-set-placeholder (:placeholder p))
                       (g/editable-set-text (str (:value p "")))
                       (g/editable-set-editable (g/->gbool (:editable p true)))))
            :apply (fn [w p changed]
                     (when (contains? changed :placeholder)
                       (g/entry-set-placeholder w (:placeholder p)))
                     (when (contains? changed :editable)
                       (g/editable-set-editable w (g/->gbool (:editable p true))))
                     ;; only write back when it really differs, so we do not
                     ;; fight the caret while the user types
                     (when (contains? changed :value)
                       (let [v (str (:value p ""))]
                         (when (not= v (g/editable-get-text w))
                           (g/editable-set-text w v)))))}

   ;; A word-wrapping block of text -- the lyric line. Unlike a GtkLabel, whose
   ;; NATURAL width can be the whole one-line string (so a long line drags the
   ;; split view's sidebar wider), a GtkTextView reports a SMALL natural width
   ;; and wraps to whatever width it is GIVEN: the row grows TALLER with the
   ;; text, never wider. By default it is display text: no caret, no editing.
   ;; :editable true makes it the multi-line editor, with :on-change.
   :text-view {:text-prop  :text
               :ctor  (fn [p]
                        (let [v (g/text-view-new)
                              edit (g/->gbool (:editable p false))]
                          ;; vexpand is pinned off so a text view in a list
                          ;; never hoards vertical space; GTK 4.22 starts it at
                          ;; false anyway. :vexpand true opts back in.
                          (g/widget-set-vexpand v 0)
                          (g/text-view-set-editable v edit)
                          (g/text-view-set-cursor-visible v edit)
                          (g/text-view-set-wrap-mode v
                            (get g/tv-wrap-mode (:wrap-mode p :word) 2))
                          (g/text-view-set-justification v
                            (get g/justify (:justify p :left) 0))
                          (when-let [m (:margin p)]
                            (g/text-view-set-left-margin v (int m))
                            (g/text-view-set-right-margin v (int m)))
                          (g/text-buffer-set-text
                            (g/text-view-get-buffer v) (str (:text p "")) -1)
                          v))
               :apply (fn [w p changed]
                        (when (contains? changed :wrap-mode)
                          (g/text-view-set-wrap-mode w
                            (get g/tv-wrap-mode (:wrap-mode p :word) 2)))
                        (when (contains? changed :justify)
                          (g/text-view-set-justification w
                            (get g/justify (:justify p :left) 0)))
                        (when (contains? changed :editable)
                          (let [edit (g/->gbool (:editable p false))]
                            (g/text-view-set-editable w edit)
                            (g/text-view-set-cursor-visible w edit)))
                        ;; write only when it really differs: the text a user
                        ;; just typed comes back as :text on the next render,
                        ;; and rewriting the buffer would throw the caret out
                        (when (contains? changed :text)
                          (let [v (str (:text p ""))]
                            (when (not= v (text-view-text w))
                              (g/text-buffer-set-text
                                (g/text-view-get-buffer w) v -1)))))}

   ;; A line. Horizontal by default; :orientation :vertical puts it between two
   ;; cells of a row, where the height is what it has to follow.
   :separator {:ctor  (fn [p] (g/separator-new (if (= :vertical (:orientation p)) 1 0)))
               :apply (fn [w p changed]
                        (when (contains? changed :orientation)
                          (g/orientable-set-orientation w
                                                        (if (= :vertical (:orientation p)) 1 0))))}

   ;; A range: the seek bar, the volume slider. Created with min/max/step
   ;; because that is what sets the adjustment's increments. The value is
   ;; written only when it really differs -- the same reason :entry guards it:
   ;; a value that is pushed every frame fights the user's drag.
   ;;
   ;; :on-change-value (the change-value signal) is registered by this
   ;; namespace; returning nothing from it means "not handled", so GTK moves
   ;; the knob itself and the state catches up on the next render.
   ;; GtkScale has no step-less constructor that takes a range:
   ;; gtk_scale_new_with_range asserts step != 0 and hands back NULL, which
   ;; then poisons every later call on the widget. A step of 1 is what the
   ;; keyboard increments would be anyway, and an explicit :step 0 is coerced
   ;; to it rather than crashing the whole render.
   :scale {:ctor  (fn [p]
                    (doto (g/scale-new-with-range (if (= :vertical (:orientation p)) 1 0)
                                                  (double (:min p 0))
                                                  (double (:max p 1))
                                                  (let [s (double (:step p 1.0))]
                                                    (if (zero? s) 1.0 s)))
                      (g/range-set-value (double (:value p (:min p 0))))
                      (g/scale-set-draw-value (g/->gbool (:draw-value p false)))
                      (g/range-set-inverted (g/->gbool (:inverted p false)))
                      ;; GTK derives digits from the step; set only when given
                      (cond-> (contains? p :digits) (g/scale-set-digits (int (:digits p))))))
           :apply (fn [w p changed]
                    (when (or (contains? changed :min) (contains? changed :max))
                      ;; the bounds live on the adjustment, so moving them
                      ;; leaves a drag in progress alone
                      (when-let [a (g/range-get-adjustment w)]
                        (g/adjustment-set-lower a (double (:min p 0)))
                        (g/adjustment-set-upper a (double (:max p 1)))))
                    (when (contains? changed :step)
                      (g/range-set-increments w (double (:step p 0)) 0))
                    (when (contains? changed :draw-value)
                      (g/scale-set-draw-value w (g/->gbool (:draw-value p false))))
                    (when (contains? changed :inverted)
                      (g/range-set-inverted w (g/->gbool (:inverted p false))))
                    (when (contains? changed :digits)
                      (g/scale-set-digits w (int (:digits p 1))))
                    (when (contains? changed :orientation)
                      (g/scale-set-orientation w (if (= :vertical (:orientation p)) 1 0)))
                    ;; last: setting the value is what a drag changes, and it
                    ;; is written only when it really differs -- the same guard
                    ;; :entry uses, so the app and the slider do not fight.
                    ;; Dropping :value falls back to the lower bound.
                    (when (contains? changed :value)
                      (let [v (double (get p :value (:min p 0)))]
                        (when (not= v (g/range-get-value w))
                          (g/range-set-value w v)))))}

   ;; Keeps a child at a fixed ratio, which is what a square cover strip is
   ;; made of. :ratio 1 is a square; :obey-child false lets the frame decide
   ;; the size on its own (the default lets the child's aspect rule).
   :aspect-frame {:ctor   (fn [p]
                            (doto (g/aspect-frame-new (float (:xalign p 0.5))
                                                      (float (:yalign p 0.5))
                                                      (float (:ratio p 1.0))
                                                      (g/->gbool (:obey-child p true)))
                              ))
                  :apply  (fn [w p changed]
                            (when (contains? changed :ratio)
                              (g/aspect-frame-set-ratio w (float (:ratio p 1.0))))
                            (when (contains? changed :obey-child)
                              (g/aspect-frame-set-obey-child w (g/->gbool (:obey-child p true)))))
                  :append (fn [parent child _props] (g/aspect-frame-set-child parent child))
                  :remove (fn [parent _child _props] (g/aspect-frame-set-child parent nil))}

   ;; What a :menu-button opens: put it inside one. It has a surface of its own
   ;; and only a menu button gives it a place to point at, so no other tag can
   ;; hold it. gtk_popover_set_child replaces, hence one child.
   :popover {:ctor   (fn [p]
                       (doto (g/popover-new)
                         (set-close-on-click! (:close-on-click p))))
             :apply  (fn [w p changed]
                       (when (contains? changed :close-on-click)
                         (set-close-on-click! w (:close-on-click p))))
             :append (fn [parent child _props] (g/popover-set-child parent child))
             :remove (fn [parent _child _props] (g/popover-set-child parent nil))}

   ;; A button that opens something. A child that is a GtkPopover (a :popover or
   ;; an :emoji-chooser) becomes the popover it opens; any other child is the
   ;; button's content. Set as content, a popover drew nothing, hid the icon,
   ;; and left nothing to open. With no popover the button is inert, which is
   ;; what a visual mock wants. The :popover prop (a popover built on the first
   ;; press) is added by gtkiccup.menu-button.
   :menu-button {:text-prop :label
                 :ctor   (fn [p] (menu-button-props! (g/menu-button-new) p))
                 :apply  (fn [w p changed]
                           (when (or (changed :icon) (changed :label)
                                     (changed :has-frame) (changed :primary))
                             (menu-button-props! w p)))
                 :append (fn [parent child _props]
                           (if (popover? child)
                             (g/menu-button-set-popover parent child)
                             (g/menu-button-set-child parent child)))
                 :remove (fn [parent child _props]
                           (if (popover? child)
                             (g/menu-button-set-popover parent nil)
                             (g/menu-button-set-child parent nil)))}

   :check  {:text-prop :label
            :ctor  (fn [p]
                     (doto (g/check-button-new-with-label (str (:label p "")))
                       (g/check-button-set-active (g/->gbool (:active p)))))
            :apply (fn [w p changed]
                     (when (contains? changed :label)
                       (g/check-button-set-label w (str (:label p ""))))
                     (when (contains? changed :active)
                       (let [v (g/->gbool (:active p))]
                         (when (not= v (g/check-button-get-active w))
                           (g/check-button-set-active w v)))))}

   ;; The list container: rows are :list-box-row children, selection is
   ;; driven by :selected (a row index, or nil for none) rather than by
   ;; clicking, so a page can render the selection from state. It is applied
   ;; in :after-children (build) and :apply (change) -- rows only exist once
   ;; the children are in. :on-selected delivers the new index (or nil) and
   ;; fires on programmatic selection too, so the test can pin both paths.
   ;; :show-separators defaults to true here; GTK's own default is false.
   ;; Setting it in the ctor keeps the first frame right.
   :list-box {:ctor   (fn [p]
                        (doto (g/list-box-new)
                          (g/list-box-set-selection-mode
                            (get g/selection-mode (:selection-mode p :single) 1))
                          (g/list-box-set-show-separators
                            (g/->gbool (:show-separators p true)))))
              :apply  (fn [w p changed]
                        (when (contains? changed :selection-mode)
                          (g/list-box-set-selection-mode w
                            (get g/selection-mode (:selection-mode p :single) 1)))
                        (when (contains? changed :show-separators)
                          (g/list-box-set-show-separators w
                            (g/->gbool (:show-separators p true))))
                        (when (contains? changed :selected)
                          (select-list-row! w p)))
              :append (fn [parent child _props] (g/list-box-append parent child))
              ;; A bare child (anything but a :list-box-row) is wrapped by GTK
              ;; in a GtkListBoxRow, and gtk_list_box_remove takes only that
              ;; row: given the child itself it warns "Tried to remove
              ;; non-child" and does nothing. So rows piled up -- a list
              ;; re-rendered with new items kept the old ones on top, and
              ;; :selected counted into the stale rows. (gtk_flow_box_remove
              ;; unwraps for itself; this one does not.)
              :remove (fn [parent child _props]
                        (let [up (g/widget-get-parent child)
                              row (if (= (ffi/address up) (ffi/address parent)) child up)]
                          (g/list-box-remove parent row)))
              :after-children (fn [w p] (select-list-row! w p))}

   ;; One selectable row of a :list-box. A plain widget can be appended
   ;; directly -- GTK wraps it -- but then :selectable/:activatable per row
   ;; are not addressable, so the gallery uses real rows.
   :list-box-row {:ctor   (fn [p]
                            (doto (g/list-box-row-new)
                              (g/list-box-row-set-selectable
                                (g/->gbool (:selectable p true)))
                              (g/list-box-row-set-activatable
                                (g/->gbool (:activatable p true)))))
                  :apply  (fn [w p changed]
                            (when (contains? changed :selectable)
                              (g/list-box-row-set-selectable w
                                (g/->gbool (:selectable p true))))
                            (when (contains? changed :activatable)
                              (g/list-box-row-set-activatable w
                                (g/->gbool (:activatable p true)))))
                  :append (fn [parent child _props] (g/list-box-row-set-child parent child))
                  :remove (fn [parent _child _props] (g/list-box-row-set-child parent nil))}

   ;; The grid-of-cards sibling of :list-box: children flow into columns.
   ;; GTK's own max-children-per-line default is 7 (min is 0), documented
   ;; rather than silently inherited. :selected takes an index or a vector of
   ;; indices (with :selection-mode :multiple), same build/change split as
   ;; :list-box; :on-selected on a flow box delivers the vector in multiple
   ;; mode, else the single index.
   :flow-box {:ctor   (fn [p]
                        (doto (g/flow-box-new)
                          (g/flow-box-set-selection-mode
                            (get g/selection-mode (:selection-mode p :single) 1))
                          (g/flow-box-set-min-children-per-line
                            (int (:min-children-per-line p 0)))
                          (g/flow-box-set-max-children-per-line
                            (int (:max-children-per-line p 7)))
                          (g/flow-box-set-row-spacing (int (:row-spacing p 0)))
                          (g/flow-box-set-column-spacing (int (:column-spacing p 0)))
                          (g/flow-box-set-homogeneous
                            (g/->gbool (:homogeneous p false)))))
              :apply  (fn [w p changed]
                        (when (contains? changed :selection-mode)
                          (g/flow-box-set-selection-mode w
                            (get g/selection-mode (:selection-mode p :single) 1)))
                        (when (contains? changed :min-children-per-line)
                          (g/flow-box-set-min-children-per-line w
                            (int (:min-children-per-line p 0))))
                        (when (contains? changed :max-children-per-line)
                          (g/flow-box-set-max-children-per-line w
                            (int (:max-children-per-line p 7))))
                        (when (contains? changed :row-spacing)
                          (g/flow-box-set-row-spacing w (int (:row-spacing p 0))))
                        (when (contains? changed :column-spacing)
                          (g/flow-box-set-column-spacing w (int (:column-spacing p 0))))
                        (when (contains? changed :homogeneous)
                          (g/flow-box-set-homogeneous w
                            (g/->gbool (:homogeneous p false))))
                        (when (contains? changed :selected)
                          (select-flow-children! w p)))
              :append (fn [parent child _props] (g/flow-box-insert parent child -1))
              :remove (fn [parent child _props] (g/flow-box-remove parent child))
              :after-children (fn [w p] (select-flow-children! w p))}

   ;; One cell of a :flow-box. Rows are created by :flow-box itself when a
   ;; bare widget is appended, but a real child is needed when the cell needs
   ;; its own props; it takes exactly one child widget.
   :flow-box-child {:ctor   (fn [_] (g/flow-box-child-new))
                    :apply  (fn [_ _ _] nil)
                    :append (fn [parent child _props] (g/flow-box-child-set-child parent child))
                    :remove (fn [parent _child _props] (g/flow-box-child-set-child parent nil))}

   ;; Pages that switch as a unit. A child becomes a page by its :name;
   ;; :title/:icon are what a switcher or sidebar shows, and they live on the
   ;; child props because GtkStack mints its own GtkStackPage at append --
   ;; the same child-prop-at-append rule as :grid cells. :visible-child is
   ;; the page's NAME; it lands in :after-children (build) and :apply
   ;; (change), and an unknown name is skipped rather than warned about:
   ;; :apply runs before structure, so the page may be this render's and not
   ;; added yet. The transition props keep GTK's own defaults (200 ms, both
   ;; homogeneities true, :none).
   :stack {:ctor   (fn [p]
                     (doto (g/stack-new)
                       (g/stack-set-transition-type
                         (get g/stack-transition (:transition-type p :none) 0))
                       (g/stack-set-transition-duration
                         (int (:transition-duration p 200)))
                       (g/stack-set-hhomogeneous
                         (g/->gbool (get p :hhomogeneous true)))
                       (g/stack-set-vhomogeneous
                         (g/->gbool (get p :vhomogeneous true)))))
            :apply  (fn [w p changed]
                      (when (contains? changed :transition-type)
                        (g/stack-set-transition-type w
                          (get g/stack-transition (:transition-type p :none) 0)))
                      (when (contains? changed :transition-duration)
                        (g/stack-set-transition-duration w
                          (int (:transition-duration p 200))))
                      (when (contains? changed :hhomogeneous)
                        (g/stack-set-hhomogeneous w
                          (g/->gbool (get p :hhomogeneous true))))
                      (when (contains? changed :vhomogeneous)
                        (g/stack-set-vhomogeneous w
                          (g/->gbool (get p :vhomogeneous true))))
                      (when (contains? changed :visible-child)
                        (when-let [n (:visible-child p)]
                          (when-not (g/null? (g/stack-get-child-by-name w (str n)))
                            (g/stack-set-visible-child-name w (str n))))))
            :append (fn [parent child props]
                      (if-let [n (:name props)]
                        (do
                          (g/stack-add-titled parent child (str n) (str (:title props "")))
                          (when-let [i (:icon props)]
                            (let [page (g/stack-get-page parent child)]
                              (when (not (g/null? page))
                                (g/stack-page-set-icon-name page (str i))))))
                        (g/stack-add-child parent child)))
            :remove (fn [parent child _props] (g/stack-remove parent child))
            :after-children (fn [w p]
                              (when-let [n (:visible-child p)]
                                (when-not (g/null? (g/stack-get-child-by-name w (str n)))
                                  (g/stack-set-visible-child-name w (str n)))))}

   ;; The content holder for one :stack page. :name/:title/:icon are read by
   ;; the :stack's append, not here -- this tag exists so the page content
   ;; can hold more than one widget, like a plain vbox.
   :stack-page (box-spec g/VERTICAL)

   ;; The row of pills under a :stack. :stack names the stack's :ref (see
   ;; gtkiccup.refs); the stack may build after the switcher, so the binding
   ;; is retried in :after-children -- late siblings are normal (the rule
   ;; :view-switcher follows).
   :stack-switcher {:ctor  (fn [p]
                             (doto (g/stack-switcher-new)
                               (g/stack-switcher-set-stack (stack-of-ref (:stack p)))))
                    :apply (fn [w p changed]
                             ;; dropping :stack means unbound, not "keep the old one"
                             (when (contains? changed :stack)
                               (if (contains? p :stack)
                                 (when-let [s (stack-of-ref (:stack p))]
                                   (g/stack-switcher-set-stack w s))
                                 (g/stack-switcher-set-stack w nil))))
                    :after-children (fn [w p]
                                      (when (g/null? (g/stack-switcher-get-stack w))
                                        (when-let [s (stack-of-ref (:stack p))]
                                          (g/stack-switcher-set-stack w s))))}

   ;; The list beside a :stack, same binding rule. GtkStackSidebar still
   ;; ships in this GTK4 build; where it does not, gtkiccup.adw's split-view
   ;; + view-switcher is the modern shape.
   :stack-sidebar {:ctor  (fn [p]
                            (doto (g/stack-sidebar-new)
                              (g/stack-sidebar-set-stack (stack-of-ref (:stack p)))))
                   :apply (fn [w p changed]
                            (when (contains? changed :stack)
                              (if (contains? p :stack)
                                (when-let [s (stack-of-ref (:stack p))]
                                  (g/stack-sidebar-set-stack w s))
                                (g/stack-sidebar-set-stack w nil))))
                   :after-children (fn [w p]
                                     (when (g/null? (g/stack-sidebar-get-stack w))
                                       (when-let [s (stack-of-ref (:stack p))]
                                         (g/stack-sidebar-set-stack w s))))}

   ;; Tabs. A child is a page; :tab-label on the child becomes a fresh
   ;; GtkLabel tab at append (child-prop-at-append again). :page is the
   ;; index of the visible tab, set in :after-children at build and :apply
   ;; on change -- out-of-range is left to GTK, which ignores it.
   ;; :on-switch-page delivers the new index; clicking a real tab drives it.
   :notebook {:ctor   (fn [p]
                        (doto (g/notebook-new)
                          (g/notebook-set-tab-pos
                            (get g/position (:tab-pos p :top) 2))))
              :apply  (fn [w p changed]
                        (when (contains? changed :tab-pos)
                          (g/notebook-set-tab-pos w
                            (get g/position (:tab-pos p :top) 2)))
                        (when (contains? changed :page)
                          (when-let [n (:page p)]
                            (when (and (int? n) (>= n 0))
                              (g/notebook-set-current-page w n)))))
              :append (fn [parent child props]
                        (g/notebook-append-page parent child
                          (when-let [t (:tab-label props)]
                            (g/label-new (str t)))))
              :remove (fn [parent child _props]
                        (g/notebook-remove-page parent (g/notebook-page-num parent child)))
              :after-children (fn [w p]
                                (when-let [n (:page p)]
                                  (when (and (int? n) (>= n 0))
                                    (g/notebook-set-current-page w n))))}

   ;; The content holder for one :notebook tab; :tab-label is read by the
   ;; notebook's append.
   :notebook-page (box-spec g/VERTICAL)

   ;; The push-button that stays down -- GtkToggleButton, distinct from
   ;; :check (GtkCheckButton) per the signed-off table. Same label/icon/
   ;; has-frame shape as :button; :on-toggle dispatches on the GType and
   ;; guards :active like :check does, so a click is never fought.
   :toggle {:text-prop :label
            :ctor  (fn [p]
                     (let [w (g/toggle-button-new-with-label (str (:label p "")))]
                       (g/button-set-has-frame w (g/->gbool (:has-frame p true)))
                       (when-let [i (:icon p)] (g/button-set-icon-name w i))
                       (g/toggle-button-set-active w (g/->gbool (:active p)))
                       w))
            :apply (fn [w p changed]
                     (when (contains? changed :label)
                       (g/button-set-label w (str (:label p ""))))
                     (when (contains? changed :icon)
                       (g/button-set-icon-name w (:icon p)))
                     (when (contains? changed :has-frame)
                       (g/button-set-has-frame w (g/->gbool (:has-frame p true))))
                     (when (contains? changed :active)
                       (let [v (g/->gbool (:active p))]
                         (when (not= v (g/toggle-button-get-active w))
                           (g/toggle-button-set-active w v)))))}

   ;; The sliding on/off control. :active is written only when it really
   ;; differs, so a drag is not fought; :on-toggle reads it as a property
   ;; notification (GtkSwitch has no "toggled" signal).
   :switch {:ctor  (fn [p] (doto (g/switch-new)
                             (g/switch-set-active (g/->gbool (:active p)))))
            :apply (fn [w p changed]
                     (when (contains? changed :active)
                       (let [v (g/->gbool (:active p))]
                         (when (not= v (g/switch-get-active w))
                           (g/switch-set-active w v)))))}

   ;; The popup-slider button -- the volume-control shape. GtkScaleButton
   ;; (not the deprecated VolumeButton subclass the PR reached for: same
   ;; API, no warning). Range props keep the :scale/:scrollbar names
   ;; (:min :max :step, default 0/100/1 -- a zero :step is coerced to 1,
   ;; the GtkScale assertion rule); :icons replaces the popup's icon row,
   ;; :value the thumb. :on-value-changed reports the double; it dispatches
   ;; on the GType against the scrollbar case.
   :scale-button {:ctor  (fn [p]
                           (let [w (g/scale-button-new
                                      (double (:min p 0))
                                      (double (:max p 100))
                                      (let [s (double (:step p 1))]
                                        (if (zero? s) 1.0 s))
                                      nil)]
                             (when-let [icons (:icons p)] (set-scale-icons! w icons))
                             (when-let [v (:value p)]
                               (g/adjustment-set-value
                                 (g/scale-button-get-adjustment w) (double v)))
                             w))
                  :apply (fn [w p changed]
                           (when (contains? changed :icons)
                             (set-scale-icons! w (:icons p)))
                           (when (or (contains? changed :min)
                                     (contains? changed :max)
                                     (contains? changed :step))
                             ;; configure keeps the live value -- a drag in
                             ;; progress is not reset by moving the bounds
                             (let [a (g/scale-button-get-adjustment w)
                                   v (g/adjustment-get-value a)]
                               (g/adjustment-configure a v
                                 (double (:min p 0)) (double (:max p 100))
                                 (let [s (double (:step p 1))]
                                   (if (zero? s) 1.0 s))
                                 0.0 0.0)))
                           (when (contains? changed :value)
                             (let [a (g/scale-button-get-adjustment w)
                                   v (double (:value p 0))]
                               (when (not= v (g/adjustment-get-value a))
                                 (g/adjustment-set-value a v)))))}

   ;; A bar of actions with three slots. Children choose theirs by
   ;; :slot -- :start (default), :center (one widget), :end -- the same
   ;; shape as :center-box. :revealed (default true) slides the whole bar.
   :action-bar {:ctor   (fn [p]
                          (doto (g/action-bar-new)
                            (g/action-bar-set-revealed
                              (g/->gbool (get p :revealed true)))))
                :apply  (fn [w p changed]
                          (when (contains? changed :revealed)
                            (g/action-bar-set-revealed w
                              (g/->gbool (get p :revealed true)))))
                :append (fn [parent child props]
                          (case (:slot props :start)
                            :center (g/action-bar-set-center-widget parent child)
                            :end    (g/action-bar-pack-end parent child)
                            (g/action-bar-pack-start parent child)))
                :remove (fn [parent child props]
                          (if (= :center (:slot props :start))
                            (g/action-bar-set-center-widget parent nil)
                            (g/action-bar-remove parent child)))}

   ;; The min/max/close buttons GTK draws for a CSD, embeddable anywhere.
   ;; :side picks which cluster, :decoration-layout overrides what's in it
   ;; (a string like "close:"; nil means follow the theme).
   :window-controls {:ctor  (fn [p]
                              (doto (g/window-controls-new
                                      (get g/pack-type (:side p :start) 0))
                                (g/window-controls-set-decoration-layout
                                  (:decoration-layout p))))
                     :apply (fn [w p changed]
                              (when (contains? changed :side)
                                (g/window-controls-set-side w
                                  (get g/pack-type (:side p :start) 0)))
                              (when (contains? changed :decoration-layout)
                                (g/window-controls-set-decoration-layout
                                  w (:decoration-layout p))))}

   ;; Makes its single child draggable as if it were the title bar.
   :window-handle {:ctor   (fn [_] (g/window-handle-new))
                   :apply  (fn [_ _ _] nil)
                   :append (fn [parent child _props] (g/window-handle-set-child parent child))
                   :remove (fn [parent _child _props] (g/window-handle-set-child parent nil))}

   ;; The determinate bar. :fraction is 0.0..1.0; :text shows only when
   ;; :show-text is set.
   :progress-bar {:ctor  (fn [p]
                           (doto (g/progress-bar-new)
                             (g/progress-bar-set-fraction (double (:fraction p 0.0)))
                             (g/progress-bar-set-show-text (g/->gbool (:show-text p)))
                             (g/progress-bar-set-text (str (:text p "")))))
                  :apply (fn [w p changed]
                           (when (contains? changed :fraction)
                             (g/progress-bar-set-fraction w (double (:fraction p 0.0))))
                           (when (contains? changed :show-text)
                             (g/progress-bar-set-show-text w (g/->gbool (:show-text p))))
                           (when (contains? changed :text)
                             (g/progress-bar-set-text w (str (:text p "")))))}

   ;; A button that opens a URI. Clicking follows GTK's default (opens the
   ;; link); :visited repaints it as seen. :label is the shown text -- this
   ;; GTK's gtk_link_button_new_with_label takes (uri, label), so the label
   ;; goes through the button's "label" property instead.
   :link {:text-prop :label
          :ctor  (fn [p]
                   (let [w (g/link-button-new (str (:uri p "")))]
                     ;; without :label GTK shows the URI; keep that
                     (when (contains? p :label)
                       (g/object-set-string w "label" (str (:label p)) nil))
                     (when (:visited p) (g/link-button-set-visited w 1))
                     w))
          :apply (fn [w p changed]
                   (when (contains? changed :uri)
                     (g/link-button-set-uri w (str (:uri p ""))))
                   (when (contains? changed :label)
                     (g/button-set-label w (str (:label p (:uri p "")))))
                   (when (contains? changed :visited)
                     (g/link-button-set-visited w (g/->gbool (:visited p)))))}
                   
                      ;; The password field. A GtkEditable like :entry, so :value/:editable ride
                      ;; the editable interface and :on-change/:on-activate work unchanged; the
                      ;; placeholder has no setter of its own and goes through the property.
                      ;; :show-peek-icon toggles the eye that reveals the text.
                      :password-entry {:text-prop :value
                                       :ctor  (fn [p]
                                                (let [w (g/password-entry-new)]
                                                  (when-let [ph (:placeholder p)]
                                                    (g/object-set-string w "placeholder-text" ph nil))
                                                  (g/editable-set-text w (str (:value p "")))
                                                  (when (contains? p :editable)
                                                    (g/editable-set-editable w (g/->gbool (:editable p))))
                                                  (when (contains? p :show-peek-icon)
                                                    (g/password-entry-set-show-peek-icon w (g/->gbool (:show-peek-icon p))))
                                                  w))
                                       :apply (fn [w p changed]
                                                (when (contains? changed :placeholder)
                                                  (g/object-set-string w "placeholder-text" (str (:placeholder p "")) nil))
                                                (when (contains? changed :value)
                                                  (let [v (str (:value p ""))]
                                                    (when (not= v (g/editable-get-text w))
                                                      (g/editable-set-text w v))))
                                                (when (contains? changed :editable)
                                                  (g/editable-set-editable w (g/->gbool (get p :editable true))))
                                                (when (contains? changed :show-peek-icon)
                                                  (g/password-entry-set-show-peek-icon w (g/->gbool (:show-peek-icon p)))))}
                   
                      ;; The magnifier entry. Same editable props as :password-entry;
                      ;; :on-search-changed is the one its search UIs want.
                      :search-entry {:text-prop :value
                                     :ctor  (fn [p]
                                              (let [w (g/search-entry-new)]
                                                (when-let [ph (:placeholder p)]
                                                  (g/object-set-string w "placeholder-text" ph nil))
                                                (g/editable-set-text w (str (:value p "")))
                                                (when (contains? p :editable)
                                                  (g/editable-set-editable w (g/->gbool (:editable p))))
                                                w))
                                     :apply (fn [w p changed]
                                              (when (contains? changed :placeholder)
                                                (g/object-set-string w "placeholder-text" (str (:placeholder p "")) nil))
                                              (when (contains? changed :value)
                                                (let [v (str (:value p ""))]
                                                  (when (not= v (g/editable-get-text w))
                                                    (g/editable-set-text w v))))
                                              (when (contains? changed :editable)
                                                (g/editable-set-editable w (g/->gbool (get p :editable true)))))}
                   
                      ;; The label that becomes an entry where it is. :editing enters or leaves
                      ;; the mode; stopping commits (the flag GTK's own double-click path passes),
                      ;; and both edges are guarded so a re-render never fights an open editor.
                         :editable-label {:text-prop :value
                                          :ctor  (fn [p]
                                                   (let [w (g/editable-label-new (str (:value p "")))]
                                                     (when (contains? p :editable)
                                                       (g/editable-set-editable w (g/->gbool (:editable p))))
                                                     w))
                                          ;; start-editing at build would fire notify::editing before
                                          ;; the signal is connected (the ctor runs first), so the
                                          ;; entry into editing mode waits for after-children -- the
                                          ;; same slot :list-box :selected uses to deliver its build
                                          ;; selection through :on-selected
                                          :after-children (fn [w p]
                                                            (when (:editing p)
                                                              (g/editable-label-start-editing w)))
                                          :apply (fn [w p changed]
                                                (when (contains? changed :value)
                                                  (let [v (str (:value p ""))]
                                                    (when (not= v (g/editable-get-text w))
                                                      (g/editable-set-text w v))))
                                                (when (contains? changed :editable)
                                                  (g/editable-set-editable w (g/->gbool (get p :editable true))))
                                                (when (contains? changed :editing)
                                                  (when (not= (boolean (:editing p))
                                                              (g/<-gbool (g/editable-label-get-editing w)))
                                                    (if (:editing p)
                                                      (g/editable-label-start-editing w)
                                                      (g/editable-label-stop-editing w 1)))))}
                   
                      ;; The fill-the-space text widget: it rewraps on every allocation, so a
                      ;; narrow one grows taller instead of ellipsizing or cutting off -- the
                         ;; :min-chars/:nat-chars/:nat-lines are the size contract it negotiates
                         ;; with, and :text-overflow what it does when even that fails.
                      :inscription {:text-prop :text
                                    :ctor  (fn [p]
                                             (let [w (g/inscription-new (str (:text p "")))]
                                               (g/inscription-set-min-chars w (int (get p :min-chars 3)))
                                               (g/inscription-set-nat-chars w (int (get p :nat-chars 0)))
                                               (g/inscription-set-nat-lines w (int (get p :nat-lines 0)))
                                               (g/inscription-set-text-overflow w (get g/inscription-overflow (:text-overflow p) 0))
                                               (g/inscription-set-wrap-mode w (get g/wrap-mode (:wrap-mode p) 2))
                                               (g/inscription-set-xalign w (float (get p :xalign 0.0)))
                                               w))
                                    :apply (fn [w p changed]
                                             (when (contains? changed :text)
                                               (g/inscription-set-text w (str (:text p ""))))
                                             (when (contains? changed :min-chars)
                                               (g/inscription-set-min-chars w (int (get p :min-chars 3))))
                                             (when (contains? changed :nat-chars)
                                               (g/inscription-set-nat-chars w (int (get p :nat-chars 0))))
                                             (when (contains? changed :nat-lines)
                                               (g/inscription-set-nat-lines w (int (get p :nat-lines 0))))
                                             (when (contains? changed :text-overflow)
                                               (g/inscription-set-text-overflow w (get g/inscription-overflow (:text-overflow p) 0)))
                                             (when (contains? changed :wrap-mode)
                                               (g/inscription-set-wrap-mode w (get g/wrap-mode (:wrap-mode p) 2)))
                                             (when (contains? changed :xalign)
                                               (g/inscription-set-xalign w (float (get p :xalign 0.0)))))}
                   
                      ;; The number entry. The range arrives at construction (GTK makes the
                      ;; adjustment construct-only); moving the bounds later configures the
                      ;; adjustment in place, keeping the value, exactly like :scale does.
                      ;; With :digits 0 (the default) :on-value-changed reports an integer.
                      :spin-button {:ctor  (fn [p]
                                             (let [w (g/spin-button-new-with-range
                                                       (double (:min p 0))
                                                       (double (:max p 100))
                                                       (let [s (double (:step p 1))]
                                                         (if (zero? s) 1.0 s)))]
                                               (when-let [v (:value p)]
                                                 (g/spin-button-set-value w (double v)))
                                               (when (contains? p :digits)
                                                 (g/spin-button-set-digits w (int (:digits p))))
                                               (when (contains? p :numeric)
                                                 (g/spin-button-set-numeric w (g/->gbool (:numeric p))))
                                               (when (contains? p :wrap)
                                                 (g/spin-button-set-wrap w (g/->gbool (:wrap p))))
                                               w))
                                    :apply (fn [w p changed]
                                             (when (contains? changed :value)
                                               (when-let [v (:value p)]
                                                 ;; only write when it really differs: a drag or a
                                                 ;; step in progress must not be fought
                                                 (when (not= (double v) (g/spin-button-get-value w))
                                                   (g/spin-button-set-value w (double v)))))
                                             (when (or (contains? changed :min)
                                                       (contains? changed :max)
                                                       (contains? changed :step))
                                               (when-let [a (g/spin-button-get-adjustment w)]
                                                 (g/adjustment-configure a (g/adjustment-get-value a)
                                                                         (double (:min p 0)) (double (:max p 100))
                                                                         (let [s (double (:step p 1))]
                                                                           (if (zero? s) 1.0 s))
                                                                         (g/adjustment-get-page-increment a)
                                                                         (g/adjustment-get-page-size a))))
                                             (when (contains? changed :digits)
                                               (g/spin-button-set-digits w (int (get p :digits 0))))
                                             (when (contains? changed :numeric)
                                               (g/spin-button-set-numeric w (g/->gbool (:numeric p))))
                                                                       (when (contains? changed :wrap)
                                                                         (g/spin-button-set-wrap w (g/->gbool (:wrap p)))))}
                                             
                                                ;; The select-one control. :strings builds a GtkStringList model; changing
                                                ;; it resets the selection (GTK's own behavior on a new model), so the
                                                ;; current :selected is re-asserted right after. An out-of-range index is
                                                ;; clamped by GTK itself; a negative or absent one means "nothing yet"
                                                ;; (get-selected reports -1, and :on-selected delivers nil).
                                                :dropdown {:ctor  (fn [p]
                                                                    (let [w (g/drop-down-new nil nil)]
                                                                      (when-let [ss (:strings p)] (set-drop-down-strings! w ss))
                                                                      (when (and (int? (:selected p)) (>= (:selected p) 0))
                                                                        (g/drop-down-set-selected w (int (:selected p))))
                                                                      w))
                                                           :apply (fn [w p changed]
                                                                    (when (contains? changed :strings)
                                                                      (set-drop-down-strings! w (:strings p))
                                                                      (when (and (int? (:selected p)) (>= (:selected p) 0))
                                                                        (g/drop-down-set-selected w (int (:selected p)))))
                                                                    (when (contains? changed :selected)
                                                                      (when (and (int? (:selected p)) (>= (:selected p) 0))
                                                                        (g/drop-down-set-selected w (int (:selected p))))))}
                                             
                                                ;; The swatch that opens a GtkColorDialog. The dialog is built with the
                                                ;; button (its ctor takes it); the :dialog map tunes that dialog -- only
                                                ;; the keys you give, unset keeps GTK's own defaults (title "Select a
                                                ;; Color", alpha on). :rgba is a vector of four 0..1 floats; writing the
                                                ;; same vector again is skipped so the notify does not echo state back.
                                                :color-dialog-button {:ctor  (fn [p]
                                                                               (let [dlg (g/color-dialog-new)
                                                                                     w (g/color-dialog-button-new dlg)]
                                                                                 (apply-color-dialog-map! dlg (:dialog p))
                                                                                 (when-let [rgba (:rgba p)] (set-rgba! w rgba))
                                                                                 w))
                                                                      :apply (fn [w p changed]
                                                                               (when (contains? changed :dialog)
                                                                                 (let [d (g/color-dialog-button-get-dialog w)]
                                                                                   (when-not (g/null? d)
                                                                                     (apply-color-dialog-map! d (:dialog p)))))
                                                                               (when (contains? changed :rgba)
                                                                                 (when-let [rgba (:rgba p)]
                                                                                   (when (not= (mapv double rgba) (rgba-vec w))
                                                                                     (set-rgba! w rgba)))))}
                                             
                                                ;; The swatch that opens a GtkFontDialog. :font is a pango description
                                                ;; string ("Sans Bold 12"); GTK's default is "Sans 12".
                                                :font-dialog-button {:ctor  (fn [p]
                                                                              (let [dlg (g/font-dialog-new)
                                                                                    w (g/font-dialog-button-new dlg)]
                                                                                (when-let [t (:title (:dialog p))]
                                                                                  (g/font-dialog-set-title dlg (str t)))
                                                                                (when-let [f (:font p)] (set-font! w f))
                                                                                w))
                                                                     :apply (fn [w p changed]
                                                                              (when (contains? changed :dialog)
                                                                                (let [d (g/font-dialog-button-get-dialog w)]
                                                                                  (when (and (not (g/null? d)) (contains? (:dialog p) :title))
                                                                                    (g/font-dialog-set-title d (str (:title (:dialog p)))))))
                                                                              (when (contains? changed :font)
                                                                                (when-let [f (:font p)]
                                                                                  (when (not= (str f) (font-string w))
                                                                                    (set-font! w f)))))}
                                             
                                                ;; The emoji grid. Usually placed in a popover; here it is just the widget
                                                ;; -- pick one and :on-emoji-picked delivers the string.
                                                :emoji-chooser {:ctor  (fn [_p] (g/emoji-chooser-new))
                                                                :apply (fn [_w _p _changed] nil)}
                                             
                                                ;; The about window: not embeddable, so the tag renders a placeholder box
                                                ;; and stashes the real dialog on it (object-set-data-full with a destroy
                                                ;; notify that drops our ref). The dialog is modal and dies with the app
                                                ;; window; :open true presents it, false or the X hides it (close-request
                                                ;; is reported handled, so the dialog survives for the next open).
                                                :about-dialog {:ctor  (fn [p]
                                                                        (let [box (g/box-new 0 0)
                                                                              dlg (g/about-dialog-new)]
                                                                          (g/object-ref-sink dlg)
                                                                          (g/window-set-modal dlg 1)
                                                                          (when-let [win (:window @current)]
                                                                            (g/window-set-transient-for dlg win))
                                                                          (g/window-set-destroy-with-parent dlg 1)
                                                                          (g/object-set-data-full box about-key dlg @unref-notify)
                                                                          (apply-about! dlg p (set (keys p)))
                                                                          (when (:open p) (g/window-present dlg))
                                                                          box))
                                                               :apply (fn [w p changed]
                                                                        (when-let [dlg (about-dialog-of w)]
                                                                          (apply-about! dlg p changed)
                                                                          (when (contains? changed :open)
                                                                            (if (:open p)
                                                                              (g/window-present dlg)
                                                                              (g/widget-set-visible dlg (g/->gbool false))))))}
                                             
                                                ;; The sliding search strip: one child (the entry), and the mode prop
                                                ;; slides it in and out. :show-close-button adds the X that turns the mode
                                                ;; off; the pair is the standard keyboard-driven search affordance.
                                                :search-bar {:ctor  (fn [p]
                                                                      (let [w (g/search-bar-new)]
                                                                        (g/search-bar-set-search-mode w (g/->gbool (:search-mode p false)))
                                                                        (g/search-bar-set-show-close-button w (g/->gbool (get p :show-close-button true)))
                                                                        w))
                                                             :apply (fn [w p changed]
                                                                      (when (contains? changed :search-mode)
                                                                        (g/search-bar-set-search-mode w (g/->gbool (:search-mode p false))))
                                                                      (when (contains? changed :show-close-button)
                                                                        (g/search-bar-set-show-close-button w (g/->gbool (get p :show-close-button true)))))
                                                             :append (fn [parent child _props] (g/search-bar-set-child parent child))
                                                             :remove (fn [parent _child _props] (g/search-bar-set-child parent nil))}}))

(defn register-widget!
  "Adds or replaces a widget spec. This is how an optional namespace extends the
   set of tags without core needing to know about it."
  [tag spec]
  (swap! widgets assoc tag spec)
  tag)

(defn register-signal!
  "Adds an :on-* prop. `signal` is the GTK signal name; `invoke` is
   (fn [user-fn widget raw-args] ...) and decides what the handler receives.

   `opts` is optional and carries what the callback's C signature has to be:
   :argtypes (default the two pointers every signal starts with) and :rettype
   (default :void). Signals that pass more than a widget and an event -- the
   change-value of a range, say -- need the right argtypes, because a closure
   reads its arguments by position and cannot guess them."
  ([prop signal invoke] (register-signal! prop signal invoke nil))
  ([prop signal invoke opts]
   (swap! signals assoc prop (merge {:signal signal :invoke invoke} opts))
   prop))

;; The signal that tells the app the user moved a slider. Its arguments are
;; (range, scroll-type, value, data), and returning nothing (which becomes 0,
;; i.e. "not handled") lets GTK move the knob itself -- the state catches up on
;; the next render, so a drag is never fought by the app.
(register-signal!
  :on-change-value "change-value"
  (fn [f _w args] (f (double (nth args 2))))
  {:argtypes [:pointer :int :double :pointer] :rettype :int})
