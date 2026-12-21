;; :list-view -- a virtualized list (a one-column GtkGridView) of hiccup rows. It must build widgets only
;; for the rows on screen, show the right item in each as it scrolls (GTK
;; reuses row widgets for other items), follow :items changes (one changed
;; item, items added at the end, a shorter list), run a row's event handler
;; with that row's item, and release every row when the list goes away (a :ref
;; inside a row is dropped). Needs a real window and a running main loop: GTK
;; builds rows while it lays the list out.
(require '[babashka.ffi :as ffi :refer [defcfn]]
         '[gtkiccup.core :as ui] '[gtkiccup.dev :as dev] '[gtkiccup.ffi :as g]
         '[gtkiccup.list-view :as lv] '[gtkiccup.refs :as refs])

(defcfn first-child "gtk_widget_get_first_child" [:pointer] :pointer)
(defcfn next-sibling "gtk_widget_get_next_sibling" [:pointer] :pointer)
(defcfn type-name "g_type_name_from_instance" [:pointer] :string)
(defcfn label-text "gtk_label_get_text" [:pointer] :string)
(defcfn mapped? "gtk_widget_get_mapped" [:pointer] :int)
(defcfn emit "g_signal_emit_by_name" [:pointer :string] :void)

(def items   (atom (mapv #(str "item " %) (range 1000))))
(def shown?  (atom true))
(def clicked (atom nil))

(defn row [item]
  [:hbox {:height 40}
   [:label {:ref (str "row-label-" item)} item]
   [:button {:label "go" :on-click #(reset! clicked item)}]])

(defn view []
  ;; the button comes first so the window's first focus lands on it: focus
  ;; that enters a list before GTK has laid it out leaves GTK 4.22 unable to
  ;; scroll it (docs/limitations.md)
  [:vbox {}
   [:button {:label "top"}]
   (when @shown?
     [:scrolled {:vexpand true}
      [:list-view {:items @items :row row}]])])

(def th (future (ui/run #'view :title "list-view test" :width 400 :height 300)))

(defn wait-until
  "Polls (pred) every 20 ms for up to ms; its last value."
  [ms pred]
  (let [end (+ (System/currentTimeMillis) ms)]
    (loop []
      (let [r (try (pred) (catch Throwable _ nil))]
        (if (or r (> (System/currentTimeMillis) end)) r
            (do (Thread/sleep 20) (recur)))))))   ; the poll interval, not a wait

(defn walk [w]
  (when (and w (not (g/null? w)))
    (cons w (mapcat walk (take-while #(not (g/null? %))
                                     (iterate next-sibling (first-child w)))))))
(defn the-list []
  (dev/on-gtk-thread!
   #(first (filter (fn [x] (= "GtkGridView" (type-name x)))
                   (walk (-> @ui/current :tree :widget))))))
(defn shown-labels
  "The texts of the labels GTK shows (mapped), top to bottom."
  []
  (dev/on-gtk-thread!
   #(vec (for [x (walk (the-list))
               :when (and (= "GtkLabel" (type-name x)) (pos? (mapped? x)))
               :let [t (label-text x)]
               :when (not= "go" t)]
           t))))
(defn n-rows [] (count (:rows (lv/list-state (the-list)))))
(defn scroll-to! [y]
  (dev/on-gtk-thread!
   #(let [sw (-> @ui/current :tree :widget first-child next-sibling)]
      (g/adjustment-set-value (g/scrolled-window-get-vadjustment sw) (double y)))))

(assert (wait-until 20000 #(seq (shown-labels))) "the list never showed a row")

(println "1) a 1000-item list builds only the rows around the screen (~33)")
(let [labels (shown-labels)]
  (println "   row widgets:" (n-rows) " first shown:" (first labels))
  (assert (= "item 0" (first labels)) (str "the first row is not item 0: " labels))
  (assert (<= (n-rows) 40) (str "more row widgets than the grid keeps: " (n-rows)))
  (assert (= (mapv #(str "item " %) (range (count labels))) labels)
          (str "rows out of order: " labels)))

(println "2) scrolled far down: the reused rows show the items there, in order")
;; far down: rows are 40 px plus the theme's padding of a grid cell
(scroll-to! 20000)
(assert (wait-until 3000 #(let [l (shown-labels)] (and (seq l) (not= "item 0" (first l))))))
(let [labels (shown-labels)
      first-n (parse-long (subs (first labels) 5))]
  (println "   first shown:" (first labels) " row widgets:" (n-rows))
  (assert (< 150 first-n 900) (str "expected rows far from the top: " labels))
  (assert (= (mapv #(str "item " %) (range first-n (+ first-n (count labels)))) labels)
          (str "the reused rows show the wrong items: " labels))
  (assert (<= (n-rows) 40) "scrolling built rows instead of reusing them"))

(println "3) one item changes: its row shows it")
(scroll-to! 0)
(assert (wait-until 3000 #(= "item 0" (first (shown-labels)))))
(let [label-1 (refs/resolve "row-label-item 1")]
  (swap! items assoc 1 "CHANGED")
  (ui/refresh!)
  (assert (wait-until 3000 #(= ["item 0" "CHANGED" "item 2"] (take 3 (shown-labels))))
          (str "the changed item is not shown: " (vec (take 3 (shown-labels)))))
  ;; rendered again in place, not a row widget swapped in: focus stays
  (assert (= (ffi/address label-1) (ffi/address (refs/resolve "row-label-CHANGED")))
          "the changed row got a new widget"))
(println "   ->" (take 3 (shown-labels)))

(println "4) items added at the end, then a shorter list")
(swap! items into ["extra a" "extra b"])
(ui/refresh!)
(assert (wait-until 3000 #(= 1002 (:n (let [s (lv/list-state (the-list))] {:n (count (:items s))})))))
;; GTK learns the new height at its next layout: scroll again until the end shows
(assert (wait-until 3000 #(do (scroll-to! 999999) (= "extra b" (last (shown-labels)))))
        (str "the end is not shown: " (shown-labels)))
(reset! items ["only" "three" "left"])
(ui/refresh!)
(assert (wait-until 3000 #(= ["only" "three" "left"] (shown-labels)))
        (str "the shorter list is not what is shown: " (shown-labels)))
(println "   ->" (shown-labels))
(assert (wait-until 3000 #(= 3 (n-rows)))
        (str "the rows of the removed items were not torn down: " (n-rows)))

(println "5) a row's handler gets that row's item")
;; the button next to the label of the row showing "three"
(dev/on-gtk-thread! #(emit (next-sibling (refs/resolve "row-label-three")) "clicked"))
(assert (wait-until 3000 #(= "three" @clicked)) (str "the click went to " @clicked))
(println "   -> clicked" @clicked)

(println "6) the list goes away: its rows are released, and their refs dropped")
(assert (some? (refs/resolve "row-label-only")) "a row's :ref was not registered")
(reset! shown? false)
(ui/refresh!)
(assert (wait-until 3000 #(nil? (refs/resolve "row-label-only")))
        "a :ref inside a row outlived the list")
(assert (empty? @@(resolve (quote gtkiccup.list-view/states)))
        "the destroyed list kept its state")
(println "   -> refs dropped, state gone")

(ui/close!)
(println "ALL OK")
(System/exit 0)
