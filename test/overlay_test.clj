;; :overlay -- content underneath, and children with :slot :over floating on
;; top, placed by their own :halign/:valign. Moving a floating child to another
;; corner must move it ON SCREEN, not just in its properties: GtkOverlay
;; computes a floating child's rectangle from its align, and a bare
;; set_halign only re-allocated the child inside its old rectangle, so a
;; badge sent to the left stayed on the right. This needs real layout, so it
;; runs a real window and reads where GTK drew the child.
(require '[babashka.ffi :as ffi :refer [defcfn]]
         '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g] '[gtkiccup.ratom :as r])
(defcfn compute-bounds "gtk_widget_compute_bounds" [:pointer :pointer :pointer] :int)

(def corner (r/atom {:halign :end :valign :start}))

(defn view []
  (let [{:keys [halign valign]} @corner]
    [:overlay {:width 300 :height 120}
     [:label {:label "underneath" :hexpand true :vexpand true}]
     [:label {:slot :over :label "badge" :halign halign :valign valign}]]))

(def th (future (ui/run #'view :title "overlay test" :width 300 :height 120)))
(Thread/sleep 1800)

(defn nodes []
  (filter map? (tree-seq (fn [x] (and (map? x) (:children x))) :children (:tree @ui/current))))
(defn widget-of [pred] (:widget (first (filter pred (nodes)))))

(defn bounds
  "[x y w h] of the badge, in the overlay's coordinates, as GTK laid it out."
  []
  (let [overlay (widget-of #(= :overlay (:tag %)))
        badge (widget-of #(= :over (get-in % [:props :slot])))]
    (ui/on-gtk-thread!
     (fn []
       (with-open [a (ffi/confined-arena)]
         (let [rect (ffi/alloc a [:array :float 4])]
           (assert (= 1 (compute-bounds badge overlay rect)) "the badge has bounds")
           (mapv double (ffi/read rect [:array :float 4]))))))))

(defn settle! [] (Thread/sleep 600))

(println "1) the badge starts in the top right corner")
(def b0 (bounds))
(assert (nil? (:error @ui/current)) (pr-str (:error @ui/current)))
(assert (> (first b0) 150) (str "badge x " (first b0) " is not on the right"))
(assert (< (second b0) 30) (str "badge y " (second b0) " is not at the top"))
(println "   -> x" (first b0) "y" (second b0))

(println "2) moving it to the left moves it on screen")
(reset! corner {:halign :start :valign :start})
(settle!)
(def b1 (bounds))
(assert (< (first b1) 30) (str "badge stayed at x " (first b1) "; the overlay did not lay it out again"))
(println "   -> x" (first b1))

(println "3) and to the bottom, too")
(reset! corner {:halign :start :valign :end})
(settle!)
(def b2 (bounds))
(assert (> (second b2) 60) (str "badge stayed at y " (second b2)))
(println "   -> y" (second b2))

(ui/close!)
(println "ALL OK")
(System/exit 0)
