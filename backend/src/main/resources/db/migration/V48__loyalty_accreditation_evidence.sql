-- PCC-015E1: immutable structural evidence only. No runtime grants or operational writer.
-- E2/E3 must recheck live financial authority under order/attempt/payment locks.
-- In particular, membership closure is an insertion-time proof, not a payment retry fence.
CREATE TABLE public.loyalty_terminal_authority_witnesses (
 id UUID PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'),
 authority VARCHAR(24) NOT NULL CHECK(authority IN ('ACCREDITED','VERIFIED_UNPAID')),
 application_id BIGINT NOT NULL UNIQUE REFERENCES public.mp_order_commercial_applications(id) ON DELETE RESTRICT,
 order_id BIGINT NOT NULL UNIQUE REFERENCES public.orders(id) ON DELETE RESTRICT,
 customer_id BIGINT NOT NULL REFERENCES public.customers(id) ON DELETE RESTRICT,
 payment_id BIGINT NOT NULL,
 attempt_id BIGINT NOT NULL REFERENCES public.mp_checkout_attempts(id) ON DELETE RESTRICT,
 inbox_id BIGINT NOT NULL REFERENCES public.mp_order_notification_inbox(id) ON DELETE RESTRICT,
 provider_order_id VARCHAR(128) NOT NULL CHECK(provider_order_id<>'' AND provider_order_id=btrim(provider_order_id) AND provider_order_id !~ '[[:cntrl:]]'),
 transition VARCHAR(32) NOT NULL,
 currency VARCHAR(3) NOT NULL CHECK(currency='ARS'),
 policy_version VARCHAR(32) NOT NULL DEFAULT 'loyalty-policy-v1' CHECK(policy_version='loyalty-policy-v1'),
 order_total_minor BIGINT NOT NULL CHECK(order_total_minor>=0),
 confirmed_paid_minor BIGINT NOT NULL CHECK(confirmed_paid_minor>=0),
 applied_at TIMESTAMPTZ NOT NULL CHECK(isfinite(applied_at)),
 observed_at TIMESTAMPTZ NOT NULL CHECK(isfinite(observed_at) AND observed_at>=applied_at),
 -- Canonical lowercase digest storage; E2/E3 own canonical payload calculation and verification.
 evidence_hash VARCHAR(64) NOT NULL CHECK(evidence_hash ~ '^[0-9a-f]{64}$'),
 creation_xid xid8 NOT NULL DEFAULT pg_current_xact_id(),
 CHECK((authority='ACCREDITED' AND transition='PAYMENT_ACCREDITED' AND confirmed_paid_minor=order_total_minor)
    OR (authority='VERIFIED_UNPAID' AND transition IN ('PAYMENT_REJECTED','PAYMENT_CANCELLED') AND confirmed_paid_minor=0)),
 FOREIGN KEY(payment_id,order_id) REFERENCES public.payments(id,order_id) ON DELETE RESTRICT,
 UNIQUE(id,order_id)
);
CREATE TABLE public.loyalty_terminal_authority_attempts (
 witness_id UUID NOT NULL,
 order_id BIGINT NOT NULL,
 attempt_id BIGINT NOT NULL REFERENCES public.mp_checkout_attempts(id) ON DELETE RESTRICT,
 payment_id BIGINT NOT NULL,
 PRIMARY KEY(witness_id,attempt_id),
 FOREIGN KEY(witness_id,order_id) REFERENCES public.loyalty_terminal_authority_witnesses(id,order_id) ON DELETE RESTRICT,
 FOREIGN KEY(payment_id,order_id) REFERENCES public.payments(id,order_id) ON DELETE RESTRICT
);
CREATE TABLE public.loyalty_accredited_earning_outcomes (
 -- Non-operative outcome scaffolding, separate from V41 issuance rows.
 -- E2 must add coherent ledger/recovery linkage and closure before any writer/grant.
 order_id BIGINT NOT NULL,
 policy_version VARCHAR(32) NOT NULL CHECK(policy_version='loyalty-policy-v1'),
 authority_witness_id UUID NOT NULL UNIQUE,
 snapshot_revision BIGINT NOT NULL CHECK(snapshot_revision>=0),
 final_snapshot_hash VARCHAR(64) NOT NULL CHECK(final_snapshot_hash ~ '^[0-9a-f]{64}$'),
 outcome VARCHAR(40) NOT NULL CHECK(outcome IN ('CREDITED','ZERO_ELIGIBLE_EARNING','CHECKOUT_EVIDENCE_UNAVAILABLE')),
 reason VARCHAR(40) NOT NULL CHECK(reason=outcome),
 earning_minor BIGINT CHECK(earning_minor>=0),
 points BIGINT NOT NULL CHECK(points>=0),
 recovery_applied BIGINT NOT NULL DEFAULT 0 CHECK(recovery_applied>=0),
 new_lot_issued BIGINT NOT NULL DEFAULT 0 CHECK(new_lot_issued>=0),
 accepted_at TIMESTAMPTZ CHECK(isfinite(accepted_at) AND date_trunc('second',accepted_at)=accepted_at),
 expires_at TIMESTAMPTZ CHECK(isfinite(expires_at) AND expires_at=accepted_at+interval '31536000 seconds'),
 recorded_at TIMESTAMPTZ NOT NULL CHECK(isfinite(recorded_at) AND date_trunc('second',recorded_at)=recorded_at),
 PRIMARY KEY(order_id,policy_version),
 FOREIGN KEY(authority_witness_id,order_id) REFERENCES public.loyalty_terminal_authority_witnesses(id,order_id) ON DELETE RESTRICT,
 FOREIGN KEY(order_id,snapshot_revision) REFERENCES public.loyalty_order_snapshots(order_id,snapshot_revision) ON DELETE RESTRICT,
 CHECK(points::numeric=recovery_applied::numeric+new_lot_issued::numeric),
 CHECK((outcome='CREDITED' AND earning_minor IS NOT NULL AND points>0 AND points=earning_minor/100000
        AND accepted_at IS NOT NULL AND expires_at IS NOT NULL AND recorded_at=accepted_at)
    OR (outcome IN ('ZERO_ELIGIBLE_EARNING','CHECKOUT_EVIDENCE_UNAVAILABLE') AND points=0
        AND accepted_at IS NULL AND expires_at IS NULL
        AND ((outcome='ZERO_ELIGIBLE_EARNING' AND earning_minor IS NOT NULL AND earning_minor<100000)
          OR (outcome='CHECKOUT_EVIDENCE_UNAVAILABLE' AND earning_minor IS NULL))))
);

