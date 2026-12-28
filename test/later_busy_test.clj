;; later! must run while GTK is busy drawing. On a slow screen an endless
;; animation keeps a redraw waiting all the time, and a plain g_idle_add
;; (priority 200) then never gets a turn. A source that is always ready at
;; GTK's own drawing priority (120) stands in for that here.
(require '[babashka.ffi :as ffi]
         '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g])

(g/gtk-init)
(def redraws (atom 0))
(def always-drawing
  (ffi/callback (ffi/global-arena) (fn [_data] (swap! redraws inc) 1) [:pointer] :int))
(g/idle-add-full 120 always-drawing nil nil)

(defn iterate-until [done?]
  (let [deadline (+ (System/nanoTime) (* 2 1000 1000 1000))]
    (while (and (not (done?)) (< (System/nanoTime) deadline))
      (g/main-iteration nil 0))))

(println "1) later! runs while a redraw is always waiting")
(def ran? (atom false))
(ui/later! #(reset! ran? true))
(iterate-until #(deref ran?))
(println "   -> ran:" @ran? "after" @redraws "redraws")
(assert @ran? "later! never ran: drawing held it back")

(println "2) a later! that posts itself again does not hold drawing back")
(def reposts (atom 0))
(defn repost! [] (swap! reposts inc) (ui/later! repost!))
(reset! redraws 0)
(repost!)
(iterate-until #(and (> @reposts 50) (> @redraws 50)))
(println "   -> reposts:" @reposts "redraws:" @redraws)
(assert (and (> @reposts 50) (> @redraws 50)) "drawing and later! must take turns")

(println "ALL OK")
(System/exit 0)
