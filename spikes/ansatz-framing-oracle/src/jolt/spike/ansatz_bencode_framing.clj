(ns jolt.spike.ansatz-bencode-framing
  "Strict Ansatz proof/oracle for bencode byte-string framing geometry."
  (:require [ansatz.core :as a]
            [ansatz.export.parser :as parser]
            [ansatz.export.replay :as replay]
            [ansatz.kernel.env :as env]
            [ansatz.kernel.expr :as expr]
            [ansatz.kernel.name :as kname]
            [ansatz.tactic.instance :as instance]
            [clojure.java.io :as io]
            [clojure.string :as str])
  (:import [ansatz.kernel ConstantInfo ConstantInfo$RecursorRule Expr
            TypeChecker]
           [java.io ByteArrayOutputStream]
           [java.nio.file Files]
           [java.security MessageDigest]
           [java.util ArrayDeque IdentityHashMap]
           [java.util.zip GZIPInputStream]))

(def ^:private ansatz-version "0.2.75")
(def ^:private clojure-version-pin "1.12.2")
(def ^:private ansatz-source-commit
  "d58b619b18f66c5cc05f684043e3d8978c568d81")
(def ^:private ansatz-jar-sha256
  "c07f00e04e842d8c34d042e8c272020ffea55ae9cf2bf806717290c071e400db")
(def ^:private init-resource "ansatz/init-medium.ndjson.gz")
(def ^:private init-resource-sha256
  "510395fdd65ece3e7aa3f62549071da6a3ea0136c6fcd279697172797914c60f")
(def ^:private replay-fuel 20000000)
(def ^:private proof-fuel 80000000)
(def ^:private large-stack-bytes (* 64 1024 1024))
(def ^:private payload-max 16)
(def ^:private available-max 32)
(def ^:private start-max 16)

(def ^:private definition-names
  ["jolt-bencode-header-size"
   "jolt-bencode-frame-size"
   "jolt-bencode-commit"])

(def ^:private theorem-names
  ["jolt-bencode-frame-associates"
   "jolt-bencode-success-commit"
   "jolt-bencode-failure-commit"
   "jolt-bencode-success-contained"])

(def ^:private closure-roots
  (vec (concat definition-names theorem-names)))

(def ^:private closure-file
  (io/file "resources" "framing-proof-closure-v1.edn"))
(def ^:private provenance-file (io/file "provenance.edn"))
(def ^:private source-file
  (io/file "src" "jolt" "spike" "ansatz_bencode_framing.clj"))

(defn- fail!
  ([message] (fail! message {}))
  ([message data]
   (throw
    (ex-info message
             (assoc data :jolt.bencode.ansatz/error :verification-failed)))))

(defn- require= [expected actual label]
  (when-not (= expected actual)
    (fail! (str label " mismatch")
           {:label label :expected expected :actual actual}))
  actual)

