;; Gallery port batch 3 -- stack/notebook: :stack :stack-page
;; :stack-switcher :stack-sidebar :notebook :notebook-page. Selection of the
;; visible page is prop-driven (:visible-child by name, :page by index), the
;; switcher/sidebar bind to the stack by its :ref name, and both signals are
;; driven through real setters -- never emitted by hand.
(require '[babashka.ffi :as ffi :refer [defcfn]]
         '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g])
(defcfn stack-get-transition-type "gtk_stack_get_transition_type" [:pointer] :int)
(defcfn stack-get-transition-duration "gtk_stack_get_transition_duration" [:pointer] :int)
(defcfn stack-get-hhomogeneous "gtk_stack_get_hhomogeneous" [:pointer] :int)
(defcfn stack-get-vhomogeneous "gtk_stack_get_vhomogeneous" [:pointer] :int)
(defcfn stack-page-get-title "gtk_stack_page_get_title" [:pointer] :string)
(defcfn stack-page-get-icon-name "gtk_stack_page_get_icon_name" [:pointer] :string)
(defcfn stack-get-visible-child "gtk_stack_get_visible_child" [:pointer] :pointer)
(defcfn notebook-get-current-page "gtk_notebook_get_current_page" [:pointer] :int)
(defcfn notebook-get-tab-pos "gtk_notebook_get_tab_pos" [:pointer] :int)
(defcfn notebook-get-n-pages "gtk_notebook_get_n_pages" [:pointer] :int)
(defcfn notebook-get-nth-page "gtk_notebook_get_nth_page" [:pointer :int] :pointer)

(g/gtk-init)
(def normalize @#'ui/normalize)
(def reconcile @#'ui/reconcile)
(def root-spec (@#'ui/root-spec ui/default-window))
(def win ((:ctor ui/default-window)))

(defn node [t & path] (get-in t (interleave (repeat :children) path)))

(println "1) :stack adds titled pages and keeps GTK's transition defaults")
(def sv (reconcile root-spec win nil
                   (normalize '[:stack {:transition-type :crossfade :transition-duration 350
                                        :hhomogeneous false :vhomogeneous false}
                                [:stack-page {:name "one" :title "First" :icon "user-home"}
                                 [:label "1"]]
                                [:stack-page {:name "two" :title "Second"}
                                 [:label "2"]]])))
(def st (:widget sv))
(assert (= "GtkStack" (g/type-name-from-instance st)))
(assert (= 1 (stack-get-transition-type st)) "crossfade")
(assert (= 350 (stack-get-transition-duration st)) "duration")
(assert (= 0 (stack-get-hhomogeneous st)) "hhomogeneous false")
(assert (= 0 (stack-get-vhomogeneous st)) "vhomogeneous false")
(assert (not (g/null? (g/stack-get-child-by-name st "one"))) "page one named")
(def p1 (g/stack-get-page st (g/stack-get-child-by-name st "one")))
(assert (not (g/null? p1)) "the stack minted a page")
(assert (= "First" (stack-page-get-title p1)) "page title")
(assert (= "user-home" (stack-page-get-icon-name p1)) "page icon")
(assert (= "GtkBox" (g/type-name-from-instance (:widget (node sv 0))))
        "stack-page wraps content")
(assert (= "GtkLabel" (g/type-name-from-instance (:widget (node sv 0 0)))) "page content")
(println "   -> two titled pages, props landed, content parented")

(println "2) :visible-child at build selects the page and fires :on-switch")
(def vis (atom :unset))
(def vv (reconcile root-spec win nil
                   (normalize (vec (list :stack {:visible-child "two"
                                                 :on-switch (fn [n] (reset! vis n))}
                                         [:stack-page {:name "one" :title "One"} [:label "1"]]
                                         [:stack-page {:name "two" :title "Two"} [:label "2"]])))))
(def vt (:widget vv))
(assert (= "two" (g/stack-get-visible-child-name vt)) "visible name landed")
(assert (= "two" @vis) ":on-switch delivered the name at build")
(assert (= (:widget (node vv 1)) (stack-get-visible-child vt)) "the right child is visible")
(println "   -> page two up from the start, handler saw it")

(println "3) :visible-child change on re-render switches, unknown names skip")
(reconcile root-spec win vv
           (normalize (vec (list :stack {:visible-child "one"
                                         :on-switch (fn [n] (reset! vis n))}
                                 [:stack-page {:name "one" :title "One"} [:label "1"]]
                                 [:stack-page {:name "two" :title "Two"} [:label "2"]]))))
(assert (= "one" @vis) "handler saw the new name")
(assert (= "one" (g/stack-get-visible-child-name vt)) "name changed")
(reconcile root-spec win vv
           (normalize (vec (list :stack {:visible-child "nope"
                                         :on-switch (fn [n] (reset! vis n))}
                                 [:stack-page {:name "one" :title "One"} [:label "1"]]
                                 [:stack-page {:name "two" :title "Two"} [:label "2"]]))))
(assert (= "one" (g/stack-get-visible-child-name vt)) "unknown name skipped, still one")
(assert (= "one" @vis) "no spurious notification")
(println "   -> switch delivered; a name with no page is a no-op")

(println "4) :stack-switcher binds the stack by :ref, even built first")
(def bv (reconcile root-spec win nil
                   (normalize '[:hbox {}
                                [:stack-switcher {:stack "pages"}]
                                [:stack {:ref "pages"}
                                 [:stack-page {:name "a" :title "A"} [:label "a"]]
                                 [:stack-page {:name "b" :title "B"} [:label "b"]]]])))
(def sw (:widget (node bv 0)))
(def bst (:widget (node bv 1)))
(assert (= "GtkStackSwitcher" (g/type-name-from-instance sw)))
(assert (= bst (g/stack-switcher-get-stack sw)) "bound to the stack")
(println "   -> switcher built before the stack, bound anyway via after-children")

(println "5) :stack-sidebar binds too; dropping :stack unbinds")
(def dv (reconcile root-spec win nil
                   (normalize '[:hbox {}
                                [:stack {:ref "sbs"}
                                 [:stack-page {:name "a" :title "A"} [:label "a"]]]
                                [:stack-sidebar {:stack "sbs"}]])))
(def sbj (:widget (node dv 1)))
(def dst (:widget (node dv 0)))
(assert (= "GtkStackSidebar" (g/type-name-from-instance sbj)))
(assert (= dst (g/stack-sidebar-get-stack sbj)) "bound to the stack")
(reconcile root-spec win dv
           (normalize '[:hbox {}
                        [:stack {:ref "sbs"}
                         [:stack-page {:name "a" :title "A"} [:label "a"]]]
                        [:stack-sidebar {}]]))
