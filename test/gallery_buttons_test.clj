;; Gallery port batch 4 -- buttons/toggles/chrome + status: :toggle :switch
;; :scale-button :action-bar :window-controls :window-handle :progress-bar
;; :link. Signals are driven through real setters (toggle/set-active/
;; adjustment-set-value) -- never emitted by hand.
(require '[babashka.ffi :as ffi :refer [defcfn]]
         '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g])
(defcfn button-get-child "gtk_button_get_child" [:pointer] :pointer)
(defcfn toggle-button-set-active "gtk_toggle_button_set_active" [:pointer :int] :void)
(defcfn switch-set-active "gtk_switch_set_active" [:pointer :int] :void)
(defcfn adjustment-get-lower "gtk_adjustment_get_lower" [:pointer] :double)
(defcfn adjustment-get-upper "gtk_adjustment_get_upper" [:pointer] :double)
(defcfn adjustment-set-value "gtk_adjustment_set_value" [:pointer :double] :void)
(defcfn action-bar-get-center-widget "gtk_action_bar_get_center_widget" [:pointer] :pointer)
(defcfn action-bar-get-revealed "gtk_action_bar_get_revealed" [:pointer] :int)
(defcfn window-controls-get-side "gtk_window_controls_get_side" [:pointer] :int)
(defcfn window-controls-get-decoration-layout "gtk_window_controls_get_decoration_layout" [:pointer] :string)
(defcfn progress-bar-get-fraction "gtk_progress_bar_get_fraction" [:pointer] :double)
(defcfn progress-bar-get-show-text "gtk_progress_bar_get_show_text" [:pointer] :int)
(defcfn progress-bar-get-text "gtk_progress_bar_get_text" [:pointer] :string)
(defcfn link-button-get-visited "gtk_link_button_get_visited" [:pointer] :int)
(defcfn widget-get-parent "gtk_widget_get_parent" [:pointer] :pointer)
(defcfn object-get-string "g_object_get" [:pointer :string :& :pointer :pointer] :void)

;; a string property read back through the GObject property system -- the
;; only honest way to see a GtkLinkButton's label in this GTK (its internal
;; label child reads back garbage through the FFI, measured)
(defn prop-str [w name]
  (with-open [a (ffi/confined-arena)]
    (let [p (ffi/alloc a :pointer)]
      (object-get-string w name p nil)
      (when (pos? (ffi/read p :long))
        (ffi/ptr->string (ffi/read p :pointer))))))

