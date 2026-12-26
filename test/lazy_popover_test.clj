;; The :popover prop of :menu-button (gtkiccup.menu-button): nothing is built
;; before the first press; the press builds it and it opens; it is kept, and
;; follows its prop (in place while open, at the next press while closed); it
;; goes away with the prop and with the button, and the button can switch
;; between the prop and a popover given as a child. Needs a presented window.
(require '[babashka.ffi :as ffi :refer [defcfn]]
         '[gtkiccup.alias :as ga]
         '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g] '[gtkiccup.menu-button :as mb]
         '[gtkiccup.ratom :as r] '[gtkiccup.refs :as refs])
(defcfn emit "g_signal_emit_by_name" [:pointer :string :&] :void)
(defcfn mapped "gtk_widget_get_mapped" [:pointer] :int)
(defcfn sensitive "gtk_widget_is_sensitive" [:pointer] :int)
(defcfn first-child "gtk_widget_get_first_child" [:pointer] :pointer)
(defcfn popup "gtk_menu_button_popup" [:pointer] :void)
(defcfn button-label "gtk_button_get_label" [:pointer] :string)
(defcfn label-text "gtk_label_get_text" [:pointer] :string)

(def state (r/atom {:how :prop :text "one" :button? true}))
(def bodies (atom 0))
(def clicks (atom []))
(def life (atom []))

;; an alias, so the test can count how often the menu's body is made
(ga/register-alias! :test/menu {}
  (fn [{:keys [text]} _]
    (swap! bodies inc)
    [:popover {:ref "pop" :close-on-click true}
     [:vbox {:replicant/on-mount   (fn [_] (swap! life conj :mount))
             :replicant/on-unmount (fn [_] (swap! life conj :unmount))}
      [:label {:ref "text"} text]
      [:button {:ref "row" :label (str "row " text)
                :on-click (fn [] (swap! clicks conj text))}]]]))

(defn view []
  (let [{:keys [how text button? n]} @state]
    [:vbox {}
     [:label (str "render " n)]
     (when button?
       [:menu-button (cond-> {:ref "menu" :icon "view-more-symbolic"}
                       (= :prop how) (assoc :popover [:test/menu {:text text}])
                       (= :bad how)  (assoc :popover [:label "not a popover"]))
        (when (= :child how)
          [:popover {:ref "child-pop"} [:label "a child"]])])
     [:button {:label "other"}]]))

(def th (future (ui/run #'view :title "lazy popover test" :width 300 :height 200
                        :window ui/chromeless-window)))

(defn on [f] (ui/on-gtk-thread! f))
(defn until!
  "Polls (f) on the GTK thread until it is truthy; fails the test after 5 s."
  [what f]
  (let [end (+ (System/currentTimeMillis) 5000)]
    (loop []
      (cond (on f) true
            (> (System/currentTimeMillis) end) (throw (ex-info (str "never: " what) {}))
            :else (do (Thread/sleep 20) (recur))))))   ; the poll interval
