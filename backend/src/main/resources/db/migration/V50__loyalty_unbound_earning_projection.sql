-- PCC-015E2: operational linkage is distinct from the published V48 scaffolds.
-- No historical outcome is backfilled or adopted, and no runtime capability is granted.
CREATE TABLE public.loyalty_earning_projections (
 order_id BIGINT PRIMARY KEY,
 policy_version VARCHAR(32) NOT NULL CHECK(policy_version='loyalty-policy-v1'),
 authority_witness_id UUID NOT NULL UNIQUE,
 originating_command_id UUID NOT NULL UNIQUE REFERENCES public.loyalty_command_receipts(command_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
 wallet_id BIGINT REFERENCES public.loyalty_wallets(id) ON DELETE RESTRICT,
 wallet_revision_before BIGINT CHECK(wallet_revision_before>=0),
 wallet_revision_after BIGINT CHECK(wallet_revision_after>=0),
 issuance_source_id UUID UNIQUE REFERENCES public.loyalty_source_applications(id) ON DELETE RESTRICT,
 ledger_id BIGINT UNIQUE REFERENCES public.loyalty_ledger(id) ON DELETE RESTRICT,
 lot_id BIGINT UNIQUE REFERENCES public.loyalty_lots(id) ON DELETE RESTRICT,
 FOREIGN KEY(order_id,policy_version) REFERENCES public.loyalty_accredited_earning_outcomes(order_id,policy_version) ON DELETE RESTRICT,
 FOREIGN KEY(authority_witness_id,order_id) REFERENCES public.loyalty_terminal_authority_witnesses(id,order_id) ON DELETE RESTRICT,
 CHECK((wallet_id IS NULL AND wallet_revision_before IS NULL AND wallet_revision_after IS NULL AND issuance_source_id IS NULL AND ledger_id IS NULL AND lot_id IS NULL)
    OR (wallet_id IS NOT NULL AND wallet_revision_before IS NOT NULL AND wallet_revision_after IS NOT NULL AND issuance_source_id IS NOT NULL AND ledger_id IS NOT NULL AND lot_id IS NOT NULL
        AND wallet_revision_after::numeric=wallet_revision_before::numeric+1))
);
CREATE TABLE public.loyalty_projection_receipts (
 command_id UUID PRIMARY KEY REFERENCES public.loyalty_command_receipts(command_id) ON DELETE RESTRICT,
 order_id BIGINT NOT NULL REFERENCES public.orders(id) ON DELETE RESTRICT,
 snapshot JSONB NOT NULL CHECK((jsonb_typeof(snapshot)='object' AND snapshot->>'snapshotType'='EARNING_PROJECTION' AND snapshot->'schemaVersion'='1'::jsonb) IS TRUE),
 recorded_at TIMESTAMPTZ NOT NULL CHECK(isfinite(recorded_at) AND date_trunc('second',recorded_at)=recorded_at),
 UNIQUE(command_id,order_id)
);
CREATE TABLE public.loyalty_projection_audit (
 command_id UUID PRIMARY KEY,
 order_id BIGINT NOT NULL,
 recorded_at TIMESTAMPTZ NOT NULL CHECK(isfinite(recorded_at) AND date_trunc('second',recorded_at)=recorded_at),
 FOREIGN KEY(command_id,order_id) REFERENCES public.loyalty_projection_receipts(command_id,order_id) ON DELETE RESTRICT
);

CREATE FUNCTION public.loyalty_validate_earning_projection() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
 -- The V48 transaction identity is an insertion-time operational boundary.
 -- Historic witnesses remain valid structural evidence but cannot acquire spendable linkage.
 IF NOT EXISTS (
  SELECT 1 FROM public.loyalty_terminal_authority_witnesses w
  JOIN public.loyalty_accredited_earning_outcomes o ON o.order_id=w.order_id AND o.authority_witness_id=w.id
  WHERE w.id=NEW.authority_witness_id AND w.order_id=NEW.order_id AND w.authority='ACCREDITED'
   AND w.creation_xid=pg_current_xact_id() AND o.policy_version=NEW.policy_version
   AND o.recovery_applied=0 AND o.new_lot_issued=o.points
   AND ((o.outcome='CREDITED' AND NEW.wallet_id IS NOT NULL)
     OR (o.outcome IN ('ZERO_ELIGIBLE_EARNING','CHECKOUT_EVIDENCE_UNAVAILABLE') AND NEW.wallet_id IS NULL))
 ) THEN RAISE EXCEPTION 'earning projection requires new zero-recovery authority and outcome' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_earning_projection_validate BEFORE INSERT ON public.loyalty_earning_projections
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_validate_earning_projection();

CREATE FUNCTION public.loyalty_check_earning_projection_closure() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
 IF NEW.wallet_id IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM public.loyalty_accredited_earning_outcomes o
  JOIN public.loyalty_terminal_authority_witnesses w ON w.id=o.authority_witness_id
  JOIN public.loyalty_wallets wallet ON wallet.id=NEW.wallet_id AND wallet.customer_id=w.customer_id
  JOIN public.loyalty_source_applications s ON s.id=NEW.issuance_source_id AND s.wallet_id=wallet.id
  JOIN public.loyalty_ledger e ON e.id=NEW.ledger_id AND e.wallet_id=wallet.id AND e.source_application_id=s.id
  JOIN public.loyalty_lots l ON l.id=NEW.lot_id AND l.wallet_id=wallet.id AND l.ledger_id=e.id
  JOIN public.loyalty_lot_partitions p ON p.lot_id=l.id AND p.wallet_id=wallet.id
  JOIN public.loyalty_allocation_events a ON a.lot_id=l.id AND a.ledger_id=e.id AND a.wallet_id=wallet.id AND a.kind='ISSUE'
  WHERE o.order_id=NEW.order_id AND o.policy_version=NEW.policy_version AND o.authority_witness_id=NEW.authority_witness_id
   AND wallet.revision=NEW.wallet_revision_after
   AND s.source_type='PAYMENT_ACCREDITATION' AND s.source_id=NEW.order_id::text AND s.policy_version=o.policy_version
   AND s.points=o.points AND s.accepted_at=o.accepted_at
   AND e.movement='EARN' AND e.direction IS NULL AND e.points=o.points AND e.recorded_at=o.recorded_at
   AND l.policy_version=o.policy_version AND l.issued=o.points AND l.accepted_at=o.accepted_at AND l.expires_at=o.expires_at
   AND p.issued=o.points AND p.free=o.points AND p.held=0 AND p.redeemed=0 AND p.expired=0 AND p.reversed=0
   AND a.points=o.points AND a.recorded_at=o.recorded_at
 ) THEN RAISE EXCEPTION 'earning projection requires complete matching V41 issuance' USING ERRCODE='23514'; END IF;
 IF NOT EXISTS (
  SELECT 1 FROM public.loyalty_projection_receipts r
  JOIN public.loyalty_projection_audit a ON a.command_id=r.command_id AND a.order_id=r.order_id AND a.recorded_at=r.recorded_at
  WHERE r.command_id=NEW.originating_command_id AND r.order_id=NEW.order_id
 ) THEN RAISE EXCEPTION 'earning projection requires order receipt and audit' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_loyalty_earning_projection_closure AFTER INSERT ON public.loyalty_earning_projections
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_check_earning_projection_closure();

