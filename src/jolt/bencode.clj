(ns jolt.bencode
  "Strict incremental bencode for the nREPL value profile.

  The codec operates on jolt.bytes/Cursor values and distinguishes successful,
  incomplete, and malformed input. Byte strings are UTF-8 text in this profile;
  arbitrary binary bencode strings are deliberately outside the first slice."
  (:require [jolt.bytes :as bytes]))

(def ^:private default-limits
  {:max-depth 64
   :max-string-bytes 67108864
   :max-container-items 1048576})

(defn- fail!
  [reason message data]
  (throw
   (ex-info message
            (assoc data
                   :jolt.bencode/error reason
                   :jolt.bencode/version 1))))

(defn- require-limit! [name value]
  (when-not (and (integer? value) (<= 0 value))
    (fail! :invalid-limit
           "jolt.bencode limits must be non-negative integers"
           {:limit name :value value})))

(defn- limits [options]
  (let [result (merge default-limits (or options {}))]
    (doseq [name (keys default-limits)]
      (require-limit! name (get result name)))
    result))

(defn- octet [window index]
  (bit-and (long (nth window index)) 0xff))

(defn- digit? [value]
  (<= 48 value 57))

(defn- byte-array->octets [value]
  (mapv #(bit-and (long %) 0xff) (seq value)))

(defn- text-octets [value]
  (byte-array->octets (.getBytes (str value) "UTF-8")))

(defn- ascii-octets [value]
  (text-octets (str value)))

(defn- signed-64-integer? [value]
  (and (integer? value)
       (<= Long/MIN_VALUE value Long/MAX_VALUE)))

(defn- octets->byte-array [values]
  (byte-array (map unchecked-byte values)))

(defn- concat-octets [& groups]
  (vec (mapcat identity groups)))

(defn- compare-octets [left right]
  (loop [index 0]
    (cond
      (and (= index (count left)) (= index (count right))) 0
      (= index (count left)) -1
      (= index (count right)) 1
      (< (nth left index) (nth right index)) -1
      (> (nth left index) (nth right index)) 1
      :else (recur (inc index)))))

(defn- key-text [value]
  (cond
    (string? value) value
    (keyword? value)
    (if-let [ns (namespace value)]
      (str ns "/" (name value))
      (name value))
    (symbol? value)
    (if-let [ns (namespace value)]
      (str ns "/" (name value))
      (name value))
    :else
    (fail! :invalid-dictionary-key
           "bencode dictionary keys must be strings, keywords, or symbols"
           {:key value})))

(defn- encode-text-octets [value]
  (let [payload (text-octets value)]
    (concat-octets (ascii-octets (count payload)) [58] payload)))

(declare encode-value-octets)

(defn- encode-map-octets [value]
  (let [entries
        (->> value
             (map (fn [[key item]]
                    (let [text (key-text key)]
                      {:key text
                       :key-octets (text-octets text)
                       :value item})))
             (sort (fn [left right]
                     (compare-octets (:key-octets left)
                                     (:key-octets right)))))]
    (loop [remaining entries
           previous nil
           result [100]]
      (if-let [entry (first remaining)]
        (let [key-bytes (:key-octets entry)]
          (when (and previous
                     (zero? (compare-octets previous key-bytes)))
            (fail! :duplicate-dictionary-key
                   "dictionary keys collide after nREPL text encoding"
                   {:key (:key entry)}))
          (recur
           (next remaining)
           key-bytes
           (concat-octets
            result
            (encode-text-octets (:key entry))
            (encode-value-octets (:value entry)))))
        (conj result 101)))))

(defn- encode-value-octets [value]
  (cond
    (integer? value)
    (if (signed-64-integer? value)
      (concat-octets [105] (ascii-octets value) [101])
      (fail! :integer-out-of-range
             "bencode integers must fit in a signed 64-bit value"
             {:value value}))

    (string? value)
    (encode-text-octets value)

    (keyword? value)
    (encode-text-octets (key-text value))

    (symbol? value)
    (encode-text-octets (key-text value))

    (map? value)
    (encode-map-octets value)

    (or (vector? value) (seq? value))
    (conj
     (reduce
      (fn [result item]
        (concat-octets result (encode-value-octets item)))
      [108]
      value)
     101)

    ;; nREPL's historical bencode profile represents nil as an empty byte
    ;; string. This is a documented normalization, not a bijective encoding.
    (nil? value)
    [48 58]

    :else
    (fail! :unsupported-value
           "value is outside the nREPL bencode profile"
           {:value value})))

(defn encode
  "Encode one value from the nREPL bencode profile as a byte array.

  Dictionary keys are sorted by their UTF-8 octets. Unsupported values and
  colliding encoded keys fail instead of being stringified silently."
  [value]
  (octets->byte-array (encode-value-octets value)))

(defn- ok
  ([value next] {:kind :ok :value value :next next})
  ([value next data] (assoc data :kind :ok :value value :next next)))

(def ^:private need-more {:kind :need-more})

(defn- invalid
  ([reason offset]
   {:kind :invalid :reason reason :offset offset})
  ([reason offset data]
   (assoc data :kind :invalid :reason reason :offset offset)))

(defn- window-octets [window start end]
  (mapv #(octet window %) (range start end)))

(defn- decode-utf8 [window start end]
  (let [raw (octets->byte-array (window-octets window start end))
        text (String. raw "UTF-8")
        roundtrip (.getBytes text "UTF-8")]
    (when (= (seq raw) (seq roundtrip))
      text)))

(defn- parse-signed-64
  [window digit-start digit-end negative?]
  (let [limit (if negative? Long/MIN_VALUE (- Long/MAX_VALUE))
        multiply-limit (quot limit 10)]
    (loop [index digit-start
           result 0]
      (if (= index digit-end)
        (if negative? result (- result))
        (let [digit (- (octet window index) 48)]
          (if (< result multiply-limit)
            nil
            (let [multiplied (* result 10)]
              (if (< multiplied (+ limit digit))
                nil
                (recur (inc index) (- multiplied digit))))))))))

(defn- parse-string [window position end {:keys [max-string-bytes]}]
  (let [first-digit (octet window position)]
    (loop [index position
           length 0
           digits 0]
      (if (= index end)
        need-more
        (let [value (octet window index)]
          (cond
            (= value 58)
            (cond
              (zero? digits)
              (invalid :empty-string-length position)

              (and (> digits 1) (= first-digit 48))
              (invalid :noncanonical-string-length position)

              (> length max-string-bytes)
              (invalid :string-limit-exceeded
                       position
                       {:length length :limit max-string-bytes})

              :else
              (let [start (inc index)
                    available (- end start)]
                (if (> length available)
                  need-more
                  (let [next (+ start length)
                        text (decode-utf8 window start next)]
                    (if (nil? text)
                      (invalid :invalid-utf8 start)
                      (ok text next
                          {:raw-key (window-octets window start next)}))))))

            (not (digit? value))
            (invalid :invalid-string-length index)

            (and (> digits 0) (= first-digit 48))
            (invalid :noncanonical-string-length index)

            (> length (quot (- Long/MAX_VALUE (- value 48)) 10))
            (invalid :string-length-overflow index)

            :else
            (recur (inc index)
                   (+ (* length 10) (- value 48))
                   (inc digits))))))))

(defn- parse-integer [window position end]
  (let [payload-start (inc position)]
    (if (= payload-start end)
      need-more
      (let [negative? (= 45 (octet window payload-start))
            digit-start (if negative? (inc payload-start) payload-start)]
        (if (= digit-start end)
          need-more
          (loop [index digit-start
                 digits 0
                 first-digit nil]
            (if (= index end)
              need-more
              (let [value (octet window index)]
                (cond
                  (= value 101)
                  (cond
                    (zero? digits)
                    (invalid :empty-integer payload-start)

                    (and (> digits 1) (= first-digit 48))
                    (invalid :noncanonical-integer digit-start)

                    (and negative? (= first-digit 48))
                    (invalid :negative-zero payload-start)

                    :else
                    (let [parsed
                          (parse-signed-64
                           window digit-start index negative?)]
                      (if (nil? parsed)
                        (invalid :integer-overflow payload-start)
                        (ok parsed (inc index)))))

                  (not (digit? value))
                  (invalid :invalid-integer index)

                  :else
                  (recur (inc index)
                         (inc digits)
                         (or first-digit value)))))))))))

(declare parse-value)

(defn- parse-list
  [window position end depth limits]
  (if (>= depth (:max-depth limits))
    (invalid :depth-limit-exceeded
             position
             {:limit (:max-depth limits)})
    (loop [index (inc position)
           items []]
      (cond
        (= index end)
        need-more

        (= 101 (octet window index))
        (ok items (inc index))

        (>= (count items) (:max-container-items limits))
        (invalid :container-limit-exceeded
                 index
                 {:limit (:max-container-items limits)})

        :else
        (let [result (parse-value window index end (inc depth) limits)]
          (if (= :ok (:kind result))
            (recur (:next result) (conj items (:value result)))
            result))))))

(defn- parse-dictionary
  [window position end depth limits]
  (if (>= depth (:max-depth limits))
    (invalid :depth-limit-exceeded
             position
             {:limit (:max-depth limits)})
    (loop [index (inc position)
           previous-key nil
           items 0
           result {}]
      (cond
        (= index end)
        need-more

        (= 101 (octet window index))
        (ok result (inc index))

        (>= items (:max-container-items limits))
        (invalid :container-limit-exceeded
                 index
                 {:limit (:max-container-items limits)})

        (not (digit? (octet window index)))
        (invalid :dictionary-key-must-be-string index)

        :else
        (let [key-result (parse-string window index end limits)]
          (if (not= :ok (:kind key-result))
            key-result
            (let [key-bytes (:raw-key key-result)
                  ordering
                  (when previous-key
                    (compare-octets previous-key key-bytes))]
              (if (and ordering (not (neg? ordering)))
                (invalid
                 (if (zero? ordering)
                   :duplicate-dictionary-key
                   :dictionary-key-order)
                 index)
                (let [value-result
                      (parse-value
                       window (:next key-result) end (inc depth) limits)]
                  (if (= :ok (:kind value-result))
                    (recur (:next value-result)
                           key-bytes
                           (inc items)
                           (assoc result
                                  (:value key-result)
                                  (:value value-result)))
                    value-result))))))))))

(defn- parse-value [window position end depth limits]
  (if (= position end)
    need-more
    (let [value (octet window position)]
      (cond
        (= value 105) (parse-integer window position end)
        (= value 108) (parse-list window position end depth limits)
        (= value 100) (parse-dictionary window position end depth limits)
        (digit? value) (parse-string window position end limits)
        :else (invalid :invalid-token position)))))

(defn decode
  "Decode one value from a jolt.bytes/Cursor.

  Success returns `{:status :ok :value v :cursor next}`. Incomplete and invalid
  input return the identical original Cursor, so callers never observe partial
  consumption. Invalid results also carry `:reason` and a Window-relative
  `:offset`.

  Options may bound `:max-depth`, `:max-string-bytes`, and
  `:max-container-items`."
  ([cursor]
   (decode cursor nil))
  ([cursor options]
   (let [window (bytes/cursor-window cursor)
         start (bytes/cursor-position cursor)
         result (parse-value window start (count window) 0 (limits options))]
     (case (:kind result)
       :ok
       {:status :ok
        :value (:value result)
        :cursor (bytes/cursor window (:next result))}

       :need-more
       {:status :need-more
        :cursor cursor}

       :invalid
       {:status :invalid
        :reason (:reason result)
        :offset (:offset result)
        :cursor cursor}))))

(defn decode-bytes
  "Convenience wrapper that decodes from the beginning of a byte array."
  ([value]
   (decode (bytes/cursor (bytes/window value))))
  ([value options]
   (decode (bytes/cursor (bytes/window value)) options)))
