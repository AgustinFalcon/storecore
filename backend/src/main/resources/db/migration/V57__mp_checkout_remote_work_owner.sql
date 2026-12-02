-- PCC-015E34A2: durable exclusive CREATE/SEARCH remote-work owner on checkout attempts.
-- Reserved by the forward-allocation amendment after V56. No loyalty settlement grant or wallet DML.

ALTER TABLE public.mp_checkout_attempts
  ADD COLUMN remote_work_kind VARCHAR(16) NULL,
  ADD COLUMN remote_work_id UUID NULL;

ALTER TABLE public.mp_checkout_attempts
  ADD CONSTRAINT ck_mp_checkout_attempts_remote_work
  CHECK (
    (remote_work_kind IS NULL AND remote_work_id IS NULL)
    OR (remote_work_kind IN ('CREATE', 'SEARCH') AND remote_work_id IS NOT NULL)
  );

COMMENT ON COLUMN public.mp_checkout_attempts.remote_work_kind IS
  'E34-A2 exclusive remote work kind CREATE|SEARCH; NULL when no live owner.';
COMMENT ON COLUMN public.mp_checkout_attempts.remote_work_id IS
  'E34-A2 opaque owner UUID claimed before remote I/O; cleared only by matching CAS.';
