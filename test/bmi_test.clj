;; The BMI calculator: its pure model, and its page built with no window.
(require '[bmicalc :as calc] '[bmi] '[clojure.string :as str])

(defn r1 [x] (/ (Math/round (* 10.0 x)) 10.0))

;; --- 1. the formula ------------------------------------------------------
(println "1) BMI and its guards")
(assert (= 23.1 (r1 (calc/bmi 180 75))))
(assert (= 23.5 (r1 (calc/bmi 175 72))))
(assert (nil? (calc/bmi 0 70)) "zero height must not divide")
(assert (nil? (calc/bmi 170 0)))
(assert (nil? (calc/category nil)))
(println "   180/75 = 23.1, 175/72 = 23.5, zero -> nil")

;; --- 2. the bands: :to is exclusive --------------------------------------
(println "2) category edges")
(assert (= [:under :normal :normal :over :over :obese :obese]
           (map (comp :key calc/category) [18.4 18.5 24.99 25 29.99 30 60])))
(println "   18.5 is healthy, 25 is overweight, 30 is obese")
;; the number on screen must agree with the label next to it
(assert (= ["18.4" "24.9" "29.9"] (map calc/fmt-bmi [18.46 24.98 29.97]))
        "rounded into the next band")
(assert (= ["18.5" "24.0" "25.0" "26.5"] (map calc/fmt-bmi [18.5 23.99 25.0 26.51])))
(println "   24.98 shows as 24.9, not as a healthy 25.0")

;; --- 3. the healthy range ------------------------------------------------
(println "3) healthy range")
(assert (= [59.9 81.0] (mapv r1 (calc/healthy-range 180))))
(let [[lo hi] (calc/healthy-range 175)]
  (assert (= 18.5 (r1 (calc/bmi 175 lo))))
  (assert (= 25.0 (r1 (calc/bmi 175 hi)))))
(println "   180 cm -> 59.9..81.0 kg; its ends are BMI 18.5 and 25")

;; --- 4. units ------------------------------------------------------------
(println "4) units round-trip and format")
(doseq [cm [120 150.5 175 220]]
  (assert (< (Math/abs (- cm (calc/height-cm :imperial (calc/height-in :imperial cm)))) 1e-9)))
(doseq [kg [30 72 199.9]]
  (assert (< (Math/abs (- kg (calc/weight-kg :imperial (calc/weight-in :imperial kg)))) 1e-9)))
(assert (= "180 cm" (calc/fmt-height :metric 180.4)))
(assert (= "5′ 11″" (calc/fmt-height :imperial 180)))
(assert (= "6′ 0″" (calc/fmt-height :imperial 182.88)) "72 inches is 6 feet, not 5′ 12″")
(assert (= "176 lb" (calc/fmt-weight :imperial 80)))
(assert (= "Healthy weight for 175 cm: 57–76 kg" (calc/range-text :metric 175)))
(assert (= "Healthy weight for 5′ 9″: 125–168 lb" (calc/range-text :imperial 175)))
;; every height: both printed ends are healthy
(doseq [system [:metric :imperial], cm (range 120 221)]
  (let [[lo hi] (map parse-long (rest (re-find #"(\d+)–(\d+)" (calc/range-text system cm))))]
    (doseq [w [lo hi]]
      (assert (= :normal (:key (calc/category (calc/bmi cm (calc/weight-kg system w)))))
              (str system " " cm " cm: " w " is not healthy")))))
(println "   exact round-trip; 180 cm = 5′ 11″; 80 kg = 176 lb")

;; --- 5. advice -----------------------------------------------------------
(println "5) advice")
(assert (= "Lose 26 kg to reach a healthy weight" (calc/advice :metric 170 98)))
(assert (= "Gain 12 lb to reach a healthy weight" (calc/advice :imperial 185 58)))
(assert (= "You are in the healthy range" (calc/advice :metric 180 75)))
;; just past the top edge: rounding to nearest would say "Lose 0 kg"
(let [[_ hi] (calc/healthy-range 180)]
  (assert (= "Lose 1 kg to reach a healthy weight" (calc/advice :metric 180 (+ hi 0.2)))))
(assert (= "Lose 1 kg to reach a healthy weight" (calc/advice :metric 180 81)) "BMI exactly 25")
;; everywhere on both sliders: the advice agrees with the label, and taking it
;; really lands in the healthy band
(doseq [system [:metric :imperial]
        :let [{h :height w :weight} (calc/units system)]
        hv (range (:min h) (inc (:max h)))
        wv (range (:min w) (inc (:max w)))]
  (let [cm    (calc/height-cm system hv)
        at    #(:key (calc/category (calc/bmi cm (calc/weight-kg system %))))
        text  (calc/advice system cm (calc/weight-kg system wv))
        n     (some-> (re-find #"\d+" text) parse-long)
        after (cond (str/starts-with? text "Gain") (+ wv n)
                    (str/starts-with? text "Lose") (- wv n)
                    :else wv)]
    (assert (= (= :normal (at wv)) (nil? n)) (str system " " hv " " wv ": " text))
    (assert (= :normal (at after)) (str system " " hv " " wv ": " text))))
(println "   lose, gain, in range; never \"Lose 0 kg\"; right for every slider position")

;; --- 6. the gauge --------------------------------------------------------
(println "6) gauge positions")
(assert (= 0.0 (calc/gauge-x 15)))
(assert (= (double calc/gauge-px) (calc/gauge-x 40)))
(assert (= 0.0 (calc/gauge-x 9)) "a low BMI pins to the left end")
(assert (= (double calc/gauge-px) (calc/gauge-x 70)) "a high one pins to the right")
(assert (= 144.0 (calc/gauge-x 25)))
(println "   15 -> 0, 25 -> 144, 40 ->" calc/gauge-px "px, clamped outside")

;; --- 7. the page, with no window -----------------------------------------
(defn nodes [x]
  (if (sequential? x)
    (cons x (mapcat nodes (filter sequential? x)))
    []))
(defn labels [tree]
  (set (keep #(when (= :label (first %)) (:label (second %))) (nodes tree))))
(defn by [tag pred tree]
  (first (filter #(and (vector? %) (= tag (first %)) (pred (second %))) (nodes tree))))

(println "7) the page from one state map")
(let [p (bmi/page {:system :metric :height 178 :weight 84})
      ls (labels p)]
  (assert (every? ls ["26.5" "Overweight" "Lose 5 kg to reach a healthy weight"
                      "Healthy weight for 178 cm: 59–79 kg" "178 cm" "84 kg"])
          (str "missing labels in " ls))
  (assert (= ["bmi-cat" "cat-over"] (:class (second (by :label #(= "Overweight" (:label %)) p)))))
  (assert (= "suggested-action" (:class (second (by :button #(= "Metric" (:label %)) p))))))
(let [ls (labels (bmi/page {:system :imperial :height 175 :weight 72}))]
  (assert (every? ls ["23.5" "Healthy" "5′ 9″" "159 lb"]) (str "imperial labels: " ls)))
(println "   metric and imperial pages carry the right words and colour class")

;; --- 8. the handlers change the state, in metric -------------------------
(println "8) handlers")
(reset! bmi/state {:system :metric :height 175 :weight 72})
(defn handler [tag pred k] (get (second (by tag pred (bmi/home))) k))
((handler :button #(= "Imperial" (:label %)) :on-click))
(assert (= :imperial (:system @bmi/state)))
;; the weight slider speaks pounds now, and the state stays in kg
((handler :scale #(= 440 (:max %)) :on-change-value) 176.0)
(assert (< (Math/abs (- 79.83 (:weight @bmi/state))) 0.01) (str @bmi/state))
;; + on the weight: one pound up, from the shown value
((handler :button #(= "More weight" (:tooltip %)) :on-click))
(assert (= "177 lb" (calc/fmt-weight :imperial (:weight @bmi/state))))
;; - on the height stops at the slider's lower end
(swap! bmi/state assoc :height (calc/height-cm :imperial 48))
((handler :button #(= "Less height" (:tooltip %)) :on-click))
(assert (= 48 (Math/round (calc/height-in :imperial (:height @bmi/state)))))
;; 120 cm is 47 inches and 200 kg is 441 lb, both just outside the imperial
;; sliders. "Less" must not go up there, nor "more" down; the way back works.
(reset! bmi/state {:system :imperial :height 120 :weight 200})
((handler :button #(= "Less height" (:tooltip %)) :on-click))
((handler :button #(= "More weight" (:tooltip %)) :on-click))
(assert (= {:system :imperial :height 120 :weight 200} @bmi/state) (str @bmi/state))
((handler :button #(= "More height" (:tooltip %)) :on-click))
((handler :button #(= "Less weight" (:tooltip %)) :on-click))
(assert (= "4′ 0″" (calc/fmt-height :imperial (:height @bmi/state))))
(assert (= "440 lb" (calc/fmt-weight :imperial (:weight @bmi/state))))
(println "   Imperial, slider in lb, + one lb, - stops at the end and never turns round")

(println "ALL OK")