CREATE FUNCTION public.loyalty_validate_terminal_witness() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
 IF NEW.creation_xid<>pg_current_xact_id() OR NOT EXISTS (
  SELECT 1 FROM public.mp_order_commercial_applications a
  JOIN public.mp_checkout_attempts t ON t.id=a.attempt_id AND t.order_id=a.order_id
  JOIN public.payments p ON p.id=t.payment_id AND p.order_id=a.order_id
  JOIN public.orders o ON o.id=a.order_id
  JOIN public.mp_order_notification_inbox i ON i.id=a.inbox_id
  WHERE a.id=NEW.application_id AND a.inbox_id=NEW.inbox_id AND a.attempt_id=NEW.attempt_id AND a.order_id=NEW.order_id
   AND p.id=NEW.payment_id AND o.customer_id=NEW.customer_id
   AND a.provider_order_id=NEW.provider_order_id AND t.provider_order_id=NEW.provider_order_id
   AND i.provider_order_id_candidate=NEW.provider_order_id AND i.query_data_id=NEW.provider_order_id AND i.disposition='PROCESSABLE'
   AND a.transition=NEW.transition AND a.confirmed_currency=NEW.currency AND p.currency=NEW.currency AND t.currency=NEW.currency AND o.currency=NEW.currency
   AND o.total*100=NEW.order_total_minor AND p.amount*100=NEW.order_total_minor AND t.amount*100=NEW.order_total_minor
   AND a.confirmed_amount*100=NEW.confirmed_paid_minor AND a.applied_at=NEW.applied_at
 ) THEN RAISE EXCEPTION 'terminal witness correlation mismatch' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_terminal_witness_validate BEFORE INSERT ON public.loyalty_terminal_authority_witnesses
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_validate_terminal_witness();

CREATE FUNCTION public.loyalty_validate_terminal_attempt() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
 IF NOT EXISTS (
  SELECT 1 FROM public.loyalty_terminal_authority_witnesses w JOIN public.mp_checkout_attempts a ON a.order_id=w.order_id
  WHERE w.id=NEW.witness_id AND w.order_id=NEW.order_id AND w.creation_xid=pg_current_xact_id()
   AND a.id=NEW.attempt_id AND a.payment_id=NEW.payment_id
 ) THEN RAISE EXCEPTION 'terminal witness membership is sealed or mismatched' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_terminal_attempt_validate BEFORE INSERT ON public.loyalty_terminal_authority_attempts
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_validate_terminal_attempt();

