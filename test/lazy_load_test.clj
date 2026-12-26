;; Loading gtkiccup does nothing native: no library opens and no C callback is
;; made until the first call. A GraalVM native image runs namespace loading at
;; BUILD time, where either would fail (or bake a build-machine address into
;; the image), so this is what keeps gtkiccup usable in one. No window.
(require '[babashka.ffi :as ffi])

(def touched (atom []))

(defn- refuse
  "Stands in for a native entry point during the load: notes the call and
   throws, so a load that needs it fails right here, with its name."
  [what]
  (fn [& _]
    (swap! touched conj what)
    (throw (ex-info (str what " called while gtkiccup loads") {}))))

;; --- 1. every namespace loads with the native entry points refused ---------
(with-redefs [ffi/load-library        (refuse "load-library")
              ffi/load-system-library (refuse "load-system-library")
              ffi/callback            (refuse "callback")]
  (require 'gtkiccup.ffi 'gtkiccup.widgets 'gtkiccup.hiccup 'gtkiccup.refs
           'gtkiccup.alias 'gtkiccup.renderer 'gtkiccup.core 'gtkiccup.dev
           'gtkiccup.adw))
(println "1) loaded every namespace; native calls during the load:" @touched)
(assert (empty? @touched) (str "native work at load: " @touched))
(assert (not (realized? @(resolve 'gtkiccup.ffi/gtk-libraries)))
        "the GTK libraries opened at load")
(assert (not (realized? @(resolve 'gtkiccup.adw/initialized)))
        "adw_init ran at load")

;; --- 2. the first call opens the libraries, and the binding works ----------
(def gtk-libraries @(resolve 'gtkiccup.ffi/gtk-libraries))
(def type-from-name @(resolve 'gtkiccup.ffi/type-from-name))
(def searched (atom []))
(def system-library ffi/load-system-library)
(def gobject
  (with-redefs [ffi/load-system-library (fn [n] (swap! searched conj n) (system-library n))]
    (type-from-name "GObject")))
(println "2) g_type_from_name(\"GObject\") =" gobject
         "| libraries opened:" (realized? gtk-libraries))
(assert (pos? gobject))
(assert (realized? gtk-libraries))
(assert (= 4 (count @gtk-libraries)))
;; Linux: each by its exact name; the search lists whole library directories
(when (= "Linux" (System/getProperty "os.name"))
  (println "   opened as" (mapv :path @gtk-libraries) "| searched for:" @searched)
  (assert (= ["libgtk-4.so.1" "libgobject-2.0.so.0" "libglib-2.0.so.0" "libpango-1.0.so.0"]
             (mapv :path @gtk-libraries)))
  (assert (empty? @searched))
  ;; an ABI version that is not there falls back to the search
  (assert (re-find #"libgtk-4\.so" (:path ((resolve 'gtkiccup.ffi/load-gtk-library) "gtk-4" 999)))))

;; --- 3. an adw binding opens libadwaita on its first call ------------------
(def adw-major @(resolve 'gtkiccup.adw/get-major))
(println "3) libadwaita major version" (adw-major))
(assert (= 1 (adw-major)))

;; --- 4. the memo budget reads the environment on first use, not at load ----
(def env-budget @(resolve 'gtkiccup.hiccup/env-budget-bytes))
(assert (not (realized? env-budget)) "GTKICCUP_MEMO_BUDGET_KB was read at load")
(def budget (:budget-bytes ((resolve 'gtkiccup.hiccup/memo-stats))))
(println "4) memo budget" budget "bytes, read on first use:" (realized? env-budget))
(assert (= (if-let [kb (System/getenv "GTKICCUP_MEMO_BUDGET_KB")]
             (* 1024 (Long/parseLong kb))
             (* 16 1024 1024))
           budget))

(println "ALL OK")
(System/exit 0)
