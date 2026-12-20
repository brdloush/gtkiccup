(ns gallery.sections.adw
  "The libadwaita tags this repo registers on top of core: a HeaderBar, a
   LevelBar, a Picture, a Revealer and a Spinner. Requiring gtkiccup.adw (which
   gallery.main does) is what puts these tags in the table; this page is where
   they are shown. The spinner spins on its own -- there is no :spinning prop --
   and the revealer has no :transition-type here, only :revealed and :duration."
  (:require [gallery.common :refer [example section showcase support]]))

(def initial-state
  {:level 0.6 :revealed true})

(defn- header-bar-example []
  [example "HeaderBar"
   [showcase
    [:frame
     [:header-bar {}
      [:button {:slot :start :icon "open-menu-symbolic" :tooltip "Menu"}]
      [:label {:markup "<b>gtkiccup</b>"}]
      [:button {:slot :end :icon "go-next-symbolic" :tooltip "Next"}]]]]
   nil])

(def ^:private level-presets
  [{:title "Empty" :value 0.0} {:title "Low" :value 0.25}
   {:title "High" :value 0.75} {:title "Full" :value 1.0}])

(defn- level-example [state path]
  (let [level (get-in state path)]
    [example "LevelBar"
     [showcase
      [:vbox {:spacing 8}
       [:level {:min 0 :max 1 :value level :hexpand true}]
       (into [:hbox {:spacing 8}]
             (for [{:keys [title value]} level-presets]
               [:button {:label title :on-click [[:assoc-in path value]]}]))]]
     [support
      [:label {:label (str "Value: " (format "%.2f" level))
               :xalign 0.0 :wrap true :max-width-chars 28}]
      [:label {:label "A level bar shows a value within a range."
               :xalign 0.0 :wrap true :max-width-chars 28}]]]))

(defn- picture-example []
  [example "Picture"
   [showcase
    [:frame
     [:picture {:file "docs/images/weather.png"
                :content-fit :cover
                :can-shrink true
                :height 140
                :hexpand true}]]]
   nil])

(defn- revealer-example [state path]
  (let [revealed (get-in state path)]
    [example "Revealer"
     [showcase
      [:vbox {:spacing 8}
       [:check {:label "Reveal" :active revealed :halign :start
                :on-toggle [[:assoc-in path]]}]
       [:revealer {:revealed revealed :duration 250}
        [:frame
         [:label {:label "Revealed content" :margin 12 :xalign 0.0}]]]]]
     [support
      [:label {:label (if revealed "The revealer is open." "The revealer is closed.")
               :xalign 0.0 :wrap true :max-width-chars 28}]]]))

(defn- spinner-example []
  [example "Spinner"
   [showcase
    [:hbox {:spacing 12 :valign :center}
     [:spinner]
     [:label {:label "Working..."}]]]
   nil])

(defn page [state]
  [section
   [header-bar-example]
   [level-example state [:level]]
   [picture-example]
   [revealer-example state [:revealed]]
   [spinner-example]])