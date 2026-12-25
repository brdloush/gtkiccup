;; ui/copy-text! and ui/open-uri!. The clipboard is read back by a real paste.
;; The uri goes to a fake app, registered for the web schemes in a temp
;; directory: this test never opens your browser, also on your own display.
(require '[babashka.ffi :refer [defcfn]] '[babashka.fs :as fs]
         '[gtkiccup.core :as ui] '[gtkiccup.ffi :as g]
         '[gtkiccup.refs :as refs] '[gtkiccup.widgets :as w])
(defcfn activate-action "gtk_widget_activate_action_variant" [:pointer :string :pointer] :int)
(defcfn buffer-set-text "gtk_text_buffer_set_text" [:pointer :string :int] :void)

(def tmp (fs/create-temp-dir {:prefix "gtkiccup-uri"}))
(def opened (fs/file tmp "opened"))
(let [app  (fs/file tmp "fake-browser")
      apps (fs/create-dirs (fs/path tmp "data" "applications"))]
  (spit app (str "#!/bin/sh\nprintf '%s' \"$1\" > '" opened ".part'\nmv '"
                 opened ".part' '" opened "'\n"))
  (fs/set-posix-file-permissions app "rwx------")
  (spit (fs/file apps "fake.desktop")
        (str "[Desktop Entry]\nType=Application\nName=fake\nExec=" app " %u\n"
             "MimeType=x-scheme-handler/https;x-scheme-handler/http;\n"))
  (spit (fs/file (fs/create-dirs (fs/path tmp "config")) "mimeapps.list")
        (str "[Default Applications]\nx-scheme-handler/https=fake.desktop\n"
             "x-scheme-handler/http=fake.desktop\n")))

;; Before GTK starts, which reads them once. Without a portal and a session bus
;; GTK looks the app up itself, in the directories named here; the portal is a
;; separate process with the user's own settings.
(doseq [[k v] {"XDG_DATA_HOME" (str (fs/path tmp "data"))
               "XDG_CONFIG_HOME" (str (fs/path tmp "config"))
               "GDK_DEBUG" "no-portals"
               "DBUS_SESSION_BUS_ADDRESS" "disabled:"}]
  (assert (= 1 (g/setenv k v 1))))

(def th (future (ui/run (fn [] [:text-view {:ref "text" :editable true}])
                        :title "desktop calls" :width 300 :height 200)))
(defn on [f] (ui/on-gtk-thread! f))
(defn until! [what f]
  (let [end (+ (System/currentTimeMillis) 5000)]
    (loop []
      (cond (f) true
            (> (System/currentTimeMillis) end) (throw (ex-info (str "never: " what) {}))
            :else (do (Thread/sleep 20) (recur))))))
(until! "the window" #(:tree @ui/current))

(println "1) copied text comes back through a paste")
(doseq [text ["WXYZ-1234" "Dvořák – \"Rusalka\"\nline two"]]
  (on (fn []
        (buffer-set-text (g/text-view-get-buffer (refs/resolve "text")) "" 0)
        (assert (nil? (ui/copy-text! text)))
        (activate-action (refs/resolve "text") "clipboard.paste" nil)))
  (until! (str "pasted " text) #(= text (on (fn [] (w/text-view-text (refs/resolve "text")))))))

(println "2) a web address reaches the app registered for it, unchanged")
(def uri "https://example.invalid/a?b=1&c=%20d#e")
(assert (nil? (on #(ui/open-uri! uri))))
(until! "the fake browser ran" #(fs/exists? opened))
(assert (= uri (slurp opened)) (slurp opened))

(println "3) a scheme nobody handles harms nothing")
(fs/delete opened)
(on #(ui/open-uri! "gtkiccup-nobody://x"))
(on #(ui/open-uri! uri))
(until! "the next one still opens" #(fs/exists? opened))

(ui/close!)
(deref th 3000 nil)
(fs/delete-tree tmp)
(println "ALL OK")
(System/exit 0)
