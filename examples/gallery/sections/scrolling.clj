(ns gallery.sections.scrolling
  "Scrolling: a ScrolledWindow full of rows, a Viewport whose
   :scroll-to-focus behaviour is toggled from the status column, and a bare
   Scrollbar over a 0..100 range."
  (:require [gallery.common :refer [example section showcase support]]))

(def initial-state
  {:scroll-to-focus true :scrollbar 40.0})

(defn- scrolled-window-example []
  [example "ScrolledWindow"
   [showcase
    [:frame
     [:scrolled {:height 180 :vexpand false}
      (into [:vbox {:spacing 12 :margin 12}]
            (for [number (range 1 31)]
              [:label {:key number :label (str "Row " number) :xalign 0.0}]))]]]
   nil])

(defn- viewport-example [state path]
  [example "Viewport"
   [showcase
    [:frame
     [:scrolled {:height 160 :vexpand false}
      [:viewport {:scroll-to-focus (get-in state path)}
       (into [:vbox {:spacing 8 :margin 12}]
             (for [number (range 1 21)]
               [:button {:key number :label (str "Focusable row " number) :halign :start}]))]]]]
   [support
    [:check {:label "Scroll to focus"
             :active (get-in state path)
             :tooltip "Scroll a focused row into view when tabbing through them"
             :on-toggle [[:assoc-in path]]
             :halign :start}]]])

;; A GtkScrollbar is not a GtkRange in GTK4: its value lives on its adjustment,
;; which GTK creates at 0..0 -- :min/:max give it a range to move in.
(defn- scrollbar-example [state path]
  [example "Scrollbar"
   [showcase
    [:scrollbar {:orientation :horizontal :min 0 :max 100 :value (get-in state path)
                 :on-value-changed [[:assoc-in path]]}]]
   [support
    [:label {:label (format "Value: %.0f" (double (get-in state path))) :xalign 0.0}]]])

(defn page [state]
  [section
   [scrolled-window-example]
   [viewport-example state [:scroll-to-focus]]
   [scrollbar-example state [:scrollbar]]])