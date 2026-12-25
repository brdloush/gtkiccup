;; Page crossfades: :enable-transitions and :transition-duration on a
;; :view-stack, and :on-transition-running on both stacks. A presented window,
;; because a stack animates only while it is mapped.
(require '[babashka.ffi :as ffi :refer [defcfn]]
         '[gtkiccup.adw :as adw] '[gtkiccup.core :as ui]
         '[gtkiccup.ratom :as r] '[gtkiccup.refs :as refs])
(defcfn mapped "gtk_widget_get_mapped" [:pointer] :int)
(defcfn fades? "adw_view_stack_get_enable_transitions" [:pointer] :int)
(defcfn duration "adw_view_stack_get_transition_duration" [:pointer] :int)

(def state (r/atom {:page "a" :fade {:enable-transitions true :transition-duration 80}}))
(def seen (atom []))

(defn pages [] [[:label {:name "a"} "a"] [:label {:name "b"} "b"]])
(defn view []
  (let [{:keys [page fade]} @state]
    [:vbox {}
     (into [:view-stack (merge {:ref "adw" :visible-child-name page
                                :on-transition-running #(swap! seen conj [:adw %])}
                               fade)]
           (pages))
     (into [:view-stack {:ref "plain" :visible-child-name page
                         :on-transition-running #(swap! seen conj [:plain %])}]
           (pages))
     (into [:stack {:ref "gtk" :visible-child page
                    :transition-type :crossfade :transition-duration 80
                    :on-transition-running #(swap! seen conj [:gtk %])}]
           (pages))]))

(def th (future (ui/run #'view :title "transition test" :width 300 :height 200
                        :window adw/window)))
(defn on [f] (ui/on-gtk-thread! f))
(defn until! [what f]
  (let [end (+ (System/currentTimeMillis) 5000)]
    (loop []
      (cond (on f) true
            (> (System/currentTimeMillis) end)
            (throw (ex-info (str "never: " what) {:seen @seen}))
            :else (do (Thread/sleep 20) (recur))))))
(defn of [k] (mapv second (filter #(= k (first %)) @seen)))

(loop [i 0] (when (and (nil? (:tree @ui/current)) (< i 200)) (Thread/sleep 25) (recur (inc i))))
(until! "mapped" #(every? (fn [n] (= 1 (mapped (refs/resolve n)))) ["adw" "plain" "gtk"]))

(println "1) the props land at build; left out, GTK's defaults stay")
(assert (= [1 80] (on #(vector (fades? (refs/resolve "adw")) (duration (refs/resolve "adw"))))))
(assert (= [0 200] (on #(vector (fades? (refs/resolve "plain")) (duration (refs/resolve "plain"))))))

(println "2) a switch reports its start and its end, in both kinds of stack")
(reset! seen [])
(swap! state assoc :page "b")
(until! "both crossfades ended" #(and (false? (last (of :adw))) (false? (last (of :gtk)))))
(println "  " @seen)
(assert (= [true false] (of :adw)))
(assert (= [true false] (of :gtk)))
(until! "the plain one ended too" #(false? (last (of :plain))))
;; with no crossfade AdwViewStack still reports both, back to back: an app can
;; wait for the end without asking whether there was anything to see
(assert (= [true false] (of :plain)))

(println "3) the props are live, and removing them restores the defaults")
(swap! state assoc :fade {:enable-transitions true :transition-duration 120})
(until! "duration 120" #(= 120 (duration (refs/resolve "adw"))))
(swap! state assoc :fade {})
(until! "defaults" #(= [0 200] [(fades? (refs/resolve "adw")) (duration (refs/resolve "adw"))]))

(println "4) turning the crossfade on and switching in one render fades that switch")
(reset! seen [])
(swap! state assoc :page "a" :fade {:enable-transitions true})
(until! "it faded" #(= [true false] (of :adw)))

(ui/close!)
(deref th 3000 nil)
(println "ALL OK")
(System/exit 0)
