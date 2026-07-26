(ns jolt.bencode.test-runner
  (:require [clojure.test :as test]
            [jolt.bencode-oracle-test]
            [jolt.bencode-test]))

(defn -main [& [runtime]]
  (let [result (test/run-tests
                'jolt.bencode-test
                'jolt.bencode-oracle-test)
        failed (+ (:fail result) (:error result))]
    (println {:status (if (zero? failed) :verified :failed)
              :runtime (keyword (or runtime "unknown"))
              :tests (:test result)
              :assertions (:pass result)
              :failures (:fail result)
              :errors (:error result)})
    (flush)
    (System/exit (if (zero? failed) 0 1))))
