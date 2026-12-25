;; :popover, against a presented window: it opens from its :menu-button, a
;; click inside closes it when :close-on-click says so (after the handler, even
;; one that throws), and ui/popdown! closes it from code.
(require '[babashka.ffi :as ffi :refer [defcfn]]
         '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g] '[gtkiccup.ratom :as r]
         '[gtkiccup.refs :as refs] '[wl-pointer :as mouse])
(defcfn emit "g_signal_emit_by_name" [:pointer :string :&] :void)
(defcfn mapped "gtk_widget_get_mapped" [:pointer] :int)
(defcfn popup "gtk_menu_button_popup" [:pointer] :void)
(defcfn pop-child "gtk_popover_get_child" [:pointer] :pointer)
(defcfn button-label "gtk_button_get_label" [:pointer] :string)
(defcfn type-name "g_type_name_from_instance" [:pointer] :string)

(defcfn state-flags "gtk_widget_get_state_flags" [:pointer] :int)
(defcfn compute-bounds "gtk_widget_compute_bounds" [:pointer :pointer :pointer] :int)
(defcfn native-surface "gtk_native_get_surface" [:pointer] :pointer)
(defcfn native-offset "gtk_native_get_surface_transform" [:pointer :pointer :pointer] :void)
(defcfn popup-x "gdk_popup_get_position_x" [:pointer] :int)
(defcfn popup-y "gdk_popup_get_position_y" [:pointer] :int)

(def state (r/atom {:close? true :n 0 :popover? true}))
(def seen (atom []))

(defn open? [] (= 1 (mapped (refs/resolve "pop"))))

