;; :on-mouse-press. The wiring is checked with emitted signals, like
;; input_test does for keys. What an emit cannot show -- the button number, and
;; who gets the press first -- is checked with a real virtual mouse, which only
;; exists inside the headless cage (scripts/wl_pointer.clj).
(require '[babashka.ffi :as ffi :refer [defcfn]]
         '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g]
         '[gtkiccup.ratom :as r] '[gtkiccup.refs :as refs]
         '[wl-pointer :as mouse])
(defcfn emit "g_signal_emit_by_name" [:pointer :string :&] :void)
(defcfn mapped "gtk_widget_get_mapped" [:pointer] :int)
(defcfn type-name "g_type_name_from_instance" [:pointer] :string)
(defcfn ctrl-phase "gtk_event_controller_get_propagation_phase" [:pointer] :int)
(defcfn state-flags "gtk_widget_get_state_flags" [:pointer] :int)
(defcfn compute-bounds "gtk_widget_compute_bounds" [:pointer :pointer :pointer] :int)

(def state (r/atom {:row? true}))
(def seen (atom []))
(defn note [k] (fn [e] (swap! seen conj [k e])))

(defn view []
  [:vbox {:ref "root" :on-mouse-press (note :root)}
   (when (:row? @state)
     [:hbox {:ref "row" :height 100 :on-mouse-press (note :row)}
      [:label {:ref "text" :width 200} "a row"]
      [:button {:ref "button" :width 200 :label "inside"
                :on-click #(swap! seen conj [:click])}]])
   [:hbox {:ref "around" :on-mouse-press (note :after)
           :on-mouse-press-capture (note :before)}
    [:entry {:ref "entry" :width 200}]
    [:label {:ref "plain" :width 200} "a label"]]])

;; no titlebar, so the content starts at 0,0 of the output
(def th (future (ui/run #'view :title "mouse test" :width 600 :height 300
                        :window ui/chromeless-window)))
(defn on [f] (ui/on-gtk-thread! f))
(defn until! [what f]
  (let [end (+ (System/currentTimeMillis) 5000)]
    (loop []
      (cond (on f) true
            (> (System/currentTimeMillis) end)
            (throw (ex-info (str "never: " what) {:seen @seen}))
            :else (do (Thread/sleep 20) (recur))))))

(loop [i 0] (when (and (nil? (:tree @ui/current)) (< i 200)) (Thread/sleep 25) (recur (inc i))))
(until! "mapped" #(= 1 (mapped (refs/resolve "button"))))

(println "1) a click gesture, on the widget itself, in the bubble phase")
(def ctrls (filter #(= :on-mouse-press (:prop %)) @ui/controllers))
(assert (= 3 (count ctrls)))
(def row-ctrl (first (filter #(= (ffi/address (:host %)) (ffi/address (refs/resolve "row"))) ctrls)))
(assert row-ctrl "the row's gesture is not on the row")
(assert (= "GtkGestureClick" (on #(type-name (:controller row-ctrl)))))
(assert (= (:bubble g/phase) (on #(ctrl-phase (:controller row-ctrl)))))

(let [before (filter #(= :on-mouse-press-capture (:prop %)) @ui/controllers)]
  (assert (= 1 (count before)))
  (assert (= (:capture g/phase) (on #(ctrl-phase (:controller (first before)))))))

(println "2) the handler gets a map")
(on #(emit (:controller row-ctrl) "pressed" (int 2) 3.5 4.5))
;; no press is going on, so there is no current button: 0
(assert (= [[:row {:button 0 :n-press 2 :x 3.5 :y 4.5}]] @seen) (str @seen))

(if-not (System/getenv "GTKICCUP_HEADLESS")
  (println "3-6) skipped: a virtual mouse is only for the headless cage (bb test)")
  (let [m (mouse/connect!)
        size (on #(vector (g/widget-get-width (:window @ui/current))
                          (g/widget-get-height (:window @ui/current))))
        point! (fn [ref]
                 ;; graphene_rect_t: x y width height, four floats
                 (let [[x y w h]
                       (on #(with-open [a (ffi/confined-arena)]
                              (let [b (ffi/alloc a [:array :float 4])]
                                (compute-bounds (refs/resolve ref) (:window @ui/current) b)
                                (ffi/read b [:array :float 4]))))]
                   ;; move until GTK shows the widget hovered (PRELIGHT, 2): GTK
                   ;; learns of the new mouse a moment after it was plugged in,
                   ;; and a click before that goes nowhere
                   (until! (str "the mouse is over " ref)
                           (let [i (atom 0)]
                             #(do (apply mouse/move! m (+ x (/ w 2) (rem (swap! i inc) 2))
                                         (+ y (/ h 2)) size)
                                  (bit-test (state-flags (refs/resolve ref)) 1))))))
        press! (fn [ref button n]
                 (reset! seen [])
                 (point! ref)
                 (mouse/click! m button)
                 (until! (str button " on " ref) #(>= (count @seen) n))
                 (mapv (fn [[k e]] (if e [k (:button e)] [k])) @seen))]
    (println "3) real presses carry GTK's button number, the inner widget first")
    (doseq [[b n] [[:left 1] [:middle 2] [:right 3] [:back 8] [:forward 9]]]
      (let [got (press! "text" b 2)]
        (println "  " b "->" got)
        (assert (= [[:row n] [:root n]] got))))

    (println "4) a press on a button reaches the row around it too, left included")
    ;; GtkButton claims the click at the release, so the press is not its own.
    ;; Documented: a row that acts on left presses hears its buttons' as well.
    (assert (= [[:row 1] [:root 1] [:click]] (press! "button" :left 3)))
    (assert (= [[:row 8] [:root 8]] (press! "button" :back 2)))

    (println "5) -capture hears a press first, and over an entry it is the only one")
    (assert (= [[:before 8] [:after 8] [:root 8]] (press! "plain" :back 3)))
    ;; the plain label's press afterwards shows that no late one came in
    (doseq [[b n] [[:left 1] [:back 8]]]
      (let [got (press! "entry" b 1)]
        (println "  " b "over the entry ->" got)
        (point! "plain")
        (assert (= [:before n] (first got)))
        (assert (= [[:before n]] (mapv (fn [[k e]] [k (:button e)]) @seen)) (str @seen))))

    (println "6) the gesture goes with its widget; the root's still works")
    (swap! state assoc :row? false)
    (until! "the row went" #(nil? (refs/resolve "row")))
    (assert (= [[:root 8]] (press! "root" :back 1)))
    (mouse/close! m)))

(ui/close!)
(deref th 3000 nil)
(println "ALL OK")
(System/exit 0)
