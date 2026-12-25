(ns wl-pointer
  "A mouse for tests: real pointer motion and button presses, sent to a wlroots
   compositor through the zwlr_virtual_pointer_v1 protocol. Meant for the
   headless cage (scripts/headless), where no real mouse exists. The events go
   through the compositor and GTK's own input handling, so they prove what an
   emitted signal cannot: which button GTK reports, and which widget gets the
   press first.

   Never point it at your desktop's compositor: it would click there. Uses the
   small Wayland client in wl-output."
  (:require [wl-output :as wl])
  (:import (java.net UnixDomainSocketAddress StandardProtocolFamily)
           (java.nio ByteBuffer)
           (java.nio.channels SocketChannel)))

(def ^:private msg @#'wl/msg)
(def ^:private send! @#'wl/send!)
(def ^:private event! @#'wl/event!)
(def ^:private get-str @#'wl/get-str)

(def buttons
  "Linux input codes. GTK numbers them 1, 2, 3, 8 and 9."
  {:left 0x110 :middle 0x112 :right 0x111 :back 0x113 :forward 0x114})

(defn connect!
  "Adds a virtual mouse to the compositor of WAYLAND_DISPLAY. Returns what
   click! and close! take. It exists until close!."
  []
  (let [path (str (System/getenv "XDG_RUNTIME_DIR") "/" (System/getenv "WAYLAND_DISPLAY"))
        ch   (SocketChannel/open StandardProtocolFamily/UNIX)
        registry 2 done-cb 3 mgr 4 pointer 5]     ; client ids; 1 is wl_display
    (.connect ch (UnixDomainSocketAddress/of path))
    (send! ch (msg 1 1 [:u registry]))            ; wl_display.get_registry
    (send! ch (msg 1 0 [:u done-cb]))             ; wl_display.sync
    (let [globals (loop [acc {}]
                    (let [{:keys [obj op ^ByteBuffer body]} (event! ch)]
                      (cond
                        (and (= obj registry) (= op 0))
                        (let [name (.getInt body) iface (get-str body)]
                          (recur (assoc acc iface name)))
                        (= obj done-cb) acc
                        :else (recur acc))))
          gname (or (get globals "zwlr_virtual_pointer_manager_v1")
                    (throw (ex-info "the compositor has no zwlr_virtual_pointer_manager_v1"
                                    {:globals (sort (keys globals))})))]
      (send! ch (msg registry 0 [:u gname] [:s "zwlr_virtual_pointer_manager_v1"]
                     [:u 1] [:u mgr]))
      (send! ch (msg mgr 0 [:u 0] [:u pointer]))  ; create_virtual_pointer, any seat
      {:ch ch :pointer pointer})))

(defn- now [] (bit-and (System/currentTimeMillis) 0x7fffffff))

(defn move!
  "Moves the mouse to x, y on an output of width x height."
  [{:keys [ch pointer]} x y width height]
  (send! ch (msg pointer 1 [:u (now)] [:u (int x)] [:u (int y)] [:u width] [:u height]))
  (send! ch (msg pointer 4)))                     ; frame

(defn click!
  "Presses and releases `button`, a key of `buttons`, where the mouse is."
  [{:keys [ch pointer]} button]
  (doseq [state [1 0]]
    (send! ch (msg pointer 2 [:u (now)] [:u (buttons button)] [:u state]))
    (send! ch (msg pointer 4))))

(defn close! [{:keys [ch pointer]}]
  (send! ch (msg pointer 8))                      ; destroy
  (.close ^SocketChannel ch))
