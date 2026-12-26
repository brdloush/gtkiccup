(ns gtkiccup.menu-button
  "The :popover prop of :menu-button: a popover that is built when the button is
   first pressed.

     [:menu-button {:icon \"view-more-symbolic\"
                    :popover [:popover {:close-on-click true} [:vbox {} ...]]}]

   A popover given as a child is built with the button. In a list where every
   row has a menu, that is most of the row's widgets, for menus that nobody
   opens. The prop holds the same hiccup as plain data: until the press it costs
   nothing but the comparison with the last render's value.

   GTK has a hook for this, gtk_menu_button_set_create_popup_func: it is called
   on each press, before the popover opens. The first press renders the hiccup
   into the button, as a small root of its own (like a :list-view row), so
   handlers, aliases, hooks and :ref work in it as anywhere else. After that:

   - The popover is kept, and opens again without a new build.
   - When the prop changes while it is open, it renders again in place. While it
     is closed, that waits for the next press.
   - It goes away with the button, or when the prop does."
  (:require [babashka.ffi :as ffi]
            [gtkiccup.ffi :as g]
            [gtkiccup.hiccup :as h]
            [gtkiccup.renderer :as r]
            [gtkiccup.widgets :as w]))

;; button address -> {:widget .. :form hiccup :opts .. :tree what is built, nil
;; before the first press, :shown the form it was built from, :gone? GTK is
;; destroying the button}
(defonce ^:private menus (atom {}))

(defn popover-tree
  "The tree snapshot of the popover a :menu-button built from its :popover
   prop, for tests and a REPL. nil until the first press."
  [button]
  (:tree (get @menus (ffi/address button))))

;; the popover's root: the button itself
(def ^:private host-spec
  {:append (fn [button child _props]
             (when-not (w/popover? child)
               (throw (ex-info "the :popover prop of a :menu-button must be a popover, e.g. [:popover {} ...]"
                               {:form (:form (get @menus (ffi/address button)))})))
             (g/menu-button-set-popover button child))
   :remove (fn [button _child _props]
             ;; a button being destroyed has dropped its popover already
             (when-not (:gone? (get @menus (ffi/address button)))
               (g/menu-button-set-popover button nil)))})

(defn- build!
  "Brings the popover in line with the prop: the first build, or the changes
   since the last one."
  [k]
  (when-let [{:keys [widget form opts tree shown]} (get @menus k)]
    (when (or (nil? tree) (not= shown form))
      (let [t (r/reconcile host-spec widget tree (h/normalize form) opts)]
        (swap! menus (fn [m] (cond-> m (contains? m k)
                               (update k assoc :tree t :shown form))))))))

(defn- drop!
  "Unmounts the popover, if one was built, and forgets the button."
  [k]
  (when-let [{:keys [widget opts tree]} (get @menus k)]
    (try (when tree (r/reconcile host-spec widget tree nil opts))
         (finally (swap! menus dissoc k)))))

(defn- guarded [what f]
  (try (f) (catch Throwable t (w/report! (str "a :menu-button's :popover " what " failed") t)))
  nil)

;; One callback of each kind for every button, valid for the whole process: the
;; button's address says which one is meant. So a button that is never pressed
;; costs no callback of its own.
(def ^:private on-press
  (delay (ffi/callback (ffi/global-arena)
                       (fn [button _data]
                         (guarded "build" #(build! (ffi/address button)))
                         ;; a failed first build: nothing opens, so nothing
                         ;; would release the button for the next press
                         (when (g/null? (g/menu-button-get-popover button))
                           (g/menu-button-popdown button))
                         nil)
                       [:pointer :pointer] :void)))

;; GTK calls this with the user data -- the button -- when it destroys the
;; button. It may call it twice; the second time finds nothing.
(def ^:private on-destroy
  (delay (ffi/callback (ffi/global-arena)
                       (fn [button]
                         (let [k (ffi/address button)]
                           (when (get @menus k)
                             (swap! menus assoc-in [k :gone?] true)
                             (guarded "teardown" #(drop! k)))))
                       [:pointer] :void)))

(defn- set-popover!
  "The :popover prop is now `form`."
  [button form]
  (let [k      (ffi/address button)
        known? (contains? @menus k)]
    (cond
      form
      (do (swap! menus update k merge {:widget button :form form :opts r/*render-opts*})
          (cond
            (not known?)
            (g/menu-button-set-create-popup-func button @on-press button @on-destroy)

            (g/<-gbool (g/menu-button-get-active button))
            (if-let [defer h/*defer-hook*]   ; one reconcile at a time
              (defer #(build! k))
              (build! k))))

      ;; at once, not deferred: a popover given as a child instead goes in
      ;; later in this same render
      known?
      (do (drop! k)
          (g/menu-button-set-create-popup-func button nil nil nil)))))

(let [{:keys [ctor apply] :as spec} (:menu-button @w/widgets)]
  (w/register-widget!
   :menu-button
   (assoc spec
          :ctor  (fn [p]
                   (let [button (ctor p)]
                     (when-let [form (:popover p)] (set-popover! button form))
                     button))
          :apply (fn [button p changed]
                   (apply button p changed)
                   (when (contains? changed :popover)
                     (set-popover! button (:popover p)))))))
