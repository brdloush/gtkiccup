;; The small leaf widgets a real UI is packed with: a separator, a ratio
;; frame, a range, a menu button (and the popover it opens), the
;; child-on-a-button the app's controls are made of, a text view (read-only,
;; and as the multi-line editor), and a read-only entry. Each one is checked at
;; build time and after a re-render.
(require '[babashka.ffi :as ffi :refer [defcfn]]
         '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g]
         ;; :picture comes from adw, and the frame's child is a real image
         '[gtkiccup.adw :as adw])
(defcfn type-name "g_type_name_from_instance" [:pointer] :string)
(defcfn orient-of "gtk_orientable_get_orientation" [:pointer] :int)
(defcfn ratio-of "gtk_aspect_frame_get_ratio" [:pointer] :float)
(defcfn obey-of "gtk_aspect_frame_get_obey_child" [:pointer] :int)
(defcfn first-child "gtk_widget_get_first_child" [:pointer] :pointer)
(defcfn value-of "gtk_range_get_value" [:pointer] :double)
(defcfn draw-of "gtk_scale_get_draw_value" [:pointer] :int)
(defcfn inverted-of "gtk_range_get_inverted" [:pointer] :int)
(defcfn emit "g_signal_emit_by_name" [:pointer :string :&] :void)
(defcfn button-child "gtk_button_get_child" [:pointer] :pointer)
(defcfn mb-label "gtk_menu_button_get_label" [:pointer] :string)
(defcfn mb-icon "gtk_menu_button_get_icon_name" [:pointer] :string)
(defcfn mb-frame "gtk_menu_button_get_has_frame" [:pointer] :int)
(defcfn mb-child "gtk_menu_button_get_child" [:pointer] :pointer)
(defcfn mb-popover "gtk_menu_button_get_popover" [:pointer] :pointer)
(defcfn tv-editable "gtk_text_view_get_editable" [:pointer] :int)
(defcfn tv-cursor "gtk_text_view_get_cursor_visible" [:pointer] :int)
(defcfn tv-wrap "gtk_text_view_get_wrap_mode" [:pointer] :int)
(defcfn tv-justify "gtk_text_view_get_justification" [:pointer] :int)
(defcfn tv-buffer "gtk_text_view_get_buffer" [:pointer] :pointer)
(defcfn buffer-chars "gtk_text_buffer_get_char_count" [:pointer] :int)
(defcfn vexpand-of "gtk_widget_get_vexpand" [:pointer] :int)
(defcfn insert-at-cursor "gtk_text_buffer_insert_at_cursor" [:pointer :string :int] :void)
(defcfn editable-of "gtk_editable_get_editable" [:pointer] :int)

(g/gtk-init)
(def normalize @#'ui/normalize)
(def reconcile @#'ui/reconcile)
(def root-spec (@#'ui/root-spec ui/default-window))
(def win ((:ctor ui/default-window)))

(defn node [t & path] (get-in t (interleave (repeat :children) path)))
(defn tree [& kids] (reconcile root-spec win nil (normalize (into [:vbox {}] kids))))

(println "1) :separator is a line, horizontal unless told otherwise")
(def t (tree [:separator {}] [:separator {:orientation :vertical}]))
(def sep (:widget (node t 0)))
(def sep-v (:widget (node t 1)))
(assert (= "GtkSeparator" (type-name sep)))
(assert (= 0 (orient-of sep)) "default orientation horizontal")
(assert (= 1 (orient-of sep-v)) ":orientation :vertical")
(println "   ->" (orient-of sep) "and" (orient-of sep-v))
;; the lone child is now vertical, which is the same setter on a live widget
(def t2 (reconcile root-spec win t (normalize [:vbox {} [:separator {:orientation :vertical}]])))
(assert (= 1 (orient-of sep)) "the orientation is reactive")

(println "2) :aspect-frame keeps a child at a ratio")
(def t3 (reconcile root-spec win t2
                   (normalize [:vbox {} [:aspect-frame {:ratio 1.0}
                                         [:picture {:file "docs/images/weather.png"}]]])))
(def frame (:widget (node t3 0)))
(assert (= "GtkAspectFrame" (type-name frame)))
(assert (< (Math/abs (- (ratio-of frame) 1.0)) 1e-6) "ratio read back")
(assert (= 1 (obey-of frame)) "obey-child defaults to true")
(assert (= "GtkPicture" (type-name (first-child frame))) "the child went in")
(def t4 (reconcile root-spec win t3 (normalize [:vbox {} [:aspect-frame {:ratio 1.7778}
                                                           [:vbox {}]]])))
(assert (< (Math/abs (- (ratio-of frame) 1.7778)) 1e-3) "the ratio is reactive")
(assert (= "GtkBox" (type-name (first-child frame))) "the child swapped")
(println "   -> ratio" (ratio-of frame) "child" (type-name (first-child frame)))

(println "3) :scale is a range with the bounds the app asked for")
(def t5 (reconcile root-spec win t4
                   (normalize [:vbox {}
                               [:scale {:min 10 :max 60 :step 5 :value 47
                                        :draw-value true :inverted true}]])))
(def sc (:widget (node t5 0)))
(assert (= "GtkScale" (type-name sc)))
(assert (< (Math/abs (- (value-of sc) 47.0)) 1e-9) "the value is the state's")
(assert (= 1 (draw-of sc)) ":draw-value true")
(assert (= 1 (inverted-of sc)) ":inverted true")
(let [a (g/range-get-adjustment sc)]
  (assert (< (Math/abs (- (g/adjustment-get-lower a) 10.0)) 1e-9) "lower")
  (assert (< (Math/abs (- (g/adjustment-get-upper a) 60.0)) 1e-9) "upper"))
(println "   -> value" (value-of sc) "draw-value" (draw-of sc)
         "inverted" (inverted-of sc))

;; :digits at build: the ctor used to skip it, so it landed only on a change
(defcfn digits-of "gtk_scale_get_digits" [:pointer] :int)
(let [d3 (:widget (reconcile root-spec (g/window-new) nil (normalize [:scale {:min 0 :max 10 :digits 3}])))
      d0 (:widget (reconcile root-spec (g/window-new) nil (normalize [:scale {:min 0 :max 10}])))]
  (println "   -> :digits 3 at build:" (digits-of d3) "| none (GTK derives it from the step):" (digits-of d0))
  (assert (= 3 (digits-of d3)) ":digits was dropped at build")
  (assert (= 0 (digits-of d0)) "without :digits GTK keeps its own"))

(println "4) the value is only written when it really differs")
;; a value pushed while the user drags is what makes a slider fight back, so
;; the write is guarded: here the same value arrives twice and the slider does
;; not notice, then a different one does.
(def seen (atom []))
(def t6 (reconcile root-spec win t5
                   (normalize [:vbox {} [:scale {:min 10 :max 60 :step 5 :value 47
                                                 :on-change-value #(swap! seen conj %)}]])))
(assert (< (Math/abs (- (value-of sc) 47.0)) 1e-9))
(reconcile root-spec win t6 (normalize [:vbox {} [:scale {:min 10 :max 60 :step 5
                                                         :value 12 :on-change-value #(swap! seen conj %)}]]))
(assert (< (Math/abs (- (value-of sc) 12.0)) 1e-9) ":value followed the state")
(println "   -> moved to" (value-of sc))

(println "5) :on-change-value fires with the value the user moved to")
(reset! seen [])
;; change-value answers a gboolean, so the emit needs an address to write it to:
;; without one C takes whatever is in the register, and bb 1.13.233 crashed
(emit sc "change-value" 1 33.0 (ffi/alloc (ffi/global-arena) 4))
(assert (seq @seen) "no change-value reached the handler")
(assert (< (Math/abs (- (first @seen) 33.0)) 1e-6) (str "handler saw " (first @seen)))
(println "   -> handler saw" (first @seen))

;; the orientation is the constructor's first argument. The binding used to
;; leave it out, so GTK took a garbage int and warned "((GtkOrientation)
;; -468155208) is invalid" on every new scale; a set-orientation right after
;; hid the damage, so the warning was the only sign.
(def vs (reconcile root-spec win nil (normalize [:scale {:orientation :vertical :min 0 :max 5}])))
(assert (= 1 (orient-of (:widget vs))) "a vertical scale is born vertical")
(assert (= 0 (orient-of sc)) "the default is horizontal")
(println "   -> born vertical when asked; horizontal by default")

(println "6) :menu-button shows an icon, a label, or a child")
(def t7 (reconcile root-spec win t6
                   (normalize [:vbox {}
                               [:menu-button {:icon "open-menu-symbolic" :has-frame true}]])))
(def mb (:widget (node t7 0)))
(assert (= "GtkMenuButton" (type-name mb)))
(assert (= "open-menu-symbolic" (mb-icon mb)))
(assert (= 1 (mb-frame mb)) ":has-frame true")
(def t8 (reconcile root-spec win t7 (normalize [:vbox {} [:menu-button {:label "Sort"}]])))
(assert (= "Sort" (mb-label mb)) ":label")
(def t9 (reconcile root-spec win t8 (normalize [:vbox {} [:menu-button {} [:label "child"]]])))
(assert (not (g/null? (mb-child mb))) "the child did not go in")
(assert (= "GtkLabel" (type-name (mb-child mb))))
(println "   -> icon, label and child all read back")
;; A GtkPopover child is what the button opens, not what it shows: set as the
;; content, an emoji chooser drew nothing, hid the icon, and nothing opened.
(def t9b (reconcile root-spec win t9
                    (normalize [:vbox {} [:menu-button {:icon "face-smile-symbolic"}
                                          [:emoji-chooser {}]]])))
(def chooser (:widget (node t9b 0 0)))
(assert (= "GtkEmojiChooser" (type-name chooser)))
(assert (= (ffi/address chooser) (ffi/address (mb-popover mb))) "the chooser is the popover")
(assert (g/null? (mb-child mb)) "a popover is not the button's content")
(assert (= "face-smile-symbolic" (mb-icon mb)) "the icon stays")
(def t9c (reconcile root-spec win t9b (normalize [:vbox {} [:menu-button {:icon "face-smile-symbolic"}]])))
(assert (g/null? (mb-popover mb)) "dropping the child removes the popover")
(println "   -> a popover child is opened by the button, not drawn in it")

(println "7) :button takes a child too")
(def t10 (reconcile root-spec win t9c
                    (normalize [:vbox {} [:button {:has-frame false}
                                         [:hbox {} [:label "go"]]]])))
(def b (:widget (node t10 0)))
(assert (= "GtkButton" (type-name b)))
(assert (not (g/null? (button-child b))) "the button has no child")
(assert (= "GtkBox" (type-name (button-child b))))
(assert (= 0 (g/button-get-has-frame b)) ":has-frame false")
(println "   ->" (type-name (button-child b)) "inside the button")

(println "8) a scale with no :step is still a real GtkScale")
;; gtk_scale_new_with_range asserts step != 0 and returns NULL, which used to
;; poison the whole render: the widget, then the box it lands in. So the ctor
;; falls back to a keyboard step of 1, and an explicit :step 0 is coerced.
(def t11 (reconcile root-spec win t10
                    (normalize [:vbox {} [:scale {:min 0 :max 160 :value 47}]])))
(def sc2 (:widget (node t11 0)))
(assert (= "GtkScale" (type-name sc2))
        (str "step-less scale is " (type-name sc2)))
(assert (< (Math/abs (- (value-of sc2) 47.0)) 1e-9) "the value stuck")
(let [a (g/range-get-adjustment sc2)]
  (assert (< (Math/abs (- (g/adjustment-get-upper a) 160.0)) 1e-9) "upper")
  (assert (< (Math/abs (- (g/adjustment-get-step-increment a) 1.0)) 1e-9) "step"))
(def t12 (reconcile root-spec win t11 (normalize [:vbox {} [:scale {:min 0 :max 160 :step 0}]])))
(assert (= "GtkScale" (type-name (:widget (node t12 0)))) ":step 0 coerced")
(println "   -> no step, no crash")

(println "9) :text-view is read-only text that wraps by word")
;; GtkWrapMode is NONE 0, CHAR 1, WORD 2 -- not PangoWrapMode's order, which a
;; label uses. A text view is scrollable, so GTK turns vexpand on by default;
;; the ctor turns it off, or every line in a list would hoard height.
(def t13 (reconcile root-spec win t12 (normalize [:vbox {} [:text-view "a lyric line"]])))
(def tv (:widget (node t13 0)))
(assert (= "GtkTextView" (type-name tv)))
(assert (= 0 (tv-editable tv)) "not editable")
(assert (= 0 (tv-cursor tv)) "no caret")
(assert (= 2 (tv-wrap tv)) "wraps by word by default")
(assert (= 0 (vexpand-of tv)) "vexpand pinned off")
(assert (= 12 (buffer-chars (tv-buffer tv))) "the text is in the buffer")
(def t14 (reconcile root-spec win t13
                    (normalize [:vbox {} [:text-view {:wrap-mode :char :justify :center}
                                          "a longer lyric line"]])))
(assert (= tv (:widget (node t14 0))) "patched, not rebuilt")
(assert (= 1 (tv-wrap tv)) ":wrap-mode :char is reactive")
(assert (= 2 (tv-justify tv)) ":justify :center is reactive")
(assert (= 19 (buffer-chars (tv-buffer tv))) "new text replaced the old")
(println "   ->" (type-name tv) "wrap" (tv-wrap tv) "chars" (buffer-chars (tv-buffer tv)))

(println "10) :editable makes a :text-view the multi-line editor, with :on-change")
;; The text and the "changed" signal live on the view's GtkTextBuffer, so the
;; handler is connected there. The text a user types comes back as :text on
;; the next render; rewriting the buffer then would throw the caret out.
(def typed (atom []))
(def t15 (reconcile root-spec win t14
                    (normalize [:vbox {} [:text-view {:editable true :text "ab"
                                                      :on-change (fn [s] (swap! typed conj s))}]])))
(assert (= tv (:widget (node t15 0))) "patched, not rebuilt")
(assert (= 1 (tv-editable tv)) "editable")
(assert (= 1 (tv-cursor tv)) "a caret to type at")
(reset! typed [])
(insert-at-cursor (tv-buffer tv) "X" -1)
(def now (last @typed))
(assert (= 3 (count now)) (str ":on-change delivered the whole text, got " (pr-str now)))
(assert (= #{\a \b \X} (set now)) "the typed char is in it")
(def t16 (reconcile root-spec win t15
                    (normalize [:vbox {} [:text-view {:editable true :text now
                                                      :on-change (fn [s] (swap! typed conj s))}]])))
(assert (= 1 (count @typed)) "the typed text coming back did not rewrite the buffer")
(def t17 (reconcile root-spec win t16 (normalize [:vbox {} [:text-view {:text now}]])))
(assert (= 0 (tv-editable tv)) "dropping :editable makes it display text again")
(assert (= 0 (tv-cursor tv)) "and the caret goes")
(println "   -> typed" (pr-str now) "came back through :on-change; no rewrite on the echo")

(println "11) :entry :editable false refuses typing, but keeps the text")
(def t18 (reconcile root-spec win t17
                    (normalize [:vbox {} [:entry {:value "read me" :editable false}]])))
(def en (:widget (node t18 0)))
(assert (= "GtkEntry" (type-name en)))
(assert (= 0 (editable-of en)) "read-only at build")
(def t19 (reconcile root-spec win t18 (normalize [:vbox {} [:entry {:value "read me"}]])))
(assert (= en (:widget (node t19 0))) "patched, not rebuilt")
(assert (= 1 (editable-of en)) "dropping :editable restores typing")
(println "   -> editable 0, then 1 once the prop goes")

(g/window-destroy win)
(println "ALL OK")
(System/exit 0)
