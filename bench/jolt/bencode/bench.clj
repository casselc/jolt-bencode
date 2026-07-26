(ns jolt.bencode.bench
  (:require [jolt.bencode :as bencode]
            [jolt.bytes :as bytes]))

(def ^:private message
  {"code" "(reduce + (range 100))"
   "id" "benchmark-0001"
   "op" "eval"
   "session" "jolt-42"
   "status" ["done"]})

(def ^:private warmup-iterations 2000)
(def ^:private measured-iterations 20000)
(def ^:private frames-per-stream 64)
(def ^:private stream-iterations 1000)

(defn- append-frames [frame count]
  (let [frame-size (alength frame)
        result (byte-array (* frame-size count))]
    (dotimes [index count]
      (System/arraycopy
       frame 0 result (* index frame-size) frame-size))
    result))

(defn- consume-encode [iterations]
  (loop [remaining iterations
         checksum 0]
    (if (zero? remaining)
      checksum
      (let [encoded (bencode/encode message)]
        (recur (dec remaining) (+ checksum (alength encoded)))))))

(defn- consume-decode [wire iterations]
  (loop [remaining iterations
         checksum 0]
    (if (zero? remaining)
      checksum
      (let [result (bencode/decode-bytes wire)]
        (recur
         (dec remaining)
         (+ checksum
            (bytes/cursor-position (:cursor result))
            (count (:value result))))))))

(defn- consume-one-stream [stream checksum]
  (let [view (bytes/window stream)]
    (loop [cursor (bytes/cursor view)
           frames 0
           checksum checksum]
      (if (= frames frames-per-stream)
        checksum
        (let [result (bencode/decode cursor)]
          (if (= :ok (:status result))
            (recur
             (:cursor result)
             (inc frames)
             (+ checksum (count (:value result))))
            (throw
             (ex-info
              "benchmark stream did not decode"
              {:result result :frames frames}))))))))

(defn- consume-stream [stream iterations]
  (loop [remaining iterations
         checksum 0]
    (if (zero? remaining)
      checksum
      (recur
       (dec remaining)
       (consume-one-stream stream checksum)))))

(defn- measure [label operations f]
  (let [start (System/nanoTime)
        checksum (f)
        elapsed (- (System/nanoTime) start)]
    {:label label
     :operations operations
     :elapsed-nanos elapsed
     :nanos-per-operation (quot elapsed operations)
     :operations-per-second
     (if (zero? elapsed)
       0
       (quot (* operations 1000000000) elapsed))
     :checksum checksum}))

(defn -main [& [runtime]]
  (let [wire (bencode/encode message)
        stream (append-frames wire frames-per-stream)]
    (consume-encode warmup-iterations)
    (consume-decode wire warmup-iterations)
    (consume-stream stream 100)
    (println
     (pr-str
      {:runtime (keyword (or runtime "unknown"))
       :wire-bytes (alength wire)
       :results
       [(measure
         :encode
         measured-iterations
         #(consume-encode measured-iterations))
        (measure
         :decode-fresh-window
         measured-iterations
         #(consume-decode wire measured-iterations))
        (measure
         :decode-concatenated-cursor
         (* stream-iterations frames-per-stream)
         #(consume-stream stream stream-iterations))]}))
    (flush)
    (shutdown-agents)))