CREATE FUNCTION public.loyalty_validate_projection_receipt() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
 IF NOT EXISTS (
  SELECT 1 FROM public.loyalty_command_bindings b JOIN public.loyalty_command_receipts r ON r.command_id=b.command_id
  WHERE b.command_id=NEW.command_id AND b.realm='SYSTEM' AND b.actor_id=1 AND b.operation='TERMINAL_SETTLE'
   AND b.aggregate_type='ORDER' AND b.aggregate_ref=NEW.order_id::text AND r.recorded_at=NEW.recorded_at
   AND r.after_snapshot=NEW.snapshot
 ) THEN RAISE EXCEPTION 'projection receipt requires matching order command receipt' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_projection_receipt_validate BEFORE INSERT ON public.loyalty_projection_receipts
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_validate_projection_receipt();
CREATE FUNCTION public.loyalty_check_projection_receipt_closure() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
 IF NOT EXISTS (SELECT 1 FROM public.loyalty_projection_audit a WHERE a.command_id=NEW.command_id AND a.order_id=NEW.order_id AND a.recorded_at=NEW.recorded_at)
 THEN RAISE EXCEPTION 'projection receipt requires matching order audit' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_loyalty_projection_receipt_closure AFTER INSERT ON public.loyalty_projection_receipts
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_check_projection_receipt_closure();

DO $$
DECLARE evidence TEXT;
BEGIN
 FOREACH evidence IN ARRAY ARRAY['loyalty_earning_projections','loyalty_projection_receipts','loyalty_projection_audit'] LOOP
  EXECUTE format('CREATE TRIGGER trg_loyalty_immutable BEFORE UPDATE OR DELETE ON public.%I FOR EACH ROW EXECUTE FUNCTION public.loyalty_reject_evidence_mutation()',evidence);
  EXECUTE format('CREATE TRIGGER trg_loyalty_immutable_truncate BEFORE TRUNCATE ON public.%I FOR EACH STATEMENT EXECUTE FUNCTION public.loyalty_reject_evidence_mutation()',evidence);
  EXECUTE format('ALTER TABLE public.%I OWNER TO storecore_migrator',evidence);
  EXECUTE format('REVOKE ALL ON public.%I FROM PUBLIC,storecore_runtime',evidence);
 END LOOP;
END $$;
ALTER FUNCTION public.loyalty_validate_earning_projection() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_check_earning_projection_closure() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_validate_projection_receipt() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_check_projection_receipt_closure() OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_validate_earning_projection(),public.loyalty_check_earning_projection_closure(),public.loyalty_validate_projection_receipt(),public.loyalty_check_projection_receipt_closure() FROM PUBLIC,storecore_runtime;

