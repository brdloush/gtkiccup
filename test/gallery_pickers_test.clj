;; Gallery port batch 6 -- pickers and dialogs: :dropdown :color-dialog-button
;; :font-dialog-button :emoji-chooser :about-dialog :search-bar. Property
;; notifications are driven through the real setters; emoji-picked and
;; close-request are emitted with g_signal_emit_by_name on real widgets. The
;; about dialog is never presented in this test (build-only tag, Decision 6).
(require '[babashka.ffi :as ffi :refer [defcfn]]
         '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g])
(defcfn emit "g_signal_emit_by_name" [:pointer :string :&] :void)
(defcfn drop-down-get-model "gtk_drop_down_get_model" [:pointer] :pointer)
(defcfn string-list-get-string "gtk_string_list_get_string" [:pointer :int] :string)
(defcfn color-dialog-get-title "gtk_color_dialog_get_title" [:pointer] :string)
(defcfn font-dialog-get-title "gtk_font_dialog_get_title" [:pointer] :string)
(defcfn color-dialog-get-with-alpha "gtk_color_dialog_get_with_alpha" [:pointer] :int)
(defcfn about-dialog-get-program-name "gtk_about_dialog_get_program_name" [:pointer] :string)
(defcfn about-dialog-get-version "gtk_about_dialog_get_version" [:pointer] :string)
(defcfn about-dialog-get-comments "gtk_about_dialog_get_comments" [:pointer] :string)
(defcfn about-dialog-get-website "gtk_about_dialog_get_website" [:pointer] :string)
(defcfn about-dialog-get-license-type "gtk_about_dialog_get_license_type" [:pointer] :int)
(defcfn about-dialog-get-authors "gtk_about_dialog_get_authors" [:pointer] :pointer)
(defcfn object-get-data "g_object_get_data" [:pointer :string] :pointer)
(defcfn search-bar-get-child "gtk_search_bar_get_child" [:pointer] :pointer)
(defcfn search-bar-get-show-close-button "gtk_search_bar_get_show_close_button" [:pointer] :int)

;; the button's GdkRGBA, read the honest way: get-rgba is a pointer into the
;; button's own struct, 16 bytes valid while the button lives
(defn rgba-of [w]
  (let [p (g/color-dialog-button-get-rgba w)]
    (when-not (g/null? p)
      (mapv double (ffi/read (ffi/reinterpret p 16) [:array :float 4])))))

(g/gtk-init)
(def normalize @#'ui/normalize)
(def reconcile @#'ui/reconcile)
(def root-spec (@#'ui/root-spec ui/default-window))
(def win ((:ctor ui/default-window)))

(println "1) :dropdown is a GtkDropDown; :strings build a string list, :selected lands")
(def dv (reconcile root-spec win nil
                   (normalize (vec (list :dropdown {:strings ["red" "green" "blue"]
                                                    :selected 1})))))
(def db (:widget dv))
(assert (= "GtkDropDown" (g/type-name-from-instance db)))
(let [m (drop-down-get-model db)]
  (assert (not (g/null? m)) "model set")
  (assert (= "red" (string-list-get-string m 0)) "item 0")
  (assert (= "blue" (string-list-get-string m 2)) "item 2"))
(assert (= 1 (g/drop-down-get-selected db)) "selected at build")
(println "   -> three strings in the model, index 1 selected")

(println "2) :on-selected delivers the index from the real setter")
(def sel (atom :unset))
(def d1 (reconcile root-spec win dv
                   (normalize (vec (list :dropdown {:strings ["red" "green" "blue"]
                                                    :selected 1
                                                    :on-selected (fn [i] (reset! sel i))})))))
(g/drop-down-set-selected db 0)
(assert (= 0 @sel) ":on-selected delivered 0")
(reconcile root-spec win d1
           (normalize (vec (list :dropdown {:strings ["red" "green" "blue"]
                                            :selected 2
                                            :on-selected (fn [i] (reset! sel i))}))))
(assert (= 2 (g/drop-down-get-selected db)) "prop move lands")
(assert (= 2 @sel) "notify of the prop move delivered 2")
(println "   -> setter and prop both drive the one :on-selected")

(println "3) :strings change re-asserts :selected (model reset is GTK's)")
(reconcile root-spec win d1
           (normalize (vec (list :dropdown {:strings ["one" "two" "three" "four"]
                                            :selected 3
                                            :on-selected (fn [i] (reset! sel i))}))))
(assert (= "four" (string-list-get-string (drop-down-get-model db) 3)) "new model")
(assert (= 3 (g/drop-down-get-selected db)) "selected survived the model swap")
(println "   -> fresh model, selection re-asserted")

(println "4) :color-dialog-button carries its dialog; :dialog map tunes it")
(def cv (reconcile root-spec win nil
                   (normalize (vec (list :color-dialog-button
                                         {:dialog {:title "Pick a hue" :alpha false}})))))
(def cb (:widget cv))
(assert (= "GtkColorDialogButton" (g/type-name-from-instance cb)))
(let [dlg (g/color-dialog-button-get-dialog cb)]
  (assert (not (g/null? dlg)) "the button carries a dialog")
  (assert (= "Pick a hue" (color-dialog-get-title dlg)) "title from the map")
  (assert (= 0 (color-dialog-get-with-alpha dlg)) "alpha off"))
(println "   -> dialog exists, title and with-alpha tuned")

(println "5) :rgba lands as four floats; the guarded change drives :on-rgba")
(def rgba (atom :unset))
(def c1 (reconcile root-spec win cv
                   (normalize (vec (list :color-dialog-button
                                         {:rgba [0.25 0.5 0.75 1.0]
                                          :on-rgba (fn [v] (reset! rgba v))})))))
(def cb2 (:widget c1))
(assert (= [0.25 0.5 0.75 1.0] (rgba-of cb2)) "rgba at build")
(reconcile root-spec win c1
           (normalize (vec (list :color-dialog-button
                                 {:rgba [1.0 0.0 0.0 0.5]
                                  :on-rgba (fn [v] (reset! rgba v))}))))
(assert (= [1.0 0.0 0.0 0.5] @rgba) ":on-rgba delivered the vector")
(println "   -> set, changed, and delivered as [1.0 0.0 0.0 0.5]")

(println "6) :font-dialog-button carries its dialog; :font lands as a pango string")
(def fv (reconcile root-spec win nil
                   (normalize (vec (list :font-dialog-button
                                         {:dialog {:title "Pick a face"}
                                          :font "Sans Bold 16"})))))
(def fb (:widget fv))
(assert (= "GtkFontDialogButton" (g/type-name-from-instance fb)))
(let [dlg (g/font-dialog-button-get-dialog fb)]
  (assert (not (g/null? dlg)) "the button carries a dialog")
  (assert (= "Pick a face" (font-dialog-get-title dlg)) "font dialog title"))
(let [d (g/font-dialog-button-get-font-desc fb)
      s (g/font-desc-to-string d)]
  (assert (= "Sans Bold 16" (ffi/ptr->string s)) "font at build")
  (g/free s))
(println "   -> face applied, title from the map")

(println "7) :on-font-desc fires on a guarded :font change")
(def fnd (atom :unset))
(reconcile root-spec win fv
           (normalize (vec (list :font-dialog-button
                                 {:font "Sans 9" :on-font-desc (fn [s] (reset! fnd s))}))))
(assert (= "Sans 9" @fnd) ":on-font-desc delivered the pango string")
(println "   -> notify delivered Sans 9")

(println "8) :emoji-chooser is a GtkEmojiChooser; :on-emoji-picked from a real emit")
(def picked (atom :unset))
(def ev (reconcile root-spec win nil
                   (normalize (vec (list :emoji-chooser
                                         {:on-emoji-picked (fn [t] (reset! picked t))})))))
(def eb (:widget ev))
(assert (= "GtkEmojiChooser" (g/type-name-from-instance eb)))
(emit eb "emoji-picked" "\ud83d\ude00")
(assert (= "\ud83d\ude00" @picked) ":on-emoji-picked delivered the string")
(println "   -> the (self, text, data) signature delivers the emoji")

(defcfn widget-visible? "gtk_widget_get_visible" [:pointer] :int)
(println "9) :about-dialog builds a placeholder with the dialog stashed on it")
(def closed (atom 0))
(def av (reconcile root-spec win nil
                   (normalize (vec (list :about-dialog {:program-name "gtkiccup"
                                                        :version "0.9"
                                                        :comments "hiccup to GTK"
                                                        :website "https://example.com"
                                                        :authors ["A. Hacker" "B. Coder"]
                                                        :license-type :mit-x11
                                                        :on-close (fn [] (swap! closed inc))})))))
(def abox (:widget av))
(assert (= "GtkBox" (g/type-name-from-instance abox)) "placeholder is a box")
(let [dlg (object-get-data abox "gtkiccup/about-dialog")]
  (assert (not (g/null? dlg)) "dialog stashed on the placeholder")
  (assert (= "gtkiccup" (about-dialog-get-program-name dlg)) "program-name")
  (assert (= "0.9" (about-dialog-get-version dlg)) "version")
  (assert (= "hiccup to GTK" (about-dialog-get-comments dlg)) "comments")
  (assert (= "https://example.com" (about-dialog-get-website dlg)) "website")
  (assert (= 7 (about-dialog-get-license-type dlg)) "license-type mit-x11 (measured 7)")
  (let [arr (about-dialog-get-authors dlg)
        strs (ffi/read (ffi/reinterpret arr 16) [:array :pointer 2])]
    (assert (= "A. Hacker" (ffi/ptr->string (first strs))) "author 1")
    (assert (= "B. Coder" (ffi/ptr->string (second strs))) "author 2"))
  (println "   -> every prop read back off the real dialog")
  (println "10) close-request hides the dialog and reports handled; the handler ran")
  ;; close-request has a gboolean return, so g_signal_emit_by_name wants its
  ;; value location as the first vararg (measured: without it GLib warns
  ;; "value location for 'gboolean' passed as NULL" and the handler never runs)
  (g/widget-set-visible dlg 1)
  (let [a (ffi/auto-arena)
        ret (ffi/alloc a :int)]
    (emit dlg "close-request" ret)
    (assert (= 1 (ffi/read ret :int)) "close-request reports handled"))
  (assert (= 1 @closed) ":on-close ran once")
  ;; the handler is handed the placeholder box; hiding that instead of the
  ;; dialog left the dialog on screen with its X dead
  (println "   -> dialog visible" (widget-visible? dlg) "| placeholder visible" (widget-visible? abox))
  (assert (= 0 (widget-visible? dlg)) "the X did not hide the dialog")
  (assert (= 1 (widget-visible? abox)) "the X hid the placeholder instead"))

(println "11) :search-bar holds one child; :search-mode drives :on-search-mode")
(def mode (atom :unset))
(def sv (reconcile root-spec win nil
                   (normalize [:search-bar {:search-mode false :show-close-button false}
                               [:search-entry {}]])))
(def sb (:widget sv))
(assert (= "GtkSearchBar" (g/type-name-from-instance sb)))
(assert (= "GtkSearchEntry" (g/type-name-from-instance (search-bar-get-child sb))) "child")
(assert (= 0 (search-bar-get-show-close-button sb)) "close button off")
(def s1 (reconcile root-spec win sv
                   (normalize [:search-bar {:search-mode true :show-close-button false
                                            :on-search-mode (fn [b] (reset! mode b))}
                               [:search-entry {}]])))
(assert (= 1 (g/search-bar-get-search-mode sb)) "search mode on")
(assert (true? @mode) ":on-search-mode delivered true")
(println "   -> child held, mode slid open with the notify delivered")

(g/window-destroy win)
(println "ALL OK")
(System/exit 0)