(defn view []
  (let [{:keys [close? n popover?]} @state]
    [:vbox {}
     ;; a vector ref, as a list of rows would use
     [:menu-button {:ref ["menu" 1] :icon "view-more-symbolic"}
      (when popover?
        [:popover {:ref "pop" :close-on-click close?}
         [:vbox {}
          ;; a new :key per click: the row is REPLACED by the click's own
          ;; render, the case that would pull the widget from under the click
          [:button {:key n :ref "row" :label (str "row " n)
                    :on-click (fn []
                                (swap! seen conj (open?))
                                (swap! state update :n inc))}]
          [:button {:ref "bad" :label "bad"
                    :on-click (fn [] (throw (ex-info "row failed" {})))}]]])]
     [:button {:ref "outside" :label "outside" :on-click #(swap! seen conj :outside)}]]))

(def th (future (ui/run #'view :title "popover test" :width 300 :height 200
                        :window ui/chromeless-window)))

(defn on [f] (ui/on-gtk-thread! f))
(defn until!
  "Polls (f) on the GTK thread until it is truthy; fails the test after 5 s."
  [what f]
  (let [end (+ (System/currentTimeMillis) 5000)]
    (loop []
      (cond (on f) true
            (> (System/currentTimeMillis) end) (throw (ex-info (str "never: " what) {}))
            :else (do (Thread/sleep 20) (recur))))))
(defn click! [ref] (on #(emit (refs/resolve ref) "clicked")))

(loop [i 0] (when (and (nil? (:tree @ui/current)) (< i 200)) (Thread/sleep 25) (recur (inc i))))
(def mb (refs/resolve ["menu" 1]))
(defn open! []
  (on #(popup mb))
  (until! "the popover opened" open?))

(println "1) a :popover is what the menu button opens")
;; an xdg_popup needs a mapped parent
(until! "the window mapped" #(= 1 (mapped mb)))
(on (fn []
      (assert (= "GtkMenuButton" (type-name mb)) "a vector :ref resolves")
      (assert (= (ffi/address (refs/resolve "pop"))
                 (ffi/address (g/menu-button-get-popover mb))))
      (assert (= "GtkBox" (type-name (pop-child (refs/resolve "pop")))))
      (assert (not (open?)) "closed until asked")))
(open!)

(println "2) a click inside closes it, after the handler, three times over")
(dotimes [i 3]
  (when (pos? i) (open!))
  (click! "row")
  (until! "the click closed it" (complement open?))
  (until! "the row was replaced"
          #(= (str "row " (inc i)) (button-label (refs/resolve "row")))))
(assert (= [true true true] @seen) (str "the handler runs with the menu open: " @seen))

(println "3) also when the handler throws")
(open!)
(click! "bad")
(until! "closed after a failed handler" (complement open?))
(assert (= "row failed" (:message @ui/last-error)))

(println "4) a click outside any popover runs its handler and nothing else")
(open!)
(reset! seen [])
(click! "outside")
(assert (= [:outside] @seen))
(assert (on open?) "an emitted click elsewhere does not close it")

(println "5) popdown! by the button's name, by the popover's, and by none")
(on #(ui/popdown! ["menu" 1]))
(until! "closed through the button" (complement open?))
(open!)
(on #(ui/popdown! "pop"))
(until! "closed through the popover" (complement open?))
(on #(do (ui/popdown! "pop") (ui/popdown! "no such ref") (ui/popdown! "outside")))

(println "6) without :close-on-click it stays open; the prop is live")
(swap! state assoc :close? false)
(until! "the prop rendered" #(false? (get-in @ui/current [:tree :children 0 :children 0 :props :close-on-click])))
(open!)
(reset! seen [])
(click! "row")
(assert (= [true] @seen))
(Thread/sleep 300) ; nothing to wait FOR: give a wrong close the time to show
(assert (on open?) "a plain popover closed on a click inside")

(println "7) a popover removed while open goes, and a new one works")
(swap! state assoc :popover? false)
(until! "the button lost it" #(g/null? (g/menu-button-get-popover mb)))
(assert (nil? (refs/resolve "pop")))
(swap! state assoc :popover? true :close? true)
(until! "a new one is there" #(some? (refs/resolve "pop")))
(open!)
(click! "row")
(until! "the new one closes too" (complement open?))

(if-not (System/getenv "GTKICCUP_HEADLESS")
  (println "8) skipped: a virtual mouse is only for the headless cage (bb test)")
  (let [m    (mouse/connect!)
        n    (:n @state)
        size (on #(vector (g/widget-get-width (:window @ui/current))
                          (g/widget-get-height (:window @ui/current))))]
    (println "8) a real mouse click on a row runs it and closes the menu")
    (reset! seen [])
    (open!)
    ;; The popover is a surface of its own: its place on the window's surface,
    ;; plus where its content starts in it (the shadow), plus the row in that.
    ;; Asked anew each time, because the compositor places it a moment after it
    ;; opens. Until GTK shows the row hovered (PRELIGHT, 2), see mouse_test.
    (let [i (atom 0)]
      (until! "the mouse is over the row"
              #(with-open [a (ffi/confined-arena)]
                 (let [pop (refs/resolve "pop")
                       row (refs/resolve "row")
                       s   (native-surface pop)
                       b   (ffi/alloc a [:array :float 4])
                       dx  (ffi/alloc a :double)
                       dy  (ffi/alloc a :double)]
                   (compute-bounds row pop b)
                   (native-offset pop dx dy)
                   (let [[bx by w h] (ffi/read b [:array :float 4])]
                     (apply mouse/move! m
                            (+ (popup-x s) (ffi/read dx :double) bx (/ w 2)
                               (rem (swap! i inc) 2))
                            (+ (popup-y s) (ffi/read dy :double) by (/ h 2))
                            size))
                   (bit-test (state-flags row) 1)))))
    (mouse/click! m :left)
    (until! "the real click closed it" (complement open?))
    (assert (= [true] @seen) (str @seen))
    (assert (= (inc n) (:n @state)))
    (mouse/close! m)))

(ui/close!)
(deref th 3000 nil)
(println "ALL OK")
(System/exit 0)
