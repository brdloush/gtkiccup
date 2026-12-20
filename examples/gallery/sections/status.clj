(ns gallery.sections.status
  "Progress and status: ProgressBar (Advance/Reset), Spinner and LevelBar
   (Empty/Low/High/Full). The PR's Spinner had a :spinning toggle; AdwSpinner
   has no such property and spins on its own, so the demo shows it as-is."
  (:require [gallery.common :refer [example section showcase support]]))

(def initial-state {:progress 0 :level 0.0})

(defn- progress-bar-example [state path]
  (let [progress (get-in state path)]
    [example "ProgressBar"
     [showcase
      [:progress-bar {:fraction (/ progress 100.0)
                      :show-text true
                      :text (str progress "%")
                      :tooltip "Task progress"
                      :hexpand true}]]
     [support
      [:button {:sensitive (< progress 100)
                :on-click [[:update-in path + 10]]
                :halign :start} "Advance 10%"]
      [:button {:on-click [[:assoc-in path 0]] :halign :start} "Reset"]]]))

(defn- spinner-example []
  [example "Spinner"
   [showcase
    [:spinner {:width 24 :height 24
               :tooltip "Activity"
               :halign :start}]]
   [support [:label {:label "AdwSpinner spins on its own."
                     :xalign 0.0 :wrap true :max-width-chars 28}]]])

(defn- level-bar-example [state path]
  (let [level (get-in state path)]
    [example "LevelBar"
     [showcase
      [:level {:value level :tooltip "Level" :hexpand true}]]
     [support
      [:label {:label (str "Level: " (int (* 100 level)) "%")
               :xalign 0.0 :wrap true :max-width-chars 28}]
      [:button {:on-click [[:assoc-in path 0.0]] :halign :start} "Empty"]
      [:button {:on-click [[:assoc-in path 0.25]] :halign :start} "Low"]
      [:button {:on-click [[:assoc-in path 0.75]] :halign :start} "High"]
      [:button {:on-click [[:assoc-in path 1.0]] :halign :start} "Full"]]]))

(defn page [state]
  [section
   [progress-bar-example state [:progress]]
   [spinner-example]
   [level-bar-example state [:level]]])