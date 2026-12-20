;; Gallery port batch 2 -- lists: :list-box :list-box-row :flow-box
;; :flow-box-child. Real widgets; selection is driven through the :selected
;; prop (build via :after-children, change via :apply) and the :on-selected
;; handler, which dispatches on the widget's GType (row-selected vs
;; selected-children-changed). Nothing is emitted by hand.
(require '[babashka.ffi :as ffi :refer [defcfn]]
         '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g])
(defcfn list-box-get-selection-mode "gtk_list_box_get_selection_mode" [:pointer] :int)
(defcfn list-box-get-show-separators "gtk_list_box_get_show_separators" [:pointer] :int)
(defcfn list-box-row-is-selected "gtk_list_box_row_is_selected" [:pointer] :int)
(defcfn list-box-row-get-selectable "gtk_list_box_row_get_selectable" [:pointer] :int)
(defcfn list-box-row-get-activatable "gtk_list_box_row_get_activatable" [:pointer] :int)
(defcfn list-box-row-get-child "gtk_list_box_row_get_child" [:pointer] :pointer)

(declare flow-box-get-selection-mode flow-box-get-min-children-per-line
         flow-box-get-max-children-per-line flow-box-get-row-spacing
         flow-box-get-column-spacing flow-box-get-homogeneous)
(defcfn flow-box-get-selection-mode "gtk_flow_box_get_selection_mode" [:pointer] :int)
(defcfn flow-box-get-min-children-per-line "gtk_flow_box_get_min_children_per_line" [:pointer] :int)
(defcfn flow-box-get-max-children-per-line "gtk_flow_box_get_max_children_per_line" [:pointer] :int)
(defcfn flow-box-get-row-spacing "gtk_flow_box_get_row_spacing" [:pointer] :int)
(defcfn flow-box-get-column-spacing "gtk_flow_box_get_column_spacing" [:pointer] :int)
(defcfn flow-box-get-homogeneous "gtk_flow_box_get_homogeneous" [:pointer] :int)

(g/gtk-init)
(def normalize @#'ui/normalize)
(def reconcile @#'ui/reconcile)
(def root-spec (@#'ui/root-spec ui/default-window))
(def win ((:ctor ui/default-window)))

(defn node [t & path] (get-in t (interleave (repeat :children) path)))

(println "1) :list-box builds a GtkListBox with rows, :selection-mode, separators")
(def lv (reconcile root-spec win nil
                   (normalize '[:list-box {:selection-mode :none :show-separators false}
                                [:list-box-row [:label "a"]]
                                [:list-box-row [:label "b"]]
                                [:list-box-row [:label "c"]]])))
(def lb (:widget lv))
(assert (= "GtkListBox" (g/type-name-from-instance lb)))
(assert (= 0 (list-box-get-selection-mode lb)) "selection-mode none")
(assert (= 0 (list-box-get-show-separators lb)) "separators off")
(assert (= "GtkListBoxRow" (g/type-name-from-instance (:widget (node lv 0)))) "row child")
(assert (= "GtkLabel" (g/type-name-from-instance (list-box-row-get-child (:widget (node lv 0)))))
        "row content")
(assert (= 0 (g/list-box-row-get-index (g/list-box-get-row-at-index lb 0))))
(assert (= 2 (g/list-box-row-get-index (g/list-box-get-row-at-index lb 2))))
(println "   -> three rows indexed 0..2, mode none, no separators")

(println "2) :selected at build selects the row and fires :on-selected")
(def sel (atom :unset))
(def sv (reconcile root-spec win nil
                   (normalize (vec (list :list-box {:selected 1
                                                    :on-selected (fn [i] (reset! sel i))}
                                          [:list-box-row [:label "a"]]
                                          [:list-box-row [:label "b"]])))))
(def sbx (:widget sv))
(assert (= 1 @sel) ":on-selected delivered the index at build")
(assert (= 1 (list-box-row-is-selected (g/list-box-get-row-at-index sbx 1))) "row 1 selected")
(assert (= 0 (list-box-row-is-selected (g/list-box-get-row-at-index sbx 0))) "row 0 not")
(println "   -> handler saw 1, row 1 really is the selection")

(println "3) :selected change on re-render moves the selection")
(reconcile root-spec win sv
           (normalize (vec (list :list-box {:selected 0
                                            :on-selected (fn [i] (reset! sel i))}
                                  [:list-box-row [:label "a"]]
                                  [:list-box-row [:label "b"]]))))
(assert (= 0 @sel) "handler saw the new index")
(assert (= 1 (list-box-row-is-selected (g/list-box-get-row-at-index sbx 0))) "row 0 now selected")
(println "   -> re-render moved the selection to 0")

(println "4) :selected nil or out of range clears: handler gets nil")
(reconcile root-spec win sv
           (normalize (vec (list :list-box {:selected nil
                                            :on-selected (fn [i] (reset! sel i))}
                                  [:list-box-row [:label "a"]]
                                  [:list-box-row [:label "b"]]))))
(assert (nil? @sel) "nil selection delivered nil")
(reconcile root-spec win sv
           (normalize (vec (list :list-box {:selected 99
                                            :on-selected (fn [i] (reset! sel i))}
                                  [:list-box-row [:label "a"]]
                                  [:list-box-row [:label "b"]]))))
(assert (nil? @sel) "out-of-range clears and delivers nil")
(assert (= 0 (list-box-row-is-selected (g/list-box-get-row-at-index sbx 0))) "nothing selected")
(println "   -> both shapes unselect and report nil")

(println "5) :list-box-row :selectable/:activatable false land on the row")
(def rv (reconcile root-spec win nil
                   (normalize '[:list-box {}
                                [:list-box-row {:selectable false :activatable false}
                                 [:label "read-only"]]])))
(def rw (:widget (node rv 0)))
(assert (= 0 (list-box-row-get-selectable rw)) "not selectable")
(assert (= 0 (list-box-row-get-activatable rw)) "not activatable")
(println "   -> per-row overrides applied")

(println "6) :flow-box builds with GTK-faithful defaults and spacing props")
(def fv (reconcile root-spec win nil
                   (normalize '[:flow-box {:row-spacing 6 :column-spacing 10
                                           :min-children-per-line 2 :homogeneous true}
                                [:label "a"] [:label "b"] [:label "c"]])))
(def fb (:widget fv))
(assert (= "GtkFlowBox" (g/type-name-from-instance fb)))
(assert (= 1 (flow-box-get-selection-mode fb)) "single by default")
(assert (= 2 (flow-box-get-min-children-per-line fb)) "min-children-per-line landed")
(assert (= 7 (flow-box-get-max-children-per-line fb)) "GTK default max is 7")
(assert (= 6 (flow-box-get-row-spacing fb)) "row-spacing")
(assert (= 10 (flow-box-get-column-spacing fb)) "column-spacing")
(assert (= 1 (flow-box-get-homogeneous fb)) "homogeneous")
(assert (= "GtkFlowBoxChild" (g/type-name-from-instance (g/flow-box-get-child-at-index fb 0)))
        "bare labels are wrapped in flow-box children")
(println "   -> three children flowed, props landed")

(println "7) :flow-box :multiple with :selected [0 2] delivers the vector")
(def fsel (atom :unset))
(def mv (reconcile root-spec win nil
                   (normalize (vec (list :flow-box {:selection-mode :multiple
                                                    :selected [0 2]
                                                    :on-selected (fn [s] (reset! fsel s))}
                                          [:label "a"] [:label "b"] [:label "c"])))))
(def mb (:widget mv))
(assert (= 3 (flow-box-get-selection-mode mb)) "multiple")
(assert (= [0 2] @fsel) ":on-selected delivered the vector")
(assert (= 1 (g/flow-box-child-is-selected (g/flow-box-get-child-at-index mb 0))))
(assert (= 0 (g/flow-box-child-is-selected (g/flow-box-get-child-at-index mb 1))))
(assert (= 1 (g/flow-box-child-is-selected (g/flow-box-get-child-at-index mb 2))))
(println "   -> handler saw [0 2], children 0 and 2 selected")

(println "8) single-mode :selected delivers the first index, re-render updates it")
(def fsel2 (atom :unset))
(def tv (reconcile root-spec win nil
                   (normalize (vec (list :flow-box {:selected 1
                                                    :on-selected (fn [s] (reset! fsel2 s))}
                                         [:label "a"] [:label "b"] [:label "c"])))))
(def tb (:widget tv))
(assert (= 1 @fsel2) "single index, not a vector")
(reconcile root-spec win tv
           (normalize (vec (list :flow-box {:selected 2
                                            :on-selected (fn [s] (reset! fsel2 s))}
                                 [:label "a"] [:label "b"] [:label "c"]))))
(assert (= 2 @fsel2) "change delivered through :apply")
(assert (= 0 (g/flow-box-child-is-selected (g/flow-box-get-child-at-index tb 1)))
        "previous selection cleared")
(println "   -> 1 then 2, stale selection gone")

(println "9) bare children removed from a :list-box really leave it (GTK wraps them)")
;; GTK wraps a bare child in a GtkListBoxRow, and gtk_list_box_remove takes
;; only that row. Removing the child itself used to warn "Tried to remove
;; non-child" and do nothing, so a list re-rendered with fewer or new items
;; kept the old rows on top of the new ones.
(defcfn widget-first-child "gtk_widget_get_first_child" [:pointer] :pointer)
(defcfn widget-next-sibling "gtk_widget_get_next_sibling" [:pointer] :pointer)
(defn gtk-row-count [lb]
  (loop [c (widget-first-child lb) n 0]
    (if (g/null? c) n (recur (widget-next-sibling c) (inc n)))))
(def bv (reconcile root-spec win nil
                   (normalize [:list-box {} [:label "a"] [:label "b"] [:label "c"]])))
(def bb* (:widget bv))
(assert (= 3 (gtk-row-count bb*)))
(def bv2 (reconcile root-spec win bv (normalize [:list-box {} [:label "a"]])))
(println "   3 rows -> 1 child: GTK holds" (gtk-row-count bb*))
(assert (= 1 (gtk-row-count bb*)) "removed children left their rows behind")
(def bv3 (reconcile root-spec win bv2 (normalize [:list-box {}])))
(assert (= 0 (gtk-row-count bb*)) "emptying the list left rows behind")
(reconcile root-spec win bv3 (normalize [:list-box {} [:label "x"] [:label "y"]]))
(assert (= 2 (gtk-row-count bb*)))
(assert (= 1 (g/list-box-row-get-index (g/list-box-get-row-at-index bb* 1))))
;; and a real :list-box-row still goes as itself
(def rv (reconcile root-spec win nil
                   (normalize [:list-box {} [:list-box-row [:label "a"]] [:list-box-row [:label "b"]]])))
(reconcile root-spec win rv (normalize [:list-box {} [:list-box-row [:label "a"]]]))
(assert (= 1 (gtk-row-count (:widget rv))) "a real row was not removed")
(println "   -> 3, 1, 0, 2 rows; real rows too")

(g/window-destroy win)
(println "ALL OK")
(System/exit 0)