-- The separately implemented dormant E2 writer follows below. V49 terminal stub is untouched.
CREATE TABLE public.loyalty_projection_cases (
 order_id BIGINT PRIMARY KEY REFERENCES public.orders(id) ON DELETE RESTRICT,
 policy_version VARCHAR(32) NOT NULL CHECK(policy_version='loyalty-policy-v1'),
 first_command_id UUID NOT NULL UNIQUE,
 recorded_at TIMESTAMPTZ NOT NULL CHECK(isfinite(recorded_at) AND date_trunc('second',recorded_at)=recorded_at),
 FOREIGN KEY(first_command_id,order_id) REFERENCES public.loyalty_projection_receipts(command_id,order_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE TABLE public.loyalty_projection_case_evidence (
 command_id UUID PRIMARY KEY,
 order_id BIGINT NOT NULL REFERENCES public.loyalty_projection_cases(order_id) ON DELETE RESTRICT,
 accreditation_application_id BIGINT NOT NULL CHECK(accreditation_application_id>0),
 reason VARCHAR(32) NOT NULL CHECK(reason IN ('EXCLUDED','RECOVERY_UNSUPPORTED','AUTHORITY_UNAVAILABLE','INVALID_CHECKOUT','INVALID_EARNING')),
 recorded_at TIMESTAMPTZ NOT NULL CHECK(isfinite(recorded_at) AND date_trunc('second',recorded_at)=recorded_at),
 FOREIGN KEY(command_id,order_id) REFERENCES public.loyalty_projection_receipts(command_id,order_id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED
);
CREATE FUNCTION public.loyalty_check_projection_case_closure() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
 IF NEW.snapshot->>'reconciliation' IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM public.loyalty_projection_case_evidence e JOIN public.loyalty_projection_cases c ON c.order_id=e.order_id
  WHERE e.command_id=NEW.command_id AND e.order_id=NEW.order_id AND e.reason=NEW.snapshot->>'reconciliation' AND e.recorded_at=NEW.recorded_at
 ) THEN RAISE EXCEPTION 'reconciliation projection requires matching case evidence' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_loyalty_projection_case_closure AFTER INSERT ON public.loyalty_projection_receipts
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_check_projection_case_closure();
ALTER FUNCTION public.loyalty_check_projection_case_closure() OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_check_projection_case_closure() FROM PUBLIC,storecore_runtime;
CREATE FUNCTION public.loyalty_check_projection_case_evidence() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
 IF TG_TABLE_NAME='loyalty_projection_cases' THEN
  IF NOT EXISTS (
   SELECT 1 FROM public.loyalty_projection_receipts r JOIN public.loyalty_projection_case_evidence e ON e.command_id=r.command_id AND e.order_id=r.order_id
   WHERE r.command_id=NEW.first_command_id AND r.order_id=NEW.order_id AND r.recorded_at=NEW.recorded_at
    AND e.recorded_at=NEW.recorded_at AND e.reason=r.snapshot->>'reconciliation'
  ) THEN RAISE EXCEPTION 'projection case requires matching first receipt and evidence' USING ERRCODE='23514'; END IF;
 ELSE
  IF NOT EXISTS (
   SELECT 1 FROM public.loyalty_projection_cases c JOIN public.loyalty_projection_receipts r ON r.order_id=c.order_id
   JOIN public.loyalty_command_receipts g ON g.command_id=r.command_id JOIN public.loyalty_command_bindings b ON b.command_id=g.command_id
   WHERE r.command_id=NEW.command_id AND r.order_id=NEW.order_id AND r.recorded_at=NEW.recorded_at
    AND g.outcome='RECONCILIATION_REQUIRED' AND g.original_http_status=409 AND NEW.reason=r.snapshot->>'reconciliation'
    AND b.request_hash=public.loyalty_projection_hash(ARRAY['loyalty-earning-projection-request-v1',NEW.order_id::text,NEW.accreditation_application_id::text,c.policy_version])
  ) THEN RAISE EXCEPTION 'projection case evidence requires matching request and receipt' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_loyalty_projection_case_evidence_closure AFTER INSERT ON public.loyalty_projection_case_evidence
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_check_projection_case_evidence();
CREATE CONSTRAINT TRIGGER trg_loyalty_projection_first_case_closure AFTER INSERT ON public.loyalty_projection_cases
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_check_projection_case_evidence();
ALTER FUNCTION public.loyalty_check_projection_case_evidence() OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_check_projection_case_evidence() FROM PUBLIC,storecore_runtime;
DO $$ DECLARE evidence TEXT; BEGIN
 FOREACH evidence IN ARRAY ARRAY['loyalty_projection_cases','loyalty_projection_case_evidence'] LOOP
  EXECUTE format('CREATE TRIGGER trg_loyalty_immutable BEFORE UPDATE OR DELETE ON public.%I FOR EACH ROW EXECUTE FUNCTION public.loyalty_reject_evidence_mutation()',evidence);
  EXECUTE format('CREATE TRIGGER trg_loyalty_immutable_truncate BEFORE TRUNCATE ON public.%I FOR EACH STATEMENT EXECUTE FUNCTION public.loyalty_reject_evidence_mutation()',evidence);
  EXECUTE format('ALTER TABLE public.%I OWNER TO storecore_migrator',evidence);
  EXECUTE format('REVOKE ALL ON public.%I FROM PUBLIC,storecore_runtime',evidence);
 END LOOP;
END $$;

-- Same count-and-UTF8-length framing as LoyaltyFingerprint.canonical. PostgreSQL's
-- built-in sha256(bytea) avoids an extension or a caller-controlled hash function.
CREATE FUNCTION public.loyalty_projection_hash(fields TEXT[]) RETURNS TEXT
 LANGUAGE plpgsql IMMUTABLE SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE payload BYTEA; field TEXT; bytes BYTEA;
BEGIN
 IF fields IS NULL OR array_position(fields,NULL) IS NOT NULL THEN RAISE EXCEPTION 'invalid canonical fields' USING ERRCODE='22023'; END IF;
 payload:=int4send(cardinality(fields));
 FOREACH field IN ARRAY fields LOOP
  bytes:=convert_to(field,'UTF8'); payload:=payload||int4send(octet_length(bytes))||bytes;
 END LOOP;
 RETURN encode(sha256(payload),'hex');
END $$;
-- Instant.toString uses fractional groups of three digits; PostgreSQL stores microseconds.
CREATE FUNCTION public.loyalty_projection_instant(at_time TIMESTAMPTZ) RETURNS TEXT
 LANGUAGE sql IMMUTABLE STRICT SET search_path=pg_catalog,public,pg_temp AS $$
 SELECT to_char(at_time AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS') ||
 CASE WHEN extract(microseconds FROM at_time)::bigint%1000000=0 THEN ''
 WHEN extract(microseconds FROM at_time)::bigint%1000=0 THEN '.'||to_char(at_time AT TIME ZONE 'UTC','MS')
 ELSE '.'||to_char(at_time AT TIME ZONE 'UTC','US') END || 'Z'
$$;

CREATE FUNCTION public.loyalty_projection_recorded_result(p_command UUID) RETURNS JSONB
 LANGUAGE sql STABLE SET search_path=pg_catalog,public,pg_temp AS $$
 SELECT jsonb_build_object('result','RECORDED','receipt',jsonb_build_object(
 'commandId',b.command_id::text,'realm',b.realm,'actorId',b.actor_id::text,'operation',b.operation,
 'aggregateType',b.aggregate_type,'aggregateId',b.aggregate_ref,'requestHash',b.request_hash::text,
 'outcome',r.outcome,'originalHttpStatus',r.original_http_status::text,'snapshot',p.snapshot,
 'recordedAt',public.loyalty_projection_instant(r.recorded_at)))
 FROM public.loyalty_command_bindings b JOIN public.loyalty_command_receipts r ON r.command_id=b.command_id
 JOIN public.loyalty_projection_receipts p ON p.command_id=b.command_id WHERE b.command_id=p_command
$$;

-- Character.isWhitespace || Character.isSpaceChar, plus isISOControl, expressed
-- as codepoints so PostgreSQL locale/regex classes cannot change admission.
CREATE FUNCTION public.loyalty_projection_source_valid(p_source TEXT) RETURNS BOOLEAN
 LANGUAGE sql IMMUTABLE SET search_path=pg_catalog,public,pg_temp AS $$
 SELECT p_source IS NOT NULL AND octet_length(p_source) BETWEEN 1 AND 128 AND p_source=btrim(p_source,' ')
 AND NOT EXISTS(SELECT 1 FROM regexp_split_to_table(p_source,'') c(ch) WHERE ascii(c.ch) BETWEEN 0 AND 31 OR ascii(c.ch) BETWEEN 127 AND 159)
 AND EXISTS(SELECT 1 FROM regexp_split_to_table(p_source,'') c(ch)
  WHERE ascii(c.ch) NOT BETWEEN 9 AND 13 AND ascii(c.ch) NOT BETWEEN 28 AND 32
   AND ascii(c.ch) NOT BETWEEN 8192 AND 8202 AND ascii(c.ch) NOT IN (160,5760,8232,8233,8239,8287,12288))
$$;

CREATE FUNCTION public.loyalty_project_unbound_earning(p_command UUID,p_order BIGINT,p_application BIGINT,p_policy VARCHAR) RETURNS JSONB
 LANGUAGE plpgsql SECURITY DEFINER CALLED ON NULL INPUT SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE context RECORD; binding RECORD; ord RECORD; application RECORD; attempt RECORD; payment RECORD; inbox RECORD;
 checkout RECORD; line RECORD; existing RECORD; wallet RECORD; now_at TIMESTAMPTZ; recorded TIMESTAMPTZ;
 request_hash TEXT; evidence_hash TEXT; final_hash TEXT; fields TEXT[]; authority_fields TEXT[];
 reason TEXT:=NULL; earning_kind TEXT:=NULL; points BIGINT:=0; wallet_id BIGINT:=NULL; before_revision BIGINT:=NULL;
 source_id UUID; ledger_id BIGINT; lot_id BIGINT; witness_id UUID; snapshot JSONB; effect JSONB:=jsonb_build_object('kind','NO_CHANGE');
 subtotal NUMERIC:=0; earning NUMERIC:=0; n BIGINT:=0; lot BIGINT; result JSONB;
BEGIN
 IF p_command IS NULL OR p_command='00000000-0000-0000-0000-000000000000' OR p_order IS NULL OR p_order<=0
  OR p_application IS NULL OR p_application<=0 OR p_policy IS DISTINCT FROM 'loyalty-policy-v1'
 THEN RAISE EXCEPTION 'INVALID_LOYALTY_PROJECTION_REQUEST' USING ERRCODE='22023'; END IF;
 SELECT * INTO STRICT context FROM public.loyalty_admission_context('TERMINAL_SETTLE');
 IF context.configuration_state NOT IN ('ACTIVE','READ_ONLY','PAUSED','ERROR','DISABLED') OR context.configuration_state IS NULL
  OR context.kill_state IS DISTINCT FROM 'CLEAR' THEN RETURN jsonb_build_object('result','ADMISSION_DENIED'); END IF;
 PERFORM pg_advisory_xact_lock(hashtextextended(p_command::text,0));
 request_hash:=public.loyalty_projection_hash(ARRAY['loyalty-earning-projection-request-v1',p_order::text,p_application::text,p_policy]);
 SELECT * INTO binding FROM public.loyalty_command_bindings WHERE command_id=p_command;
 IF FOUND THEN
  IF ROW(binding.realm,binding.actor_id,binding.operation,binding.aggregate_type,binding.aggregate_ref,binding.request_hash::text)
   IS DISTINCT FROM ROW('SYSTEM'::varchar,1::bigint,'TERMINAL_SETTLE'::varchar,'ORDER'::varchar,p_order::text,request_hash)
  THEN RETURN jsonb_build_object('result','IDEMPOTENCY_CONFLICT'); END IF;
  result:=public.loyalty_projection_recorded_result(p_command);
  IF result IS NULL THEN RAISE EXCEPTION 'LOYALTY_PROJECTION_RECEIPT_INCOMPLETE' USING ERRCODE='23514'; END IF;
  RETURN result;
 END IF;
 SELECT * INTO ord FROM public.orders WHERE id=p_order FOR UPDATE;
 IF NOT FOUND THEN RETURN jsonb_build_object('result','NOT_FOUND'); END IF;
 PERFORM id FROM public.mp_checkout_attempts WHERE order_id=p_order ORDER BY id FOR UPDATE;
 PERFORM id FROM public.payments WHERE order_id=p_order ORDER BY id FOR UPDATE;
 -- All authority is reread after the last financial lock; full precision precedes flooring.
 now_at:=clock_timestamp();
 SELECT * INTO application FROM public.mp_order_commercial_applications WHERE id=p_application AND order_id=p_order;
 IF NOT FOUND THEN reason:='AUTHORITY_UNAVAILABLE'; END IF;
 IF EXISTS(SELECT 1 FROM public.loyalty_unpaid_retry_fences WHERE order_id=p_order)
  OR EXISTS(SELECT 1 FROM public.mp_order_commercial_applications WHERE order_id=p_order AND transition IN ('PAYMENT_REJECTED','PAYMENT_CANCELLED'))
  OR EXISTS(SELECT 1 FROM public.mp_order_reversal_cases r JOIN public.mp_checkout_attempts t ON t.id=r.attempt_id WHERE t.order_id=p_order)
  OR EXISTS(SELECT 1 FROM public.loyalty_checkout_bindings b WHERE b.order_id=p_order OR b.payment_id IN (SELECT id FROM public.payments WHERE order_id=p_order))
  OR EXISTS(SELECT 1 FROM public.loyalty_order_snapshots WHERE order_id=p_order AND (reservation_id IS NOT NULL OR quote_hash IS NOT NULL OR quote_snapshot_revision IS NOT NULL OR discount_minor<>0))
  OR EXISTS(SELECT 1 FROM public.loyalty_order_lines WHERE order_id=p_order AND allocated_discount_minor<>0)
 THEN reason:='EXCLUDED'; END IF;
 IF reason IS NULL THEN
  SELECT * INTO attempt FROM public.mp_checkout_attempts WHERE id=application.attempt_id AND order_id=p_order;
  SELECT * INTO payment FROM public.payments WHERE id=attempt.payment_id AND order_id=p_order;
  SELECT * INTO inbox FROM public.mp_order_notification_inbox WHERE id=application.inbox_id;
  IF application.transition<>'PAYMENT_ACCREDITED' OR NOT isfinite(application.applied_at) OR application.applied_at>now_at
   OR application.confirmed_currency<>'ARS' OR application.confirmed_amount<>ord.total OR ord.currency<>'ARS'
   OR (SELECT count(*) FROM public.mp_order_commercial_applications WHERE order_id=p_order)<>1
   OR (SELECT count(*) FROM public.mp_checkout_attempts WHERE order_id=p_order)<>1
   OR (SELECT count(*) FROM public.payments WHERE order_id=p_order)<>1
   OR attempt.id IS NULL OR payment.id IS NULL OR inbox.id IS NULL OR attempt.state<>'ACCREDITED' OR payment.status<>'APPROVED'
   OR attempt.amount<>ord.total OR payment.amount<>ord.total OR attempt.currency<>'ARS' OR payment.currency<>'ARS'
   -- Match LoyaltyTerminalAuthorityTranslation.provider at the persisted boundary:
   -- PostgreSQL TEXT is valid UTF-8. Kotlin String.length counts UTF-16 code units,
   -- and trim()/isNotBlank() reject this explicit Character whitespace set at the edges.
   OR application.provider_order_id IS NULL
   OR (SELECT coalesce(sum(CASE WHEN ascii(c.ch)>65535 THEN 2 ELSE 1 END),0)
       FROM regexp_split_to_table(application.provider_order_id,'') c(ch)) NOT BETWEEN 1 AND 128
   OR EXISTS(SELECT 1 FROM regexp_split_to_table(application.provider_order_id,'') c(ch)
    WHERE ascii(c.ch) BETWEEN 0 AND 31 OR ascii(c.ch) BETWEEN 127 AND 159)
   OR ascii(NULLIF(left(application.provider_order_id,1),'')) BETWEEN 9 AND 13
   OR ascii(NULLIF(left(application.provider_order_id,1),'')) BETWEEN 28 AND 32
   OR ascii(NULLIF(left(application.provider_order_id,1),'')) BETWEEN 8192 AND 8202
   OR ascii(NULLIF(left(application.provider_order_id,1),'')) IN (160,5760,8232,8233,8239,8287,12288)
   OR ascii(NULLIF(right(application.provider_order_id,1),'')) BETWEEN 9 AND 13
   OR ascii(NULLIF(right(application.provider_order_id,1),'')) BETWEEN 28 AND 32
   OR ascii(NULLIF(right(application.provider_order_id,1),'')) BETWEEN 8192 AND 8202
   OR ascii(NULLIF(right(application.provider_order_id,1),'')) IN (160,5760,8232,8233,8239,8287,12288)
   OR attempt.provider_order_id IS DISTINCT FROM application.provider_order_id
   OR inbox.provider_order_id_candidate IS DISTINCT FROM application.provider_order_id OR inbox.query_data_id IS DISTINCT FROM application.provider_order_id
   OR inbox.disposition IS DISTINCT FROM 'PROCESSABLE'
   OR EXISTS(SELECT 1 FROM public.mp_order_incidents WHERE order_id=p_order
    AND (kind NOT IN ('DUPLICATE_REMOTE_CREDIT','PAID_WITHOUT_STOCK')
     OR review_status NOT IN ('OPEN','UNDER_REVIEW','RESOLVED','REJECTED')
     OR (kind='DUPLICATE_REMOTE_CREDIT' AND review_status IN ('OPEN','UNDER_REVIEW'))))
  THEN reason:='AUTHORITY_UNAVAILABLE'; END IF;
 END IF;
 -- An existing operational result can be referenced by another command, but live
 -- contradictions create reconciliation; they never rewrite that historic result.
 SELECT p.*,r.snapshot,w.application_id INTO existing FROM public.loyalty_earning_projections p
  JOIN public.loyalty_projection_receipts r ON r.command_id=p.originating_command_id
  JOIN public.loyalty_terminal_authority_witnesses w ON w.id=p.authority_witness_id WHERE p.order_id=p_order;
 IF reason IS NULL AND FOUND THEN
  IF existing.policy_version<>p_policy OR existing.application_id<>p_application THEN reason:='AUTHORITY_UNAVAILABLE';
  ELSE snapshot:=existing.snapshot; END IF;
 END IF;
 IF reason IS NULL AND snapshot IS NULL THEN
  IF EXISTS(SELECT 1 FROM public.loyalty_accredited_earning_outcomes WHERE order_id=p_order)
   OR EXISTS(SELECT 1 FROM public.loyalty_terminal_authority_witnesses WHERE order_id=p_order)
  THEN reason:='AUTHORITY_UNAVAILABLE'; END IF;
 END IF;
 IF reason IS NULL AND snapshot IS NULL THEN
  SELECT * INTO checkout FROM public.loyalty_order_snapshots WHERE order_id=p_order;
  IF NOT FOUND OR checkout.policy_version<>p_policy OR checkout.payment_id<>payment.id OR checkout.total_minor::numeric<>ord.total*100
   OR checkout.net_subtotal_minor::numeric<>ord.subtotal*100 OR checkout.shipping_minor::numeric<>ord.shipping_cost*100
  THEN reason:='INVALID_CHECKOUT';
  ELSIF checkout.availability='UNAVAILABLE' THEN
   IF checkout.unavailable_reason NOT IN ('MISSING_PROFILE','MISSING_TAX_EVIDENCE','WRONG_CURRENCY','CONTRADICTORY_BREAKDOWN','STALE_SOURCE','CART_CHANGED','DISCOUNT_PRESENT')
    OR checkout.unavailable_reason IS NULL OR checkout.final_earning_minor IS NOT NULL OR EXISTS(SELECT 1 FROM public.loyalty_order_lines WHERE order_id=p_order)
   THEN reason:='INVALID_CHECKOUT';
   ELSE
    earning_kind:='CHECKOUT_EVIDENCE_UNAVAILABLE';
    final_hash:=public.loyalty_projection_hash(ARRAY['loyalty-unavailable-earning-v1',checkout.cart_fingerprint,checkout.snapshot_revision::text,p_policy,checkout.unavailable_reason]);
   END IF;
  ELSIF checkout.availability='AVAILABLE' THEN
   fields:=ARRAY['loyalty-final-evidence-v1',checkout.cart_fingerprint,checkout.snapshot_revision::text,p_policy,'',checkout.net_subtotal_minor::text,checkout.shipping_minor::text,checkout.total_minor::text,checkout.final_earning_minor::text];
   FOR line IN SELECT l.*,i.order_id item_order,i.variant_id item_variant,i.quantity item_quantity,i.original_unit_price,i.effective_unit_price,i.subtotal item_subtotal,i.discount_amount,i.offer_id,i.campaign_reference,
    p.currency profile_currency,p.classification profile_classification,p.gross_unit_minor,p.merchandise_unit_minor,p.excluded_tax_unit_minor,p.evidence_kind,p.source_reference,p.admin_command_id,p.recorded_at profile_recorded
    FROM public.loyalty_order_lines l JOIN public.order_items i ON i.id=l.order_item_id
    JOIN public.catalog_loyalty_price_profiles p ON p.id=l.profile_id AND p.variant_id=l.variant_id AND p.revision=l.profile_revision
    WHERE l.order_id=p_order ORDER BY l.order_item_id LOOP
    n:=n+1; subtotal:=subtotal+line.payable_minor; earning:=earning+line.final_earning_minor;
    IF line.item_order<>p_order OR line.item_variant<>line.variant_id OR line.item_quantity<>line.quantity
     OR line.original_unit_price*100<>line.original_unit_minor OR line.effective_unit_price*100<>line.effective_unit_minor OR line.item_subtotal*100<>line.gross_minor
     OR line.profile_currency<>'ARS' OR line.profile_classification<>line.classification OR line.gross_unit_minor<>line.effective_unit_minor
     OR line.quantity::numeric*line.merchandise_unit_minor<>line.merchandise_minor OR line.quantity::numeric*line.excluded_tax_unit_minor<>line.excluded_tax_minor
     OR line.evidence_kind<>'MERCHANT_ACCOUNTANT_PROFILE' OR public.loyalty_projection_source_valid(line.source_reference) IS DISTINCT FROM TRUE
     OR (line.existing_discount_state='NONE' AND (line.discount_amount<>0 OR line.offer_id IS NOT NULL OR line.campaign_reference IS NOT NULL))
    THEN reason:='INVALID_CHECKOUT'; EXIT; END IF;
    fields:=fields||ARRAY[line.order_item_id::text,line.cart_item_id::text,line.variant_id::text,line.quantity::text,line.original_unit_minor::text,line.effective_unit_minor::text,line.existing_discount_state,
     line.profile_id::text,line.profile_revision::text,line.profile_currency,line.classification,line.evidence_kind,line.source_reference,line.admin_command_id::text,public.loyalty_projection_instant(line.profile_recorded),
     line.gross_minor::text,line.merchandise_minor::text,line.excluded_tax_minor::text,line.eligible_minor::text,line.allocated_discount_minor::text,line.payable_minor::text,line.final_earning_minor::text];
   END LOOP;
   IF n=0 OR n<>(SELECT count(*) FROM public.order_items WHERE order_id=p_order) OR n<>(SELECT count(*) FROM public.loyalty_order_lines WHERE order_id=p_order)
    OR subtotal<>checkout.net_subtotal_minor OR earning<>checkout.final_earning_minor OR greatest(subtotal,earning)>9223372036854775807
   THEN reason:='INVALID_CHECKOUT'; END IF;
   IF reason IS NULL THEN
    final_hash:=public.loyalty_projection_hash(fields);
    -- Integer division in Kotlin truncates; numeric-to-bigint would round.
    points:=floor(earning/100000)::bigint;
    earning_kind:=CASE WHEN points>0 THEN 'CREDITED' ELSE 'ZERO_ELIGIBLE_EARNING' END;
   END IF;
  ELSE reason:='INVALID_CHECKOUT'; END IF;
 END IF;
 IF reason IS NULL AND snapshot IS NULL AND points>0 THEN
  -- The published V41-V50 schema has no recovery/debt source. Prove the closed
  -- supported-zero baseline and wallet evidence instead of accepting caller debt.
  INSERT INTO public.loyalty_wallets(customer_id) VALUES(ord.customer_id) ON CONFLICT(customer_id) DO NOTHING;
  SELECT * INTO STRICT wallet FROM public.loyalty_wallets WHERE customer_id=ord.customer_id FOR UPDATE;
  now_at:=clock_timestamp();
  IF application.applied_at>now_at THEN RAISE EXCEPTION 'FUTURE_LOYALTY_AUTHORITY' USING ERRCODE='23514'; END IF;
  IF wallet.owner_realm<>'CUSTOMER' OR wallet.policy_version<>p_policy OR wallet.revision=9223372036854775807
   OR EXISTS(SELECT 1 FROM public.loyalty_ledger e WHERE e.wallet_id=wallet.id AND e.movement NOT IN ('EARN','MANUAL_ADJUSTMENT','EXPIRE'))
  THEN RAISE EXCEPTION 'UNSUPPORTED_LOYALTY_WALLET' USING ERRCODE='23514'; END IF;
  FOR lot IN SELECT l.id FROM public.loyalty_lots l WHERE l.wallet_id=wallet.id ORDER BY l.id FOR UPDATE LOOP
   PERFORM 1 FROM public.loyalty_lot_partitions p WHERE p.lot_id=lot FOR UPDATE;
   PERFORM public.loyalty_assert_lot_closure(lot);
  END LOOP;
  now_at:=clock_timestamp();
  IF EXISTS(SELECT 1 FROM public.loyalty_lots l WHERE l.wallet_id=wallet.id AND l.accepted_at>now_at)
   OR EXISTS(SELECT 1 FROM public.loyalty_lot_partitions p WHERE p.wallet_id=wallet.id GROUP BY p.wallet_id
    HAVING sum(p.issued::numeric)+points>9223372036854775807) THEN RAISE EXCEPTION 'LOYALTY_WALLET_OVERFLOW_OR_FUTURE' USING ERRCODE='23514'; END IF;
  wallet_id:=wallet.id; before_revision:=wallet.revision;
 END IF;
 recorded:=date_trunc('second',now_at);
 INSERT INTO public.loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash)
 VALUES(p_command,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',p_order::text,request_hash);
 IF reason IS NOT NULL THEN
  snapshot:=jsonb_build_object('schemaVersion',1,'snapshotType','EARNING_PROJECTION','orderId',p_order::text,'earningOutcome',NULL,'reconciliation',reason,'walletEffect',effect);
  INSERT INTO public.loyalty_projection_cases(order_id,policy_version,first_command_id,recorded_at) VALUES(p_order,p_policy,p_command,recorded) ON CONFLICT(order_id) DO NOTHING;
  INSERT INTO public.loyalty_projection_case_evidence(command_id,order_id,accreditation_application_id,reason,recorded_at) VALUES(p_command,p_order,p_application,reason,recorded);
 ELSIF snapshot IS NULL THEN
  witness_id:=gen_random_uuid();
  authority_fields:=ARRAY['loyalty-terminal-authority-v1',application.id::text,application.inbox_id::text,attempt.id::text,payment.id::text,p_order::text,ord.customer_id::text,application.provider_order_id,
   'PAYMENT_ACCREDITED',(ord.total*100)::bigint::text,'ARS',p_policy,public.loyalty_projection_instant(application.applied_at)];
  FOR lot IN SELECT id FROM public.mp_checkout_attempts WHERE order_id=p_order ORDER BY id LOOP authority_fields:=authority_fields||lot::text; END LOOP;
  evidence_hash:=public.loyalty_projection_hash(authority_fields);
  INSERT INTO public.loyalty_terminal_authority_witnesses(id,authority,application_id,order_id,customer_id,payment_id,attempt_id,inbox_id,provider_order_id,transition,currency,order_total_minor,confirmed_paid_minor,applied_at,observed_at,evidence_hash)
  VALUES(witness_id,'ACCREDITED',p_application,p_order,ord.customer_id,payment.id,attempt.id,application.inbox_id,application.provider_order_id,'PAYMENT_ACCREDITED','ARS',(ord.total*100)::bigint,(ord.total*100)::bigint,application.applied_at,now_at,evidence_hash);
  INSERT INTO public.loyalty_terminal_authority_attempts(witness_id,order_id,attempt_id,payment_id) SELECT witness_id,p_order,id,payment_id FROM public.mp_checkout_attempts WHERE order_id=p_order ORDER BY id;
  INSERT INTO public.loyalty_accredited_earning_outcomes(order_id,policy_version,authority_witness_id,snapshot_revision,final_snapshot_hash,outcome,reason,earning_minor,points,recovery_applied,new_lot_issued,accepted_at,expires_at,recorded_at)
  VALUES(p_order,p_policy,witness_id,checkout.snapshot_revision,final_hash,earning_kind,earning_kind,checkout.final_earning_minor,points,0,points,
   CASE WHEN points>0 THEN recorded ELSE NULL END,CASE WHEN points>0 THEN recorded+interval '31536000 seconds' ELSE NULL END,recorded);
  IF points>0 THEN
   UPDATE public.loyalty_wallets SET revision=revision+1 WHERE id=wallet_id;
   source_id:=gen_random_uuid();
   INSERT INTO public.loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES(source_id,wallet_id,'PAYMENT_ACCREDITATION',p_order::text,p_policy,points,recorded);
   INSERT INTO public.loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at) VALUES(wallet_id,source_id,'EARN',points,recorded) RETURNING id INTO ledger_id;
   INSERT INTO public.loyalty_lots(wallet_id,ledger_id,policy_version,issued,accepted_at,expires_at) VALUES(wallet_id,ledger_id,p_policy,points,recorded,recorded+interval '31536000 seconds') RETURNING id INTO lot_id;
   INSERT INTO public.loyalty_lot_partitions(lot_id,wallet_id,issued,free,held,redeemed,expired,reversed) VALUES(lot_id,wallet_id,points,points,0,0,0,0);
   INSERT INTO public.loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES(gen_random_uuid(),wallet_id,lot_id,ledger_id,'ISSUE',points,recorded);
   effect:=jsonb_build_object('kind','ISSUED','walletId',wallet_id::text,'beforeRevision',before_revision::text,'afterRevision',(before_revision+1)::text,'points',points::text);
  END IF;
  snapshot:=jsonb_build_object('schemaVersion',1,'snapshotType','EARNING_PROJECTION','orderId',p_order::text,'earningOutcome',earning_kind,'reconciliation',NULL,'walletEffect',effect);
  INSERT INTO public.loyalty_earning_projections(order_id,policy_version,authority_witness_id,originating_command_id,wallet_id,wallet_revision_before,wallet_revision_after,issuance_source_id,ledger_id,lot_id)
  VALUES(p_order,p_policy,witness_id,p_command,wallet_id,before_revision,CASE WHEN points>0 THEN before_revision+1 ELSE NULL END,source_id,ledger_id,lot_id);
 END IF;
 INSERT INTO public.loyalty_command_receipts(command_id,outcome,original_http_status,before_snapshot,after_snapshot,recorded_at)
 VALUES(p_command,CASE WHEN reason IS NULL THEN 'APPLIED' ELSE 'RECONCILIATION_REQUIRED' END,CASE WHEN reason IS NULL THEN 200 ELSE 409 END,snapshot,snapshot,recorded);
 INSERT INTO public.loyalty_projection_receipts(command_id,order_id,snapshot,recorded_at) VALUES(p_command,p_order,snapshot,recorded);
 INSERT INTO public.loyalty_projection_audit(command_id,order_id,recorded_at) VALUES(p_command,p_order,recorded);
 RETURN public.loyalty_projection_recorded_result(p_command);
END $$;
ALTER FUNCTION public.loyalty_projection_hash(TEXT[]) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_projection_instant(TIMESTAMPTZ) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_projection_recorded_result(UUID) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_projection_source_valid(TEXT) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_project_unbound_earning(UUID,BIGINT,BIGINT,VARCHAR) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_projection_hash(TEXT[]),public.loyalty_projection_instant(TIMESTAMPTZ),public.loyalty_projection_recorded_result(UUID),public.loyalty_projection_source_valid(TEXT),public.loyalty_project_unbound_earning(UUID,BIGINT,BIGINT,VARCHAR) FROM PUBLIC,storecore_runtime;
