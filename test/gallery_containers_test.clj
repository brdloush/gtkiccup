;; Gallery port batch 1 -- containers/grid: :box :frame :grid :fixed :paned
;; :expander :viewport :scrollbar. Real widgets, property assertions through
;; FFI getters, signals driven through real setters (never emitted by hand).
(require '[babashka.ffi :as ffi :refer [defcfn]]
         '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g])
(defcfn type-name "g_type_name_from_instance" [:pointer] :string)
(defcfn box-get-spacing "gtk_box_get_spacing" [:pointer] :int)
(defcfn box-get-homogeneous "gtk_box_get_homogeneous" [:pointer] :int)
(defcfn orientable-get-orientation "gtk_orientable_get_orientation" [:pointer] :int)
(defcfn frame-get-label "gtk_frame_get_label" [:pointer] :string)
(defcfn frame-get-child "gtk_frame_get_child" [:pointer] :pointer)
(defcfn grid-get-row-spacing "gtk_grid_get_row_spacing" [:pointer] :int)
(defcfn grid-get-column-spacing "gtk_grid_get_column_spacing" [:pointer] :int)
(defcfn grid-get-row-homogeneous "gtk_grid_get_row_homogeneous" [:pointer] :int)
(defcfn grid-get-column-homogeneous "gtk_grid_get_column_homogeneous" [:pointer] :int)
(defcfn grid-get-child-at "gtk_grid_get_child_at" [:pointer :int :int] :pointer)
(defcfn widget-get-parent "gtk_widget_get_parent" [:pointer] :pointer)
(defcfn paned-get-start-child "gtk_paned_get_start_child" [:pointer] :pointer)
(defcfn paned-get-end-child "gtk_paned_get_end_child" [:pointer] :pointer)
(defcfn paned-get-position "gtk_paned_get_position" [:pointer] :int)
(defcfn paned-get-wide-handle "gtk_paned_get_wide_handle" [:pointer] :int)
(defcfn paned-set-position "gtk_paned_set_position" [:pointer :int] :void)
(defcfn expander-get-label "gtk_expander_get_label" [:pointer] :string)
(defcfn expander-get-expanded "gtk_expander_get_expanded" [:pointer] :int)
(defcfn expander-set-expanded "gtk_expander_set_expanded" [:pointer :int] :void)
(defcfn expander-get-child "gtk_expander_get_child" [:pointer] :pointer)
(defcfn viewport-get-child "gtk_viewport_get_child" [:pointer] :pointer)
(defcfn viewport-get-scroll-to-focus "gtk_viewport_get_scroll_to_focus" [:pointer] :int)
(defcfn scrollbar-get-adjustment "gtk_scrollbar_get_adjustment" [:pointer] :pointer)

(g/gtk-init)
(def normalize @#'ui/normalize)
(def reconcile @#'ui/reconcile)
(def root-spec (@#'ui/root-spec ui/default-window))
(def win ((:ctor ui/default-window)))

(defn node [t & path] (get-in t (interleave (repeat :children) path)))

(println "1) :box builds a GtkBox with :spacing :homogeneous :orientation")
(def bv (reconcile root-spec win nil
                   (normalize '[:box {:orientation :vertical :spacing 12 :homogeneous true}
                                [:label "a"] [:label "b"]])))
(def bx (:widget bv))
(assert (= "GtkBox" (type-name bx)))
(assert (= 12 (box-get-spacing bx)) "spacing")
(assert (= 1 (box-get-homogeneous bx)) "homogeneous")
(assert (= 1 (orientable-get-orientation bx)) "vertical")
(assert (= "GtkLabel" (type-name (:widget (node bv 0)))))
(assert (= "GtkLabel" (type-name (:widget (node bv 1)))))
(println "   -> GtkBox spacing 12 homogeneous vertical, two labels")

(println "2) :box :apply updates orientation and spacing on re-render")
(reconcile root-spec win bv
           (normalize '[:box {:orientation :horizontal :spacing 4 :homogeneous true}
                        [:label "a"] [:label "b"]]))
(assert (= 4 (box-get-spacing bx)) "spacing after change")
(assert (= 0 (orientable-get-orientation bx)) "horizontal after change")
(println "   -> spacing 4, orientation horizontal")

(println "3) :frame carries :label and one child; dropping the label clears it")
(def fv (reconcile root-spec win nil
                   (normalize '[:frame {:label "Document"} [:label "doc"]])))
(def fr (:widget fv))
(assert (= "GtkFrame" (type-name fr)))
(assert (= "Document" (frame-get-label fr)) "label")
(assert (= "GtkLabel" (type-name (frame-get-child fr))) "child")
(reconcile root-spec win fv (normalize '[:frame {} [:label "doc"]]))
(assert (nil? (frame-get-label fr)) "label cleared when the prop goes away")
(println "   -> label set, child parented, label clears")

(println "4) :grid places children by :column :row :column-span :row-span")
(def gv (reconcile root-spec win nil
                   (normalize '[:grid {:row-spacing 8 :column-spacing 6
                                       :row-homogeneous true :column-homogeneous false}
                                [:label {:column 0 :row 0} "a"]
                                [:frame {:column 1 :row 0 :column-span 2} [:label "wide"]]
                                [:label {:column 0 :row 1} "b"]])))
(def gr (:widget gv))
(assert (= "GtkGrid" (type-name gr)))
(assert (= 8 (grid-get-row-spacing gr)) "row-spacing")
(assert (= 6 (grid-get-column-spacing gr)) "column-spacing")
(assert (= 1 (grid-get-row-homogeneous gr)) "row-homogeneous")
(assert (= 0 (grid-get-column-homogeneous gr)) "column-homogeneous")
(assert (= "GtkLabel" (type-name (grid-get-child-at gr 0 0))) "cell 0,0")
(assert (= "GtkFrame" (type-name (grid-get-child-at gr 1 0))) "cell 1,0")
(assert (= "GtkLabel" (type-name (grid-get-child-at gr 0 1))) "cell 0,1")
;; get_child_at returns the child COVERING the cell -- the spanned frame
;; reaches (2,0), and (1,1) stays empty because nothing spans there.
(assert (= (grid-get-child-at gr 1 0) (grid-get-child-at gr 2 0))
        "column-span reaches the next cell")
(assert (g/null? (grid-get-child-at gr 1 1)) "no row-span, cell below is empty")
(println "   -> cells occupied as declared, spans leave neighbours empty")

(println "5) :fixed parents children given :x :y")
(def xv (reconcile root-spec win nil
                   (normalize '[:fixed {}
                                [:button {:label "one" :x 10 :y 20}]
                                [:button {:label "two" :x 90 :y 5}]])))
(def fx (:widget xv))
(assert (= "GtkFixed" (type-name fx)))
(assert (= fx (widget-get-parent (:widget (node xv 0)))) "first child parented")
(assert (= fx (widget-get-parent (:widget (node xv 1)))) "second child parented")
(println "   -> both children sit on the fixed")

(println "6) :paned slots two children, reports position, :on-position fires")
(def pos (atom nil))
(def pv (reconcile root-spec win nil
                   (normalize (vec (list :paned {:orientation :vertical :position 120
                                                 :wide-handle true
                                                 :on-position (fn [p] (reset! pos p))}
                                          [:frame {:label "L"}]
                                          [:frame {:slot :end :label "R"}])))))
(def pd (:widget pv))
(assert (= "GtkPaned" (type-name pd)))
(assert (= 1 (orientable-get-orientation pd)) "vertical")
(assert (= 120 (paned-get-position pd)) "position")
(assert (= 1 (paned-get-wide-handle pd)) "wide-handle")
(assert (= "GtkFrame" (type-name (paned-get-start-child pd))) "start child")
(assert (= "GtkFrame" (type-name (paned-get-end-child pd))) "end child")
(paned-set-position pd 220)
(assert (= 220 @pos) ":on-position got the new position")
(println "   -> slots filled, notify delivered 220")

(println "7) :expander label + :expanded, :on-expanded on a real setter")
(def exp (atom :unset))
(def ev (reconcile root-spec win nil
                   (normalize (vec (list :expander {:label "Advanced" :expanded false
                                                     :on-expanded (fn [x] (reset! exp x))}
                                          [:label "body"])))))
(def ex (:widget ev))
(assert (= "GtkExpander" (type-name ex)))
(assert (= "Advanced" (expander-get-label ex)) "label")
(assert (= 0 (expander-get-expanded ex)) "starts closed")
(assert (= "GtkLabel" (type-name (expander-get-child ex))) "child")
(expander-set-expanded ex 1)
(assert (= 1 (expander-get-expanded ex)))
(assert (true? @exp) ":on-expanded delivered true")
(println "   -> opens through the setter, handler saw true")

(println "8) :viewport parents its child, honours :scroll-to-focus")
(def vv (reconcile root-spec win nil
                   (normalize '[:viewport {:scroll-to-focus false} [:label "content"]])))
(def vp (:widget vv))
(assert (= "GtkViewport" (type-name vp)))
(assert (= 0 (viewport-get-scroll-to-focus vp)) "scroll-to-focus false")
(assert (= "GtkLabel" (type-name (viewport-get-child vp))) "child")
(println "   -> child parented, focus-follows-scroll off")

(println "9) :scrollbar gets a real range from :min/:max, :value lands, signal fires")
(def sval (atom :unset))
(def sv (reconcile root-spec win nil
                   (normalize (vec (list :scrollbar {:orientation :horizontal
                                                     :min 0 :max 100 :value 42
                                                     :on-value-changed (fn [v] (reset! sval v))})))))
(def sb (:widget sv))
(assert (= "GtkScrollbar" (type-name sb)))
(assert (= 0 (orientable-get-orientation sb)) "horizontal")
(def adj (scrollbar-get-adjustment sb))
(assert (not (g/null? adj)) "GTK created the adjustment")
(assert (= 42.0 (g/adjustment-get-value adj)) "value landed, not clamped to 0")
(g/adjustment-set-value adj 7.5)
(assert (= 7.5 @sval) ":on-value-changed delivered the new value")
(println "   -> adjustment 0..100, value 42, change to 7.5 reported")

(g/window-destroy win)
(println "ALL OK")
(System/exit 0)