(g/gtk-init)
(def normalize @#'ui/normalize)
(def reconcile @#'ui/reconcile)
(def root-spec (@#'ui/root-spec ui/default-window))
(def win ((:ctor ui/default-window)))

(defn node [t & path] (get-in t (interleave (repeat :children) path)))

(println "1) :toggle is a GtkToggleButton with :label :active; setter drives :on-toggle")
(def tog (atom :unset))
(def tv (reconcile root-spec win nil
                   (normalize (vec (list :toggle {:label "Loud" :active false
                                                  :on-toggle (fn [b] (reset! tog b))})))))
(def tb (:widget tv))
(assert (= "GtkToggleButton" (g/type-name-from-instance tb)))
(assert (= "Loud" (g/label-get-text (button-get-child tb))) "label")
(assert (= 0 (g/toggle-button-get-active tb)) "starts up")
(toggle-button-set-active tb 1)
(assert (= 1 (g/toggle-button-get-active tb)))
(assert (true? @tog) ":on-toggle delivered true")
(println "   -> toggled through the real setter, handler saw true")

(println "2) :toggle :active change on re-render lands (guarded)")
;; the setter in step 1 left the widget down while the tree still says false;
;; writing true matches it (guard skips the write), writing false then moves
;; it -- the guarded :apply path
(def t1 (reconcile root-spec win tv
                   (normalize (vec (list :toggle {:label "Loud" :active true
                                                  :on-toggle (fn [b] (reset! tog b))})))))
(assert (= 1 (g/toggle-button-get-active tb)) "matching value: no fight")
(reconcile root-spec win t1
           (normalize (vec (list :toggle {:label "Loud" :active false
                                          :on-toggle (fn [b] (reset! tog b))}))))
(assert (= 0 (g/toggle-button-get-active tb)) "prop change un-toggles")
(assert (false? @tog) "the notify of that change delivered false")
(println "   -> re-render moved it back, handler kept in sync")

(println "3) :switch is a GtkSwitch; :active at build, notify drives :on-toggle")
(def sw (atom :unset))
(def sv (reconcile root-spec win nil
                   (normalize (vec (list :switch {:active true
                                                  :on-toggle (fn [b] (reset! sw b))}))))
)
(def sb (:widget sv))
(assert (= "GtkSwitch" (g/type-name-from-instance sb)))
(assert (= 1 (g/switch-get-active sb)) "active at build")
(switch-set-active sb 0)
(assert (false? @sw) ":on-toggle arrived as a property notify")
(println "   -> on from the start, notify of the setter delivered false")

(println "4) :scale-button gets its range, :value lands, :on-value-changed fires")
(def sval (atom :unset))
(def qv (reconcile root-spec win nil
                   (normalize (vec (list :scale-button {:min 10 :max 90 :step 5 :value 30
                                                        :on-value-changed (fn [v] (reset! sval v))})))))
(def qb (:widget qv))
(assert (= "GtkScaleButton" (g/type-name-from-instance qb)))
(def adj (g/scale-button-get-adjustment qb))
(assert (not (g/null? adj)) "the button carries an adjustment")
(assert (= 10.0 (adjustment-get-lower adj)) "min")
(assert (= 90.0 (adjustment-get-upper adj)) "max")
(assert (= 30.0 (g/adjustment-get-value adj)) "value landed")
(adjustment-set-value adj 62.5)
(assert (= 62.5 @sval) ":on-value-changed delivered the double")
(println "   -> 10..90 with value 30, change to 62.5 reported")

(println "5) :action-bar packs :start/:center/:end and :revealed")
(def av (reconcile root-spec win nil
                   (normalize '[:action-bar {:revealed false}
                                [:button {:label "left"}]
                                [:button {:slot :center :label "mid"}]
                                [:button {:slot :end :label "right"}]])))
(def ab (:widget av))
(assert (= "GtkActionBar" (g/type-name-from-instance ab)))
(assert (= 0 (action-bar-get-revealed ab)) "revealed false")
(assert (= "GtkButton" (g/type-name-from-instance (action-bar-get-center-widget ab)))
        "center widget set")
;; pack-start/end bury the child (internal box -> center-box -> revealer ->
;; bar), so prove placement by walking up to the bar; the center getter is
;; the direct slot proof
(defn under? [w anc]
  (loop [x (widget-get-parent w)]
    (cond (g/null? x) false
          (= x anc) true
          :else (recur (widget-get-parent x)))))
(assert (under? (:widget (node av 0)) ab) "start child packed under the bar")
(assert (under? (:widget (node av 2)) ab) "end child packed under the bar")
(println "   -> three slots filled, bar hidden")

(println "6) :window-controls :side and :decoration-layout")
(def cv (reconcile root-spec win nil
                   (normalize '[:window-controls {:side :end :decoration-layout "close:"}])))
(def cw (:widget cv))
(assert (= "GtkWindowControls" (g/type-name-from-instance cw)))
(assert (= 1 (window-controls-get-side cw)) "side end")
(assert (= "close:" (window-controls-get-decoration-layout cw)) "layout")
(println "   -> end cluster with the close button only")

(println "7) :window-handle parents its single child")
(def hv (reconcile root-spec win nil
                   (normalize '[:window-handle {} [:label "drag me"]])))
(def hw (:widget hv))
(assert (= "GtkWindowHandle" (g/type-name-from-instance hw)))
(assert (= "GtkLabel" (g/type-name-from-instance (g/window-handle-get-child hw))) "child")
(println "   -> child sits on the handle")

(println "8) :progress-bar fraction/text/show-text")
(def pv (reconcile root-spec win nil
                   (normalize '[:progress-bar {:fraction 0.75 :text "loading" :show-text true}])))
(def pb (:widget pv))
(assert (= "GtkProgressBar" (g/type-name-from-instance pb)))
(assert (= 0.75 (progress-bar-get-fraction pb)) "fraction")
(assert (= 1 (progress-bar-get-show-text pb)) "show-text")
(assert (= "loading" (progress-bar-get-text pb)) "text")
(println "   -> 75% with caption")

(println "9) :link carries :uri, :label; :visited lands")
(def lv (reconcile root-spec win nil
                   (normalize '[:link {:label "docs" :uri "https://example.com" :visited true}])))
(def lb (:widget lv))
(assert (= "GtkLinkButton" (g/type-name-from-instance lb)))
(assert (= "https://example.com" (g/link-button-get-uri lb)) "uri")
(assert (= "docs" (prop-str lb "label")) "label") ; the internal label child reads
           ; back garbage through the FFI (measured); the property is the honest check
(assert (= 1 (link-button-get-visited lb)) "visited")
(println "   -> uri, label and visited all land")

;; without :label GTK shows the URI. The ctor used to write "" over it, and
;; dropping the label later left an empty button too.
(let [bare (:widget (reconcile root-spec ((:ctor ui/default-window)) nil
                               (normalize (quote [:link {:uri "https://example.org"}]))))
      t1   (reconcile root-spec win lv (normalize (quote [:link {:uri "https://example.com"}])))]
  (println "   -> no :label:" (prop-str bare "label") "| label dropped:" (prop-str (:widget t1) "label"))
  (assert (= "https://example.org" (prop-str bare "label")) "a bare link should show its URI")
  (assert (= "https://example.com" (prop-str (:widget t1) "label")) "a dropped label should give the URI back"))

(g/window-destroy win)
(println "ALL OK")
(System/exit 0)
