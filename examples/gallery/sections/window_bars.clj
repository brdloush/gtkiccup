(ns gallery.sections.window_bars
  "Window chrome: a HeaderBar with window controls at both ends, a draggable
   WindowHandle, an ActionBar that slides in for a selection mode, and a
   SearchBar filtering a list.

   The PR let the header bar draw its own title buttons (:show-title-buttons);
   this GTK's :header-bar has no such prop, so the window controls are always
   rendered explicitly at :start and :end and the own-title-buttons toggle is
   gone. :search-bar :search-mode-enabled becomes :search-mode and
   :on-search-mode-enabled becomes :on-search-mode."
  (:require [clojure.string :as str]
            [gallery.common :refer [example section showcase support]]))

(def initial-state
  {:bars {:last-action "Nothing clicked yet."
          :selection-mode false
          :decoration-layout "close:minimize,maximize"}
   :search {:searching false :query ""}})

(defn- bars-example [state path]
  (let [{:keys [last-action selection-mode decoration-layout]} (get-in state path)
        report (fn [title] [[:assoc-in (conj path :last-action) (str title " clicked.")]])]
    [example "HeaderBar / ActionBar / WindowControls / WindowHandle"
     [showcase
      [:frame
       [:vbox
        [:header-bar {}
         [:window-controls {:slot :start :side :start :decoration-layout decoration-layout}]
         [:button {:slot :start :icon "go-previous-symbolic" :tooltip "Back"
                   :on-click (report "Back")}]
         [:label {:markup "<b>Document</b>"}]
         [:button {:slot :end :icon "open-menu-symbolic" :tooltip "Menu"
                   :on-click (report "Menu")}]
         [:window-controls {:slot :end :side :end :decoration-layout decoration-layout}]]
        [:window-handle
         [:label {:margin 6} "Drag this strip to move the window"]]
        [:separator {:orientation :horizontal}]
        [:action-bar {:revealed selection-mode}
         [:label {:slot :start} "2 selected"]
         [:button {:slot :end :on-click (report "Delete")} "Delete"]
         [:button {:slot :end :on-click [[:assoc-in (conj path :selection-mode) false]]} "Cancel"]]]]]
     [support
      [:label {:wrap true :xalign 0.0 :max-width-chars 28}
       "The window controls act on the gallery window; drag the strip below the bar to move it."]
      [:label {:xalign 0.0 :wrap true :max-width-chars 28} "Decoration layout"]
      [:entry {:value decoration-layout :hexpand true
               :placeholder "icon:minimize,maximize,close"
               :tooltip "Window controls layout"
               :on-change [[:assoc-in (conj path :decoration-layout)]]}]
      [:check {:active selection-mode :halign :start
               :on-toggle [[:assoc-in (conj path :selection-mode)]]} "Selection mode"]
      [:label {:xalign 0.0 :wrap true :max-width-chars 28} last-action]]]))

(def ^:private fruit ["Apple" "Apricot" "Banana" "Blueberry" "Cherry" "Grape"])

(defn- search-example [state path]
  (let [{:keys [searching query]} (get-in state path)
        needle (str/lower-case query)
        matches (filter #(str/includes? (str/lower-case %) needle) fruit)]
    [example "SearchBar"
     [showcase
      [:search-bar {:search-mode searching :show-close-button true
                    :on-search-mode [[:assoc-in (conj path :searching)]]}
       [:search-entry {:value query :placeholder "Filter fruit" :tooltip "Fruit filter"
                       :on-change [[:assoc-in (conj path :query)]]}]]
      (into [:vbox {:spacing 4}]
            (for [name matches]
              [:label {:key name :xalign 0.0} name]))
      (when (empty? matches)
        [:label {:xalign 0.0} "No fruit matches."])]
     [support
      [:toggle {:active searching :halign :start
                :on-toggle [[:assoc-in (conj path :searching)]]} "Search"]]]))

(defn page [state]
  [section
   [bars-example state [:bars]]
   [search-example state [:search]]])