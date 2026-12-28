(ns gtkiccup.ffi
  "Raw GTK4 / GObject bindings via babashka.ffi.
   Only the handful of symbols the POC needs.

   Nothing native happens while this namespace loads: the libraries open on
   the first call of any binding (gtk-libraries, defcfn below). That keeps
   gtkiccup usable in a GraalVM native image, which runs namespace loading at
   BUILD time, where opening a library or making a C callback is not allowed
   (an address from the build machine would end up in the image)."
  (:require [babashka.ffi :as ffi]))

(defn- open-exact
  "Opens the library file `file`, or answers nil when there is none."
  [file]
  (try (ffi/load-library file) (catch Exception _ nil)))

(defn load-gtk-library
  "Loads a GNOME library by its short name and ABI version, e.g. \"gtk-4\" 1.
   Windows DLLs carry the version in the name, which load-system-library does
   not try: gtk-4-1.dll from gvsbuild, libgtk-4-1.dll from MSYS2. On Linux the
   exact file, libgtk-4.so.1, is tried first: libgtk-4.so exists only with the
   developer packages, and without it load-system-library lists whole library
   directories (thousands of files) to find the same file. It stays the
   fallback, for another version or an unusual place."
  [short abi]
  (let [os (System/getProperty "os.name")]
    (or (when (= "Linux" os) (open-exact (str "lib" short ".so." abi)))
        (if (.startsWith os "Windows")
          (ffi/load-library [(str short "-" abi ".dll") (str "lib" short "-" abi ".dll")])
          (ffi/load-system-library short)))))

(def gtk-libraries
  "The libraries the bindings below come from, opened on the first call of any
   of them (a delay), not at load. Opening also adds them to babashka.ffi's
   global search, so an app's own defcfn without :library finds GTK symbols
   as before. Linux finds a symbol in any library GTK pulled in; Windows looks
   only in the DLLs named here, so each one a binding below comes from is
   named."
  (delay [(load-gtk-library "gtk-4" 1)
          (load-gtk-library "gobject-2.0" 0)
          (load-gtk-library "glib-2.0" 0)
          (load-gtk-library "pango-1.0" 0)]))

