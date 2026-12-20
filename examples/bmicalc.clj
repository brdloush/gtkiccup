(ns bmicalc
  "The BMI calculator's model: the math, the units and the words. Pure, so
   test/bmicalc_test.clj checks it without a window.

   The state is always metric -- centimetres and kilograms. Imperial is only a
   way to show and enter it: a value goes into the user's units on the way to
   the screen and back into metric on the way in. So switching units never
   loses precision, and the BMI does not drift when you switch back and forth.")

;; ---------------------------------------------------------------------------
;; BMI
;; ---------------------------------------------------------------------------

(def categories
  "The WHO adult bands. `:to` is exclusive: 25.0 is already overweight."
  [{:key :under  :label "Underweight" :from 0    :to 18.5}
   {:key :normal :label "Healthy"     :from 18.5 :to 25}
   {:key :over   :label "Overweight"  :from 25   :to 30}
   {:key :obese  :label "Obese"       :from 30   :to ##Inf}])

(defn bmi
  "Weight over height squared, in kg/m². nil when either is not positive."
  [height-cm weight-kg]
  (when (and (pos? height-cm) (pos? weight-kg))
    (let [m (/ height-cm 100.0)]
      (/ weight-kg (* m m)))))

(defn category [b]
  (when b
    (first (filter #(< b (:to %)) categories))))

(defn fmt-bmi
  "One decimal, but never rounded into the next band: 24.98 is healthy, and
   as \"25.0\" it would sit next to the wrong label. It shows as 24.9."
  [b]
  (let [rounded (/ (Math/round (* 10.0 b)) 10.0)]
    (format "%.1f" (if (= (category rounded) (category b))
                     rounded
                     (/ (Math/floor (* 10.0 b)) 10.0)))))

(defn healthy-range
  "The weights, in kg, that give a healthy BMI at this height."
  [height-cm]
  (let [m2 (Math/pow (/ height-cm 100.0) 2)]
    [(* 18.5 m2) (* 25 m2)]))

;; ---------------------------------------------------------------------------
;; units
;; ---------------------------------------------------------------------------

(def cm-per-in 2.54)
(def kg-per-lb 0.45359237)

(def units
  "Per system: the unit, the slider range in that unit, and how many of it
   make one cm or one kg."
  {:metric   {:height {:unit "cm" :min 120 :max 220 :per-cm 1.0}
              :weight {:unit "kg" :min 30  :max 200 :per-kg 1.0}}
   :imperial {:height {:unit "in" :min 48  :max 87  :per-cm (/ 1 cm-per-in)}
              :weight {:unit "lb" :min 66  :max 440 :per-kg (/ 1 kg-per-lb)}}})

(defn height-in [system cm] (* cm (get-in units [system :height :per-cm])))
(defn weight-in [system kg] (* kg (get-in units [system :weight :per-kg])))
(defn height-cm [system v] (/ v (get-in units [system :height :per-cm])))
(defn weight-kg [system v] (/ v (get-in units [system :weight :per-kg])))

(defn step
  "One whole unit up (+1) or down (-1) from `v`, or nil when that would leave
   lo..hi. A value can start just outside: 120 cm is 47 inches and the inch
   slider starts at 48. Clamping alone would then make \"less\" go up."
  [v dir lo hi]
  (when (if (pos? dir) (< v hi) (> v lo))
    (max lo (min hi (+ v dir)))))

(defn fmt-height
  "175 cm, or 5′ 9″."
  [system cm]
  (if (= system :imperial)
    (let [i (Math/round (double (height-in :imperial cm)))]
      (str (quot i 12) "′ " (rem i 12) "″"))
    (str (Math/round (double cm)) " cm")))

(defn fmt-weight [system kg]
  (str (Math/round (double (weight-in system kg))) " "
       (get-in units [system :weight :unit])))

;; ---------------------------------------------------------------------------
;; words
;; ---------------------------------------------------------------------------

(def ^:private eps
  "Slack for float noise before a ceil or a floor: 25 * 1.8² is not quite 81."
  1e-9)

(defn advice
  "How far the weight is from the healthy range, in whole user units, and
   always enough to get there. Goes by the same category as the label, so the
   two agree at the edges: BMI 25.0 is overweight, and its advice is
   \"Lose 1 kg\", not \"in the healthy range\" and not \"Lose 0 kg\"."
  [system height-cm weight-kg]
  (let [[lo hi] (healthy-range height-cm)
        unit    (get-in units [system :weight :unit])
        say     (fn [verb n] (str verb " " (long n) " " unit " to reach a healthy weight"))]
    (case (:key (category (bmi height-cm weight-kg)))
      :under  (say "Gain" (Math/ceil (- (weight-in system (- lo weight-kg)) eps)))
      :normal "You are in the healthy range"
      ;; strictly below hi, hence the floor and one more
      (say "Lose" (inc (Math/floor (+ (weight-in system (- weight-kg hi)) eps)))))))

(defn range-text
  "Healthy weight for 175 cm: 57–76 kg. Rounded inward, so both ends really
   are healthy: the limit is 76.6 kg, and 77 is already overweight."
  [system height-cm]
  (let [[lo hi] (healthy-range height-cm)]
    (format "Healthy weight for %s: %d–%d %s"
            (fmt-height system height-cm)
            (long (Math/ceil (- (weight-in system lo) eps)))
            ;; hi itself is out, so a whole hi gives the number below it
            (long (dec (Math/ceil (- (weight-in system hi) eps))))
            (get-in units [system :weight :unit]))))

;; ---------------------------------------------------------------------------
;; the gauge
;; ---------------------------------------------------------------------------

(def gauge-px "The gauge's width in logical pixels." 360)
(def gauge-lo 15)
(def gauge-hi 40)

(defn gauge-x
  "Where a BMI sits on the gauge, in pixels from its left edge. Clamped, so
   a BMI of 12 or 55 pins the marker to an end instead of off the card."
  [b]
  (* gauge-px (/ (- (max gauge-lo (min gauge-hi (double b))) gauge-lo)
                 (double (- gauge-hi gauge-lo)))))
