(ns gallery.main
  "The widget gallery: every tag the gallery port added, and the basics around
   them, live and interactive, in focused pages grouped under headings.

   The architecture is PR #1's. A table of section maps (:id :group :title
   :component :enabled? :initial-state) drives everything: the grouped sidebar
   is built by partitioning the table on :group, the page chrome is a large
   title plus a Reset button, and one central dispatch turns handler data into
   state changes (:select / :reset / :update-in / :assoc-in). Each section
   lives in its own namespace under gallery.sections and exports an
   `initial-state` map and a `page` fn.

   The reactive model of docs/internals.md applies unchanged: this namespace is
   the only place the state atom is read. `gallery` derefs it once at the edge
   and every section receives plain values as narrow attrs, never the atom.

   Requiring `gtkiccup.adw` here is what registers the adw tags the libadwaita
   section shows (:header-bar :level :picture :revealer :spinner).

   Run it with `bb gallery`."
  (:require [gallery.sections.buttons :as buttons]
            [gallery.sections.text_input :as text-input]
            [gallery.sections.numbers :as numbers]
            [gallery.sections.pickers :as pickers]
            [gallery.sections.labels :as labels]
            [gallery.sections.status :as status]
            [gallery.sections.images :as images]
            [gallery.sections.boxes :as boxes]
            [gallery.sections.containers :as containers]
            [gallery.sections.scrolling :as scrolling]
            [gallery.sections.lists :as lists]
            [gallery.sections.pages :as pages]
            [gallery.sections.window_bars :as window-bars]
            [gallery.sections.adw :as libadwaita]
            [gallery.common :as common]
            [gtkiccup.core :as ui]
            [gtkiccup.ratom :as r]
            [gtkiccup.adw :as adw]))

;; ---------------------------------------------------------------------------
;; the section table -- one map per page, in sidebar order. Sections sharing a
;; :group must be adjacent; the sidebar partitions on :group to add headings.
;; ---------------------------------------------------------------------------

(def sections
  [{:id :buttons     :group "Input"               :title "Buttons & Choices"    :component buttons/page      :enabled? true :initial-state buttons/initial-state}
   {:id :text-input  :group "Input"               :title "Text Input"           :component text-input/page   :enabled? true :initial-state text-input/initial-state}
   {:id :numbers     :group "Input"               :title "Numbers & Ranges"     :component numbers/page      :enabled? true :initial-state numbers/initial-state}
   {:id :pickers     :group "Input"               :title "Pickers & Dialogs"    :component pickers/page      :enabled? true :initial-state pickers/initial-state}
   {:id :labels      :group "Display"             :title "Labels & Text"        :component labels/page       :enabled? true :initial-state labels/initial-state}
   {:id :status      :group "Display"             :title "Progress & Status"    :component status/page       :enabled? true :initial-state status/initial-state}
   {:id :images      :group "Display"             :title "Images"               :component images/page       :enabled? true :initial-state images/initial-state}
   {:id :boxes       :group "Layout"              :title "Boxes & Alignment"    :component boxes/page        :enabled? true :initial-state boxes/initial-state}
   {:id :containers  :group "Layout"              :title "Grids & Containers"   :component containers/page   :enabled? true :initial-state containers/initial-state}
   {:id :scrolling   :group "Layout"              :title "Scrolling"            :component scrolling/page    :enabled? true :initial-state scrolling/initial-state}
   {:id :lists       :group "Collections"         :title "Lists & Flow"         :component lists/page        :enabled? true :initial-state lists/initial-state}
   {:id :pages       :group "Navigation & Windows" :title "Pages & Disclosure"  :component pages/page        :enabled? true :initial-state pages/initial-state}
   {:id :window-bars :group "Navigation & Windows" :title "Window Bars & Controls" :component window-bars/page :enabled? true :initial-state window-bars/initial-state}
   {:id :adw         :group "libadwaita"          :title "libadwaita"           :component libadwaita/page   :enabled? true :initial-state libadwaita/initial-state}])

(def enabled-sections (filterv :enabled? sections))

(def section-by-id (into {} (map (juxt :id identity)) enabled-sections))

(def sidebar-items
  "Headings and sections share one vector because the list box addresses rows
   by position: an item's index here is its row index. Each group contributes a
   {:heading ...} item followed by its sections."
  (vec
   (mapcat (fn [group]
             (cons {:heading (:group (first group))} group))
           (partition-by :group sections))))

(def sidebar-index-by-id
  (into {} (keep (fn [[i item]] (when-let [id (:id item)] [id i]))
                 (map-indexed vector sidebar-items))))

(defn initial-state
  "The whole gallery's state: which section is selected, plus each section's
   own initial state, keyed by id."
  []
  {:selected (:id (first enabled-sections))
   :sections (into {} (map (juxt :id :initial-state) enabled-sections))})

;; One map of plain values. The dispatch swaps! into it; the ratom watch
;; re-renders the page, which re-samples it and passes fresh attrs down.
(defonce state (r/atom (initial-state)))

(def window-size
  "[width height]; shared with the smoke run and the screenshot."
  [1100 720])

;; ---------------------------------------------------------------------------
;; state transitions -- the four dispatch ops
;; ---------------------------------------------------------------------------