(assert (g/null? (g/stack-sidebar-get-stack sbj)) "dropping :stack unbinds")
(println "   -> sidebar follows the ref; no prop means no binding")

(println "6) :notebook pages with :tab-label tabs, :tab-pos and page count")
(def nv (reconcile root-spec win nil
                   (normalize '[:notebook {:tab-pos :bottom}
                                [:notebook-page {:tab-label "Alpha"} [:label "a"]]
                                [:notebook-page {:tab-label "Beta"} [:label "b"]]])))
(def nb (:widget nv))
(assert (= "GtkNotebook" (g/type-name-from-instance nb)))
(assert (= 2 (notebook-get-n-pages nb)) "two pages")
(assert (= 3 (notebook-get-tab-pos nb)) "bottom")
(assert (= "GtkBox" (g/type-name-from-instance (:widget (node nv 0)))) "notebook-page wraps")
(assert (= "GtkBox" (g/type-name-from-instance (notebook-get-nth-page nb 0)))
        "the page added to the notebook is the wrapper")
(println "   -> pages appended under the declared tab labels")

(println "7) :page at build selects the tab and :on-switch-page delivers")
(def pnum (atom :unset))
(def pv (reconcile root-spec win nil
                   (normalize (vec (list :notebook {:page 1
                                                    :on-switch-page (fn [n] (reset! pnum n))}
                                          [:notebook-page {:tab-label "A"} [:label "a"]]
                                          [:notebook-page {:tab-label "B"} [:label "b"]])))))
(def pb (:widget pv))
(assert (= 1 (notebook-get-current-page pb)) "page 1 current at build")
(assert (= 1 @pnum) ":on-switch-page delivered at build")
(println "   -> tab B up from the start, handler saw 1")

(println "8) :page change on re-render switches tabs")
(reconcile root-spec win pv
           (normalize (vec (list :notebook {:page 0
                                            :on-switch-page (fn [n] (reset! pnum n))}
                                  [:notebook-page {:tab-label "A"} [:label "a"]]
                                  [:notebook-page {:tab-label "B"} [:label "b"]]))))
(assert (= 0 (notebook-get-current-page pb)) "current page is 0")
(assert (= 0 @pnum) "handler saw the change")
(println "   -> re-render moved the tab, signal followed")

(g/window-destroy win)
(println "ALL OK")
(System/exit 0)
