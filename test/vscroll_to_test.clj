;; :vscroll-to on a :scrolled -- the request an app makes to put a page back
;; where the user left it. It has to work on a window that was just built (no
;; height yet, so GTK would clamp a plain set to 0), follow content that grows
;; a little later, stop at the end of content that is too short, give way the
;; moment the user scrolls, and act again when the value changes. Needs a real
;; window and a running main loop: the request runs once per drawn frame.
(require '[gtkiccup.core :as ui] '[gtkiccup.dev :as dev] '[gtkiccup.ffi :as g]
         '[gtkiccup.widgets :as w])

(def rows   (atom 100))   ; 40 px each
(def target (atom 1500))
(def gen    (atom 0))     ; the window's :key -- a new value rebuilds it

(defn view []
  [:scrolled {:key (str "sw-" @gen) :vexpand true :vscroll-to @target}
   [:vbox {:valign :start}
    (for [i (range @rows)] [:label {:key (str i) :height 40} (str "row " i)])]])

(def th (future (ui/run #'view :title "vscroll-to test" :width 400 :height 300)))

(defn sw [] (dev/on-gtk-thread! #(-> @ui/current :tree :widget)))
(defn adj-read []
  (dev/on-gtk-thread!
   #(let [a (g/scrolled-window-get-vadjustment (-> @ui/current :tree :widget))]
      {:v (g/adjustment-get-value a)
       :reach (- (g/adjustment-get-upper a) (g/adjustment-get-page-size a))})))
(defn wait-until
  "Polls (pred) every 20 ms for up to ms; returns its last value."
  [ms pred]
  (let [end (+ (System/currentTimeMillis) ms)]
    (loop []
      (let [r (try (pred) (catch Throwable _ nil))]
        (if (or r (> (System/currentTimeMillis) end)) r
            (do (Thread/sleep 20) (recur)))))))   ; the poll interval, not a wait
(defn near? [a b] (< (Math/abs (- (double a) (double b))) 1.0))
(defn rerender! [] (ui/refresh!))
(defn frames!
  "Waits until the window has drawn k more frames (a frame callback of our own
   keeps them coming); true when it has."
  [k]
  (let [p (promise) n (atom 0)]
    (dev/on-gtk-thread!
     #(w/each-frame-until! (sw) (fn [] (when (>= (swap! n inc) k) (deliver p true) true))))
    (deref p 3000 false)))

;; the window must be up (the root widget exists) before anything is read
(assert (wait-until 20000 #(some? (sw))) "the window never came up")

(println "1) a window built with :vscroll-to opens scrolled there")
(assert (wait-until 3000 #(near? 1500 (:v (adj-read))))
        (str "did not reach 1500: " (adj-read)))
(println "   ->" (:v (adj-read)))

(println "2) content that grows later: it follows, then lands on the target")
(reset! rows 30) (reset! target 2500) (swap! gen inc) (rerender!)
(assert (wait-until 3000 #(let [{:keys [v reach]} (adj-read)] (and (pos? reach) (near? v reach))))
        (str "with 30 rows it should sit at the end: " (adj-read)))
(reset! rows 150) (rerender!)
(assert (wait-until 3000 #(near? 2500 (:v (adj-read))))
        (str "after the rows arrived it did not reach 2500: " (adj-read)))
(println "   ->" (:v (adj-read)))

(println "3) a target past the end stops at the end")
(reset! rows 60) (reset! target 99999) (swap! gen inc) (rerender!)
(assert (wait-until 3000 #(let [{:keys [v reach]} (adj-read)] (and (> reach 1000) (near? v reach))))
        (str "should be at the end of the content: " (adj-read)))
(println "   ->" (adj-read))

(println "4) the user scrolling first cancels the request")
(reset! rows 30) (reset! target 5000) (swap! gen inc) (rerender!)
(assert (wait-until 3000 #(let [{:keys [v reach]} (adj-read)] (and (pos? reach) (near? v reach)))))
(dev/on-gtk-thread! #(g/adjustment-set-value (g/scrolled-window-get-vadjustment (sw)) 100.0))
(reset! rows 200) (rerender!)
(assert (wait-until 3000 #(> (:reach (adj-read)) 5000)) "the rows did not arrive")
;; give a request that was still running every chance to move it
(assert (frames! 5) "no frames were drawn")
(assert (near? 100 (:v (adj-read))) (str "the user's 100 was overridden: " (adj-read)))
(println "   -> stays at" (:v (adj-read)))

(println "5) a new value on the same window scrolls again; the same value does not")
(reset! target 800) (rerender!)
(assert (wait-until 3000 #(near? 800 (:v (adj-read)))) (str "did not move to 800: " (adj-read)))
(dev/on-gtk-thread! #(g/adjustment-set-value (g/scrolled-window-get-vadjustment (sw)) 50.0))
(rerender!)
(assert (frames! 5) "no frames were drawn")
(assert (near? 50 (:v (adj-read))) (str "an unchanged :vscroll-to moved the page: " (adj-read)))
(println "   -> 800, then the user's 50 kept on a re-render")

(println "6) after vscroll-to-ms it gives up waiting for content")
(alter-var-root #'w/vscroll-to-ms (constantly 150))
(reset! rows 30) (reset! target 4000) (swap! gen inc) (rerender!)
(assert (wait-until 3000 #(let [{:keys [v reach]} (adj-read)] (and (pos? reach) (near? v reach)))))
(def stuck-at (:v (adj-read)))
(Thread/sleep 300)   ; deliberate: the time limit itself is what is tested
(reset! rows 200) (rerender!)
(assert (wait-until 3000 #(> (:reach (adj-read)) 4000)) "the rows did not arrive")
(assert (frames! 5) "no frames were drawn")
(assert (near? stuck-at (:v (adj-read))) (str "it moved after the time limit: " (adj-read)))
(alter-var-root #'w/vscroll-to-ms (constantly 1500))
(println "   -> stayed at" stuck-at)

(println "ALL OK")
(ui/close!)
(System/exit 0)
