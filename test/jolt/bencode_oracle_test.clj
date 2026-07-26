(ns jolt.bencode-oracle-test
  "A bounded, implementation-independent decision table for the nREPL profile.

  The model encoder is deliberately small and restricted to an ASCII corpus.
  It does not call jolt.bencode/encode. The runtime codec must agree with it,
  classify every proper canonical prefix as incomplete, and preserve exact
  boundaries for every ordered pair in the corpus."
  (:require [clojure.test :refer [deftest is]]
            [jolt.bencode :as bencode]
            [jolt.bytes :as bytes]))

(def ^:private atoms
  [-2 -1 0 1 2 "" "a" "b"])

(def ^:private dictionary-keys ["a" "b"])

(defn- model-encode [value]
  (cond
    (integer? value)
    (str "i" value "e")

    (string? value)
    (str (alength (.getBytes value "UTF-8")) ":" value)

    (vector? value)
    (str "l" (apply str (map model-encode value)) "e")

    (map? value)
    (str
     "d"
     (apply
      str
      (mapcat
       (fn [[key item]]
         [(model-encode key) (model-encode item)])
       (sort-by key value)))
     "e")

    :else
    (throw (ex-info "value is outside the bounded model" {:value value}))))

(defn- modeled-values []
  (let [lists
        (concat
         [[]]
         (map vector atoms)
         (for [left atoms
               right atoms]
           [left right]))
        dictionaries
        (concat
         [{}]
         (for [key dictionary-keys
               value atoms]
           {key value})
         (for [left atoms
               right atoms]
           {"a" left "b" right}))]
    (vec (distinct (concat atoms lists dictionaries)))))

(defn- wire-bytes [value]
  (.getBytes value "UTF-8"))

(defn- byte-array= [left right]
  (= (seq left) (seq right)))

(defn- append-bytes [left right]
  (let [result (byte-array (+ (alength left) (alength right)))]
    (System/arraycopy left 0 result 0 (alength left))
    (System/arraycopy right 0 result (alength left) (alength right))
    result))

(deftest bounded-model-encoding-and-prefix-decision-table
  (let [values (modeled-values)]
    (is (= 162 (count values))
        "the declared bounded domain must not drift silently")
    (doseq [value values]
      (let [expected (wire-bytes (model-encode value))
            actual (bencode/encode value)
            full (bencode/decode-bytes actual)]
        (is (byte-array= expected actual)
            (str "model encoding " (pr-str value)))
        (is (= :ok (:status full)) (str "full status " (pr-str value)))
        (is (= value (:value full)) (str "full value " (pr-str value)))
        (is (= (alength actual)
               (bytes/cursor-position (:cursor full)))
            (str "full boundary " (pr-str value)))
        (doseq [cut (range (alength actual))]
          (let [prefix (byte-array (take cut actual))
                cursor (bytes/cursor (bytes/window prefix))
                result (bencode/decode cursor)]
            (is (= :need-more (:status result))
                (str "proper prefix " (pr-str value) " at " cut))
            (is (identical? cursor (:cursor result))
                (str "prefix atomicity " (pr-str value) " at " cut))))))))

(deftest every-bounded-pair-has-an-exact-concatenation-boundary
  (let [values (modeled-values)]
    (doseq [left values
            right values]
      (let [left-wire (wire-bytes (model-encode left))
            right-wire (wire-bytes (model-encode right))
            combined (append-bytes left-wire right-wire)
            first-result (bencode/decode-bytes combined)
            second-result (bencode/decode (:cursor first-result))]
        (is (= left (:value first-result)))
        (is (= (alength left-wire)
               (bytes/cursor-position (:cursor first-result))))
        (is (= right (:value second-result)))
        (is (= (alength combined)
               (bytes/cursor-position (:cursor second-result))))))))

(deftest bounded-noncanonical-families-are-rejected
  (doseq [value (range 100)]
    (let [positive (str "i0" value "e")
          negative (str "i-0" value "e")
          positive-result
          (bencode/decode-bytes (wire-bytes positive))
          negative-result
          (bencode/decode-bytes (wire-bytes negative))]
      (is (= :noncanonical-integer (:reason positive-result)) positive)
      (is (= :noncanonical-integer (:reason negative-result))
          negative)))
  (doseq [length (range 21)]
    (let [wire (str "0" length ":" (apply str (repeat length "a")))
          result (bencode/decode-bytes (wire-bytes wire))]
      (is (= :noncanonical-string-length (:reason result)) wire))))
