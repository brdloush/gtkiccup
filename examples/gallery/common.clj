(ns gallery.common
  "The shared layout helpers every gallery section reuses. Ported from PR #1:
   the whole point of the gallery's look is the `example` unit -- a bold title
   over a row that puts the widget demo on the left (`showcase`, expanding) and
   a live status read-out on the right (`support`, a fixed 160px column). That
   pairing is what makes the gallery feel alive: every interactive widget sits
   next to a label showing its current value.

   These are pure hiccup builders -- no GTK, no state -- so a section is just a
   `page` of `example`s plus an `initial-state` map."
  (:require [clojure.string :as str]))

(defn escape
  "HTML-escape a string for use inside a :markup label."
  [text]
  (str/escape (str text) {\& "&amp;" \< "&lt;" \> "&gt;" \" "&quot;" \' "&apos;"}))

(defn section [& children]
  (into [:vbox {:spacing 20 :margin-end 12 :margin-bottom 12}] children))

(defn showcase [& children]
  (into [:vbox {:spacing 8 :hexpand true :valign :start}] children))

(defn support [& children]
  (into [:vbox {:spacing 8 :valign :start :width 160}] children))

(defn example
  "One demo: a bold left-aligned title, then the widgets on the left and the
   status read-out on the right. `detail` may be nil for a purely static
   showcase -- the row then carries just the widgets. The `into`/`cons` keeps a
   nil detail out of the child vector rather than leaning on the renderer to
   drop it."
  [title widgets detail]
  [:vbox {:spacing 8}
   [:label {:markup (str "<b>" (escape title) "</b>") :halign :start}]
   (into [:hbox {:spacing 16 :valign :start}]
         (cons widgets (when detail [detail])))]
  )