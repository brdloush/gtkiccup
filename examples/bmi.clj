(ns bmi
  "A BMI calculator, in babashka, over GTK4 + libadwaita.

   Two sliders (with -/+ for exact steps), one big number, a coloured gauge,
   and a line of advice. Metric or imperial from the header. The math and the
   words live in `bmicalc`, pure and tested; this file is only the page.

   Run it with `bb bmi`."
  (:require [bmicalc :as calc]
            [clojure.string :as str]
            [gtkiccup.adw :as adw]
            [gtkiccup.core :as ui]
            [gtkiccup.ratom :as r]))

;; The label colours are libadwaita's own named ones, because those follow the
;; theme: dark on a light card, bright on a dark one. A fixed yellow was
;; unreadable on white. There is no named blue (the accent is the user's
;; choice), so .cat-under mixes one into the text colour, which follows the
;; theme the same way. The gauge bands are mid tones that show on both cards.
(def css "
.bmi-value { font-size: 64px; font-weight: 800; letter-spacing: -2px; }
.bmi-cat { font-size: 18px; font-weight: 700; padding: 4px 14px; border-radius: 999px; }
.cat-under  { color: mix(@window_fg_color, #3584e4, 0.75);
              background: alpha(mix(@window_fg_color, #3584e4, 0.75), 0.15); }
.cat-normal { color: @success_color; background: alpha(@success_color, 0.15); }
.cat-over   { color: @warning_color; background: alpha(@warning_color, 0.15); }
.cat-obese  { color: @error_color; background: alpha(@error_color, 0.15); }
.hint { opacity: 0.7; }
.advice { font-weight: 600; }
.seg { min-height: 10px; }
.seg-under  { background: #62a0ea; border-radius: 5px 0 0 5px; }
.seg-normal { background: #33d17a; }
.seg-over   { background: #f5c211; }
.seg-obese  { background: #f66151; border-radius: 0 5px 5px 0; }
.marker { background: @window_fg_color; border-radius: 4px; min-width: 6px; min-height: 22px;
          box-shadow: 0 0 0 2px alpha(@window_bg_color, 0.8); }
.tick { font-size: 11px; opacity: 0.6; }
.stepper { min-width: 34px; min-height: 34px; padding: 0; }
")

(def initial-state {:system :metric :height 175 :weight 72})

;; Always metric (cm, kg); see bmicalc's docstring.
(defonce state (r/atom initial-state))

;; ---------------------------------------------------------------------------
;; views
;; ---------------------------------------------------------------------------

(defn gauge
  "Four coloured bands with a white marker. The bands are boxes of fixed
   width; the marker floats over them in an :overlay and moves by its
   margin. The tick labels sit in a :fixed, which is fine because they never
   move (a :fixed child's :x is read only at append)."
  [b]
  [:vbox {:spacing 4 :halign :center :margin-bottom 18}
   [:overlay
    [:hbox {:valign :center :height 22}
     (for [{:keys [key from to]} calc/categories]
       [:box {:class ["seg" (str "seg-" (name key))] :valign :center
              :width (Math/round (- (calc/gauge-x to) (calc/gauge-x from)))}])]
    [:box {:slot :over :class "marker" :halign :start :valign :center
           :margin-start (max 0 (- (Math/round (calc/gauge-x b)) 3))}]]
   [:fixed {:width calc/gauge-px :height 16}
    (for [t [18.5 25 30]]
      [:label {:label (str t) :class "tick" :width 40
               :x (- (Math/round (calc/gauge-x t)) 20) :y 0}])]])

(defn result-card [{:keys [system height weight]}]
  (let [b (calc/bmi height weight)
        c (calc/category b)]
    [:vbox {:class "card" :spacing 6}
     [:label {:label "Your BMI" :class "hint" :margin-top 18}]
     [:label {:label (calc/fmt-bmi b) :class "bmi-value"}]
     [:label {:label (:label c) :halign :center
              :class ["bmi-cat" (str "cat-" (name (:key c)))]}]
     [:label {:label (calc/advice system height weight) :class "advice" :margin-top 8}]
     [:label {:label (calc/range-text system height) :class "hint" :margin-bottom 12}]
     (gauge b)]))

(defn slider-card
  "A title, -/+ around the value, and a slider. `value`, `lo` and `hi` are in
   the user's units; `on-change` gets a whole number in those units."
  [{:keys [title text value lo hi on-change]}]
  (let [v (Math/round (double value))]
    [:vbox {:class "card" :spacing 4}
     [:hbox {:spacing 6 :margin-start 18 :margin-end 12 :margin-top 12}
      [:label {:label title :class "heading" :hexpand true :halign :start}]
      [:button {:icon "list-remove-symbolic" :class ["circular" "flat" "stepper"]
                :valign :center :tooltip (str "Less " (str/lower-case title))
                :on-click #(some-> (calc/step v -1 lo hi) on-change)}]
      [:label {:label text :class "title-2" :width 96}]
      [:button {:icon "list-add-symbolic" :class ["circular" "flat" "stepper"]
                :valign :center :tooltip (str "More " (str/lower-case title))
                :on-click #(some-> (calc/step v +1 lo hi) on-change)}]]
     [:scale {:min lo :max hi :step 1 :value value :draw-value false
              :margin-start 10 :margin-end 10 :margin-bottom 8
              :on-change-value (fn [x] (on-change (Math/round (double x))))}]]))

(defn unit-switch [system]
  [:hbox {:class "linked" :slot :start}
   (for [[k label] [[:metric "Metric"] [:imperial "Imperial"]]]
     [:button {:label label :class (when (= k system) "suggested-action")
               :on-click #(swap! state assoc :system k)}])])

(defn page
  "The whole page from one state map. No GTK in here, so a test can call it."
  [{:keys [system height weight] :as s}]
  (let [hu (get-in calc/units [system :height])
        wu (get-in calc/units [system :weight])]
    [:toolbar-view
     [:header-bar {:slot :top}
      (unit-switch system)
      [:window-title {:title "BMI" :subtitle "Body mass index"}]]
     [:scroll {:h :never}
      [:clamp {:max 440}
       [:vbox {:spacing 14 :margin 18}
        (result-card s)
        (slider-card {:title "Height" :text (calc/fmt-height system height)
                      :value (calc/height-in system height) :lo (:min hu) :hi (:max hu)
                      :on-change #(swap! state assoc :height (calc/height-cm system %))})
        (slider-card {:title "Weight" :text (calc/fmt-weight system weight)
                      :value (calc/weight-in system weight) :lo (:min wu) :hi (:max wu)
                      :on-change #(swap! state assoc :weight (calc/weight-kg system %))})]]]]))

(defn home [] (page @state))

(defn -main [& _]
  (ui/run #'home
          :title "BMI"
          :app-id "cz.brdloush.BbBmi"
          :app-name "BMI"
          :width 460 :height 600
          :window adw/window
          :css css))
