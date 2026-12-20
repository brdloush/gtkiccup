;; Gallery port batch 5 -- entries: :password-entry :search-entry
;; :editable-label :inscription :spin-button. Typed state is driven through
;; the editable interface (set-text fires changed with no emit at all);
;; search-changed is emitted with g_signal_emit_by_name on the real widget,
;; the house way for signals no setter can reach.
(require '[babashka.ffi :as ffi :refer [defcfn]]
         '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g])
(defcfn object-get-string "g_object_get" [:pointer :string :& :pointer :pointer] :void)
(defcfn emit "g_signal_emit_by_name" [:pointer :string :&] :void)
(defcfn win-get-child "gtk_window_get_child" [:pointer] :pointer)

;; reads a property back through the GObject property system: inscription's
;; size props have setters only, so the property is the honest check
(defn prop-str [w name]
  (with-open [a (ffi/confined-arena)]
    (let [p (ffi/alloc a :pointer)]
      (object-get-string w name p nil)
      (when (pos? (ffi/read p :long))
        (ffi/ptr->string (ffi/read p :pointer))))))
(defn prop-int [w name]
  (with-open [a (ffi/confined-arena)]
    (let [p (ffi/alloc a :int)]
      (object-get-string w name p nil)
      (ffi/read p :int))))
(defn prop-float [w name]
  (with-open [a (ffi/confined-arena)]
    (let [p (ffi/alloc a :float)]
      (object-get-string w name p nil)
      (ffi/read p :float))))

(g/gtk-init)
(def normalize @#'ui/normalize)
(def reconcile @#'ui/reconcile)
(def root-spec (@#'ui/root-spec ui/default-window))
(def win ((:ctor ui/default-window)))

(println "1) :password-entry is a GtkPasswordEntry; :value at build, :on-change via set-text")
(def seen (atom :unset))
(def pv (reconcile root-spec win nil
                   (normalize (vec (list :password-entry {:value "s3cret"
                                                          :on-change (fn [t] (reset! seen t))})))))
(def pw (:widget pv))
(assert (= "GtkPasswordEntry" (g/type-name-from-instance pw)))
(assert (= "s3cret" (g/editable-get-text pw)) "value at build")
(g/editable-set-text pw "typed")
(assert (= "typed" @seen) ":on-change delivered the text")
(println "   -> typed through the editable interface, handler saw it")

(println "2) :password-entry :placeholder lands; :show-peek-icon toggles")
(def p2 (reconcile root-spec win pv
                   (normalize (vec (list :password-entry {:value "typed" :placeholder "passphrase"
                                                          :show-peek-icon true
                                                          :on-change (fn [t] (reset! seen t))})))))
(assert (= "passphrase" (prop-str (:widget p2) "placeholder-text")) "placeholder property")
(assert (= 1 (g/password-entry-get-show-peek-icon (:widget p2))) "peek icon on")
(println "   -> placeholder read back off the property, eye shown")

(println "3) :password-entry :on-activate fires from a real emit")
(def act (atom :unset))
(def p3 (reconcile root-spec win p2
                   (normalize (vec (list :password-entry {:value "typed"
                                                          :on-activate (fn [t] (reset! act t))})))))
(emit (:widget p3) "activate")
(assert (= "typed" @act) ":on-activate delivered the text")
(println "   -> activate emitted on the widget, handler got the current text")

(println "4) :search-entry: :value, :placeholder, :on-search-changed")
(def sch (atom :unset))
(def sv (reconcile root-spec win nil
                   (normalize (vec (list :search-entry {:value "gtk" :placeholder "find"
                                                        :on-search-changed (fn [t] (reset! sch t))}))))
      )
(def sw (:widget sv))
(assert (= "GtkSearchEntry" (g/type-name-from-instance sw)))
(assert (= "gtk" (g/editable-get-text sw)) "value")
(assert (= "find" (prop-str sw "placeholder-text")) "placeholder")
(g/editable-set-text sw "gtkiccup")
(emit sw "search-changed")
(assert (= "gtkiccup" @sch) ":on-search-changed delivered the text")
(println "   -> search-changed emitted, live text delivered")

(println "5) :editable-label is a GtkEditableLabel; :value at build via the ctor text")
(def el (reconcile root-spec win nil
                   (normalize (vec (list :editable-label {:value "rename me"})))))
(assert (= "GtkEditableLabel" (g/type-name-from-instance (:widget el))))
(assert (= "rename me" (g/editable-get-text (:widget el))) "ctor text landed")
(println "   -> label shows the text, editable where it is")

(println "6) :editing at build enters; re-render leaves (guarded) and :on-editing delivers")
(def ed (atom :unset))
(def e1 (reconcile root-spec win nil
                   (normalize (vec (list :editable-label {:value "v" :editing true
                                                          :on-editing (fn [b] (reset! ed b))})))))
(assert (= 1 (g/editable-label-get-editing (:widget e1))) "editing at build")
(assert (true? @ed) ":on-editing delivered true")
(reconcile root-spec win e1
           (normalize (vec (list :editable-label {:value "v" :editing false
                                                  :on-editing (fn [b] (reset! ed b))}))))
(assert (= 0 (g/editable-label-get-editing (:widget e1))) "stopped editing")
(assert (false? @ed) ":on-editing delivered false")
(println "   -> entered by ctor, left through the guarded prop change")

(println "7) :inscription lands every size prop (read back through the properties)")
(def iv (reconcile root-spec win nil
                   (normalize (vec (list :inscription {:text "fill me" :min-chars 5
                                                       :nat-chars 12 :nat-lines 2
                                                       :text-overflow :ellipsize-end
                                                       :wrap-mode :word :xalign 0.5})))))
(def iw (:widget iv))
(assert (= "GtkInscription" (g/type-name-from-instance iw)))
(assert (= "fill me" (prop-str iw "text")) "text")
(assert (= 5 (prop-int iw "min-chars")) "min-chars")
(assert (= 12 (prop-int iw "nat-chars")) "nat-chars")
(assert (= 2 (prop-int iw "nat-lines")) "nat-lines")
(assert (= 3 (prop-int iw "text-overflow")) "text-overflow ellipsize-end")
(assert (= 0 (prop-int iw "wrap-mode")) "wrap-mode word")
(assert (= 0.5 (double (prop-float iw "xalign"))) "xalign")
(println "   -> 7 props all land on the real widget")

(println "8) :spin-button: range at build, integer :on-value-changed")
(def svd (atom :unset))
(def s1 (reconcile root-spec win nil
                   (normalize (vec (list :spin-button {:min 5 :max 55 :step 5 :value 25
                                                       :numeric true :wrap true
                                                       :on-value-changed (fn [v] (reset! svd v))}))))
      )
(def sb (:widget s1))
(assert (= "GtkSpinButton" (g/type-name-from-instance sb)))
(assert (= 25.0 (g/spin-button-get-value sb)) "value at build")
(assert (= 5.0 (g/adjustment-get-lower (g/spin-button-get-adjustment sb))) "min")
(assert (= 55.0 (g/adjustment-get-upper (g/spin-button-get-adjustment sb))) "max")
(assert (= 0 (g/spin-button-get-digits sb)) "digits default 0 (integer control)")
(g/spin-button-set-value sb 40.0)
(assert (= 40 @svd) ":on-value-changed delivered the int (digits 0)")
(println "   -> 5..55 step 5, change to 40 reported as an integer")

(println "9) :spin-button bounds move on re-render; :digits makes it report doubles")
(def s2 (reconcile root-spec win s1
                   (normalize (vec (list :spin-button {:min 10 :max 99 :step 1 :value 40 :digits 2
                                                       :numeric true
                                                       :on-value-changed (fn [v] (reset! svd v))})))))
(assert (= 10.0 (g/adjustment-get-lower (g/spin-button-get-adjustment sb))) "min moved")
(assert (= 99.0 (g/adjustment-get-upper (g/spin-button-get-adjustment sb))) "max moved")
(g/spin-button-set-value sb 40.25)
(assert (= 40.25 @svd) ":on-value-changed delivered the double")
(println "   -> configure kept the value, digits 2 reports doubles")

(g/window-destroy win)
(println "ALL OK")
(System/exit 0)