(defn select-section
  "Only enabled sections are in section-by-id, so a heading, a section not yet
   ported, or an unknown id leaves the selection alone."
  [state id]
  (if (contains? section-by-id id)
    (assoc state :selected id)
    state))

(defn select! [id]
  (swap! state select-section id))

(defn update-state
  "Handler data args come first, the event's own args are appended: on a click
   [:update-in path inc] calls (inc old), on a toggle [:assoc-in path] stores
   the toggle's new state, and [:assoc-in path v] stores v regardless."
  [state event [op path & args]]
  (let [args (concat args (:gtkiccup/args event))
        section-path (into [:sections (:selected state)] path)]
    (case op
      :select (let [index (first args)
                    item (when (integer? index) (get sidebar-items index))]
                (select-section state (:id item)))
      :reset (assoc-in state [:sections (:selected state)]
                       (:initial-state (section-by-id (:selected state))))
      :update-in (apply update-in state section-path args)
      :assoc-in (assoc-in state section-path (first args)))))

(defn prepare!
  "Reset the state and install the central dispatch. -main calls this before
   ui/run; the screenshot and the smoke run call it too."
  []
  (reset! state (initial-state))
  (ui/set-dispatch!
   (fn [event actions]
     (swap! state
            (fn [state]
              (reduce #(update-state %1 event %2) state actions))))))

;; ---------------------------------------------------------------------------
;; the sidebar -- grouped headings + selectable section rows
;; ---------------------------------------------------------------------------

(defn sidebar-row
  "A heading row is a small dim label that cannot be selected, activated or
   focused, and the CSS takes its hover highlight away: it must not look like
   something to click. A section row is selectable and activatable, and a
   not-yet-ported section is insensitive with a tooltip."
  [{:keys [id title heading enabled?]}]
  (if heading
    [:list-box-row.sidebar-heading {:key heading :selectable false :activatable false
                                    :focusable false}
     [:label.sidebar-heading-label {:label heading :xalign 0.0}]]
    (let [enabled (boolean enabled?)]
      [:list-box-row {:key id :sensitive enabled :selectable enabled :activatable enabled
                      :tooltip (when-not enabled "Not ported yet")}
       [:label {:label title :xalign 0.0}]])))

(defn sidebar
  "`sidebar-pane` gives the theme's sidebar background. No separators: they
   are a bottom border on each row, and the navigation-sidebar style rounds
   the rows, so every line curved up at both ends."
  [selected]
  [:scrolled.sidebar-pane {:width 240 :vexpand true :hscroll :never}
   (into [:list-box.navigation-sidebar
          {:selection-mode :browse :show-separators false
           :selected (sidebar-index-by-id selected)
           :on-selected [[:select]]}]
         (map sidebar-row sidebar-items))])

;; ---------------------------------------------------------------------------
;; the page chrome -- big title + Reset, then the section's own page
;; ---------------------------------------------------------------------------

(defn page [selected section-state]
  (let [{:keys [title component]} (section-by-id selected)]
    [:vbox {:spacing 12 :margin 16 :hexpand true :vexpand true}
     [:hbox {:spacing 12}
      [:label {:markup (str "<span size=\"xx-large\" weight=\"bold\">"
                            (common/escape title) "</span>")
               :halign :start :hexpand true}]
      [:button {:label "Reset" :on-click [[:reset]]}]]
     ;; keyed by the section id: switching sections rebuilds the subtree rather
     ;; than diffing one section's widgets into another's
     [:scrolled {:key selected :hexpand true :vexpand true}
      (component section-state)]]))

(defn gallery []
  (let [{:keys [selected sections]} @state]
    [:hbox {:spacing 0 :hexpand true :vexpand true}
     (sidebar selected)
     [:separator {:orientation :vertical}]
     (page selected (get sections selected))]))

;; shot.clj runs (gallery/app) and hands the result to ui/run, so app returns
;; the component fn rather than being one.
(defn app []
  (fn [] (gallery)))

(def css
  "The sidebar. libadwaita already gives each row a 36px minimum height, so
   the rows get only side padding. Headings drop that minimum, sit closer to
   the rows below them than to the ones above, and lose the hover and press
   highlight."
  ".navigation-sidebar { padding: 6px 0 12px; }
   .navigation-sidebar > row { padding: 0 10px; margin: 1px 8px; }
   .navigation-sidebar > row.sidebar-heading,
   .navigation-sidebar > row.sidebar-heading:hover,
   .navigation-sidebar > row.sidebar-heading:active {
     background: none; padding: 14px 10px 2px; min-height: 0; }
   .navigation-sidebar > row.sidebar-heading:first-child { padding-top: 6px; }
   .sidebar-heading-label { font-size: 0.82em; font-weight: 700; opacity: 0.55; }")

(defn -main [& _]
  (prepare!)
  (let [[width height] window-size]
    (ui/run #'gallery
            :title "gtkiccup · Widget gallery"
            :width width :height height
            :window adw/window
            :css css
            :app-id "gtkiccup.gallery")))

(comment
  ;; from the REPL: (ui/refresh!) after editing, or start with (future (-main))
  )