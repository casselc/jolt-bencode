(ns jolt.bencode.hegel-runner
  (:require [hegel.core :as h]
            [hegel.generator :as g]
            [jolt.bencode :as bencode]
            [jolt.bytes :as bytes]))

(defn- fail! [origin message data]
  (throw (ex-info message (assoc data :hegel/origin origin))))

(defn- require-passed! [label result]
  (when-not (and (:passed? result) (not (:flaky? result)))
    (throw
     (ex-info "jolt.bencode Hegel property failed"
              {:label label :result result})))
  result)

(defn- octets [value]
  (mapv #(bit-and (long %) 0xff) (seq value)))

(defn- byte-array-of [values]
  (byte-array (mapv unchecked-byte values)))

(defn- append-bytes [left right]
  (let [result (byte-array (+ (alength left) (alength right)))]
    (System/arraycopy left 0 result 0 (alength left))
    (System/arraycopy right 0 result (alength left) (alength right))
    result))

(defn- atom-generator []
  (g/one-of
   [(g/integer -1000000 1000000)
    (g/sampled-from
     [Long/MIN_VALUE Long/MAX_VALUE
      "" "a" "hello" "naïve" "☃" "é" "session-123"])]))

(def ^:private message-keys
  ["id" "op" "session" "status" "value" "out" "err" "ns" "é"])

(defn- value-generator [depth]
  (let [atom (atom-generator)]
    (if (zero? depth)
      atom
      (let [child (value-generator (dec depth))]
        (g/one-of
         [atom
          (g/vector {:max-size 4} child)
          (g/map {:max-size 5}
                 (g/sampled-from message-keys)
                 child)])))))

(defn- message-roundtrip-property! []
  (require-passed!
   :message-roundtrip
   (h/run-test!
    {:test-cases 500
     :seed 20260725
     :name "jolt.bencode/nrepl-message-roundtrip/v1"
     :database ""
     :verbosity :quiet
     :report-multiple-failures? true}
    (fn [_]
      (g/let [value (value-generator 2)]
        (let [wire (bencode/encode value)
              result (bencode/decode-bytes wire)]
          (when-not (= :ok (:status result))
            (fail! "jolt.bencode/roundtrip:status"
                   "canonical output was not accepted"
                   {:value value :result result}))
          (when-not (= value (:value result))
            (fail! "jolt.bencode/roundtrip:value"
                   "decoded value differs from the generated message"
                   {:expected value :actual (:value result)}))
          (when-not (= (alength wire)
                       (bytes/cursor-position (:cursor result)))
            (fail! "jolt.bencode/roundtrip:boundary"
                   "decoder did not stop at the exact frame boundary"
                   {:value value
                    :expected (alength wire)
                    :actual
                    (bytes/cursor-position (:cursor result))}))))))))

(defn- chunking-property! []
  (require-passed!
   :chunking
   (h/run-test!
    {:test-cases 500
     :seed 20260726
     :name "jolt.bencode/every-proper-chunk-prefix-needs-more/v1"
     :database ""
     :verbosity :quiet}
    (fn [_]
      (g/let [value (value-generator 2)
              chunks (g/chunkings (octets (bencode/encode value)))]
        (loop [remaining chunks
               accumulated []]
          (let [next-octets (into accumulated (first remaining))
                final? (empty? (next remaining))
                cursor
                (bytes/cursor
                 (bytes/window (byte-array-of next-octets)))
                result (bencode/decode cursor)]
            (if final?
              (do
                (when-not (= :ok (:status result))
                  (fail! "jolt.bencode/chunking:final-status"
                         "complete final chunk did not decode"
                         {:value value
                          :chunks chunks
                          :result result}))
                (when-not (= value (:value result))
                  (fail! "jolt.bencode/chunking:final-value"
                         "chunked decode changed the value"
                         {:expected value :actual (:value result)})))
              (do
                (when-not (= :need-more (:status result))
                  (fail! "jolt.bencode/chunking:prefix-status"
                         "proper canonical prefix was not incomplete"
                         {:value value
                          :chunks chunks
                          :prefix next-octets
                          :result result}))
                (when-not (identical? cursor (:cursor result))
                  (fail! "jolt.bencode/chunking:prefix-atomicity"
                         "incomplete prefix consumed input"
                         {:value value
                          :chunks chunks
                          :prefix next-octets}))
                (recur (next remaining) next-octets))))))))))

(defn- concatenation-property! []
  (require-passed!
   :concatenation
   (h/run-test!
    {:test-cases 500
     :seed 20260727
     :name "jolt.bencode/concatenated-frame-boundary/v1"
     :database ""
     :verbosity :quiet}
    (fn [_]
      (g/let [left (value-generator 2)
              right (value-generator 2)]
        (let [left-wire (bencode/encode left)
              right-wire (bencode/encode right)
              combined (append-bytes left-wire right-wire)
              first-result (bencode/decode-bytes combined)
              second-result (bencode/decode (:cursor first-result))]
          (when-not
           (= [left (alength left-wire)]
              [(:value first-result)
               (bytes/cursor-position (:cursor first-result))])
            (fail! "jolt.bencode/concatenation:first"
                   "first frame crossed or stopped short of its boundary"
                   {:left left
                    :right right
                    :result first-result}))
          (when-not
           (= [right (alength combined)]
              [(:value second-result)
               (bytes/cursor-position (:cursor second-result))])
            (fail! "jolt.bencode/concatenation:second"
                   "second frame crossed or stopped short of its boundary"
                   {:left left
                    :right right
                    :result second-result}))))))))

(defn- failure-atomicity-shrink-control! []
  (let [result
        (h/run-test!
         {:test-cases 100
          :seed 20260728
          :name "jolt.bencode/buggy-incomplete-input-consumes/v1"
          :database ""
         :verbosity :quiet}
         (fn [_]
           (g/let [length (g/integer 0 16)
                   cut (g/integer
                        1
                        (+ (count (str length)) length))]
             (let [wire
                   (bencode/encode
                    (apply str (repeat length "a")))
                   prefix (byte-array (take cut wire))
                   cursor (bytes/cursor (bytes/window prefix))
                   result (bencode/decode cursor)
                   case {:length length :cut cut}
                   buggy-position cut
                   actual-position
                   (bytes/cursor-position (:cursor result))]
               (when-not (= :need-more (:status result))
                 (fail! "jolt.bencode/control:precondition"
                        "control did not select a proper prefix"
                        {:case case :result result}))
               (when-not (= buggy-position actual-position)
                 (fail! "jolt.bencode/control:buggy-consumption"
                        "deliberately buggy decoder would consume a prefix"
                        {:case case
                         :buggy-position buggy-position
                         :actual-position actual-position}))))))]
    (when (:passed? result)
      (throw
       (ex-info "failure-atomicity buggy control unexpectedly passed" {})))
    (when (:flaky? result)
      (throw
       (ex-info "failure-atomicity buggy control was flaky"
                {:result result})))
    (let [failure (first (:failures result))
          minimized-case (-> failure :exception ex-data :case)]
      (when-not
       (and (:reproduced? failure)
            (= {:length 0 :cut 1} minimized-case))
        (throw
         (ex-info "failure-atomicity control found a different minimum"
                  {:actual minimized-case :failure failure}))))
    result))

(defn -main [& _]
  (try
    (let [roundtrip (message-roundtrip-property!)
          chunking (chunking-property!)
          concatenation (concatenation-property!)
          control (failure-atomicity-shrink-control!)]
      (println
       (pr-str
        {:status :verified
         :runtime :jolt-hegel
         :roundtrip-cases (:valid-test-cases roundtrip)
         :chunking-cases (:valid-test-cases chunking)
         :concatenation-cases (:valid-test-cases concatenation)
         :failure-atomicity-shrink-minimum
         (-> control :failures first :exception ex-data :case)
         :failure-atomicity-control-flaky? (:flaky? control)}))
      (flush)
      (System/exit 0))
    (catch Throwable error
      (println
       (pr-str
        {:status :failed
         :message (ex-message error)
         :data (ex-data error)}))
      (flush)
      (System/exit 1))))
