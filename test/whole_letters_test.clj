;; `run`'s :whole-letters: with it, the top bar of an E is as thick as the bottom
;; one, read from the pixels of a 2x screenshot. GTK 4.22 cuts the top row at 13 px.
(require '[babashka.ffi :as ffi] '[babashka.fs :as fs]
         '[gtkiccup.core :as ui] '[gtkiccup.dev :as dev] '[gtkiccup.ffi :as g])
(g/defcfn download "gdk_texture_download" [:pointer :pointer :long] :void)

(def tmp (fs/create-temp-dir {:prefix "gtkiccup-letters"}))
(def css "window { background: #000000; }
          .letter { font-family: 'Adwaita Sans'; font-size: 13px; font-weight: 700; color: #ffffff; }")

(defn until! [what f]
  (let [end (+ (System/currentTimeMillis) 5000)]
    (loop []
      (or (f)
          (if (> (System/currentTimeMillis) end)
            (throw (ex-info (str "never: " what) {}))
            (do (Thread/sleep 20) (recur)))))))

(defn rows
  "The PNG's pixel rows, each a vector of 0-255 greens."
  [path]
  (let [t (g/texture-from-filename path ffi/null)
        w (g/texture-get-width t)
        h (g/texture-get-height t)]
    (with-open [arena (ffi/confined-arena)]
      (let [data (ffi/alloc arena (* 4 w h))]
        (download t data (* 4 w))
        (g/object-unref t)
        (mapv (fn [y] (mapv (fn [x] (bit-and 0xff (ffi/read data :byte (+ 1 (* 4 (+ x (* y w)))))))
                            (range w)))
              (range h))))))

(defn bars
  "How thick each bar of the E is, top to bottom, in pixels: the ink in the
   column at 70% of the letter's width, summed per run of lit rows."
  [path]
  (let [rows (rows path)
        lit  (filter (fn [x] (some #(> (nth % x) 90) rows)) (range (count (first rows))))
        x    (+ (first lit) (quot (* 7 (- (last lit) (first lit))) 10))]
    (->> (map #(nth % x) rows)
         (partition-by #(> % 8))
         (filter #(> (first %) 8))
         (mapv #(/ (Math/round (* 10 (/ (reduce + %) 255.0))) 10.0)))))

(defn run-e
  "Shows an E with these `run` options: GTK's settings, and the E's bars."
  [n & opts]
  (let [ready (promise)
        th    (future (apply ui/run (fn [] [:vbox {} [:label {:class "letter" :halign :center} "E"]])
                             :title "letters" :css css
                             :on-layout (fn [_ _] (deliver ready true)) opts))
        path  (str (fs/path tmp (str n ".png")))]
    (until! "a painted window" #(realized? ready))
    (let [label    (get-in (:tree @ui/current) [:children 0 :widget])
          settings (ui/on-gtk-thread!
                    #(mapv (partial g/object-get-int (g/settings-get-default))
                           ["gtk-font-rendering" "gtk-hint-font-metrics" "gtk-xft-hinting"]))]
      (dev/screenshot! path label 2)
      (ui/close!)
      (assert (nil? (deref th 3000 :TIMEOUT)))
      {:settings settings :bars (bars path)})))

;; first, because the settings stay for the rest of the process
(def off (run-e "off" :whole-letters false))
(println "1) :whole-letters false leaves GTK's settings alone:" off)
(assert (not= 1 (first (:settings off))) "font rendering is manual although nobody asked")
;; not asserted: it is GTK's bug, and a GTK release may fix it
(when (and (= 3 (count (:bars off))) (< (+ 0.5 (first (:bars off))) (last (:bars off))))
  (println "   (GTK still cuts the top bar)"))

(def on (run-e "on"))
(println "2) by default nothing is hinted, and the E is whole:" on)
(assert (= [1 0 0] (:settings on)))
(assert (= 3 (count (:bars on))) "an E has three bars")
(assert (< (Math/abs (- (first (:bars on)) (last (:bars on)))) 0.5) "the top bar is cut")

(println "3) a manual font rendering that is already on stays as it is")
;; no app runs now, so this thread may call GTK
(g/object-set-int (g/settings-get-default) "gtk-xft-hinting" 1 ffi/null)
(def kept (run-e "kept"))
(assert (= [1 0 1] (:settings kept)) (pr-str kept))

(fs/delete-tree tmp)
(println "ALL OK")
(System/exit 0)