(defn- bytes->hex [values]
  (apply str
         (map #(format "%02x" (bit-and (int %) 0xff)) values)))

(defn- sha256-bytes [values]
  (bytes->hex
   (.digest (MessageDigest/getInstance "SHA-256") values)))

(defn- sha256-text [value]
  (sha256-bytes (.getBytes ^String value "UTF-8")))

(defn- read-all-bytes [input]
  (with-open [in (io/input-stream input)
              out (ByteArrayOutputStream.)]
    (.transferTo in out)
    (.toByteArray out)))

(defn- resource-bytes [path]
  (if-let [resource (io/resource path)]
    (read-all-bytes resource)
    (fail! "required classpath resource is absent" {:resource path})))

(defn- verify-ansatz-artifact! []
  (let [source
        (some-> ansatz.kernel.Env
                .getProtectionDomain
                .getCodeSource
                .getLocation)
        file (when source (io/file (.toURI source)))]
    (when-not (and file (.isFile file))
      (fail! "Ansatz must load from the pinned Maven JAR"
             {:source (some-> file .getPath)}))
    (require=
     ansatz-jar-sha256
     (sha256-bytes (Files/readAllBytes (.toPath file)))
     "Ansatz JAR SHA-256")
    {:coordinate 'org.replikativ/ansatz
     :version ansatz-version
     :source-commit ansatz-source-commit
     :jar-sha256 ansatz-jar-sha256}))

(defn- run-with-large-stack [f]
  (let [result (promise)
        thread
        (Thread.
         nil
         (fn []
           (deliver
            result
            (try
              {:value (f)}
              (catch Throwable error
                {:error error}))))
         "jolt-bencode-ansatz-strict-replay"
         (long large-stack-bytes))]
    (.start thread)
    (.join thread)
    (let [{:keys [value error]} @result]
      (if error (throw error) value))))

(defn- replay-error! [result]
  (when (= :error (:status result))
    (fail! "Ansatz declaration verification failed" {:result result})))

(defn- strict-replay [declarations]
  (run-with-large-stack
   (fn []
     (loop [remaining (seq declarations)
            current-env (env/empty-env)
            ok 0
            tag-counts (sorted-map)
            quot-validated 0]
       (if-let [^ConstantInfo declaration (first remaining)]
         (cond
           (.isInduct declaration)
           (let [{:keys [members rest]}
                 (replay/collect-inductive-bundle remaining)
                 [next-env results]
                 (replay/replay-inductive-bundle current-env members)]
             (doseq [result results]
               (replay-error! result))
             (recur
              rest
              next-env
              (+ ok (count results))
              (reduce
               (fn [counts result]
                 (update counts (:tag result) (fnil inc 0)))
               tag-counts
               results)
              quot-validated))

           (or (.isCtor declaration) (.isRecursor declaration))
           (fail! "inductive member appeared outside its bundle"
                  {:name (.toString (.name declaration))
                   :tag (env/ci-tag declaration)})

           :else
           (let [tag (env/ci-tag declaration)
                 next-env
                 (try
                   (env/check-constant
                    current-env declaration replay-fuel)
                   (catch Throwable error
                     (fail! "Ansatz declaration verification failed"
                            {:name (.toString (.name declaration))
                             :tag tag
                             :cause (ex-message error)})))]
             (recur
              (next remaining)
              next-env
              (inc ok)
              (update tag-counts tag (fnil inc 0))
              (if (.isQuot declaration)
                (inc quot-validated)
                quot-validated))))

         {:env current-env
          :stats
          {:ok ok
           :errors 0
           :total ok
           :declaration-tags tag-counts
           :quot-validated quot-validated
           :quot-validation :type-checker/check-constant}})))))

(defn- load-strict-init! []
  (let [compressed (resource-bytes init-resource)
        resource-sha (sha256-bytes compressed)]
    (require= init-resource-sha256 resource-sha
              "bundled Init resource SHA-256")
    (let [ndjson
          (with-open
              [input
               (GZIPInputStream.
                (java.io.ByteArrayInputStream. compressed))]
            (slurp input :encoding "UTF-8"))
          declarations
          (:decls (parser/parse-ndjson-string ndjson))
          {:keys [env stats]} (strict-replay declarations)
          index (instance/build-instance-index env)]
      (reset! a/ansatz-env env)
      (reset! a/ansatz-instance-index index)
      {:stats stats
       :resource init-resource
       :resource-sha256 resource-sha
       :instance-count (count index)})))

(defn- seam-state []
  {:optimize-hook (if (nil? @a/optimize-hook) nil :installed)
   :codegen-registry (vec (sort (keys @a/codegen-registry)))
   :env-codegen-extensions
   (sorted-map
    :csimp (count (env/get-extension (a/env) :csimp {}))
    :extern (count (env/get-extension (a/env) :extern #{}))
    :implemented-by
    (count (env/get-extension (a/env) :implemented-by {})))})

(defn- assert-seams-closed! []
  (let [state (seam-state)]
    (when-not
     (= {:optimize-hook nil
         :codegen-registry []
         :env-codegen-extensions
         {:csimp 0 :extern 0 :implemented-by 0}}
        state)
      (fail! "Ansatz optional runtime seams are open" {:state state}))
    state))

(defn- install-proof! []
  (binding [a/*verbose* false]
    (a/defn jolt-bencode-header-size
      [digit-count :- Nat]
      Nat
      (Nat.add digit-count 1))

    (a/defn jolt-bencode-frame-size
      [digit-count :- Nat, payload-length :- Nat]
      Nat
      (Nat.add
       (jolt-bencode-header-size digit-count)
       payload-length))

    (a/defn jolt-bencode-commit
      [complete :- Bool,
       start :- Nat,
       digit-count :- Nat,
       payload-length :- Nat]
      Nat
      (if complete
        (Nat.add
         start
         (jolt-bencode-frame-size digit-count payload-length))
        start))

    (a/theorem jolt-bencode-frame-associates
      [digit-count :- Nat, payload-length :- Nat]
      (= Nat
         (jolt-bencode-frame-size digit-count payload-length)
         (Nat.add digit-count (Nat.add 1 payload-length)))
      (change
       (= Nat
          (Nat.add (Nat.add digit-count 1) payload-length)
          (Nat.add digit-count (Nat.add 1 payload-length))))
      (exact (Nat.add_assoc digit-count 1 payload-length)))

    (a/theorem jolt-bencode-success-commit
      [start :- Nat, digit-count :- Nat, payload-length :- Nat]
      (= Nat
         (jolt-bencode-commit
          true start digit-count payload-length)
         (Nat.add
          start
          (jolt-bencode-frame-size digit-count payload-length)))
      (rfl))

    (a/theorem jolt-bencode-failure-commit
      [start :- Nat, digit-count :- Nat, payload-length :- Nat]
      (= Nat
         (jolt-bencode-commit
          false start digit-count payload-length)
         start)
      (rfl))

    (a/theorem jolt-bencode-success-contained
      [start :- Nat,
       digit-count :- Nat,
       payload-length :- Nat,
       tail :- Nat,
       limit :- Nat,
       within-limit
       :- (= Nat
             (Nat.add
              (Nat.add
               start
               (jolt-bencode-frame-size
                digit-count payload-length))
              tail)
             limit)]
      (= Nat
         (Nat.add
          (jolt-bencode-commit
           true start digit-count payload-length)
          tail)
         limit)
      (change
       (= Nat
          (Nat.add
           (Nat.add
            start
            (jolt-bencode-frame-size digit-count payload-length))
           tail)
          limit))
      (exact within-limit)))
  closure-roots)

(defn- push-expression! [^ArrayDeque pending value]
  (when (instance? Expr value)
    (.push pending value)))

(defn- expression-constants [root]
  (let [pending (ArrayDeque.)
        seen (IdentityHashMap.)
        constants (volatile! #{})]
    (push-expression! pending root)
    (while (not (.isEmpty pending))
      (let [^Expr current (.pop pending)]
        (when-not (.containsKey seen current)
          (.put seen current Boolean/TRUE)
          (case (expr/tag current)
            :const
            (vswap! constants conj
                    (.toString (expr/const-name current)))

            :app
            (do
              (push-expression! pending (expr/app-fn current))
              (push-expression! pending (expr/app-arg current)))

            :lam
            (do
              (push-expression! pending (expr/lam-type current))
              (push-expression! pending (expr/lam-body current)))

            :forall
            (do
              (push-expression! pending (expr/forall-type current))
              (push-expression! pending (expr/forall-body current)))

            :let
            (do
              (push-expression! pending (expr/let-type current))
              (push-expression! pending (expr/let-value current))
              (push-expression! pending (expr/let-body current)))

            :mdata
            (push-expression! pending (expr/mdata-expr current))

            :proj
            (do
              (vswap! constants conj
                      (.toString (expr/proj-type-name current)))
              (push-expression! pending (expr/proj-struct current)))

            nil))))
    @constants))

(defn- names-from-array [values]
  (if values
    (into #{} (map #(.toString ^Object %)) values)
    #{}))

(defn- declaration-dependencies [^ConstantInfo declaration]
  (let [from-expressions
        (reduce
         into
         #{}
         (keep
          #(when % (expression-constants %))
          [(.type declaration) (.value declaration)]))
        from-all (names-from-array (.all declaration))
        from-inductive
        (if (.isInduct declaration)
          (names-from-array (.ctors declaration))
          #{})
        from-ctor
        (if (and (.isCtor declaration) (.inductName declaration))
          #{(.toString (.inductName declaration))}
          #{})
        from-rules
        (if (.isRecursor declaration)
          (reduce
           (fn [names ^ConstantInfo$RecursorRule rule]
             (into
              (conj names (.toString (.ctor rule)))
              (expression-constants (.rhs rule))))
           #{}
           (or (seq (.rules declaration)) []))
          #{})]
    (into
     #{}
     (concat
      from-expressions from-all from-inductive from-ctor from-rules))))

(defn- safety-label [^ConstantInfo declaration]
  (cond
    (.isDef declaration)
    (case (int (.safety declaration))
      0 :safe
      1 :unsafe
      2 :partial
      :unknown)

    (or
     (.isInduct declaration)
     (.isCtor declaration)
     (.isRecursor declaration)
     (.isOpaq declaration)
     (.isAxiom declaration))
    (if (.isUnsafe declaration) :unsafe :safe)

    :else :safe))

(defn- declaration-violations
  [name-string ^ConstantInfo declaration]
  (let [tag (env/ci-tag declaration)
        safety (safety-label declaration)]
    (cond-> []
      (= :axiom tag)
      (conj {:name name-string :tag tag :reason :axiom-or-foreign})

      (= :opaque tag)
      (conj {:name name-string :tag tag :reason :opaque})

      (= :quot tag)
      (conj {:name name-string :tag tag :reason :quot})

      (= :partial safety)
      (conj {:name name-string :tag tag :reason :partial})

      (= :unsafe safety)
      (conj {:name name-string :tag tag :reason :unsafe})

      (and (#{:def :thm} tag) (nil? (.value declaration)))
      (conj {:name name-string :tag tag :reason :missing-body}))))

(defn- proof-closure [current-env roots]
  (loop [pending (vec roots)
         seen #{}
         entries []
         violations []]
    (if-let [name-string (peek pending)]
      (if (contains? seen name-string)
        (recur (pop pending) seen entries violations)
        (if-let [^ConstantInfo declaration
                 (env/lookup
                  current-env
                  (kname/from-string name-string))]
          (let [dependencies
                (sort
                 (remove
                  #(contains? seen %)
                  (declaration-dependencies declaration)))]
            (recur
             (into (pop pending) dependencies)
             (conj seen name-string)
             (conj
              entries
              (sorted-map
               :name name-string
               :safety (safety-label declaration)
               :tag (env/ci-tag declaration)))
             (into
              violations
              (declaration-violations
               name-string declaration))))
          (recur
           (pop pending)
           (conj seen name-string)
           entries
           (conj
            violations
            {:name name-string :reason :unresolved-constant}))))
      {:roots (vec roots)
       :constants (vec (sort-by :name entries))
       :violations
       (vec (sort-by (juxt :name :reason) violations))})))

(defn- kernel-call [reducer name-string arguments]
  (.whnf
   reducer
   (reduce
    expr/app
    (expr/const' (kname/from-string name-string) [])
    arguments)))

(defn- kernel-nat-call [reducer name-string arguments]
  (let [result
        (kernel-call
         reducer name-string (map expr/lit-nat arguments))]
    (when-not (expr/lit-nat? result)
      (fail! "kernel call did not reduce to Nat"
             {:function name-string
              :arguments arguments
              :result (expr/->string result)}))
    (long (expr/lit-nat-val result))))

(defn- kernel-commit-call
  [reducer complete? start digit-count payload-length]
  (let [complete-expression
        (expr/const'
         (kname/from-string
          (if complete? "Bool.true" "Bool.false"))
         [])
        result
        (kernel-call
         reducer
         "jolt-bencode-commit"
         [complete-expression
          (expr/lit-nat start)
          (expr/lit-nat digit-count)
          (expr/lit-nat payload-length)])]
    (when-not (expr/lit-nat? result)
      (fail! "kernel commit did not reduce to Nat"
             {:complete? complete?
              :start start
              :digit-count digit-count
              :payload-length payload-length
              :result (expr/->string result)}))
    (long (expr/lit-nat-val result))))

(defn- bounded-rows []
  (vec
   (for [payload-length (range (inc payload-max))
         start (range (inc start-max))
         available (range (inc available-max))]
     (let [digit-count (if (< payload-length 10) 1 2)
           required (+ digit-count 1 payload-length)
           complete? (>= available required)
           commit (if complete? (+ start required) start)]
       [payload-length digit-count start available
        required complete? commit]))))

(defn- validate-differential! []
  (let [current (the-ns 'jolt.spike.ansatz-bencode-framing)
        header-fn @(ns-resolve current 'jolt-bencode-header-size)
        frame-fn @(ns-resolve current 'jolt-bencode-frame-size)
        commit-fn @(ns-resolve current 'jolt-bencode-commit)
        checker (doto (TypeChecker. (a/env))
                  (.setFuel (long proof-fuel)))
        reducer (.getReducer checker)
        rows (bounded-rows)]
    (doseq [[payload-length digit-count start _ required
             complete? commit] rows]
      (require= (inc digit-count)
                (header-fn digit-count)
                "compiled header size")
      (require= required
                (frame-fn digit-count payload-length)
                "compiled frame size")
      (require= commit
                (commit-fn
                 complete? start digit-count payload-length)
                "compiled commit")
      (require= (inc digit-count)
                (kernel-nat-call
                 reducer
                 "jolt-bencode-header-size"
                 [digit-count])
                "kernel header size")
      (require= required
                (kernel-nat-call
                 reducer
                 "jolt-bencode-frame-size"
                 [digit-count payload-length])
                "kernel frame size")
      (require= commit
                (kernel-commit-call
                 reducer complete? start digit-count payload-length)
                "kernel commit"))
    {:rows (count rows)
     :payload-max payload-max
     :available-max available-max
     :start-max start-max
     :plain-vs-compiled true
     :plain-vs-kernel true
     :compiled-vs-kernel true}))

(defn- corrected-violation
  [[_ _ start available required complete? commit :as row]]
  (when
      (or
       (not= complete? (>= available required))
       (and (not complete?) (not= commit start))
       (and complete? (not= commit (+ start required))))
    row))

(defn- failure-consumes-witness [rows]
  (some
   (fn [[_ _ start available _ complete? :as row]]
     (when
         (and (not complete?)
              (not= start (+ start available)))
       row))
   rows))

(defn- header-omission-witness [rows]
  (some
   (fn [[_ _ _ available required complete? :as row]]
     (let [buggy-required (dec required)
           buggy-complete? (>= available buggy-required)]
       (when (not= complete? buggy-complete?) row)))
   rows))

(defn- assert-controls! []
  (let [rows (bounded-rows)
        corrected (some corrected-violation rows)
        failure (failure-consumes-witness rows)
        header (header-omission-witness rows)
        complete
        (some
         #(when (and (nth % 5)
                     (= (nth % 3) (nth % 4)))
            %)
         rows)
        incomplete
        (some
         #(when (and (not (nth % 5))
                     (pos? (nth % 3)))
            %)
         rows)]
    (when corrected
      (fail! "corrected bounded transition has a witness"
             {:witness corrected}))
    (when-not (and failure header complete incomplete)
      (fail! "bounded controls are vacuous"
             {:failure failure
              :header header
              :complete complete
              :incomplete incomplete}))
    (sorted-map
     :corrected-violation
     (sorted-map :result :unsat :domain-count (count rows))
     :buggy-failure-consumes
     (sorted-map :result :sat :witness failure)
     :buggy-header-omission
     (sorted-map :result :sat :witness header)
     :nonvacuity
     (sorted-map
      :exact-tail-complete complete
      :nonempty-incomplete incomplete))))

(defn- render-edn [value]
  (str (pr-str value) "\n"))

(defn- build-artifacts []
  (require= clojure-version-pin (clojure-version)
            "Clojure runtime version")
  (let [artifact (verify-ansatz-artifact!)
        init (load-strict-init!)
        initial-seams (assert-seams-closed!)
        _ (binding
              [*ns*
               (the-ns 'jolt.spike.ansatz-bencode-framing)]
            (install-proof!))
        final-seams (assert-seams-closed!)
        _ (require= initial-seams final-seams
                    "closed Ansatz runtime seams")
        closure (proof-closure (a/env) closure-roots)
        _ (when (seq (:violations closure))
            (fail! "proof closure crossed a forbidden boundary"
                   {:violations (:violations closure)}))
        differential (validate-differential!)
        controls (assert-controls!)
        closure-value
        (sorted-map
         :schema :jolt.bencode/framing-proof-closure-v1
         :roots (:roots closure)
         :count (count (:constants closure))
         :constants (:constants closure))
        closure-text (render-edn closure-value)
        provenance
        (sorted-map
         :schema :jolt.bencode/ansatz-framing-provenance-v1
         :status :verified-constructive-model-and-bounded-oracle
         :ansatz
         (merge
          artifact
          {:init-resource (:resource init)
           :init-resource-sha256 (:resource-sha256 init)
           :strict-replay (:stats init)})
         :claims
         [:bundled-environment-strictly-replayed
          :framing-definitions-kernel-checked
          :constructive-framing-theorems-kernel-checked
          :proof-closure-excludes-forbidden-declarations
          :bounded-canonical-digit-oracle-through-payload-16
          :exact-successful-commit
          :failure-consumes-nothing
          :successful-commit-contained-by-constructive-tail
          :compiled-jvm-and-kernel-agree-on-bounded-oracle]
         :proof
         {:definitions definition-names
          :theorems theorem-names
          :closure
          {:resource "resources/framing-proof-closure-v1.edn"
           :sha256 (sha256-text closure-text)
           :constant-count (count (:constants closure))}
          :runtime-seams final-seams}
         :validation differential
         :controls controls
         :source
         {:file "src/jolt/spike/ansatz_bencode_framing.clj"
          :sha256
          (sha256-bytes
           (Files/readAllBytes (.toPath source-file)))}
         :mapping
         {:digit-count :canonical-decimal-scanner-result
          :payload-length :declared-byte-string-length
          :frame-size :successful-cursor-advance
          :commit :decode-result-cursor}
         :not-claimed
         [:ansatz-elaborator-soundness
          :ansatz-codegen-soundness
          :unbounded-decimal-digit-count-correctness
          :recursive-bencode-grammar-correctness
          :jolt-bencode-runtime-implementation-correctness
          :machine-integer-overflow-safety
          :utf8-decoder-correctness
          :allocation-or-denial-of-service-safety])]
    {:closure-text closure-text
     :provenance-text (render-edn provenance)}))

(defn- write-artifacts! [{:keys [closure-text provenance-text]}]
  (.mkdirs (.getParentFile closure-file))
  (spit closure-file closure-text :encoding "UTF-8")
  (spit provenance-file provenance-text :encoding "UTF-8"))

(defn- verify-file! [file expected]
  (when-not (.isFile file)
    (fail! "generated artifact is absent" {:file (.getPath file)}))
  (require= expected (slurp file :encoding "UTF-8")
            (.getPath file)))

(defn -main [& [mode]]
  (let [artifacts (build-artifacts)]
    (case mode
      "generate"
      (write-artifacts! artifacts)

      "verify"
      (do
        (verify-file! closure-file (:closure-text artifacts))
        (verify-file! provenance-file (:provenance-text artifacts)))

      (fail! "expected generate or verify mode" {:mode mode}))
    (println
     (pr-str
      {:status :verified
       :mode (keyword mode)
       :proof-roots (count closure-roots)
       :bounded-rows
       (get-in
        (read-string (:provenance-text artifacts))
        [:validation :rows])}))
    (shutdown-agents)))