(defn library-holding
  "The library in `libs` (a delay of library maps) that holds the C symbol
   `sym`, as a babashka.ffi :library value. Dereffing `libs` opens them, so the
   first call of a binding is what opens its libraries. A symbol no library
   holds gets the first one, and the binding reports `symbol not found` as
   it always did."
  [libs sym]
  (let [ls @libs]
    (or (some #(when (ffi/find-symbol % sym) %) ls)
        (first ls))))

(def ^:private in-babashka?
  ;; Read at load. In babashka that is the running app; a JVM build (and the
  ;; native image made from it) never has the property.
  (some? (System/getProperty "babashka.version")))

;; Windows finds a symbol only in the DLL that holds it. Linux and macOS also look
;; in the libraries that DLL pulled in, so there `lib` is always good enough.
(def ^:private windows?
  (delay (.startsWith (System/getProperty "os.name") "Windows")))

(def ^:private windows-libraries
  (delay (into @gtk-libraries
               (map (fn [[short abi]] (load-gtk-library short abi)))
               [["gio-2.0" 0] ["gdk_pixbuf-2.0" 0] ["pangocairo-1.0" 0]])))

;; gdk-pixbuf's DLL exports these under another name; its C header renames them.
(def ^:private windows-names
  (into {} (map (fn [s] [s (str s "_utf8")]))
        ["gdk_pixbuf_new_from_file" "gdk_pixbuf_new_from_file_at_size"
         "gdk_pixbuf_new_from_file_at_scale" "gdk_pixbuf_save" "gdk_pixbuf_savev"]))

(defn- exported [sym] (if @windows? (get windows-names sym sym) sym))

(defn- holding
  "`lib` as ffi/cfn takes it. On Windows, a fn that answers the library that
   holds `sym`: `lib` itself when it does, else one of windows-libraries."
  [lib sym]
  (if (and lib @windows?)
    (fn []
      (let [l (cond (delay? lib) @lib (map? lib) lib (ifn? lib) (lib) :else lib)]
        (if (ffi/find-symbol l sym)
          l
          (or (some #(when (ffi/find-symbol % sym) %) @windows-libraries) l))))
    lib))

(defn lazy-cfn
  "babashka.ffi/cfn, but the binding itself is made on its first call.

   That matters only for code compiled on the JVM, the native image's build
   included: in a native image, babashka.ffi prepares a libffi binding (any
   shape it has no trampoline for) as soon as the binding is made, and a
   binding made while the namespace loads is made while the image is BUILT,
   where libffi cannot be called. In babashka, which interprets the code in
   the running app, this is ffi/cfn itself: no wrapper on every call."
  [lib sym argtypes rettype]
  (if in-babashka?
    (let [sym (exported sym)] (ffi/cfn (holding lib sym) sym argtypes rettype))
    (let [f (delay (let [sym (exported sym)] (ffi/cfn (holding lib sym) sym argtypes rettype)))]
      (fn [& args] (apply @f args)))))

(defn bind
  "A C function binding whose library is looked up on its first call. What
   defcfn-in expands to in babashka."
  [libs sym argtypes rettype]
  (ffi/cfn (fn [] (library-holding libs sym)) sym argtypes rettype))

(defmacro defcfn-in
  "babashka.ffi/defcfn bound lazily to `libs`, a delay of library maps: the
   libraries open on the binding's first call, not when it is defined
   (babashka.ffi resolves :library on the first call too). The symbol is
   looked up in the library that holds it.

   Expanded in babashka, it is a plain def of `bind`: this namespace has over
   400 bindings, and ffi/defcfn's own macro would double its load time there
   (~18 against ~11 ms). Compiled on the JVM, the binding
   itself is made on the first call too (see lazy-cfn), behind a fn of the
   C function's own arity."
  [libs name sym argtypes rettype]
  (if (System/getProperty "babashka.version")
    ;; `list`, not a syntax quote: babashka interprets this for each binding
    (list 'def name (list `bind libs sym argtypes rettype))
    (let [lib `(fn [] (library-holding ~libs ~sym))
          [fixed variadic] (split-with #(not= :& %) argtypes)
          params (vec (repeatedly (count fixed) #(gensym "arg")))
          binding (gensym "binding")]
      `(let [~binding (delay (ffi/cfn ~lib ~sym ~argtypes ~rettype))]
         (defn ~name
           ~(if (seq variadic)
              `([~@params & more#] (apply @~binding ~@params more#))
              `([~@params] (@~binding ~@params))))))))

(defmacro defcfn
  "A binding to a symbol in gtk-libraries: babashka.ffi/defcfn's plain form
   (name, C symbol, argtypes, return type), opened on first call (see
   defcfn-in)."
  [name sym argtypes rettype]
  `(defcfn-in gtk-libraries ~name ~sym ~argtypes ~rettype))

;; -- lifecycle / main loop ---------------------------------------------------
(defcfn gtk-init "gtk_init" [] :void)
(defcfn main-iteration "g_main_context_iteration" [:pointer :int] :int)
;; Only idle-add-full: every deferred call the library makes is one-shot, and a
;; timeout would need a public "run f again in n ms" on top, which does not
;; exist. g_timeout_add was here without a caller for a while and is gone.
(defcfn idle-add-full "g_idle_add_full" [:int :pointer :pointer :pointer] :int)

;; -- object lifetime ---------------------------------------------------------
;; A widget is floating until a container sinks it, and a container drops it
;; on removal -- which frees it. The renderer moves widgets (keyed children),
;; so it owns one reference per widget for as long as the widget is in the tree.
(defcfn object-ref-sink "g_object_ref_sink" [:pointer] :pointer)
(defcfn object-unref "g_object_unref" [:pointer] :void)
(defcfn object-ref "g_object_ref" [:pointer] :pointer)
;; A throwaway instance of a type, with no properties set: how gtkiccup learns a
;; class's own default for a value its init sets (a button is focusable, a
;; label is not), so that removing the prop can go back to it.
(defcfn object-new-with-properties "g_object_new_with_properties" [:long :int :pointer :pointer] :pointer)
(defcfn type-from-name "g_type_from_name" [:string] :long)
(defcfn window-get-type "gtk_window_get_type" [] :long)

;; -- frames ------------------------------------------------------------------
;; The window's frame clock. NULL until the window is realized. Its
;; "after-paint" signal is the first moment a frame's layout and allocation are
;; known -- what :on-layout hangs off.
(defcfn widget-get-frame-clock "gtk_widget_get_frame_clock" [:pointer] :pointer)
;; (widget clock user-data) -> G_SOURCE_CONTINUE (1) or G_SOURCE_REMOVE (0),
;; run in each frame's update phase, i.e. before that frame's layout. Adding
;; one keeps frames coming until it is removed.
(defcfn widget-add-tick-callback "gtk_widget_add_tick_callback"
  [:pointer :pointer :pointer :pointer] :int)
(defcfn main-context-wakeup "g_main_context_wakeup" [:pointer] :void)

;; -- process identity ------------------------------------------------------
;; prgname becomes the Wayland app_id, which is what a compositor matches
;; against a .desktop file. Must be set before the first window is created.
(defcfn set-prgname "g_set_prgname" [:string] :void)
(defcfn get-prgname "g_get_prgname" [] :string)
(defcfn set-application-name "g_set_application_name" [:string] :void)
(defcfn get-application-name "g_get_application_name" [] :string)

;; -- input (event controllers) ----------------------------------------------
(defcfn event-controller-key-new "gtk_event_controller_key_new" [] :pointer)
(defcfn event-controller-scroll-new "gtk_event_controller_scroll_new" [:int] :pointer)
(defcfn gesture-click-new "gtk_gesture_click_new" [] :pointer)
;; which button a gesture listens to; 0 is any. A new click gesture has 1.
(defcfn gesture-single-set-button "gtk_gesture_single_set_button" [:pointer :uint] :void)
;; the button of the press being handled
(defcfn gesture-single-get-current-button "gtk_gesture_single_get_current_button" [:pointer] :uint)
(defcfn widget-add-controller "gtk_widget_add_controller" [:pointer :pointer] :void)
(defcfn event-controller-set-phase "gtk_event_controller_set_propagation_phase" [:pointer :int] :void)

(def scroll-type
  "GtkScrollType bits -- which axes an event-controller-scroll reports on."
  {:none 0 :vertical 1 :horizontal 2 :both 3})

(def phase
  "GtkPropagationPhase. Controllers default to :bubble, which means the focused
   widget sees the event first -- so a focused button would swallow space."
  {:none 0 :capture 1 :bubble 2 :target 3})
(defcfn keyval-name "gdk_keyval_name" [:int] :string)
(defcfn keyval-to-unicode "gdk_keyval_to_unicode" [:int] :int)
(defcfn unicode-to-keyval "gdk_unicode_to_keyval" [:int] :int)

(defn keyval-char
  "The character a keyval types, or nil when it types nothing.

   Note the lower bound: Escape, Tab and BackSpace map to unicode 27, 9 and 8 --
   real control characters, not zero. Testing `(pos? uni)` would type an Escape
   into your document."
  [keyval]
  (let [uni (keyval-to-unicode keyval)]
    (when (and (>= uni 32) (not= uni 127))
      (char uni))))

(def modifier
  "GdkModifierType bits we care about."
  {:shift 1 :lock 2 :ctrl 4 :alt 8 :super (bit-shift-left 1 26)})

(defn modifiers
  "Turns a GdkModifierType bitfield into {:shift? .. :ctrl? .. :alt? ..}."
  [state]
  (let [s (or state 0)]
    {:shift? (pos? (bit-and s (:shift modifier)))
     :ctrl?  (pos? (bit-and s (:ctrl modifier)))
     :alt?   (pos? (bit-and s (:alt modifier)))
     :super? (pos? (bit-and s (:super modifier)))}))

;; -- window ---------------------------------------------------------------
(defcfn window-fullscreen "gtk_window_fullscreen" [:pointer] :void)
(defcfn window-unfullscreen "gtk_window_unfullscreen" [:pointer] :void)
(defcfn window-is-fullscreen "gtk_window_is_fullscreen" [:pointer] :int)
(defcfn window-maximize "gtk_window_maximize" [:pointer] :void)
(defcfn window-unmaximize "gtk_window_unmaximize" [:pointer] :void)
(defcfn window-is-maximized "gtk_window_is_maximized" [:pointer] :int)

;; -- signals ----------------------------------------------------------------
(defcfn signal-connect-data "g_signal_connect_data"
  [:pointer :string :pointer :pointer :pointer :int] :long)
;; Nothing disconnects by hand: connect! attaches a destroy-notify and GTK
;; fires it when the instance is finalized, and an event controller goes with
;; its widget. Both getters used to be here with no caller.

;; -- window -----------------------------------------------------------------
(defcfn window-new "gtk_window_new" [] :pointer)
(defcfn window-set-title "gtk_window_set_title" [:pointer :string] :void)
(defcfn window-set-default-size "gtk_window_set_default_size" [:pointer :int :int] :void)
(defcfn window-set-child "gtk_window_set_child" [:pointer :pointer] :void)
(defcfn window-present "gtk_window_present" [:pointer] :void)
(defcfn window-destroy "gtk_window_destroy" [:pointer] :void)
(defcfn window-set-decorated "gtk_window_set_decorated" [:pointer :int] :void)

;; -- overlay ----------------------------------------------------------------
(defcfn overlay-new "gtk_overlay_new" [] :pointer)

;; -- scrolled window ---------------------------------------------------------

(defcfn scrolled-window-new "gtk_scrolled_window_new" [] :pointer)
(defcfn scrolled-window-set-child "gtk_scrolled_window_set_child" [:pointer :pointer] :void)
(defcfn scrolled-window-set-policy "gtk_scrolled_window_set_policy" [:pointer :int :int] :void)
(defcfn scrolled-window-get-vadjustment "gtk_scrolled_window_get_vadjustment" [:pointer] :pointer)
(defcfn scrolled-window-get-hadjustment "gtk_scrolled_window_get_hadjustment" [:pointer] :pointer)
(defcfn overlay-set-child "gtk_overlay_set_child" [:pointer :pointer] :void)
(defcfn overlay-add-overlay "gtk_overlay_add_overlay" [:pointer :pointer] :void)
(defcfn overlay-remove-overlay "gtk_overlay_remove_overlay" [:pointer :pointer] :void)

;; A box that keeps its middle child centred. The three slots are how a bar
;; with buttons at both ends and a centred title gets laid out, so a header
;; needs no alignment hacks.
(defcfn center-box-new "gtk_center_box_new" [] :pointer)
(defcfn center-box-set-start-widget "gtk_center_box_set_start_widget" [:pointer :pointer] :void)
(defcfn center-box-set-center-widget "gtk_center_box_set_center_widget" [:pointer :pointer] :void)
(defcfn center-box-set-end-widget "gtk_center_box_set_end_widget" [:pointer :pointer] :void)
(defcfn center-box-get-start-widget "gtk_center_box_get_start_widget" [:pointer] :pointer)
(defcfn center-box-get-center-widget "gtk_center_box_get_center_widget" [:pointer] :pointer)
(defcfn center-box-get-end-widget "gtk_center_box_get_end_widget" [:pointer] :pointer)

;; -- leaf props and small widgets -------------------------------------------
;; Everything a card, a header or a player row needs, with a getter next to
;; every setter so a test can read the value back instead of trusting the call.
(defcfn label-set-ellipsize "gtk_label_set_ellipsize" [:pointer :int] :void)
(defcfn label-set-lines "gtk_label_set_lines" [:pointer :int] :void)
(defcfn label-set-max-width-chars "gtk_label_set_max_width_chars" [:pointer :int] :void)
(defcfn label-set-width-chars "gtk_label_set_width_chars" [:pointer :int] :void)
(defcfn label-set-justify "gtk_label_set_justify" [:pointer :int] :void)
(defcfn label-set-wrap-mode "gtk_label_set_wrap_mode" [:pointer :int] :void)
(defcfn label-set-natural-wrap-mode "gtk_label_set_natural_wrap_mode" [:pointer :int] :void)
(defcfn label-get-natural-wrap-mode "gtk_label_get_natural_wrap_mode" [:pointer] :int)
(defcfn label-set-selectable "gtk_label_set_selectable" [:pointer :int] :void)
(defcfn label-set-yalign "gtk_label_set_yalign" [:pointer :float] :void)
(defcfn label-get-ellipsize "gtk_label_get_ellipsize" [:pointer] :int)
(defcfn label-get-lines "gtk_label_get_lines" [:pointer] :int)
(defcfn label-get-max-width-chars "gtk_label_get_max_width_chars" [:pointer] :int)
(defcfn label-get-width-chars "gtk_label_get_width_chars" [:pointer] :int)
(defcfn label-get-justify "gtk_label_get_justify" [:pointer] :int)
(defcfn label-get-wrap-mode "gtk_label_get_wrap_mode" [:pointer] :int)
(defcfn label-get-selectable "gtk_label_get_selectable" [:pointer] :int)

(defcfn widget-set-overflow "gtk_widget_set_overflow" [:pointer :int] :void)
(defcfn widget-set-visible "gtk_widget_set_visible" [:pointer :int] :void)
(defcfn widget-set-direction "gtk_widget_set_direction" [:pointer :int] :void)
(defcfn widget-is-visible "gtk_widget_get_visible" [:pointer] :int)
(defcfn widget-is-mapped "gtk_widget_get_mapped" [:pointer] :int)
(defcfn widget-is-realized "gtk_widget_get_realized" [:pointer] :int)

(defcfn aspect-frame-new "gtk_aspect_frame_new" [:float :float :float :int] :pointer)
(defcfn aspect-frame-set-child "gtk_aspect_frame_set_child" [:pointer :pointer] :void)
(defcfn aspect-frame-set-ratio "gtk_aspect_frame_set_ratio" [:pointer :float] :void)
(defcfn aspect-frame-get-ratio "gtk_aspect_frame_get_ratio" [:pointer] :float)
(defcfn aspect-frame-set-obey-child "gtk_aspect_frame_set_obey_child" [:pointer :int] :void)
(defcfn aspect-frame-get-obey-child "gtk_aspect_frame_get_obey_child" [:pointer] :int)

(defcfn separator-new "gtk_separator_new" [:int] :pointer)
(defcfn orientable-set-orientation "gtk_orientable_set_orientation" [:pointer :int] :void)
(defcfn orientable-get-orientation "gtk_orientable_get_orientation" [:pointer] :int)

;; The orientation comes first. Without it, GTK read whatever was left in the
;; first integer register as the orientation and warned "((GtkOrientation)
;; -468155208) is invalid" on every new :scale; the ctor's set-orientation
;; just after hid it, so only the warning showed.
(defcfn scale-new-with-range "gtk_scale_new_with_range" [:int :double :double :double] :pointer)
(defcfn scale-set-draw-value "gtk_scale_set_draw_value" [:pointer :int] :void)
(defcfn scale-get-draw-value "gtk_scale_get_draw_value" [:pointer] :int)
(defcfn scale-set-digits "gtk_scale_set_digits" [:pointer :int] :void)
(defcfn scale-get-digits "gtk_scale_get_digits" [:pointer] :int)
(defcfn scale-set-orientation "gtk_orientable_set_orientation" [:pointer :int] :void)
(defcfn range-set-value "gtk_range_set_value" [:pointer :double] :void)
(defcfn range-get-value "gtk_range_get_value" [:pointer] :double)
(defcfn range-set-inverted "gtk_range_set_inverted" [:pointer :int] :void)
(defcfn range-get-inverted "gtk_range_get_inverted" [:pointer] :int)
(defcfn range-set-increments "gtk_range_set_increments" [:pointer :double :double] :void)
(defcfn range-get-adjustment "gtk_range_get_adjustment" [:pointer] :pointer)
(defcfn adjustment-set-lower "gtk_adjustment_set_lower" [:pointer :double] :void)
(defcfn adjustment-set-upper "gtk_adjustment_set_upper" [:pointer :double] :void)
(defcfn adjustment-get-lower "gtk_adjustment_get_lower" [:pointer] :double)
(defcfn adjustment-set-value "gtk_adjustment_set_value" [:pointer :double] :void)
(defcfn adjustment-get-page-size "gtk_adjustment_get_page_size" [:pointer] :double)
(defcfn adjustment-get-step-increment "gtk_adjustment_get_step_increment" [:pointer] :double)
(defcfn adjustment-get-upper "gtk_adjustment_get_upper" [:pointer] :double)
(defcfn adjustment-get-value "gtk_adjustment_get_value" [:pointer] :double)

(defcfn menu-button-new "gtk_menu_button_new" [] :pointer)
(defcfn menu-button-set-icon-name "gtk_menu_button_set_icon_name" [:pointer :string] :void)
(defcfn menu-button-get-icon-name "gtk_menu_button_get_icon_name" [:pointer] :string)
(defcfn menu-button-set-label "gtk_menu_button_set_label" [:pointer :string] :void)
(defcfn menu-button-get-label "gtk_menu_button_get_label" [:pointer] :string)
(defcfn menu-button-set-child "gtk_menu_button_set_child" [:pointer :pointer] :void)
(defcfn menu-button-set-popover "gtk_menu_button_set_popover" [:pointer :pointer] :void)
(defcfn menu-button-get-popover "gtk_menu_button_get_popover" [:pointer] :pointer)
;; (button, func, user data, the user data's destroy-notify): func is called on
;; each press, before the popover opens (gtkiccup.menu-button)
(defcfn menu-button-set-create-popup-func "gtk_menu_button_set_create_popup_func"
  [:pointer :pointer :pointer :pointer] :void)
(defcfn menu-button-popdown "gtk_menu_button_popdown" [:pointer] :void)
(defcfn popover-get-type "gtk_popover_get_type" [] :long)
(defcfn popover-new "gtk_popover_new" [] :pointer)
(defcfn popover-set-child "gtk_popover_set_child" [:pointer :pointer] :void)
(defcfn popover-popdown "gtk_popover_popdown" [:pointer] :void)
;; GType is a gsize; :long carries it on 64-bit
(defcfn type-check-instance-is-a "g_type_check_instance_is_a" [:pointer :long] :int)
(defcfn menu-button-set-has-frame "gtk_menu_button_set_has_frame" [:pointer :int] :void)
(defcfn menu-button-get-has-frame "gtk_menu_button_get_has_frame" [:pointer] :int)
(defcfn menu-button-set-primary "gtk_menu_button_set_primary" [:pointer :int] :void)
(defcfn menu-button-get-primary "gtk_menu_button_get_primary" [:pointer] :int)
(defcfn menu-button-set-direction "gtk_menu_button_set_direction" [:pointer :int] :void)
(defcfn menu-button-set-active "gtk_menu_button_set_active" [:pointer :int] :void)
(defcfn menu-button-get-active "gtk_menu_button_get_active" [:pointer] :int)

(defcfn button-set-child "gtk_button_set_child" [:pointer :pointer] :void)
(defcfn button-set-has-frame "gtk_button_set_has_frame" [:pointer :int] :void)
(defcfn button-get-has-frame "gtk_button_get_has_frame" [:pointer] :int)
(defcfn button-set-icon-name "gtk_button_set_icon_name" [:pointer :string] :void)

(defcfn image-set-from-paintable "gtk_image_set_from_paintable" [:pointer :pointer] :void)
(defcfn picture-set-can-shrink "gtk_picture_set_can_shrink" [:pointer :int] :void)
(defcfn texture-from-filename "gdk_texture_new_from_filename" [:string :pointer] :pointer)

;; -- image ------------------------------------------------------------------
(defcfn image-new "gtk_image_new" [] :pointer)
(defcfn image-new-from-icon "gtk_image_new_from_icon_name" [:string] :pointer)
(defcfn image-new-from-file "gtk_image_new_from_file" [:string] :pointer)
(defcfn image-set-from-file "gtk_image_set_from_file" [:pointer :string] :void)
(defcfn image-set-from-icon "gtk_image_set_from_icon_name" [:pointer :string] :void)
(defcfn image-set-pixel-size "gtk_image_set_pixel_size" [:pointer :int] :void)

;; -- widget (common) --------------------------------------------------------
(defcfn widget-set-sensitive "gtk_widget_set_sensitive" [:pointer :int] :void)
(defcfn widget-set-tooltip-text "gtk_widget_set_tooltip_text" [:pointer :string] :void)
(defcfn widget-set-hexpand "gtk_widget_set_hexpand" [:pointer :int] :void)
(defcfn widget-set-vexpand "gtk_widget_set_vexpand" [:pointer :int] :void)
(defcfn widget-set-margin-top "gtk_widget_set_margin_top" [:pointer :int] :void)
(defcfn widget-set-margin-bottom "gtk_widget_set_margin_bottom" [:pointer :int] :void)
(defcfn widget-set-margin-start "gtk_widget_set_margin_start" [:pointer :int] :void)
(defcfn widget-set-margin-end "gtk_widget_set_margin_end" [:pointer :int] :void)
(defcfn widget-set-size-request "gtk_widget_set_size_request" [:pointer :int :int] :void)
(defcfn widget-set-focusable "gtk_widget_set_focusable" [:pointer :int] :void)
(defcfn widget-get-focusable "gtk_widget_get_focusable" [:pointer] :int)
(defcfn widget-set-halign "gtk_widget_set_halign" [:pointer :int] :void)
(defcfn widget-set-valign "gtk_widget_set_valign" [:pointer :int] :void)
(defcfn widget-queue-resize "gtk_widget_queue_resize" [:pointer] :void)
(defcfn widget-add-css-class "gtk_widget_add_css_class" [:pointer :string] :void)
(defcfn widget-remove-css-class "gtk_widget_remove_css_class" [:pointer :string] :void)

;; -- box --------------------------------------------------------------------
(defcfn box-new "gtk_box_new" [:int :int] :pointer)
(defcfn box-append "gtk_box_append" [:pointer :pointer] :void)
(defcfn box-remove "gtk_box_remove" [:pointer :pointer] :void)
;; NULL sibling = first position. How a keyed move lands a child in place.
(defcfn box-insert-child-after "gtk_box_insert_child_after" [:pointer :pointer :pointer] :void)
(defcfn box-set-spacing "gtk_box_set_spacing" [:pointer :int] :void)
(defcfn box-set-homogeneous "gtk_box_set_homogeneous" [:pointer :int] :void)

;; -- label ------------------------------------------------------------------
(defcfn label-new "gtk_label_new" [:string] :pointer)
(defcfn label-set-text "gtk_label_set_text" [:pointer :string] :void)
(defcfn label-get-text "gtk_label_get_text" [:pointer] :string)
(defcfn label-set-markup "gtk_label_set_markup" [:pointer :string] :void)
(defcfn label-set-wrap "gtk_label_set_wrap" [:pointer :int] :void)
(defcfn label-set-xalign "gtk_label_set_xalign" [:pointer :float] :void)
(defcfn label-get-layout "gtk_label_get_layout" [:pointer] :pointer)
(defcfn label-get-layout-offsets "gtk_label_get_layout_offsets" [:pointer :pointer :pointer] :void)
(defcfn pango-index-to-pos "pango_layout_index_to_pos" [:pointer :int :pointer] :void)

(def PANGO-SCALE
  "Pango works in 1024ths of a pixel."
  1024)

;; -- button -----------------------------------------------------------------
(defcfn button-new-with-label "gtk_button_new_with_label" [:string] :pointer)
(defcfn button-set-label "gtk_button_set_label" [:pointer :string] :void)

;; -- entry / editable -------------------------------------------------------
(defcfn entry-new "gtk_entry_new" [] :pointer)
(defcfn entry-set-placeholder "gtk_entry_set_placeholder_text" [:pointer :string] :void)
(defcfn editable-get-text "gtk_editable_get_text" [:pointer] :string)
(defcfn editable-set-text "gtk_editable_set_text" [:pointer :string] :void)

;; -- text view --------------------------------------------------------------
;; A GtkTextView is the ONE GTK text widget whose NATURAL width is small (it
;; reports ~one character, not the whole line), so inside a size-negotiated pane
;; -- like the split view's sidebar -- wrapped text grows the row TALLER without
;; dragging the container's width out, which a GtkLabel cannot do under its
;; default natural-wrap behaviour. Text is set through the view's buffer.
(defcfn text-view-new "gtk_text_view_new" [] :pointer)
(defcfn text-view-set-editable "gtk_text_view_set_editable" [:pointer :int] :void)
(defcfn text-view-set-cursor-visible "gtk_text_view_set_cursor_visible" [:pointer :int] :void)
(defcfn text-view-set-monospace "gtk_text_view_set_monospace" [:pointer :int] :void)
(defcfn text-view-set-justification "gtk_text_view_set_justification" [:pointer :int] :void)
(defcfn text-view-set-wrap-mode "gtk_text_view_set_wrap_mode" [:pointer :int] :void)
(defcfn text-view-set-left-margin "gtk_text_view_set_left_margin" [:pointer :int] :void)
(defcfn text-view-set-right-margin "gtk_text_view_set_right_margin" [:pointer :int] :void)
(defcfn text-view-set-top-margin "gtk_text_view_set_top_margin" [:pointer :int] :void)
(defcfn text-view-set-bottom-margin "gtk_text_view_set_bottom_margin" [:pointer :int] :void)
(defcfn text-view-get-buffer "gtk_text_view_get_buffer" [:pointer] :pointer)
(defcfn text-buffer-set-text "gtk_text_buffer_set_text" [:pointer :string :int] :void)
;; reading the text back takes two GtkTextIters (stack structs the caller
;; allocates) and returns a copy that is ours to g_free
(defcfn text-buffer-get-start-iter "gtk_text_buffer_get_start_iter" [:pointer :pointer] :void)
(defcfn text-buffer-get-end-iter "gtk_text_buffer_get_end_iter" [:pointer :pointer] :void)
(defcfn text-buffer-get-text "gtk_text_buffer_get_text" [:pointer :pointer :pointer :int] :pointer)

;; -- check button -----------------------------------------------------------
(defcfn check-button-new-with-label "gtk_check_button_new_with_label" [:string] :pointer)
(defcfn check-button-set-label "gtk_check_button_set_label" [:pointer :string] :void)
(defcfn check-button-get-active "gtk_check_button_get_active" [:pointer] :int)
(defcfn check-button-set-active "gtk_check_button_set_active" [:pointer :int] :void)

;; -- container widgets (gallery port batch 1: containers/grid) --------------
(defcfn frame-new "gtk_frame_new" [:pointer] :pointer)
(defcfn frame-set-label "gtk_frame_set_label" [:pointer :string] :void)
(defcfn frame-set-child "gtk_frame_set_child" [:pointer :pointer] :void)

(defcfn grid-new "gtk_grid_new" [] :pointer)
(defcfn grid-attach "gtk_grid_attach" [:pointer :pointer :int :int :int :int] :void)
(defcfn grid-remove "gtk_grid_remove" [:pointer :pointer] :void)
(defcfn grid-set-row-spacing "gtk_grid_set_row_spacing" [:pointer :int] :void)
(defcfn grid-set-column-spacing "gtk_grid_set_column_spacing" [:pointer :int] :void)
(defcfn grid-set-row-homogeneous "gtk_grid_set_row_homogeneous" [:pointer :int] :void)
(defcfn grid-set-column-homogeneous "gtk_grid_set_column_homogeneous" [:pointer :int] :void)
;; NOTE: re-placing an already-attached child would need the
;; GtkGridLayoutChild object (get-layout-manager + the layout-child setters)
;; and fixed_move for the same on :fixed -- but the current renderer has no
;; child-prop-change path, so those calls would be dead. Cell placement is
;; read at append; see docs/gallery-port.md and limitations.md.

(defcfn fixed-new "gtk_fixed_new" [] :pointer)
(defcfn fixed-put "gtk_fixed_put" [:pointer :pointer :double :double] :void)
(defcfn fixed-remove "gtk_fixed_remove" [:pointer :pointer] :void)

(defcfn paned-new "gtk_paned_new" [:int] :pointer)
(defcfn paned-set-position "gtk_paned_set_position" [:pointer :int] :void)
(defcfn paned-get-position "gtk_paned_get_position" [:pointer] :int)
(defcfn paned-set-wide-handle "gtk_paned_set_wide_handle" [:pointer :int] :void)
(defcfn paned-set-start-child "gtk_paned_set_start_child" [:pointer :pointer] :void)
(defcfn paned-set-end-child "gtk_paned_set_end_child" [:pointer :pointer] :void)

(defcfn expander-new "gtk_expander_new" [:pointer] :pointer)
(defcfn expander-set-label "gtk_expander_set_label" [:pointer :string] :void)
(defcfn expander-set-expanded "gtk_expander_set_expanded" [:pointer :int] :void)
(defcfn expander-get-expanded "gtk_expander_get_expanded" [:pointer] :int)
(defcfn expander-set-child "gtk_expander_set_child" [:pointer :pointer] :void)

(defcfn viewport-new "gtk_viewport_new" [:pointer :pointer] :pointer)
(defcfn viewport-set-child "gtk_viewport_set_child" [:pointer :pointer] :void)
(defcfn viewport-set-scroll-to-focus "gtk_viewport_set_scroll_to_focus" [:pointer :int] :void)

(defcfn scrollbar-new "gtk_scrollbar_new" [:int :pointer] :pointer)
(defcfn scrollbar-get-adjustment "gtk_scrollbar_get_adjustment" [:pointer] :pointer)

;; -- list and flow containers (gallery port batch 2: lists) ------------------
;; GType name of an instance -- how the :on-selected signal dispatches between
;; GtkListBox's row-selected and GtkFlowBox's selected-children-changed.
(defcfn type-name-from-instance "g_type_name_from_instance" [:pointer] :string)

(defcfn list-box-new "gtk_list_box_new" [] :pointer)

;; GtkListView, for :list-view (gtkiccup.list-view): the model is a
;; GtkStringList holding one empty string per item -- the items themselves
;; stay Clojure data, and a row finds its item by position.
(defcfn string-list-new "gtk_string_list_new" [:pointer] :pointer)
(defcfn string-list-splice "gtk_string_list_splice" [:pointer :int :int :pointer] :void)
(defcfn list-model-get-n-items "g_list_model_get_n_items" [:pointer] :int)
(defcfn no-selection-new "gtk_no_selection_new" [:pointer] :pointer)
(defcfn signal-list-item-factory-new "gtk_signal_list_item_factory_new" [] :pointer)
(defcfn list-view-new "gtk_list_view_new" [:pointer :pointer] :pointer)
;; a one-column grid is the list gtkiccup uses: it keeps 30 rows alive, where
;; GtkListView keeps 200 (gtkiccup.list-view)
(defcfn grid-view-new "gtk_grid_view_new" [:pointer :pointer] :pointer)
(defcfn grid-view-set-max-columns "gtk_grid_view_set_max_columns" [:pointer :int] :void)
(defcfn list-item-set-child "gtk_list_item_set_child" [:pointer :pointer] :void)
(defcfn list-item-get-position "gtk_list_item_get_position" [:pointer] :int)
(defcfn list-item-set-activatable "gtk_list_item_set_activatable" [:pointer :int] :void)
(defcfn list-item-set-selectable "gtk_list_item_set_selectable" [:pointer :int] :void)
(defcfn list-item-set-focusable "gtk_list_item_set_focusable" [:pointer :int] :void)
(defcfn list-box-append "gtk_list_box_append" [:pointer :pointer] :void)
(defcfn list-box-remove "gtk_list_box_remove" [:pointer :pointer] :void)
;; the wrapper row GTK put around a bare list-box child, among other uses
(defcfn widget-get-parent "gtk_widget_get_parent" [:pointer] :pointer)
;; the nearest ancestor of a GType, the widget itself included; NULL when none
(defcfn widget-get-ancestor "gtk_widget_get_ancestor" [:pointer :long] :pointer)
(defcfn list-box-set-selection-mode "gtk_list_box_set_selection_mode" [:pointer :int] :void)
(defcfn list-box-set-show-separators "gtk_list_box_set_show_separators" [:pointer :int] :void)
(defcfn list-box-get-row-at-index "gtk_list_box_get_row_at_index" [:pointer :int] :pointer)
(defcfn list-box-select-row "gtk_list_box_select_row" [:pointer :pointer] :void)
(defcfn list-box-unselect-all "gtk_list_box_unselect_all" [:pointer] :void)
(defcfn list-box-row-new "gtk_list_box_row_new" [] :pointer)
(defcfn list-box-row-set-child "gtk_list_box_row_set_child" [:pointer :pointer] :void)
(defcfn list-box-row-set-selectable "gtk_list_box_row_set_selectable" [:pointer :int] :void)
(defcfn list-box-row-set-activatable "gtk_list_box_row_set_activatable" [:pointer :int] :void)
(defcfn list-box-row-get-index "gtk_list_box_row_get_index" [:pointer] :int)

(defcfn flow-box-new "gtk_flow_box_new" [] :pointer)
;; insert with index -1 appends at the end
(defcfn flow-box-insert "gtk_flow_box_insert" [:pointer :pointer :int] :void)
(defcfn flow-box-remove "gtk_flow_box_remove" [:pointer :pointer] :void)
(defcfn flow-box-set-selection-mode "gtk_flow_box_set_selection_mode" [:pointer :int] :void)
(defcfn flow-box-get-selection-mode "gtk_flow_box_get_selection_mode" [:pointer] :int)
(defcfn flow-box-set-min-children-per-line "gtk_flow_box_set_min_children_per_line" [:pointer :int] :void)
(defcfn flow-box-set-max-children-per-line "gtk_flow_box_set_max_children_per_line" [:pointer :int] :void)
(defcfn flow-box-set-row-spacing "gtk_flow_box_set_row_spacing" [:pointer :int] :void)
(defcfn flow-box-set-column-spacing "gtk_flow_box_set_column_spacing" [:pointer :int] :void)
(defcfn flow-box-set-homogeneous "gtk_flow_box_set_homogeneous" [:pointer :int] :void)
(defcfn flow-box-get-child-at-index "gtk_flow_box_get_child_at_index" [:pointer :int] :pointer)
(defcfn flow-box-select-child "gtk_flow_box_select_child" [:pointer :pointer] :void)
(defcfn flow-box-unselect-all "gtk_flow_box_unselect_all" [:pointer] :void)
(defcfn flow-box-child-new "gtk_flow_box_child_new" [] :pointer)
(defcfn flow-box-child-set-child "gtk_flow_box_child_set_child" [:pointer :pointer] :void)
(defcfn flow-box-child-is-selected "gtk_flow_box_child_is_selected" [:pointer] :int)

;; ---- stack / notebook (gallery port batch 3) -------------------------------
;; GtkStackSidebar still ships in this GTK4 build (nm -D confirms), so
;; :stack-sidebar stays a core tag; nothing here needs libadwaita.
(defcfn stack-new "gtk_stack_new" [] :pointer)
(defcfn stack-add-child "gtk_stack_add_child" [:pointer :pointer] :void)
(defcfn stack-add-titled "gtk_stack_add_titled" [:pointer :pointer :string :string] :void)
(defcfn stack-remove "gtk_stack_remove" [:pointer :pointer] :void)
(defcfn stack-get-page "gtk_stack_get_page" [:pointer :pointer] :pointer)
(defcfn stack-get-child-by-name "gtk_stack_get_child_by_name" [:pointer :string] :pointer)
(defcfn stack-set-visible-child-name "gtk_stack_set_visible_child_name" [:pointer :string] :void)
(defcfn stack-get-visible-child-name "gtk_stack_get_visible_child_name" [:pointer] :string)
(defcfn stack-set-transition-type "gtk_stack_set_transition_type" [:pointer :int] :void)
(defcfn stack-get-transition-running "gtk_stack_get_transition_running" [:pointer] :int)
(defcfn stack-set-transition-duration "gtk_stack_set_transition_duration" [:pointer :int] :void)
(defcfn stack-set-hhomogeneous "gtk_stack_set_hhomogeneous" [:pointer :int] :void)
(defcfn stack-set-vhomogeneous "gtk_stack_set_vhomogeneous" [:pointer :int] :void)
(defcfn stack-page-set-title "gtk_stack_page_set_title" [:pointer :string] :void)
(defcfn stack-page-set-icon-name "gtk_stack_page_set_icon_name" [:pointer :string] :void)
(defcfn stack-switcher-new "gtk_stack_switcher_new" [] :pointer)
(defcfn stack-switcher-set-stack "gtk_stack_switcher_set_stack" [:pointer :pointer] :void)
(defcfn stack-switcher-get-stack "gtk_stack_switcher_get_stack" [:pointer] :pointer)
(defcfn stack-sidebar-new "gtk_stack_sidebar_new" [] :pointer)
(defcfn stack-sidebar-set-stack "gtk_stack_sidebar_set_stack" [:pointer :pointer] :void)
(defcfn stack-sidebar-get-stack "gtk_stack_sidebar_get_stack" [:pointer] :pointer)
(defcfn notebook-new "gtk_notebook_new" [] :pointer)
(defcfn notebook-append-page "gtk_notebook_append_page" [:pointer :pointer :pointer] :int)
(defcfn notebook-remove-page "gtk_notebook_remove_page" [:pointer :int] :void)
(defcfn notebook-set-current-page "gtk_notebook_set_current_page" [:pointer :int] :void)
(defcfn notebook-set-tab-pos "gtk_notebook_set_tab_pos" [:pointer :int] :void)
(defcfn notebook-page-num "gtk_notebook_page_num" [:pointer :pointer] :int)

;; ---- buttons, toggles, chrome, status (gallery port batch 4) ---------------
;; :toggle maps to GtkToggleButton (the signed-off decision -- :check keeps
;; GtkCheckButton). :link gets set_visited though the PR skipped it: the
;; agreed tag table promises it. strv-builder is shared by :scale-button
;; :icons and (batch 6) :about-dialog :authors -- g_strv_builder_end copies
;; nothing, the caller frees the result with g_strfreev.
(defcfn toggle-button-new "gtk_toggle_button_new" [] :pointer)
(defcfn toggle-button-new-with-label "gtk_toggle_button_new_with_label" [:string] :pointer)
(defcfn toggle-button-set-active "gtk_toggle_button_set_active" [:pointer :int] :void)
(defcfn toggle-button-get-active "gtk_toggle_button_get_active" [:pointer] :int)
(defcfn switch-new "gtk_switch_new" [] :pointer)
(defcfn switch-set-active "gtk_switch_set_active" [:pointer :int] :void)
(defcfn switch-get-active "gtk_switch_get_active" [:pointer] :int)
(defcfn scale-button-new "gtk_scale_button_new" [:double :double :double :pointer] :pointer)
(defcfn scale-button-get-adjustment "gtk_scale_button_get_adjustment" [:pointer] :pointer)
(defcfn scale-button-get-value "gtk_scale_button_get_value" [:pointer] :double)
(defcfn scale-button-set-icons "gtk_scale_button_set_icons" [:pointer :pointer] :void)
(defcfn strv-builder-new "g_strv_builder_new" [] :pointer)
(defcfn strv-builder-add "g_strv_builder_add" [:pointer :string] :void)
(defcfn strv-builder-end "g_strv_builder_end" [:pointer] :pointer)
(defcfn strv-builder-unref "g_strv_builder_unref" [:pointer] :void)
(defcfn strfreev "g_strfreev" [:pointer] :void)
(defcfn adjustment-configure "gtk_adjustment_configure"
  [:pointer :double :double :double :double :double :double] :void)
(defcfn action-bar-new "gtk_action_bar_new" [] :pointer)
(defcfn action-bar-pack-start "gtk_action_bar_pack_start" [:pointer :pointer] :void)
(defcfn action-bar-pack-end "gtk_action_bar_pack_end" [:pointer :pointer] :void)
(defcfn action-bar-set-center-widget "gtk_action_bar_set_center_widget" [:pointer :pointer] :void)
(defcfn action-bar-remove "gtk_action_bar_remove" [:pointer :pointer] :void)
(defcfn action-bar-set-revealed "gtk_action_bar_set_revealed" [:pointer :int] :void)
(defcfn window-controls-new "gtk_window_controls_new" [:int] :pointer)
(defcfn window-controls-set-side "gtk_window_controls_set_side" [:pointer :int] :void)
(defcfn window-controls-set-decoration-layout "gtk_window_controls_set_decoration_layout"
  [:pointer :string] :void)
(defcfn window-handle-new "gtk_window_handle_new" [] :pointer)
(defcfn window-handle-set-child "gtk_window_handle_set_child" [:pointer :pointer] :void)
(defcfn window-handle-get-child "gtk_window_handle_get_child" [:pointer] :pointer)
(defcfn progress-bar-new "gtk_progress_bar_new" [] :pointer)
(defcfn progress-bar-set-fraction "gtk_progress_bar_set_fraction" [:pointer :double] :void)
(defcfn progress-bar-set-show-text "gtk_progress_bar_set_show_text" [:pointer :int] :void)
(defcfn progress-bar-set-text "gtk_progress_bar_set_text" [:pointer :string] :void)
(defcfn link-button-new "gtk_link_button_new" [:string] :pointer)
(defcfn link-button-set-uri "gtk_link_button_set_uri" [:pointer :string] :void)
(defcfn link-button-get-uri "gtk_link_button_get_uri" [:pointer] :string)
(defcfn link-button-set-visited "gtk_link_button_set_visited" [:pointer :int] :void)
;; generic GObject string-property setter: some labels/placeholders have no
;; dedicated setter in this GTK (GtkLinkButton :label lives on the button's
;; "label" property; the new_with_label C form takes (uri, label), not label).
;; The variadic :& form counts the NULL terminator: always pass (w name s nil).
(defcfn object-set-string "g_object_set" [:pointer :string :& :string :pointer] :void)

;; -- entries (gallery port batch 5) --------------------------------------------
;; password- and search-entry are GtkEditables like :entry: :value/:editable go
;; through the editable interface, :placeholder through the "placeholder-text"
;; property with object-set-string (no dedicated setter on the interfaces).
(defcfn password-entry-new "gtk_password_entry_new" [] :pointer)
(defcfn password-entry-set-show-peek-icon "gtk_password_entry_set_show_peek_icon" [:pointer :int] :void)
(defcfn password-entry-get-show-peek-icon "gtk_password_entry_get_show_peek_icon" [:pointer] :int)
(defcfn search-entry-new "gtk_search_entry_new" [] :pointer)
(defcfn editable-set-editable "gtk_editable_set_editable" [:pointer :int] :void)
(defcfn editable-get-editable "gtk_editable_get_editable" [:pointer] :int)
;; the label that turns into an entry on double-click; editing arrives as a
;; property notification, the state is read back with get-editing
(defcfn editable-label-new "gtk_editable_label_new" [:string] :pointer)
(defcfn editable-label-get-editing "gtk_editable_label_get_editing" [:pointer] :int)
(defcfn editable-label-start-editing "gtk_editable_label_start_editing" [:pointer] :void)
;; stop_editing carries the commit flag: 1 keeps the typed text, 0 reverts it
(defcfn editable-label-stop-editing "gtk_editable_label_stop_editing" [:pointer :int] :void)
;; the fill-the-space text widget; every prop has a setter and no getter, so
;; tests read the properties back through g_object_get
(defcfn inscription-new "gtk_inscription_new" [:string] :pointer)
(defcfn inscription-set-text "gtk_inscription_set_text" [:pointer :string] :void)
(defcfn inscription-set-min-chars "gtk_inscription_set_min_chars" [:pointer :int] :void)
(defcfn inscription-set-nat-chars "gtk_inscription_set_nat_chars" [:pointer :int] :void)
(defcfn inscription-set-nat-lines "gtk_inscription_set_nat_lines" [:pointer :int] :void)
(defcfn inscription-set-text-overflow "gtk_inscription_set_text_overflow" [:pointer :int] :void)
(defcfn inscription-set-wrap-mode "gtk_inscription_set_wrap_mode" [:pointer :int] :void)
(defcfn inscription-set-xalign "gtk_inscription_set_xalign" [:pointer :float] :void)
;; the number entry: range arrives at construction (the adjustment is
;; construct-only), later bounds moves go through adjustment-configure
(defcfn spin-button-new-with-range "gtk_spin_button_new_with_range" [:double :double :double] :pointer)
(defcfn spin-button-get-adjustment "gtk_spin_button_get_adjustment" [:pointer] :pointer)
(defcfn spin-button-set-value "gtk_spin_button_set_value" [:pointer :double] :void)
(defcfn spin-button-get-value "gtk_spin_button_get_value" [:pointer] :double)
(defcfn spin-button-get-value-as-int "gtk_spin_button_get_value_as_int" [:pointer] :long)
(defcfn spin-button-set-digits "gtk_spin_button_set_digits" [:pointer :int] :void)
(defcfn spin-button-get-digits "gtk_spin_button_get_digits" [:pointer] :int)
(defcfn spin-button-set-numeric "gtk_spin_button_set_numeric" [:pointer :int] :void)
(defcfn spin-button-set-wrap "gtk_spin_button_set_wrap" [:pointer :int] :void)
(defcfn adjustment-get-page-increment "gtk_adjustment_get_page_increment" [:pointer] :double)

;; -- pickers and dialogs (gallery port batch 6) -------------------------------
;; the drop-down: a model + expression at construction; :strings builds the
;; GtkStringList, hands it over, and drops our ref (a GListModel is a plain
;; GObject -- not floating -- so set-model took its own)
(defcfn drop-down-new "gtk_drop_down_new" [:pointer :pointer] :pointer)
(defcfn drop-down-set-model "gtk_drop_down_set_model" [:pointer :pointer] :void)
(defcfn drop-down-set-selected "gtk_drop_down_set_selected" [:pointer :int] :void)
(defcfn drop-down-get-selected "gtk_drop_down_get_selected" [:pointer] :int)
(defcfn string-list-new "gtk_string_list_new" [:pointer] :pointer)
(defcfn string-list-append "gtk_string_list_append" [:pointer :string] :void)
;; color- and font-button each build their dialog up front (the ctor takes it)
;; and expose it through get-dialog, which is how the :dialog map is applied
(defcfn color-dialog-new "gtk_color_dialog_new" [] :pointer)
(defcfn color-dialog-set-title "gtk_color_dialog_set_title" [:pointer :string] :void)
(defcfn color-dialog-set-with-alpha "gtk_color_dialog_set_with_alpha" [:pointer :int] :void)
(defcfn color-dialog-button-new "gtk_color_dialog_button_new" [:pointer] :pointer)
(defcfn color-dialog-button-get-dialog "gtk_color_dialog_button_get_dialog" [:pointer] :pointer)
;; GdkRGBA is four floats; get-rgba hands back an internal pointer valid
;; while the button lives, so read 16 bytes immediately
(defcfn color-dialog-button-set-rgba "gtk_color_dialog_button_set_rgba" [:pointer :pointer] :void)
(defcfn color-dialog-button-get-rgba "gtk_color_dialog_button_get_rgba" [:pointer] :pointer)
(defcfn font-dialog-new "gtk_font_dialog_new" [] :pointer)
(defcfn font-dialog-set-title "gtk_font_dialog_set_title" [:pointer :string] :void)
(defcfn font-dialog-button-new "gtk_font_dialog_button_new" [:pointer] :pointer)
(defcfn font-dialog-button-get-dialog "gtk_font_dialog_button_get_dialog" [:pointer] :pointer)
(defcfn font-dialog-button-set-font-desc "gtk_font_dialog_button_set_font_desc" [:pointer :pointer] :void)
(defcfn font-dialog-button-get-font-desc "gtk_font_dialog_button_get_font_desc" [:pointer] :pointer)
;; pango font descriptions: from-string is ours to free, to-string is ours to
;; g_free (pango-1.0 is loaded at the top of this namespace -- Windows)
(defcfn font-desc-from-string "pango_font_description_from_string" [:string] :pointer)
(defcfn font-desc-to-string "pango_font_description_to_string" [:pointer] :pointer)
(defcfn font-desc-free "pango_font_description_free" [:pointer] :void)
(defcfn free "g_free" [:pointer] :void)
(defcfn emoji-chooser-new "gtk_emoji_chooser_new" [] :pointer)
;; the about dialog cannot be embedded: the tag builds a placeholder box and
;; stashes the dialog on it with object-set-data-full, keyed by name
(defcfn about-dialog-new "gtk_about_dialog_new" [] :pointer)
(defcfn about-dialog-set-program-name "gtk_about_dialog_set_program_name" [:pointer :string] :void)
(defcfn about-dialog-set-version "gtk_about_dialog_set_version" [:pointer :string] :void)
(defcfn about-dialog-set-comments "gtk_about_dialog_set_comments" [:pointer :string] :void)
(defcfn about-dialog-set-website "gtk_about_dialog_set_website" [:pointer :string] :void)
(defcfn about-dialog-set-authors "gtk_about_dialog_set_authors" [:pointer :pointer] :void)
(defcfn about-dialog-set-license-type "gtk_about_dialog_set_license_type" [:pointer :int] :void)
(defcfn object-set-data-full "g_object_set_data_full" [:pointer :string :pointer :pointer] :void)
(defcfn object-set-data "g_object_set_data" [:pointer :string :pointer] :void)
(defcfn object-get-data "g_object_get_data" [:pointer :string] :pointer)
(defcfn window-set-modal "gtk_window_set_modal" [:pointer :int] :void)
(defcfn window-set-transient-for "gtk_window_set_transient_for" [:pointer :pointer] :void)
(defcfn window-set-destroy-with-parent "gtk_window_set_destroy_with_parent" [:pointer :int] :void)
;; (no window-hide: gtk_window_hide was removed from this GTK 4.22 -- measured
;;  with nm -D; hiding a window is gtk_widget_set_visible false, already bound)
(defcfn search-bar-new "gtk_search_bar_new" [] :pointer)
(defcfn search-bar-set-child "gtk_search_bar_set_child" [:pointer :pointer] :void)
(defcfn search-bar-set-search-mode "gtk_search_bar_set_search_mode" [:pointer :int] :void)
(defcfn search-bar-get-search-mode "gtk_search_bar_get_search_mode" [:pointer] :int)
(defcfn search-bar-set-show-close-button "gtk_search_bar_set_show_close_button" [:pointer :int] :void)

;; -- snapshot to png (gtkiccup.dev/screenshot!) -----------------------------------
(defcfn widget-paintable-new "gtk_widget_paintable_new" [:pointer] :pointer)
(defcfn widget-get-width "gtk_widget_get_width" [:pointer] :int)
(defcfn widget-get-height "gtk_widget_get_height" [:pointer] :int)
(defcfn snapshot-new "gtk_snapshot_new" [] :pointer)
(defcfn snapshot-scale "gtk_snapshot_scale" [:pointer :float :float] :void)
(defcfn widget-get-scale-factor "gtk_widget_get_scale_factor" [:pointer] :int)
(defcfn texture-get-width "gdk_texture_get_width" [:pointer] :int)
(defcfn texture-get-height "gdk_texture_get_height" [:pointer] :int)
(defcfn paintable-snapshot "gdk_paintable_snapshot" [:pointer :pointer :double :double] :void)
(defcfn snapshot-free-to-node "gtk_snapshot_free_to_node" [:pointer] :pointer)
(defcfn widget-get-root "gtk_widget_get_root" [:pointer] :pointer)
(defcfn native-get-renderer "gtk_native_get_renderer" [:pointer] :pointer)
(defcfn renderer-render-texture "gsk_renderer_render_texture" [:pointer :pointer :pointer] :pointer)
(defcfn texture-save-to-png "gdk_texture_save_to_png" [:pointer :string] :int)

;; -- css --------------------------------------------------------------------
(defcfn css-provider-new "gtk_css_provider_new" [] :pointer)
(defcfn css-provider-load-from-string "gtk_css_provider_load_from_string" [:pointer :string] :void)
(defcfn display-get-default "gdk_display_get_default" [] :pointer)
(defcfn display-get-clipboard "gdk_display_get_clipboard" [:pointer] :pointer)
(defcfn clipboard-set-text "gdk_clipboard_set_text" [:pointer :string] :void)
;; GTK 4.10. launch takes (launcher parent cancellable callback user-data) and
;; keeps its own reference to the launcher until it is done.
(defcfn uri-launcher-new "gtk_uri_launcher_new" [:string] :pointer)
(defcfn uri-launcher-launch "gtk_uri_launcher_launch"
  [:pointer :pointer :pointer :pointer :pointer] :void)
(defcfn style-context-add-provider-for-display "gtk_style_context_add_provider_for_display"
  [:pointer :pointer :int] :void)

;; -- the gtk inspector -------------------------------------------------------
;; The same window GTK_DEBUG=interactive gives you, opened on demand. No env
;; var and no keybinding setting is needed: this call shows the inspector
;; itself, and a 0 hides it again. The inspector window is kept alive between
;; toggles, so its "Frames" page keeps its history.
(defcfn window-set-interactive-debugging "gtk_window_set_interactive_debugging" [:int] :void)

;; -- environment (must be set before GTK reads it, i.e. before the first
;; -- window is realized) ----------------------------------------------------
(defcfn setenv "g_setenv" [:string :string :int] :int)
(defcfn getenv "g_getenv" [:string] :string)

;; -- helpers ----------------------------------------------------------------

(defn null?
  "Whether a pointer C handed back is NULL.

   Necessary because a NULL return is *not* nil: it arrives as a live
   MemorySegment at address 0, so `nil?` and `some?` both lie about it. Walking
   a sibling chain with `nil?` runs off the end and GTK starts printing
   CRITICALs."
  [p]
  (ffi/null? p))

(def ^:dynamic *pass-textures*
  "While the renderer runs one render pass, a volatile map of path -> the
   texture decoded for it in this pass (nil for a file that is not there).
   Unbound everywhere else: on worker threads and outside a render, every
   texture-file call decodes. See texture-file and release-pass-textures!."
  nil)

(defn- decode-texture-file [path]
  (try
    (let [t (texture-from-filename path ffi/null)]
      (when-not (null? t) t))
    (catch Throwable _ nil)))

(defn texture-file
  "The GdkTexture for an image file, or nil when it is not there. A missing
   picture is decoration, not a reason to fail to start -- so this reports it
   as nil instead of letting GdkLog a critical through. The caller owns the
   returned reference and unrefs it once a widget has taken its own.

   Inside a render pass (`*pass-textures*` bound) a path is decoded once: every
   widget of that pass that shows the file gets a reference to the same
   texture. A first frame often shows one file many times (a loading
   placeholder per card, a picture and its hidden twin), and each decode is a
   full PNG/JPEG decode on the GTK thread."
  [path]
  (when path
    (let [k (str path)]
      (if-let [memo *pass-textures*]
        (let [t (if (contains? @memo k)
                  (get @memo k)
                  (let [t (decode-texture-file k)] (vswap! memo assoc k t) t))]
          (some-> t object-ref))
        (decode-texture-file k)))))

(defn release-pass-textures!
  "Ends a render pass's texture table: drops the table's own references. The
   widgets that show the textures keep theirs."
  [memo]
  (doseq [t (vals @memo) :when t] (object-unref t)))
(def HORIZONTAL 0)
(def VERTICAL 1)

(def align
  "GtkAlign. :fill is the GTK default."
  {:fill 0 :start 1 :end 2 :center 3 :baseline 4})

(def policy
  "GtkPolicyType, for a scrolled window's scrollbars. :external is what a
   horizontal strip wants: the scrollbar is not the user's, it is the app's."
  {:always 0 :automatic 1 :never 2 :external 3})

(def selection-mode
  "GtkSelectionMode values, used by :list-box and :flow-box :selection-mode."
  {:none 0 :single 1 :browse 2 :multiple 3})

(def position
  "GtkPositionType values, used by :notebook :tab-pos."
  {:left 0 :right 1 :top 2 :bottom 3})

(def stack-transition
  "GtkStackTransitionType values, read from the typelib (dev/enum.clj), used
   by :stack :transition-type."
  {:none 0 :crossfade 1 :slide-right 2 :slide-left 3 :slide-up 4 :slide-down 5
   :slide-left-right 6 :slide-up-down 7})

(def pack-type
  "GtkPackType values (measured from the typelib), used by :window-controls
   :side. :action-bar takes no enum: its slots are named by :slot on the
   child and dispatched in the spec's append."
  {:start 0 :end 1})

(def ellipsize
  "PangoEllipsizeMode. :middle is what card titles and rows use -- the middle
   of a title is the part you can afford to lose."
  {:none 0 :start 1 :middle 2 :end 3})

(def justify
  "GtkJustification."
  {:left 0 :right 1 :center 2 :fill 3})

(def wrap-mode
  "PangoWrapMode, what gtk_label_set_wrap_mode takes. WORD is 0, not NONE:
   Pango added NONE last (1.56), so it is 3. Read off the typelib with
   `bb dev/enum.clj Pango WrapMode`."
  {:word 0 :char 1 :word-char 2 :none 3})

(def tv-wrap-mode
  "GtkWrapMode, what gtk_text_view_set_wrap_mode takes -- NOT the values of
   PangoWrapMode above: here NONE is 0 and every other mode moves up by one."
  {:none 0 :char 1 :word 2 :word-char 3})

(def inscription-overflow
  "GtkInscriptionOverflow, what :inscription :text-overflow takes. Read off
   the typelib with `bb dev/enum.clj Gtk InscriptionOverflow 4.0`."
  {:clip 0 :ellipsize-start 1 :ellipsize-middle 2 :ellipsize-end 3})

(def license-type
  "GtkLicense nicknames (the enum's get_type is gtk_license_get_type; not in
   the typelib under that name, so measured through g_type_class_ref on a real
   GEnumClass -- :mit-x11 is 7, the PR's guess of 8 was wrong)."
  {:unknown 0 :custom 1 :gpl-2-0 2 :gpl-3-0 3 :lgpl-2-1 4 :lgpl-3-0 5
   :bsd 6 :mit-x11 7 :artistic 8 :gpl-2-0-only 9 :gpl-3-0-only 10
   :lgpl-2-1-only 11 :lgpl-3-0-only 12 :agpl-3-0 13 :agpl-3-0-only 14
   :bsd-3 15 :apache-2-0 16 :mpl-2-0 17 :0bsd 18})

(def natural-wrap
  "GtkNaturalWrapMode: how a wrapping label computes its NATURAL size (never
   the wrapping itself). :inherit (0, GTK's default) follows the wrap mode;
   :none asks for the whole string on one line, so a long line drags a
   size-negotiated container wider; :word asks for a width wrapped at word
   boundaries."
  {:inherit 0 :none 1 :word 2})

(def overflow
  "GtkOverflow. :hidden is what makes border-radius clip a picture: without it
   a rounded cover shows square corners."
  {:visible 0 :hidden 1})

(def direction
  "GtkTextDirection. :none means no direction of its own: the widget follows
   the default one, which GTK takes from the locale."
  {:none 0 :ltr 1 :rtl 2})

(def content-fit
  "GtkContentFit -- what a picture does with the space it is given. :cover is
   what fills a rounded card without letterboxing; :contain keeps the whole
   image visible; :scale-down only shrinks."
  {:fill 0 :contain 1 :cover 2 :scale-down 3})

(defn ->gbool [x] (if x 1 0))
(defn <-gbool [x] (not (zero? x)))

;; -- whole letters ------------------------------------------------------------
(defcfn settings-get-default "gtk_settings_get_default" [] :pointer)
(defcfn settings-get-type "gtk_settings_get_type" [] :long)
(defcfn type-class-peek "g_type_class_peek" [:long] :pointer)
(defcfn class-find-property "g_object_class_find_property" [:pointer :string] :pointer)
;; variadic in C, and each pair ends the list: (set obj name value null)
(defcfn object-set-int "g_object_set" [:pointer :string :& :int :pointer] :void)
(defcfn object-get-out "g_object_get" [:pointer :string :& :pointer :pointer] :void)

(defn object-get-int
  "An int, boolean or enum property of a GObject, as a number."
  [object property]
  (with-open [arena (ffi/confined-arena)]
    (let [out (ffi/alloc arena 4)]
      (object-get-out object property out ffi/null)
      (ffi/read out :int 0))))

(defn draw-whole-letters!
  "Keeps GTK from cutting the top row of pixels off flat letters (E, T, D).

   GTK 4.22 does that on a 2x screen at some font sizes, 13 and 28 px in
   Adwaita Sans among them: it hints the letter, which can make it a row taller,
   but measures it unhinted and keeps room for that. So nothing is hinted here,
   neither the letters nor their measures. Text keeps its width (hinted measures
   would change it) and its edges get a little softer.

   GTK listens to these settings only in its manual font rendering, so this
   switches to it. A manual rendering that is already on is somebody's choice and
   stays as it is. Does nothing on a GTK without the setting, or with no display.

   Call it on the GTK thread after gtk-init and before the first text, so that no
   font is looked up twice. `gtkiccup.core/run` does, unless told not to."
  []
  (let [settings (settings-get-default)]
    (when-not (or (null? settings)
                  (null? (class-find-property (type-class-peek (settings-get-type))
                                              "gtk-font-rendering"))
                  ;; GTK_FONT_RENDERING_MANUAL
                  (= 1 (object-get-int settings "gtk-font-rendering")))
      (object-set-int settings "gtk-font-rendering" 1 ffi/null)
      (object-set-int settings "gtk-hint-font-metrics" 0 ffi/null)
      (object-set-int settings "gtk-xft-hinting" 0 ffi/null)
      (object-set-string settings "gtk-xft-hintstyle" "hintnone" ffi/null))))
