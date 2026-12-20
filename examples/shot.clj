(ns shot
  "Writes docs/images/<app>.png: opens an example, waits for real data, then has the
   app render a picture of itself.

   The screenshot goes through GSK from inside the process, because GNOME
   refuses D-Bus screenshots from unsandboxed callers. `dev/later!` hops the
   waiting worker back onto the GTK thread, which is the only thread allowed to
   touch widgets.

   `bb shot` runs this inside the headless cage (scripts/headless), where it
   first sets the virtual output to the target's :size at scale 2 (or
   GTKICCUP_SHOT_SCALE). cage sizes the window to the output, so the picture is
   exactly :size, at HiDPI, the same on every machine. `bb shot-direct` shoots
   on your own display instead, at its scale, and the window manager decides
   the final size.

   `bb shot [monitor|weather|deck|gallery|bmi] [path]`"
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [gtkiccup.adw :as adw]
            [gtkiccup.core :as ui]
            [gtkiccup.dev :as dev]
            [wl-output]
            [bmi]
            [deck]
            [gallery.main :as gallery]
            [monitor]
            [weather]))

(def targets
  {"monitor" {:path "docs/images/monitor.png"
              :title "System Monitor"
              :size [760 880]
              ;; startup includes class loading and the first paint, so the CPU
              ;; figure would read high; wait for it to settle
              :settle 7000
              :start (fn [] (monitor/start-polling! monitor/state))
              :app   (fn [] (monitor/app))
              :css   (fn [] monitor/css)
              :overlay! (fn [w] (reset! monitor/overlay w))}
   "bmi"     {:path "docs/images/bmi.png"
              :title "BMI"
              :size [460 600]
              :settle 800
              ;; overweight: the yellow band, and advice with a number in it
              :start (fn [] (reset! bmi/state {:system :metric :height 178 :weight 84})
                       (fn []))
              :app   (fn [] #'bmi/home)
              :css   (fn [] bmi/css)
              :overlay! (fn [_] nil)}
   "deck"    {:path "docs/images/deck.png"
              :title "Deck"
              :size [900 620]
              :settle 1200
              ;; page 1 is the bullets slide: shows type, markup and the chrome
              :start (fn [] (deck/load-deck! "examples/talk.md")
                       (swap! deck/state assoc :index 1)
                       (fn []))
              :app   (fn [] (deck/app))
              :css   (fn [] deck/css)
              :overlay! (fn [_] nil)}
   "gallery" {:path "docs/images/gallery.png"
              :title "gtkiccup widget gallery"
              ;; matches gallery/window-size, so the headless output is exactly
              ;; the window the app opens at
              :size [1100 720]
              :settle 700
              ;; the pickers section packs the most per square: the color and
              ;; font dialog buttons, the emoji chooser and the about dialog.
              ;; (The emoji chooser is the popover of a menu button: the shot
              ;; shows the button, not the closed popover.)
              ;; the gallery's handlers are data ([[:select]] and friends), so
              ;; its dispatch has to be installed before anything is rendered --
              ;; and shot.clj requires deck/monitor/weather, each of which
              ;; installs its own at load time, so this is the only place the
              ;; gallery's own gets in.
              :start (fn [] (gallery/prepare!)
                       (swap! gallery/state assoc :selected :pickers)
                       (fn []))
              :app   (fn [] (gallery/app))
              :css   (fn [] gallery/css)
              :overlay! (fn [_] nil)}
   "weather" {:path "docs/images/weather.png"
              :title "Weather"
              :size [560 820]
              ;; one HTTP round trip, then a render
              :settle 4000
              ;; an empty config in a temp dir, never yours: the language then
              ;; comes from LANG and the place is the default, so a saved
              ;; language or city does not end up in the docs
              :start (fn []
                       (alter-var-root #'weather/*config-path*
                                       (constantly (str (fs/create-temp-dir) "/bb-weather.edn")))
                       (weather/reset-state!)
                       (weather/start-polling!))
              :app   (fn [] (weather/app))
              :css   (fn [] weather/css)
              :overlay! (fn [w] (reset! weather/overlay w))}})

(defn -main [& [which path]]
  (let [name (or which "monitor")
        {:keys [size settle title] :as t}
        (or (get targets name)
            (throw (ex-info (str "unknown target " name) {:known (keys targets)})))
        out  (or path (:path t))
        scale (parse-long (or (System/getenv "GTKICCUP_SHOT_SCALE") "2"))
        _    (when (System/getenv "GTKICCUP_HEADLESS")
               (let [r (wl-output/set-output! (* scale (first size))
                                              (* scale (second size)) scale)]
                 (when-not (= :succeeded r)
                   (throw (ex-info "could not size the headless output" {:result r})))))
        stop ((:start t))]
    (fs/create-dirs (fs/parent out))
    (try
      (ui/run ((:app t))
              :title title
              :width (first size) :height (second size)
              :window adw/window
              ;; some apps measure their own laid-out widgets -- a caret placed
              ;; from a label's text geometry, say -- and that only works on a
              ;; render *after* allocation. Without this the shot catches the
              ;; first frame, when nothing has a size yet.
              :on-render (or (:on-render t) (fn [_ _] nil))
              :css ((:css t))
              :on-ready
              (fn [_win tree]
                ((:overlay! t) (:widget tree))
                (future
                  (Thread/sleep settle)
                  ;; force one more render now that everything is allocated,
                  ;; then give it a moment to land before shooting
                  (ui/refresh!)
                  (Thread/sleep 400)
                  (dev/later!
                   (fn []
                     (let [{:keys [width height scale]} (dev/screenshot! out)]
                       (println (format "wrote %s  %dx%d px (scale %d)"
                                        out width height scale)))
                     (ui/close!))))))
      (finally (stop)))))
