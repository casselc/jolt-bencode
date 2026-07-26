(ns jolt.bencode-test
  (:require [clojure.test :refer [are deftest is testing]]
            [jolt.bencode :as bencode]
            [jolt.bytes :as bytes]))

(defn- bytes= [left right]
  (= (seq left) (seq right)))

(defn- encoded-text [value]
  (String. (bencode/encode value) "ISO-8859-1"))

(defn- decode-text [value]
  (bencode/decode-bytes (.getBytes value "ISO-8859-1")))

(defn- roundtrip [value]
  (:value (bencode/decode-bytes (bencode/encode value))))

(deftest canonical-encoding
  (are [value wire] (= wire (encoded-text value))
    0 "i0e"
    -42 "i-42e"
    "" "0:"
    "hello" "5:hello"
    ["a" 1] "l1:ai1ee"
    {"b" 2 "a" 1} "d1:ai1e1:bi2ee")
  (is (bytes=
       (bencode/encode "é")
       (byte-array [(unchecked-byte 50)
                    (unchecked-byte 58)
                    (unchecked-byte 195)
                    (unchecked-byte 169)])))
  (is (= "" (roundtrip nil))
      "nil has the documented empty-string normalization"))

(deftest profile-roundtrip
  (are [value] (= value (roundtrip value))
    0 1 -1 42 Long/MAX_VALUE Long/MIN_VALUE
    "" "a" "naïve ☃"
    [] ["a" 1 ["nested"]]
    {} {"op" "eval" "id" "7" "status" ["done"]}))

(deftest integers-have-runtime-independent-signed-64-semantics
  (are [wire value] (= value (:value (decode-text wire)))
    "i9223372036854775807e" Long/MAX_VALUE
    "i-9223372036854775808e" Long/MIN_VALUE)
  (are [wire] (= :integer-overflow (:reason (decode-text wire)))
    "i9223372036854775808e"
    "i-9223372036854775809e")
  (let [error
        (try
          (bencode/encode 9223372036854775808)
          nil
          (catch Throwable error error))]
    (is (= :integer-out-of-range
           (:jolt.bencode/error (ex-data error))))))

(deftest incremental-result-is-transactional
  (let [wire (bencode/encode {"a" 1})
        window (bytes/window wire)
        cursor (bytes/cursor window)
        success (bencode/decode cursor)
        partial-array (byte-array (take (dec (alength wire)) wire))
        partial-cursor (bytes/cursor (bytes/window partial-array))
        partial (bencode/decode partial-cursor)]
    (is (= :ok (:status success)))
    (is (= {"a" 1} (:value success)))
    (is (= (count window) (bytes/cursor-position (:cursor success))))
    (is (= :need-more (:status partial)))
    (is (identical? partial-cursor (:cursor partial)))))

(deftest concatenated-values-stop-at-the-exact-boundary
  (let [first-wire (bencode/encode {"a" 1})
        second-wire (bencode/encode {"b" 2})
        combined (byte-array (+ (alength first-wire) (alength second-wire)))]
    (System/arraycopy first-wire 0 combined 0 (alength first-wire))
    (System/arraycopy second-wire 0 combined (alength first-wire)
                      (alength second-wire))
    (let [window (bytes/window combined)
          first-result (bencode/decode (bytes/cursor window))
          second-result (bencode/decode (:cursor first-result))]
      (is (= {"a" 1} (:value first-result)))
      (is (= (alength first-wire)
             (bytes/cursor-position (:cursor first-result))))
      (is (= {"b" 2} (:value second-result)))
      (is (= (alength combined)
             (bytes/cursor-position (:cursor second-result)))))))

(deftest malformed-input-fails-closed
  (doseq [[wire reason]
          [["i03e" :noncanonical-integer]
           ["i-0e" :negative-zero]
           ["ie" :empty-integer]
           ["iXe" :invalid-integer]
           ["01:a" :noncanonical-string-length]
           ["999999999999999999999999999999999999:"
            :string-length-overflow]
           ["d1:bi1e1:ai2ee" :dictionary-key-order]
           ["d1:ai1e1:ai2ee" :duplicate-dictionary-key]
           ["di1ei2ee" :dictionary-key-must-be-string]
           ["x" :invalid-token]]]
    (let [cursor (bytes/cursor
                  (bytes/window (.getBytes wire "ISO-8859-1")))
          result (bencode/decode cursor)]
      (is (= :invalid (:status result)) wire)
      (is (= reason (:reason result)) wire)
      (is (identical? cursor (:cursor result)) wire))))

(deftest truncation-needs-more
  (doseq [wire ["i42" "5:ab" "l1:a" "d2:op" "d2:opi1e"]]
    (let [cursor (bytes/cursor
                  (bytes/window (.getBytes wire "ISO-8859-1")))
          result (bencode/decode cursor)]
      (is (= :need-more (:status result)) wire)
      (is (identical? cursor (:cursor result)) wire))))

(deftest limits-are-explicit
  (is (= :depth-limit-exceeded
         (:reason
          (bencode/decode-bytes
           (.getBytes "lleee" "ISO-8859-1")
           {:max-depth 1}))))
  (is (= :string-limit-exceeded
         (:reason
          (bencode/decode-bytes
           (.getBytes "4:abcd" "ISO-8859-1")
           {:max-string-bytes 3}))))
  (is (= :container-limit-exceeded
         (:reason
          (bencode/decode-bytes
           (.getBytes "li1ei2ee" "ISO-8859-1")
           {:max-container-items 1}))))
  (is (= :invalid-limit
         (:jolt.bencode/error
          (ex-data
           (try
             (bencode/decode-bytes (byte-array 0) {:max-depth -1})
             nil
             (catch Throwable error error)))))))

(deftest invalid-utf8-is-rejected
  (let [wire (byte-array [(unchecked-byte 49)
                          (unchecked-byte 58)
                          (unchecked-byte 255)])
        result (bencode/decode-bytes wire)]
    (is (= :invalid (:status result)))
    (is (= :invalid-utf8 (:reason result)))))

(deftest encoded-output-is-a-byte-array
  (let [encoded (bencode/encode {"op" "describe"})]
    (is (bytes? encoded))
    (is (bytes=
         encoded
         (.getBytes "d2:op8:describee" "ISO-8859-1")))))
