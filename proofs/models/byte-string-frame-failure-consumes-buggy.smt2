(declare-const payload_length Int)
(declare-const digit_count Int)
(declare-const header_size Int)
(declare-const required_size Int)
(declare-const available Int)
(declare-const start Int)
(declare-const limit Int)
(declare-const spec_complete Bool)
(declare-const implementation_complete Bool)
(declare-const committed Int)
(declare-const violation Bool)

(assert (! (and (<= 0 payload_length) (<= payload_length 16))
           :named payload_domain))
(assert (! (and (<= 0 available) (<= available 32))
           :named available_domain))
(assert (! (and (<= 0 start) (<= start 32))
           :named start_domain))
(assert (! (and (<= start limit) (<= limit 64))
           :named window_domain))
(assert (! (<= (+ start available) limit)
           :named available_is_window_suffix))

(assert (! (= digit_count (ite (< payload_length 10) 1 2))
           :named canonical_digit_count))
(assert (! (= header_size (+ digit_count 1))
           :named header_includes_colon))
(assert (! (= required_size (+ header_size payload_length))
           :named exact_frame_size))
(assert (! (= spec_complete (>= available required_size))
           :named specification_status))
(assert (! (= implementation_complete spec_complete)
           :named implementation_status))

; Deliberate bug: incomplete input advances over every available byte.
(assert (! (= committed
              (ite implementation_complete
                   (+ start required_size)
                   (+ start available)))
           :named buggy_failure_commit))

(assert (!
  (= violation
     (or
      (not (= implementation_complete spec_complete))
      (and (not implementation_complete)
           (not (= committed start)))
      (and implementation_complete
           (or (not (= committed (+ start required_size)))
               (> committed limit)))))
  :named violation_definition))
(assert (! violation :named violation_query))

(check-sat)
(get-model)