(defn button [] (refs/resolve "menu"))
(defn popover [] (let [p (g/menu-button-get-popover (button))] (when-not (g/null? p) p)))
(defn open? [] (boolean (some-> (popover) mapped pos?)))
(defn open! [] (on #(popup (button))) (until! "the popover opened" open?))
(defn close! [] (on #(ui/popdown! "menu")) (until! "it closed" (complement open?)))
(def renders (atom 0))
(defn render!
  "Changes the state and waits until that render is on screen."
  [& kvs]
  (let [n (swap! renders inc)]
    (swap! state merge (assoc (apply hash-map kvs) :n n))
    (until! "the render" #(= (str "render " n)
                             (-> @ui/current :tree :children first :props :label)))))
(defn menus [] @@(resolve 'gtkiccup.menu-button/menus))

(loop [i 0] (when (and (nil? (:tree @ui/current)) (< i 200)) (Thread/sleep 25) (recur (inc i))))
(until! "the window mapped" #(= 1 (mapped (button))))

(println "1) nothing is built before the first press, and the button can be pressed")
(on (fn []
      (assert (nil? (popover)) "the popover was built with the button")
      (assert (nil? (mb/popover-tree (button))))
      (assert (nil? (refs/resolve "pop")))
      (assert (pos? (sensitive (first-child (button)))) "GTK greyed the button")))
(assert (= 0 @bodies) (str "the menu's body ran: " @bodies))

(println "2) the first press builds it and opens it; its handler works, and closes it")
(open!)
(on (fn []
      (assert (= (ffi/address (refs/resolve "pop")) (ffi/address (popover))) "its :ref")
      (assert (= :popover (:tag (mb/popover-tree (button)))))
      (assert (= [:mount] @life) (str "hooks: " @life))
      (emit (refs/resolve "row") "clicked")))
(until! "the click closed it" (complement open?))
(assert (= ["one"] @clicks))

(println "3) it is kept: a second press builds nothing")
(def pop-1 (on #(ffi/address (popover))))
(open!)
(assert (= pop-1 (on #(ffi/address (popover)))))
(assert (= 1 @bodies) (str "the body ran again: " @bodies))

(println "4) a change while it is open shows at once, in the same widgets")
(def text-1 (on #(ffi/address (refs/resolve "text"))))
(render! :text "two")
(until! "the new text" #(= "two" (label-text (refs/resolve "text"))))
(assert (on open?) "the change closed it")
(assert (= text-1 (on #(ffi/address (refs/resolve "text")))) "the label was built anew")
(assert (= 2 @bodies))

(println "5) a change while it is closed waits for the next press")
(close!)
(render! :text "three")
(render! :text "four")
(assert (= 2 @bodies) "a closed menu rendered")
(open!)
(on (fn []
      (assert (= "four" (label-text (refs/resolve "text"))))
      (assert (= "row four" (button-label (refs/resolve "row"))))
      (emit (refs/resolve "row") "clicked")))
(assert (= ["one" "four"] @clicks) (str "a stale handler ran: " @clicks))
(until! "closed" (complement open?))
(assert (= 3 @bodies))

(println "6) from the prop to a child popover, and back")
(render! :how :child)
(on (fn []
      (assert (= (ffi/address (refs/resolve "child-pop")) (ffi/address (popover))))
      (assert (nil? (refs/resolve "pop")) "the old popover's :ref is still there")))
(assert (= [:mount :unmount] @life) (str "hooks: " @life))
(assert (empty? (menus)))
(render! :how :prop)
(on #(assert (nil? (popover)) "the child popover is still there"))
(open!)
(assert (= "four" (on #(label-text (refs/resolve "text")))))

(println "7) without either, the button is inert again")
(close!)
(render! :how :none)
(on (fn []
      (assert (nil? (popover)))
      (assert (zero? (sensitive (first-child (button)))))))

(println "8) something that is not a popover is reported, and the app goes on")
(reset! ui/last-error nil)
(render! :how :bad)
(on #(popup (button)))
(assert (re-find #"must be a popover" (str (:message @ui/last-error))) (pr-str @ui/last-error))

(println "9) the button goes: an open popover goes with it, refs, hooks and state too")
(render! :how :prop)
(open!)
(reset! life [])
(reset! ui/last-error nil)
(render! :button? false)
;; GTK holds on to a button whose popover is open until the popover is gone
(until! "the menu was unmounted" #(= [:unmount] @life))
(on (fn [] (assert (nil? (refs/resolve "pop"))) (assert (nil? (refs/resolve "menu")))))
(until! "the destroyed button's state is gone" #(empty? (menus)))
(render! :button? true)
(render! :button? false)
(assert (empty? (menus)) "a button that was never pressed kept its state")
(assert (nil? @ui/last-error) (pr-str @ui/last-error))

(ui/close!)
(deref th 3000 nil)
(println "ALL OK")
(System/exit 0)
