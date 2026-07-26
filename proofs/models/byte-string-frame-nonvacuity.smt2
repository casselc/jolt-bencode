(declare-const full_payload_length Int)
(declare-const full_digit_count Int)
(declare-const full_required_size Int)
(declare-const full_available Int)
(declare-const full_start Int)
(declare-const full_limit Int)
(declare-const full_complete Bool)

(declare-const partial_payload_length Int)
(declare-const partial_digit_count Int)
(declare-const partial_required_size Int)
(declare-const partial_available Int)
(declare-const partial_start Int)
(declare-const partial_limit Int)
(declare-const partial_complete Bool)

(assert (!
  (and (<= 0 full_payload_length) (<= full_payload_length 16))
  :named full_payload_domain))
(assert (!
  (= full_digit_count (ite (< full_payload_length 10) 1 2))
  :named full_canonical_digits))
(assert (!
  (= full_required_size
     (+ full_digit_count 1 full_payload_length))
  :named full_frame_size))
(assert (!
  (and
   (<= 0 full_start)
   (<= (+ full_start full_available) full_limit)
   (<= full_limit 64))
  :named full_window_domain))
(assert (!
  (= full_complete (>= full_available full_required_size))
  :named full_status))
(assert (! full_complete :named require_complete_witness))
(assert (!
  (= full_available full_required_size)
  :named require_exact_tail_witness))

(assert (!
  (and
   (<= 0 partial_payload_length)
   (<= partial_payload_length 16))
  :named partial_payload_domain))
(assert (!
  (= partial_digit_count
     (ite (< partial_payload_length 10) 1 2))
  :named partial_canonical_digits))
(assert (!
  (= partial_required_size
     (+ partial_digit_count 1 partial_payload_length))
  :named partial_frame_size))
(assert (!
  (and
   (<= 0 partial_start)
   (<= (+ partial_start partial_available) partial_limit)
   (<= partial_limit 64))
  :named partial_window_domain))
(assert (!
  (= partial_complete
     (>= partial_available partial_required_size))
  :named partial_status))
(assert (! (not partial_complete)
           :named require_incomplete_witness))
(assert (! (> partial_available 0)
           :named require_nonempty_prefix))

(check-sat)
(get-model)
