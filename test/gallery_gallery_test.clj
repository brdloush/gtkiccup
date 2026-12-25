;; The gallery example itself: every section of examples/gallery/main.clj is
;; built against real GTK (headless, in the cage), and the rendered tree must
;; contain the tags each section is about. Together with the batch test files
;; this pins the ported set the gallery demonstrates -- the distinctive widgets
;; of all fourteen sections, including the five libadwaita ones (:header-bar
;; :level :picture :revealer :spinner).
(require '[gtkiccup.adw :as adw] '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g]
         '[gallery.main :as gallery])

(g/gtk-init)
;; the sections hand their handlers over as data ([[:reset]] and friends), so
;; the central dispatch has to be installed before anything is normalized
(gallery/prepare!)
(def normalize @#'ui/normalize)
(def reconcile @#'ui/reconcile)
(def root-spec (@#'ui/root-spec adw/window))

(defn walk [node] (cons node (mapcat walk (:children node))))
(defn tags-in [node] (set (map :tag (walk node))))
(defn find-tag [node tag] (first (filter #(= tag (:tag %)) (walk node))))

(def base @gallery/state)
(def win ((:ctor adw/window)))
(def section-ids (mapv :id gallery/sections))

(println "0) the gallery knows fourteen sections in six groups")
(assert (= 14 (count gallery/sections)))
(assert (= 14 (count gallery/enabled-sections)))
(assert (= 20 (count gallery/sidebar-items)) "14 sections + 6 group headings")
(assert (= #{:buttons :text-input :numbers :pickers :labels :status :images
             :boxes :containers :scrolling :lists :pages :window-bars :adw}
           (set section-ids)))
(assert (= "Input" (:group (gallery/section-by-id :buttons)))
        "the first group heading is Input")

(def expected
  "What each section must put in the tree -- the tags it is about, by name."
  {:buttons     [:button :toggle :link :check :switch :dropdown]
   :text-input  [:entry :password-entry :search-entry :text-view :editable-label]
   :numbers     [:spin-button :scale :scale-button]
   :pickers     [:color-dialog-button :font-dialog-button :emoji-chooser
                 :about-dialog :menu-button :popover]
   :labels      [:label :inscription]
   :status      [:progress-bar :spinner :level]
   :images      [:icon :picture]
   :boxes       [:box :separator]
   :containers  [:grid :center-box :aspect-frame :fixed :paned :overlay]
   :scrolling   [:scrolled :viewport :scrollbar]
   :lists       [:list-box :list-box-row :flow-box :flow-box-child]
   :pages       [:notebook :notebook-page :stack :stack-page :stack-switcher
                 :stack-sidebar :expander :revealer]
   :window-bars [:header-bar :window-controls :window-handle :action-bar :search-bar]
   :adw         [:header-bar :level :picture :revealer :spinner]})

(def spot-checks
  "Widget types to confirm per section. These have to be read WHILE the section
   is the live tree: building the next section destroys this one's widgets, so
   the pointers left in an older tree dangle and type-name-from-instance then
   returns garbage."
  {:buttons     {:link "GtkLinkButton"}
   :numbers     {:spin-button "GtkSpinButton"}
   :lists       {:flow-box-child "GtkFlowBoxChild"}
   :pages       {:notebook "GtkNotebook"}
   :pickers     {:about-dialog "GtkBox"}
   :window-bars {:search-bar "GtkSearchBar"}
   :adw         {:header-bar "AdwHeaderBar" :spinner "AdwSpinner"
                 :level "GtkLevelBar" :picture "GtkPicture"
                 :revealer "GtkRevealer"}})

;; Build one section's page against the window, reusing the tree from the
;; previous section so the diffing path is exercised too.
(defn build [old k]
  (reconcile root-spec win old
             (normalize (gallery/page k (get-in base [:sections k])))))

(println "1) every section builds, carries its tags, and builds real GTK widgets")
(def built
  (loop [old nil, acc {}, last nil, [k & more] section-ids]
    (if k
      (let [t (build old k), tags (tags-in t)]
        (let [missing (remove tags (get expected k))]
          (assert (empty? missing)
                  (str "section " k " is missing " (pr-str (vec missing)))))
        (doseq [[tag want] (get spot-checks k)]
          (let [got (g/type-name-from-instance (:widget (find-tag t tag)))]
            (assert (= want got)
                    (str "section " k " " tag " is a " got ", not " want))))
        (recur t (assoc acc k tags) t more))
      [acc last])))
(def tag-sets (first built))
(def last-tree (second built))
(assert (= (set section-ids) (set (keys tag-sets))) "every section was built")
(println "   -> all 14 sections built; each carries its tags and real widget types")

(println "2) every showcase tag appears in some section")
(def showcase (into #{} cat (vals expected)))
(let [built (into #{} cat (vals tag-sets))]
  (assert (every? built showcase)
          (str "never built: " (pr-str (vec (remove built showcase))))))
(println "   ->" (count showcase) "distinct tags across the gallery")

(println "3) round-tripping sections keeps the window usable")
(def t-back (build last-tree :containers))
(assert (= "AdwWindow" (g/type-name-from-instance win)) "still the same window")
(assert (every? (tags-in t-back) (:containers expected)) "built again after the tour")
(println "   -> containers rebuilt after the full tour")

(println "4) sidebar headings cannot be selected, activated or focused; no separators")
;; a heading that takes focus or lights up looks like something to click, and
;; separators are a bottom border that the rounded rows bend at both ends
(require '[babashka.ffi :refer [defcfn]])
(defcfn row-selectable "gtk_list_box_row_get_selectable" [:pointer] :int)
(defcfn row-activatable "gtk_list_box_row_get_activatable" [:pointer] :int)
(defcfn focusable-of "gtk_widget_get_focusable" [:pointer] :int)
(defcfn separators-of "gtk_list_box_get_show_separators" [:pointer] :int)
(def side (reconcile root-spec win nil (normalize (gallery/sidebar :buttons))))
(def rows (filter #(= :list-box-row (:tag %)) (walk side)))
(def heading-rows (filter #(false? (get-in % [:props :activatable])) rows))
(assert (= 6 (count heading-rows)) "one heading row per group")
(doseq [n heading-rows :let [w (:widget n)]]
  (assert (= [0 0 0] [(row-selectable w) (row-activatable w) (focusable-of w)])
          (str "heading row " (pr-str (:props n)) " is reachable")))
(assert (= 0 (separators-of (:widget (find-tag side :list-box)))) "separators off")
(println "   ->" (count heading-rows) "headings out of reach;" (- (count rows) (count heading-rows)) "section rows")

(g/window-destroy win)
(println "ALL OK")
(System/exit 0)