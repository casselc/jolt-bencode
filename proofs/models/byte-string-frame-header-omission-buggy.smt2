(declare-const payload_length Int)
(declare-const digit_count Int)
(declare-const header_size Int)
(declare-const required_size Int)
(declare-const implementation_required_size Int)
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

; Deliberate bug: the required byte count omits the colon.
(assert (! (= implementation_required_size
              (+ digit_count payload_length))
           :named buggy_header_omits_colon))
(assert (! (= spec_complete (>= available required_size))
           :named specification_status))
(assert (! (= implementation_complete
              (>= available implementation_required_size))
           :named buggy_implementation_status))
(assert (! (= committed
              (ite implementation_complete
                   (+ start implementation_required_size)
                   start))
           :named buggy_implementation_commit))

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