CREATE FUNCTION public.loyalty_check_terminal_attempts() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE v_witness UUID; v_order BIGINT;
BEGIN
 IF TG_TABLE_NAME='loyalty_terminal_authority_witnesses' THEN v_witness:=NEW.id; ELSE v_witness:=NEW.witness_id; END IF;
 SELECT order_id INTO STRICT v_order FROM public.loyalty_terminal_authority_witnesses WHERE id=v_witness;
 -- The future admitted writer must hold order/attempt authority locks through commit:
 -- a row-level closure proof does not itself prevent an uncoordinated concurrent attempt.
 IF EXISTS (SELECT 1 FROM public.mp_checkout_attempts a WHERE a.order_id=v_order AND NOT EXISTS (
    SELECT 1 FROM public.loyalty_terminal_authority_attempts m WHERE m.witness_id=v_witness AND m.attempt_id=a.id AND m.payment_id=a.payment_id))
 OR NOT EXISTS (SELECT 1 FROM public.loyalty_terminal_authority_attempts m JOIN public.loyalty_terminal_authority_witnesses w
    ON w.id=m.witness_id AND w.attempt_id=m.attempt_id WHERE w.id=v_witness)
 THEN RAISE EXCEPTION 'terminal witness requires complete attempt membership' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_loyalty_terminal_witness_closure AFTER INSERT ON public.loyalty_terminal_authority_witnesses
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_check_terminal_attempts();
CREATE CONSTRAINT TRIGGER trg_loyalty_terminal_attempt_closure AFTER INSERT ON public.loyalty_terminal_authority_attempts
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_check_terminal_attempts();

CREATE FUNCTION public.loyalty_validate_earning_outcome() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
 IF NOT EXISTS (
  SELECT 1 FROM public.loyalty_terminal_authority_witnesses w JOIN public.loyalty_order_snapshots s ON s.order_id=w.order_id
  WHERE w.id=NEW.authority_witness_id AND w.authority='ACCREDITED' AND w.order_id=NEW.order_id
   AND w.policy_version=NEW.policy_version AND s.policy_version=NEW.policy_version AND s.payment_id=w.payment_id
   AND s.snapshot_revision=NEW.snapshot_revision AND s.total_minor=w.order_total_minor
   AND NEW.recorded_at=date_trunc('second',w.observed_at)
   AND ((NEW.outcome IN ('CREDITED','ZERO_ELIGIBLE_EARNING') AND s.availability='AVAILABLE' AND s.final_earning_minor=NEW.earning_minor)
     OR (NEW.outcome='CHECKOUT_EVIDENCE_UNAVAILABLE' AND s.availability='UNAVAILABLE' AND s.unavailable_reason<>'UNKNOWN' AND s.final_earning_minor IS NULL
         AND NOT EXISTS (SELECT 1 FROM public.loyalty_order_lines l WHERE l.order_id=NEW.order_id)))
 ) THEN RAISE EXCEPTION 'earning outcome requires accredited final checkout evidence' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_earning_outcome_validate BEFORE INSERT ON public.loyalty_accredited_earning_outcomes
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_validate_earning_outcome();

DO $$
DECLARE evidence TEXT;
BEGIN
 FOREACH evidence IN ARRAY ARRAY['loyalty_terminal_authority_witnesses','loyalty_terminal_authority_attempts','loyalty_accredited_earning_outcomes'] LOOP
  EXECUTE format('CREATE TRIGGER trg_loyalty_immutable BEFORE UPDATE OR DELETE ON public.%I FOR EACH ROW EXECUTE FUNCTION public.loyalty_reject_evidence_mutation()',evidence);
  EXECUTE format('CREATE TRIGGER trg_loyalty_immutable_truncate BEFORE TRUNCATE ON public.%I FOR EACH STATEMENT EXECUTE FUNCTION public.loyalty_reject_evidence_mutation()',evidence);
 END LOOP;
END $$;
REVOKE ALL ON public.loyalty_terminal_authority_witnesses,public.loyalty_terminal_authority_attempts,public.loyalty_accredited_earning_outcomes FROM PUBLIC,storecore_runtime;
GRANT ALL ON public.loyalty_terminal_authority_witnesses,public.loyalty_terminal_authority_attempts,public.loyalty_accredited_earning_outcomes TO storecore_migrator;
ALTER FUNCTION public.loyalty_validate_terminal_witness() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_validate_terminal_attempt() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_check_terminal_attempts() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_validate_earning_outcome() OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_validate_terminal_witness(),public.loyalty_validate_terminal_attempt(),public.loyalty_check_terminal_attempts(),public.loyalty_validate_earning_outcome() FROM PUBLIC,storecore_runtime;
