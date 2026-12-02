-- PCC-015E32/E33: dormant operational E30 settle body for nonterminal bound reservations.
-- Published V41-V55 blobs stay unchanged. V49 stub is unused. No runtime EXECUTE/grant/activation.

-- ---------------------------------------------------------------------------
-- E30 operational relations
-- ---------------------------------------------------------------------------
CREATE TABLE public.loyalty_terminal_settlement_receipts_e30 (
 command_id UUID PRIMARY KEY CHECK(command_id<>'00000000-0000-0000-0000-000000000000'),
 order_id BIGINT NOT NULL REFERENCES public.orders(id) ON DELETE RESTRICT,
 reservation_id UUID NOT NULL REFERENCES public.loyalty_reservations(id) ON DELETE RESTRICT,
 request_kind VARCHAR(32) NOT NULL CHECK(request_kind IN ('BOUND_SETTLEMENT','BOUND_RECHECK')),
 request_hash VARCHAR(64) NOT NULL CHECK(request_hash ~ '^[0-9a-f]{64}$'),
 observation_hash VARCHAR(64) NOT NULL CHECK(observation_hash ~ '^[0-9a-f]{64}$'),
 outcome VARCHAR(16) NOT NULL CHECK(outcome IN ('APPLIED','REJECTED')),
 rejection VARCHAR(32) CHECK(rejection IS NULL OR rejection IN ('UNCHANGED','STALE_CASE','STALE_OBSERVATION')),
 request_json JSONB NOT NULL,
 result_json JSONB NOT NULL,
 before_state VARCHAR(32),
 before_revision BIGINT CHECK(before_revision IS NULL OR before_revision>0),
 after_state VARCHAR(32),
 after_revision BIGINT CHECK(after_revision IS NULL OR after_revision>0),
 transition_revision BIGINT CHECK(transition_revision IS NULL OR transition_revision IN (2,3)),
 witness_id UUID,
 case_id UUID,
 case_reason VARCHAR(48) CHECK(case_reason IS NULL OR case_reason IN (
  'AUTHORITY_PENDING','AUTHORITY_CONFLICT','BOUND_EVIDENCE_INVALID','RECOVERY_UNSUPPORTED','PAYMENT_IN_FLIGHT',
  'LATE_CREDIT_AFTER_RELEASE','LATE_UNPAID_AFTER_COMMIT')),
 recorded_at TIMESTAMPTZ NOT NULL CHECK(isfinite(recorded_at)),
 creation_xid xid8 NOT NULL DEFAULT pg_current_xact_id(),
 contract_generation VARCHAR(32) NOT NULL DEFAULT 'E30_OPERATIONAL' CHECK(contract_generation='E30_OPERATIONAL'),
 UNIQUE(command_id,order_id,reservation_id),
 CHECK((outcome='APPLIED' AND rejection IS NULL) OR (outcome='REJECTED' AND rejection IS NOT NULL)),
 CHECK((transition_revision IS NULL)=(before_state IS NULL AND before_revision IS NULL AND after_state IS NULL AND after_revision IS NULL)
    OR (transition_revision IS NOT NULL AND before_state IS NOT NULL AND before_revision IS NOT NULL AND after_state IS NOT NULL AND after_revision IS NOT NULL)),
 CHECK(transition_revision IS NULL OR after_revision=transition_revision),
 CHECK((witness_id IS NULL) OR (outcome='APPLIED' AND after_state IN ('COMMITTED','RELEASED')))
);

CREATE TABLE public.loyalty_terminal_settlement_audit_e30 (
 command_id UUID PRIMARY KEY,
 order_id BIGINT NOT NULL,
 reservation_id UUID NOT NULL,
 before_state VARCHAR(32),
 before_revision BIGINT CHECK(before_revision IS NULL OR before_revision>0),
 after_state VARCHAR(32),
 after_revision BIGINT CHECK(after_revision IS NULL OR after_revision>0),
 transition_revision BIGINT CHECK(transition_revision IS NULL OR transition_revision IN (2,3)),
 witness_id UUID,
 recorded_at TIMESTAMPTZ NOT NULL CHECK(isfinite(recorded_at)),
 creation_xid xid8 NOT NULL DEFAULT pg_current_xact_id(),
 contract_generation VARCHAR(32) NOT NULL DEFAULT 'E30_OPERATIONAL' CHECK(contract_generation='E30_OPERATIONAL'),
 FOREIGN KEY(command_id,order_id,reservation_id)
  REFERENCES public.loyalty_terminal_settlement_receipts_e30(command_id,order_id,reservation_id) ON DELETE RESTRICT,
 CHECK((transition_revision IS NULL)=(before_state IS NULL AND before_revision IS NULL AND after_state IS NULL AND after_revision IS NULL)
    OR (transition_revision IS NOT NULL AND before_state IS NOT NULL AND before_revision IS NOT NULL AND after_state IS NOT NULL AND after_revision IS NOT NULL))
);

CREATE TABLE public.loyalty_terminal_settlement_cases_e30 (
 id UUID PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'),
 order_id BIGINT NOT NULL REFERENCES public.orders(id) ON DELETE RESTRICT,
 reservation_id UUID NOT NULL REFERENCES public.loyalty_reservations(id) ON DELETE RESTRICT,
 state VARCHAR(16) NOT NULL CHECK(state IN ('OPEN','RESOLVED')),
 reason VARCHAR(48) NOT NULL CHECK(reason IN (
  'AUTHORITY_PENDING','AUTHORITY_CONFLICT','BOUND_EVIDENCE_INVALID','RECOVERY_UNSUPPORTED','PAYMENT_IN_FLIGHT',
  'LATE_CREDIT_AFTER_RELEASE','LATE_UNPAID_AFTER_COMMIT')),
 resolution VARCHAR(16) CHECK(resolution IS NULL OR resolution IN ('COMMITTED','RELEASED')),
 revision BIGINT NOT NULL CHECK(revision>=1),
 observation_hash VARCHAR(64) NOT NULL CHECK(observation_hash ~ '^[0-9a-f]{64}$'),
 opened_command_id UUID NOT NULL UNIQUE,
 recorded_at TIMESTAMPTZ NOT NULL CHECK(isfinite(recorded_at)),
 creation_xid xid8 NOT NULL DEFAULT pg_current_xact_id(),
 contract_generation VARCHAR(32) NOT NULL DEFAULT 'E30_OPERATIONAL' CHECK(contract_generation='E30_OPERATIONAL'),
 UNIQUE(order_id,reservation_id),
 CHECK((state='OPEN' AND resolution IS NULL AND revision>=1)
    OR (state='RESOLVED' AND resolution IS NOT NULL AND revision>=2))
);

CREATE TABLE public.loyalty_terminal_settlement_case_events_e30 (
 case_id UUID NOT NULL REFERENCES public.loyalty_terminal_settlement_cases_e30(id) ON DELETE RESTRICT,
 revision BIGINT NOT NULL CHECK(revision>=1),
 state VARCHAR(16) NOT NULL CHECK(state IN ('OPEN','RESOLVED')),
 reason VARCHAR(48) NOT NULL CHECK(reason IN (
  'AUTHORITY_PENDING','AUTHORITY_CONFLICT','BOUND_EVIDENCE_INVALID','RECOVERY_UNSUPPORTED','PAYMENT_IN_FLIGHT',
  'LATE_CREDIT_AFTER_RELEASE','LATE_UNPAID_AFTER_COMMIT')),
 resolution VARCHAR(16) CHECK(resolution IS NULL OR resolution IN ('COMMITTED','RELEASED')),
 observation_hash VARCHAR(64) NOT NULL CHECK(observation_hash ~ '^[0-9a-f]{64}$'),
 command_id UUID NOT NULL UNIQUE,
 recorded_at TIMESTAMPTZ NOT NULL CHECK(isfinite(recorded_at)),
 creation_xid xid8 NOT NULL DEFAULT pg_current_xact_id(),
 contract_generation VARCHAR(32) NOT NULL DEFAULT 'E30_OPERATIONAL' CHECK(contract_generation='E30_OPERATIONAL'),
 PRIMARY KEY(case_id,revision),
 CHECK((state='OPEN' AND resolution IS NULL) OR (state='RESOLVED' AND resolution IS NOT NULL AND revision>=2))
);

CREATE TABLE public.loyalty_terminal_effect_claims_e30 (
 claim_id UUID PRIMARY KEY DEFAULT gen_random_uuid() CHECK(claim_id<>'00000000-0000-0000-0000-000000000000'),
 source_kind VARCHAR(32) NOT NULL CHECK(source_kind IN ('RESERVATION_HISTORY','REDEEM_LEDGER','REDEEM_ALLOCATION')),
 reservation_id UUID NOT NULL REFERENCES public.loyalty_reservations(id) ON DELETE RESTRICT,
 wallet_id BIGINT NOT NULL REFERENCES public.loyalty_wallets(id) ON DELETE RESTRICT,
 history_revision BIGINT CHECK(history_revision IS NULL OR history_revision IN (2,3)),
 history_to_state VARCHAR(32) CHECK(history_to_state IS NULL OR history_to_state IN ('COMMITTED','RELEASED','RECONCILIATION_REQUIRED')),
 ledger_id BIGINT REFERENCES public.loyalty_ledger(id) ON DELETE RESTRICT,
 allocation_event_id UUID UNIQUE REFERENCES public.loyalty_allocation_events(id) ON DELETE RESTRICT,
 lot_id BIGINT REFERENCES public.loyalty_lots(id) ON DELETE RESTRICT,
 points BIGINT CHECK(points IS NULL OR points>0),
 creation_xid xid8 NOT NULL DEFAULT pg_current_xact_id(),
 contract_generation VARCHAR(32) NOT NULL DEFAULT 'E30_OPERATIONAL' CHECK(contract_generation='E30_OPERATIONAL'),
 CHECK((source_kind='RESERVATION_HISTORY' AND history_revision IS NOT NULL AND history_to_state IS NOT NULL
        AND ledger_id IS NULL AND allocation_event_id IS NULL AND lot_id IS NULL AND points IS NULL)
    OR (source_kind='REDEEM_LEDGER' AND ledger_id IS NOT NULL AND history_revision IS NULL AND history_to_state IS NULL
        AND allocation_event_id IS NULL AND lot_id IS NULL AND points IS NOT NULL)
    OR (source_kind='REDEEM_ALLOCATION' AND allocation_event_id IS NOT NULL AND ledger_id IS NOT NULL
        AND lot_id IS NOT NULL AND points IS NOT NULL AND history_revision IS NULL AND history_to_state IS NULL))
);

CREATE UNIQUE INDEX uq_loyalty_terminal_effect_claims_history
 ON public.loyalty_terminal_effect_claims_e30(reservation_id,history_revision)
 WHERE source_kind='RESERVATION_HISTORY';
CREATE UNIQUE INDEX uq_loyalty_terminal_effect_claims_ledger
 ON public.loyalty_terminal_effect_claims_e30(ledger_id)
 WHERE source_kind='REDEEM_LEDGER';


-- Immutable / ownership / revoke
CREATE FUNCTION public.loyalty_protect_terminal_case_e30() RETURNS TRIGGER
 LANGUAGE plpgsql SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'E30 case is durable' USING ERRCODE='23514'; END IF;
 IF TG_OP='UPDATE' THEN
  IF ROW(NEW.id,NEW.order_id,NEW.reservation_id,NEW.opened_command_id,NEW.contract_generation,NEW.creation_xid)
     IS DISTINCT FROM ROW(OLD.id,OLD.order_id,OLD.reservation_id,OLD.opened_command_id,OLD.contract_generation,OLD.creation_xid) THEN
   RAISE EXCEPTION 'E30 case identity is immutable' USING ERRCODE='23514'; END IF;
  IF NEW.reason IN ('LATE_CREDIT_AFTER_RELEASE','LATE_UNPAID_AFTER_COMMIT') THEN
   RAISE EXCEPTION 'E30 late conflict reasons require E33-L' USING ERRCODE='23514'; END IF;
  IF NOT ((OLD.state='OPEN' AND OLD.resolution IS NULL AND NEW.revision=OLD.revision+1 AND NEW.observation_hash IS DISTINCT FROM OLD.observation_hash
           AND ((NEW.state='OPEN' AND NEW.resolution IS NULL) OR (NEW.state='RESOLVED' AND NEW.resolution IN ('COMMITTED','RELEASED')))) ) THEN
   RAISE EXCEPTION 'invalid E30 case advance' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END $$;
ALTER FUNCTION public.loyalty_protect_terminal_case_e30() OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_protect_terminal_case_e30() FROM PUBLIC,storecore_runtime;

DO $$
DECLARE evidence TEXT;
BEGIN
 FOREACH evidence IN ARRAY ARRAY[
  'loyalty_terminal_settlement_receipts_e30',
  'loyalty_terminal_settlement_audit_e30',
  'loyalty_terminal_settlement_case_events_e30',
  'loyalty_terminal_effect_claims_e30'] LOOP
  EXECUTE format('CREATE TRIGGER trg_loyalty_immutable BEFORE UPDATE OR DELETE ON public.%I FOR EACH ROW EXECUTE FUNCTION public.loyalty_reject_evidence_mutation()',evidence);
  EXECUTE format('CREATE TRIGGER trg_loyalty_immutable_truncate BEFORE TRUNCATE ON public.%I FOR EACH STATEMENT EXECUTE FUNCTION public.loyalty_reject_evidence_mutation()',evidence);
  EXECUTE format('ALTER TABLE public.%I OWNER TO storecore_migrator',evidence);
  EXECUTE format('REVOKE ALL ON public.%I FROM PUBLIC,storecore_runtime',evidence);
 END LOOP;
 CREATE TRIGGER trg_loyalty_protect_terminal_case_e30 BEFORE UPDATE OR DELETE ON public.loyalty_terminal_settlement_cases_e30
  FOR EACH ROW EXECUTE FUNCTION public.loyalty_protect_terminal_case_e30();
 CREATE TRIGGER trg_loyalty_immutable_truncate BEFORE TRUNCATE ON public.loyalty_terminal_settlement_cases_e30
  FOR EACH STATEMENT EXECUTE FUNCTION public.loyalty_reject_evidence_mutation();
 ALTER TABLE public.loyalty_terminal_settlement_cases_e30 OWNER TO storecore_migrator;
 REVOKE ALL ON public.loyalty_terminal_settlement_cases_e30 FROM PUBLIC,storecore_runtime;
END $$;

-- Effect claims are trigger-only (pg_trigger_depth; no session GUC authority).
CREATE FUNCTION public.loyalty_terminal_require_trigger_claim_e30() RETURNS TRIGGER
 LANGUAGE plpgsql SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 -- Depth 1 is this BEFORE INSERT itself; nested history/REDEEM population is depth >= 2.
 IF pg_catalog.pg_trigger_depth() < 2 THEN
  RAISE EXCEPTION 'E30 effect claims are trigger-only' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
ALTER FUNCTION public.loyalty_terminal_require_trigger_claim_e30() OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_require_trigger_claim_e30() FROM PUBLIC,storecore_runtime;
CREATE TRIGGER trg_loyalty_terminal_require_trigger_claim_e30
 BEFORE INSERT ON public.loyalty_terminal_effect_claims_e30
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_require_trigger_claim_e30();

-- Effect-claim population on future history / REDEEM inserts only
CREATE FUNCTION public.loyalty_terminal_claim_history_e30() RETURNS TRIGGER
 LANGUAGE plpgsql SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF NEW.revision IN (2,3) AND NEW.to_state IN ('COMMITTED','RELEASED','RECONCILIATION_REQUIRED') THEN
  INSERT INTO public.loyalty_terminal_effect_claims_e30(
   source_kind,reservation_id,wallet_id,history_revision,history_to_state,creation_xid)
  VALUES('RESERVATION_HISTORY',NEW.reservation_id,NEW.wallet_id,NEW.revision,NEW.to_state,pg_catalog.pg_current_xact_id());
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_terminal_claim_history_e30 AFTER INSERT ON public.loyalty_reservation_history
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_claim_history_e30();

CREATE FUNCTION public.loyalty_terminal_claim_redeem_ledger_e30() RETURNS TRIGGER
 LANGUAGE plpgsql SET search_path=pg_catalog,pg_temp AS $$
DECLARE reservation UUID;
BEGIN
 IF NEW.movement='REDEEM' THEN
  SELECT b.reservation_id INTO STRICT reservation
   FROM public.loyalty_source_applications s
   JOIN public.loyalty_checkout_bindings b ON b.reservation_id::text=s.source_id
   WHERE s.id=NEW.source_application_id AND s.wallet_id=NEW.wallet_id AND s.source_type='REDEMPTION';
  INSERT INTO public.loyalty_terminal_effect_claims_e30(
   source_kind,reservation_id,wallet_id,ledger_id,points,creation_xid)
  VALUES('REDEEM_LEDGER',reservation,NEW.wallet_id,NEW.id,NEW.points,pg_catalog.pg_current_xact_id());
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_terminal_claim_redeem_ledger_e30 AFTER INSERT ON public.loyalty_ledger
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_claim_redeem_ledger_e30();

CREATE FUNCTION public.loyalty_terminal_claim_redeem_alloc_e30() RETURNS TRIGGER
 LANGUAGE plpgsql SET search_path=pg_catalog,pg_temp AS $$
DECLARE reservation UUID;
BEGIN
 IF NEW.kind='REDEEM' THEN
  SELECT b.reservation_id INTO STRICT reservation
   FROM public.loyalty_ledger e
   JOIN public.loyalty_source_applications s ON s.id=e.source_application_id AND s.wallet_id=e.wallet_id AND s.source_type='REDEMPTION'
   JOIN public.loyalty_checkout_bindings b ON b.reservation_id::text=s.source_id
   WHERE e.id=NEW.ledger_id AND e.wallet_id=NEW.wallet_id AND e.movement='REDEEM';
  INSERT INTO public.loyalty_terminal_effect_claims_e30(
   source_kind,reservation_id,wallet_id,ledger_id,allocation_event_id,lot_id,points,creation_xid)
  VALUES('REDEEM_ALLOCATION',reservation,NEW.wallet_id,NEW.ledger_id,NEW.id,NEW.lot_id,NEW.points,pg_catalog.pg_current_xact_id());
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_terminal_claim_redeem_alloc_e30 AFTER INSERT ON public.loyalty_allocation_events
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_claim_redeem_alloc_e30();

-- Receipt/audit mutual deferred closure
CREATE FUNCTION public.loyalty_terminal_check_receipt_audit_e30() RETURNS TRIGGER
 LANGUAGE plpgsql SET search_path=pg_catalog,pg_temp AS $$
DECLARE a RECORD; r RECORD;
BEGIN
 IF TG_TABLE_NAME='loyalty_terminal_settlement_receipts_e30' THEN
  SELECT * INTO a FROM public.loyalty_terminal_settlement_audit_e30 WHERE command_id=NEW.command_id;
  IF NOT FOUND OR a.order_id IS DISTINCT FROM NEW.order_id OR a.reservation_id IS DISTINCT FROM NEW.reservation_id
   OR a.recorded_at IS DISTINCT FROM NEW.recorded_at OR a.creation_xid IS DISTINCT FROM NEW.creation_xid
   OR a.before_state IS DISTINCT FROM NEW.before_state OR a.before_revision IS DISTINCT FROM NEW.before_revision
   OR a.after_state IS DISTINCT FROM NEW.after_state OR a.after_revision IS DISTINCT FROM NEW.after_revision
   OR a.transition_revision IS DISTINCT FROM NEW.transition_revision OR a.witness_id IS DISTINCT FROM NEW.witness_id THEN
   RAISE EXCEPTION 'E30 receipt requires matching audit' USING ERRCODE='23514'; END IF;
 ELSIF TG_TABLE_NAME='loyalty_terminal_settlement_audit_e30' THEN
  SELECT * INTO r FROM public.loyalty_terminal_settlement_receipts_e30 WHERE command_id=NEW.command_id;
  IF NOT FOUND OR r.order_id IS DISTINCT FROM NEW.order_id OR r.reservation_id IS DISTINCT FROM NEW.reservation_id
   OR r.recorded_at IS DISTINCT FROM NEW.recorded_at OR r.creation_xid IS DISTINCT FROM NEW.creation_xid THEN
   RAISE EXCEPTION 'E30 audit requires matching receipt' USING ERRCODE='23514'; END IF;
  IF (SELECT count(*) FROM public.loyalty_terminal_settlement_audit_e30 WHERE command_id=NEW.command_id)<>1 THEN
   RAISE EXCEPTION 'E30 audit must be unique per command' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_loyalty_terminal_receipt_audit_e30 AFTER INSERT ON public.loyalty_terminal_settlement_receipts_e30
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_check_receipt_audit_e30();
CREATE CONSTRAINT TRIGGER trg_loyalty_terminal_audit_receipt_e30 AFTER INSERT ON public.loyalty_terminal_settlement_audit_e30
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_check_receipt_audit_e30();

-- Force trigger/DB-derived creation xid; never trust caller-supplied xid8.
CREATE FUNCTION public.loyalty_terminal_force_creation_xid_e30() RETURNS TRIGGER
 LANGUAGE plpgsql SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 NEW.creation_xid:=pg_catalog.pg_current_xact_id();
 RETURN NEW;
END $$;
ALTER FUNCTION public.loyalty_terminal_force_creation_xid_e30() OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_force_creation_xid_e30() FROM PUBLIC,storecore_runtime;
DO $$
DECLARE evidence TEXT;
BEGIN
 FOREACH evidence IN ARRAY ARRAY[
  'loyalty_terminal_settlement_receipts_e30',
  'loyalty_terminal_settlement_audit_e30',
  'loyalty_terminal_settlement_cases_e30',
  'loyalty_terminal_settlement_case_events_e30',
  'loyalty_terminal_effect_claims_e30'] LOOP
  EXECUTE format('CREATE TRIGGER trg_loyalty_terminal_force_xid_e30 BEFORE INSERT ON public.%I FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_force_creation_xid_e30()',evidence);
 END LOOP;
END $$;

-- Late-reason forge guard (receipt/case/event)
CREATE FUNCTION public.loyalty_terminal_reject_late_reason_e30() RETURNS TRIGGER
 LANGUAGE plpgsql SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF TG_TABLE_NAME='loyalty_terminal_settlement_receipts_e30' THEN
  IF NEW.case_reason IN ('LATE_CREDIT_AFTER_RELEASE','LATE_UNPAID_AFTER_COMMIT')
   OR COALESCE(NEW.result_json #>> '{snapshot,caseBefore,reason}','') IN ('LATE_CREDIT_AFTER_RELEASE','LATE_UNPAID_AFTER_COMMIT')
   OR COALESCE(NEW.result_json #>> '{snapshot,caseAfter,reason}','') IN ('LATE_CREDIT_AFTER_RELEASE','LATE_UNPAID_AFTER_COMMIT')
   OR COALESCE(NEW.result_json #>> '{caseBefore,reason}','') IN ('LATE_CREDIT_AFTER_RELEASE','LATE_UNPAID_AFTER_COMMIT')
   OR COALESCE(NEW.result_json #>> '{caseAfter,reason}','') IN ('LATE_CREDIT_AFTER_RELEASE','LATE_UNPAID_AFTER_COMMIT') THEN
   RAISE EXCEPTION 'E30 late conflict reasons require E33-L' USING ERRCODE='23514'; END IF;
 ELSIF TG_TABLE_NAME IN ('loyalty_terminal_settlement_cases_e30','loyalty_terminal_settlement_case_events_e30') THEN
  IF NEW.reason IN ('LATE_CREDIT_AFTER_RELEASE','LATE_UNPAID_AFTER_COMMIT') THEN
   RAISE EXCEPTION 'E30 late conflict reasons require E33-L' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_loyalty_terminal_receipt_late_e30 AFTER INSERT ON public.loyalty_terminal_settlement_receipts_e30
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_reject_late_reason_e30();
CREATE CONSTRAINT TRIGGER trg_loyalty_terminal_case_late_e30 AFTER INSERT ON public.loyalty_terminal_settlement_cases_e30
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_reject_late_reason_e30();
CREATE CONSTRAINT TRIGGER trg_loyalty_terminal_case_late_update_e30 AFTER UPDATE ON public.loyalty_terminal_settlement_cases_e30
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_reject_late_reason_e30();
CREATE CONSTRAINT TRIGGER trg_loyalty_terminal_case_event_late_e30 AFTER INSERT ON public.loyalty_terminal_settlement_case_events_e30
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_reject_late_reason_e30();

-- History/REDEEM <-> E30 receipt deferred closures
CREATE FUNCTION public.loyalty_terminal_check_history_effect_e30() RETURNS TRIGGER
 LANGUAGE plpgsql SET search_path=pg_catalog,pg_temp AS $$
DECLARE claim RECORD; receipt RECORD; redeem_ledgers BIGINT; redeem_allocs BIGINT; expected_allocs BIGINT;
BEGIN
 IF TG_TABLE_NAME='loyalty_reservation_history' THEN
  IF NEW.revision NOT IN (2,3) OR NEW.to_state NOT IN ('COMMITTED','RELEASED','RECONCILIATION_REQUIRED') THEN RETURN NULL; END IF;
  SELECT * INTO claim FROM public.loyalty_terminal_effect_claims_e30
   WHERE source_kind='RESERVATION_HISTORY' AND reservation_id=NEW.reservation_id AND history_revision=NEW.revision
     AND creation_xid=pg_catalog.pg_current_xact_id();
  IF NOT FOUND THEN RAISE EXCEPTION 'E30 history requires trigger claim' USING ERRCODE='23514'; END IF;
  SELECT * INTO receipt FROM public.loyalty_terminal_settlement_receipts_e30 r
   WHERE r.reservation_id=NEW.reservation_id AND r.outcome='APPLIED' AND r.transition_revision=NEW.revision
     AND r.creation_xid=pg_catalog.pg_current_xact_id() AND r.after_state=NEW.to_state
     AND r.before_revision=NEW.revision-1 AND r.after_revision=NEW.revision;
  IF NOT FOUND THEN RAISE EXCEPTION 'E30 history requires matching APPLIED receipt' USING ERRCODE='23514'; END IF;
  IF NEW.to_state='COMMITTED' THEN
   IF receipt.witness_id IS NULL THEN RAISE EXCEPTION 'COMMITTED history requires witness' USING ERRCODE='23514'; END IF;
   SELECT count(*) INTO redeem_ledgers FROM public.loyalty_terminal_effect_claims_e30
    WHERE source_kind='REDEEM_LEDGER' AND reservation_id=NEW.reservation_id AND creation_xid=pg_catalog.pg_current_xact_id();
   SELECT count(*) INTO redeem_allocs FROM public.loyalty_terminal_effect_claims_e30
    WHERE source_kind='REDEEM_ALLOCATION' AND reservation_id=NEW.reservation_id AND creation_xid=pg_catalog.pg_current_xact_id();
   SELECT count(*) INTO expected_allocs FROM public.loyalty_reservation_allocations WHERE reservation_id=NEW.reservation_id;
   IF redeem_ledgers<>1 OR redeem_allocs<>expected_allocs THEN
    RAISE EXCEPTION 'COMMITTED history requires exact REDEEM claims' USING ERRCODE='23514'; END IF;
   IF EXISTS(
    SELECT 1 FROM public.loyalty_reservation_allocations a
    WHERE a.reservation_id=NEW.reservation_id AND NOT EXISTS(
     SELECT 1 FROM public.loyalty_terminal_effect_claims_e30 c
     WHERE c.source_kind='REDEEM_ALLOCATION' AND c.reservation_id=a.reservation_id
       AND c.lot_id=a.lot_id AND c.points=a.points AND c.creation_xid=pg_catalog.pg_current_xact_id())
   ) THEN RAISE EXCEPTION 'COMMITTED history requires original-allocation REDEEM bijection' USING ERRCODE='23514'; END IF;
  ELSE
   IF EXISTS(SELECT 1 FROM public.loyalty_terminal_effect_claims_e30
             WHERE source_kind IN ('REDEEM_LEDGER','REDEEM_ALLOCATION') AND reservation_id=NEW.reservation_id
               AND creation_xid=pg_catalog.pg_current_xact_id()) THEN
    RAISE EXCEPTION 'non-COMMITTED history forbids REDEEM claims' USING ERRCODE='23514'; END IF;
   IF NEW.to_state='RELEASED' AND receipt.witness_id IS NULL THEN
    RAISE EXCEPTION 'RELEASED history requires witness' USING ERRCODE='23514'; END IF;
  END IF;
 ELSIF TG_TABLE_NAME='loyalty_ledger' THEN
  IF NEW.movement='REDEEM' AND NOT EXISTS(
   SELECT 1 FROM public.loyalty_terminal_effect_claims_e30 c
   JOIN public.loyalty_terminal_settlement_receipts_e30 r ON r.reservation_id=c.reservation_id
    AND r.outcome='APPLIED' AND r.after_state='COMMITTED' AND r.creation_xid=c.creation_xid
    AND r.transition_revision IS NOT NULL
   WHERE c.source_kind='REDEEM_LEDGER' AND c.ledger_id=NEW.id AND c.creation_xid=pg_catalog.pg_current_xact_id()
  ) THEN RAISE EXCEPTION 'REDEEM ledger requires matching E30 COMMITTED receipt' USING ERRCODE='23514'; END IF;
 ELSIF TG_TABLE_NAME='loyalty_allocation_events' THEN
  IF NEW.kind='REDEEM' AND NOT EXISTS(
   SELECT 1 FROM public.loyalty_terminal_effect_claims_e30 c
   JOIN public.loyalty_terminal_settlement_receipts_e30 r ON r.reservation_id=c.reservation_id
    AND r.outcome='APPLIED' AND r.after_state='COMMITTED' AND r.creation_xid=c.creation_xid
   WHERE c.source_kind='REDEEM_ALLOCATION' AND c.allocation_event_id=NEW.id AND c.creation_xid=pg_catalog.pg_current_xact_id()
  ) THEN RAISE EXCEPTION 'REDEEM allocation requires matching E30 COMMITTED receipt' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_loyalty_terminal_history_effect_e30 AFTER INSERT ON public.loyalty_reservation_history
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_check_history_effect_e30();
CREATE CONSTRAINT TRIGGER trg_loyalty_terminal_redeem_ledger_effect_e30 AFTER INSERT ON public.loyalty_ledger
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_check_history_effect_e30();
CREATE CONSTRAINT TRIGGER trg_loyalty_terminal_redeem_alloc_effect_e30 AFTER INSERT ON public.loyalty_allocation_events
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_check_history_effect_e30();

-- Inverse: reservation-changing APPLIED receipt requires matching history claim
CREATE FUNCTION public.loyalty_terminal_check_receipt_effect_e30() RETURNS TRIGGER
 LANGUAGE plpgsql SET search_path=pg_catalog,pg_temp AS $$
DECLARE history_claims BIGINT; redeem_ledgers BIGINT; redeem_allocs BIGINT; expected_allocs BIGINT;
BEGIN
 IF NEW.outcome<>'APPLIED' OR NEW.transition_revision IS NULL THEN RETURN NULL; END IF;
 SELECT count(*) INTO history_claims FROM public.loyalty_terminal_effect_claims_e30
  WHERE source_kind='RESERVATION_HISTORY' AND reservation_id=NEW.reservation_id
    AND history_revision=NEW.transition_revision AND creation_xid=pg_catalog.pg_current_xact_id()
    AND history_to_state=NEW.after_state;
 IF history_claims<>1 THEN RAISE EXCEPTION 'E30 transition receipt requires history claim' USING ERRCODE='23514'; END IF;
 IF NOT EXISTS(
  SELECT 1 FROM public.loyalty_reservation_history h
  WHERE h.reservation_id=NEW.reservation_id AND h.revision=NEW.transition_revision
    AND h.to_state=NEW.after_state AND h.from_state=NEW.before_state
    AND h.recorded_at=date_trunc('second',NEW.recorded_at)
 ) THEN RAISE EXCEPTION 'E30 transition receipt requires truncated history row' USING ERRCODE='23514'; END IF;
 IF NEW.creation_xid IS DISTINCT FROM pg_catalog.pg_current_xact_id() THEN
  RAISE EXCEPTION 'E30 receipt creation_xid must be current transaction' USING ERRCODE='23514'; END IF;
 IF NEW.after_state='COMMITTED' THEN
  IF NEW.witness_id IS NULL THEN RAISE EXCEPTION 'COMMITTED receipt requires witness' USING ERRCODE='23514'; END IF;
  SELECT count(*) INTO redeem_ledgers FROM public.loyalty_terminal_effect_claims_e30
   WHERE source_kind='REDEEM_LEDGER' AND reservation_id=NEW.reservation_id
     AND creation_xid=pg_catalog.pg_current_xact_id();
  SELECT count(*) INTO redeem_allocs FROM public.loyalty_terminal_effect_claims_e30
   WHERE source_kind='REDEEM_ALLOCATION' AND reservation_id=NEW.reservation_id
     AND creation_xid=pg_catalog.pg_current_xact_id();
  SELECT count(*) INTO expected_allocs FROM public.loyalty_reservation_allocations WHERE reservation_id=NEW.reservation_id;
  IF redeem_ledgers<>1 OR redeem_allocs<>expected_allocs THEN
   RAISE EXCEPTION 'COMMITTED receipt requires exact REDEEM claims' USING ERRCODE='23514'; END IF;
  IF EXISTS(
   SELECT 1 FROM public.loyalty_reservation_allocations a
   WHERE a.reservation_id=NEW.reservation_id AND NOT EXISTS(
    SELECT 1 FROM public.loyalty_terminal_effect_claims_e30 c
    WHERE c.source_kind='REDEEM_ALLOCATION' AND c.reservation_id=a.reservation_id
      AND c.lot_id=a.lot_id AND c.points=a.points AND c.creation_xid=pg_catalog.pg_current_xact_id())
  ) THEN RAISE EXCEPTION 'COMMITTED receipt requires original-allocation REDEEM bijection' USING ERRCODE='23514'; END IF;
 ELSIF NEW.after_state IN ('RELEASED','RECONCILIATION_REQUIRED') THEN
  IF EXISTS(SELECT 1 FROM public.loyalty_terminal_effect_claims_e30
            WHERE source_kind IN ('REDEEM_LEDGER','REDEEM_ALLOCATION') AND reservation_id=NEW.reservation_id
              AND creation_xid=pg_catalog.pg_current_xact_id()) THEN
   RAISE EXCEPTION 'non-COMMITTED receipt forbids REDEEM claims' USING ERRCODE='23514'; END IF;
  IF NEW.after_state='RELEASED' AND NEW.witness_id IS NULL THEN
   RAISE EXCEPTION 'RELEASED receipt requires witness' USING ERRCODE='23514'; END IF;
 END IF;
 -- xid alone cannot match two transition commands in one transaction
 IF (SELECT count(*) FROM public.loyalty_terminal_settlement_receipts_e30
     WHERE creation_xid=NEW.creation_xid AND outcome='APPLIED' AND transition_revision IS NOT NULL)>1 THEN
  RAISE EXCEPTION 'multiple transition receipts share creation xid' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_loyalty_terminal_receipt_effect_e30 AFTER INSERT ON public.loyalty_terminal_settlement_receipts_e30
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_terminal_check_receipt_effect_e30();


-- Observation rebuild helpers (owner-only)
CREATE FUNCTION public.loyalty_terminal_binding_hash_v1(p_reservation UUID,p_order BIGINT,p_payment BIGINT,p_bound_at TIMESTAMPTZ) RETURNS TEXT
 LANGUAGE sql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT SET search_path=pg_catalog,pg_temp AS $$
 SELECT public.loyalty_terminal_frame_hash_v1(ARRAY[
  'loyalty-checkout-binding-v1',p_reservation::text,p_order::text,p_payment::text,public.loyalty_terminal_instant_v1(p_bound_at)])
$$;
CREATE FUNCTION public.loyalty_terminal_reservation_hash_v1(p_reservation UUID,p_wallet BIGINT,p_fingerprint TEXT,p_points BIGINT,p_created TIMESTAMPTZ,p_expires TIMESTAMPTZ) RETURNS TEXT
 LANGUAGE sql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT SET search_path=pg_catalog,pg_temp AS $$
 SELECT public.loyalty_terminal_frame_hash_v1(ARRAY[
  'loyalty-reservation-v1',p_reservation::text,p_wallet::text,p_fingerprint,p_points::text,
  public.loyalty_terminal_instant_v1(p_created),public.loyalty_terminal_instant_v1(p_expires)])
$$;
CREATE FUNCTION public.loyalty_terminal_allocation_set_hash_v1(p_reservation UUID) RETURNS TEXT
 LANGUAGE plpgsql STABLE SECURITY INVOKER CALLED ON NULL INPUT SET search_path=pg_catalog,pg_temp AS $$
DECLARE frames TEXT[]:=ARRAY['loyalty-terminal-allocation-set-v1',p_reservation::text]; rec RECORD;
BEGIN
 FOR rec IN SELECT lot_id,points FROM public.loyalty_reservation_allocations WHERE reservation_id=p_reservation ORDER BY lot_id LOOP
  frames:=frames||ARRAY[rec.lot_id::text,rec.points::text];
 END LOOP;
 RETURN public.loyalty_terminal_frame_hash_v1(frames);
END $$;
CREATE FUNCTION public.loyalty_terminal_attempt_membership_hash_v1(p_order BIGINT,p_witness UUID) RETURNS TEXT
 LANGUAGE plpgsql STABLE SECURITY INVOKER CALLED ON NULL INPUT SET search_path=pg_catalog,pg_temp AS $$
DECLARE frames TEXT[]:=ARRAY['loyalty-terminal-attempt-membership-v1',p_order::text,p_witness::text]; rec RECORD;
BEGIN
 FOR rec IN SELECT attempt_id FROM public.loyalty_terminal_authority_attempts WHERE witness_id=p_witness AND order_id=p_order ORDER BY attempt_id LOOP
  frames:=frames||rec.attempt_id::text;
 END LOOP;
 RETURN public.loyalty_terminal_frame_hash_v1(frames);
END $$;
CREATE FUNCTION public.loyalty_terminal_release_disposition_hash_v1(p_order BIGINT,p_reservation UUID,p_application BIGINT,p_points BIGINT) RETURNS TEXT
 LANGUAGE sql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT SET search_path=pg_catalog,pg_temp AS $$
 SELECT public.loyalty_terminal_frame_hash_v1(ARRAY[
  'loyalty-terminal-release-disposition-v1',p_order::text,p_reservation::text,p_application::text,'VERIFIED_UNPAID',p_points::text])
$$;

CREATE FUNCTION public.loyalty_terminal_rebuild_observation_v1(p_order BIGINT,p_reservation UUID) RETURNS JSONB
 LANGUAGE plpgsql STABLE SECURITY INVOKER CALLED ON NULL INPUT SET search_path=pg_catalog,pg_temp AS $$
DECLARE binding RECORD; reservation RECORD; quote RECORD; fence RECORD;
 apps JSONB:='[]'::JSONB; inboxes JSONB:='[]'::JSONB; attempts JSONB:='[]'::JSONB; payments JSONB:='[]'::JSONB;
 transactions JSONB:='[]'::JSONB; reversals JSONB:='[]'::JSONB; incidents JSONB:='[]'::JSONB; fence_json JSONB;
 binding_hash TEXT; reservation_hash TEXT; obs JSONB; rec RECORD; inbox_ids BIGINT[]:=ARRAY[]::BIGINT[];
BEGIN
 SELECT * INTO STRICT binding FROM public.loyalty_checkout_bindings WHERE order_id=p_order AND reservation_id=p_reservation;
 SELECT * INTO STRICT reservation FROM public.loyalty_reservations WHERE id=p_reservation;
 SELECT * INTO STRICT quote FROM public.loyalty_quote_snapshots WHERE reservation_id=p_reservation;
 binding_hash:=public.loyalty_terminal_binding_hash_v1(binding.reservation_id,binding.order_id,binding.payment_id,binding.bound_at);
 reservation_hash:=public.loyalty_terminal_reservation_hash_v1(reservation.id,reservation.wallet_id,reservation.cart_fingerprint,reservation.points,reservation.created_at,reservation.expires_at);
 FOR rec IN SELECT a.* FROM public.mp_order_commercial_applications a WHERE a.order_id=p_order ORDER BY a.id LOOP
  apps:=apps||jsonb_build_array(jsonb_build_object(
   'id',rec.id::text,'transition',rec.transition,'inboxId',rec.inbox_id::text,'attemptId',rec.attempt_id::text,
   'providerOrderId',rec.provider_order_id,'currency',rec.confirmed_currency,'confirmed',rec.confirmed_amount::text,
   'appliedAt',public.loyalty_terminal_instant_v1(rec.applied_at)));
  IF NOT rec.inbox_id = ANY(inbox_ids) THEN inbox_ids:=inbox_ids||rec.inbox_id; END IF;
 END LOOP;
 FOR rec IN SELECT i.* FROM public.mp_order_notification_inbox i WHERE i.id = ANY(inbox_ids) ORDER BY i.id LOOP
  inboxes:=inboxes||jsonb_build_array(jsonb_build_object(
   'id',rec.id::text,'disposition',rec.disposition,'queryDataId',rec.query_data_id,'providerOrderCandidate',rec.provider_order_id_candidate));
 END LOOP;
 FOR rec IN SELECT t.* FROM public.mp_checkout_attempts t WHERE t.order_id=p_order ORDER BY t.id LOOP
  attempts:=attempts||jsonb_build_array(jsonb_build_object(
   'id',rec.id::text,'paymentId',rec.payment_id::text,'state',rec.state,
   'providerOrderId',COALESCE(to_jsonb(rec.provider_order_id),'null'::JSONB),'currency',rec.currency,'amount',rec.amount::text));
 END LOOP;
 FOR rec IN SELECT p.* FROM public.payments p WHERE p.order_id=p_order ORDER BY p.id LOOP
  payments:=payments||jsonb_build_array(jsonb_build_object(
   'id',rec.id::text,'orderId',rec.order_id::text,'provider',rec.provider,'externalReference',rec.external_reference,
   'providerPaymentId',COALESCE(to_jsonb(rec.provider_payment_id),'null'::JSONB),'status',rec.status,'currency',rec.currency,'amount',rec.amount::text));
 END LOOP;
 FOR rec IN SELECT x.* FROM public.mp_order_payment_transactions x
  JOIN public.mp_checkout_attempts t ON t.id=x.attempt_id WHERE t.order_id=p_order ORDER BY x.id LOOP
  transactions:=transactions||jsonb_build_array(jsonb_build_object(
   'id',rec.id::text,'attemptId',rec.attempt_id::text,'providerPaymentId',rec.provider_payment_id,
   'providerOrderId',rec.provider_order_id,'status',rec.status,'detail',COALESCE(to_jsonb(rec.status_detail),'null'::JSONB),
   'total',rec.amount_total::text,'paid',rec.amount_paid::text,'currency','ARS'));
 END LOOP;
 FOR rec IN SELECT r.* FROM public.mp_order_reversal_cases r
  JOIN public.mp_checkout_attempts t ON t.id=r.attempt_id WHERE t.order_id=p_order ORDER BY r.id LOOP
  reversals:=reversals||jsonb_build_array(jsonb_build_object(
   'id',rec.id::text,'attemptId',rec.attempt_id::text,'providerOrderId',rec.provider_order_id,
   'providerPaymentId',COALESCE(to_jsonb(rec.provider_payment_id),'null'::JSONB),
   'refundId',COALESCE(to_jsonb(rec.provider_refund_id),'null'::JSONB),
   'chargebackId',COALESCE(to_jsonb(rec.provider_chargeback_id),'null'::JSONB),'kind',rec.kind,'review',rec.review_status));
 END LOOP;
 FOR rec IN SELECT i.* FROM public.mp_order_incidents i WHERE i.order_id=p_order ORDER BY i.id LOOP
  incidents:=incidents||jsonb_build_array(jsonb_build_object(
   'id',rec.id::text,'attemptId',COALESCE(to_jsonb(rec.attempt_id),'null'::JSONB),'orderId',rec.order_id::text,
   'kind',rec.kind,'review',rec.review_status));
 END LOOP;
 SELECT * INTO fence FROM public.loyalty_unpaid_retry_fences WHERE order_id=p_order;
 IF FOUND THEN
  fence_json:=jsonb_build_object('orderId',fence.order_id::text,'reservationId',fence.reservation_id::text,'applicationId',fence.application_id::text);
 ELSE fence_json:='null'::JSONB; END IF;
 obs:=jsonb_build_object(
  'orderId',p_order::text,
  'binding',jsonb_build_object('orderId',p_order::text,'reservationId',p_reservation::text,
   'bindingHash',binding_hash,'quoteHash',quote.snapshot_hash,'reservationHash',reservation_hash),
  'applications',apps,'inboxes',inboxes,'attempts',attempts,'payments',payments,
  'transactions',transactions,'reversals',reversals,'incidents',incidents,'fence',fence_json);
 IF public.loyalty_terminal_observation_hash_v1(obs) IS NULL THEN RETURN NULL; END IF;
 RETURN obs;
END $$;


CREATE FUNCTION public.loyalty_terminal_final_evidence_hash_v1(p_order BIGINT) RETURNS TEXT
 LANGUAGE plpgsql STABLE SECURITY INVOKER CALLED ON NULL INPUT SET search_path=pg_catalog,pg_temp AS $$
DECLARE s RECORD; line RECORD; fields TEXT[]; n BIGINT:=0; subtotal NUMERIC:=0; earning NUMERIC:=0;
BEGIN
 SELECT * INTO STRICT s FROM public.loyalty_order_snapshots WHERE order_id=p_order;
 IF s.availability<>'AVAILABLE' OR s.final_earning_minor IS NULL THEN RETURN NULL; END IF;
 -- Closed LoyaltyFinalEvidence / V50 framing (loyalty-final-evidence-v1 + lines).
 fields:=ARRAY[
  'loyalty-final-evidence-v1',s.cart_fingerprint,s.snapshot_revision::text,'loyalty-policy-v1',COALESCE(s.quote_hash,''),
  s.net_subtotal_minor::text,s.shipping_minor::text,s.total_minor::text,s.final_earning_minor::text];
 FOR line IN
  SELECT l.*,i.order_id item_order,i.variant_id item_variant,i.quantity item_quantity,
   p.currency profile_currency,p.classification profile_classification,p.merchandise_unit_minor,p.excluded_tax_unit_minor,
   p.evidence_kind,p.source_reference,p.admin_command_id,p.recorded_at profile_recorded
  FROM public.loyalty_order_lines l
  JOIN public.order_items i ON i.id=l.order_item_id
  JOIN public.catalog_loyalty_price_profiles p ON p.id=l.profile_id AND p.variant_id=l.variant_id AND p.revision=l.profile_revision
  WHERE l.order_id=p_order ORDER BY l.order_item_id LOOP
  n:=n+1; subtotal:=subtotal+line.payable_minor; earning:=earning+line.final_earning_minor;
  IF line.item_order<>p_order OR line.item_variant<>line.variant_id OR line.item_quantity<>line.quantity THEN RETURN NULL; END IF;
  fields:=fields||ARRAY[
   line.order_item_id::text,line.cart_item_id::text,line.variant_id::text,line.quantity::text,
   line.original_unit_minor::text,line.effective_unit_minor::text,line.existing_discount_state,
   line.profile_id::text,line.profile_revision::text,line.profile_currency,line.classification,
   line.evidence_kind,line.source_reference,line.admin_command_id::text,public.loyalty_projection_instant(line.profile_recorded),
   line.gross_minor::text,line.merchandise_minor::text,line.excluded_tax_minor::text,line.eligible_minor::text,
   line.allocated_discount_minor::text,line.payable_minor::text,line.final_earning_minor::text];
 END LOOP;
 IF n=0 OR n<>(SELECT count(*) FROM public.order_items WHERE order_id=p_order)
  OR n<>(SELECT count(*) FROM public.loyalty_order_lines WHERE order_id=p_order)
  OR subtotal<>s.net_subtotal_minor OR earning<>s.final_earning_minor THEN RETURN NULL; END IF;
 RETURN public.loyalty_projection_hash(fields);
END $$;

CREATE OR REPLACE FUNCTION public.loyalty_terminal_settle_v1(p_request JSONB) RETURNS JSONB
 LANGUAGE plpgsql SECURITY DEFINER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE
 context RECORD; binding RECORD; existing RECORD; ord RECORD; reservation RECORD; state RECORD; wallet RECORD;
 checkout RECORD; quote RECORD; case_row RECORD; application RECORD; attempt RECORD; payment RECORD; inbox RECORD;
 witness RECORD; obs JSONB; settle_obs_hash TEXT; settle_request_hash TEXT; settle_command UUID; settle_order BIGINT; settle_reservation UUID;
 request_kind TEXT; source_kind TEXT; settle_application BIGINT; settle_case UUID; expected_case_rev BIGINT;
 expected_rev BIGINT; settle_observed_at TIMESTAMPTZ; truncated TIMESTAMPTZ; result_json JSONB; snapshot JSONB;
 case_before JSONB; case_after JSONB; settle_rejection TEXT; case_reason TEXT; authority TEXT; recovery TEXT:='SUPPORTED_ZERO';
 selected BIGINT; issued BIGINT:=0; earning_kind TEXT:='NONE'; wallet_effect TEXT:='NONE';
 before_wallet BIGINT; after_wallet BIGINT; settle_witness UUID; redeem_ledger BIGINT; earn_ledger BIGINT; earn_lot BIGINT; source_id UUID;
 alloc RECORD; lot RECORD; partition RECORD; released BIGINT; fence_hash TEXT; membership_hash TEXT;
 allocation_hash TEXT; release_proof JSONB; commit_proof JSONB; wallet_json JSONB; final_hash TEXT;
 next_rev BIGINT; transition_rev BIGINT; before_state TEXT; after_state TEXT; settle_outcome TEXT; in_flight BOOLEAN;
 new_case_id UUID; case_rev BIGINT; open_case BOOLEAN:=FALSE; reopen_reason TEXT;
 authority_fields TEXT[]; attempt_row_id BIGINT; expire_total BIGINT:=0; expire_ledger BIGINT;
 credit_count BIGINT; unpaid_app_count BIGINT; credit_application_id BIGINT;
BEGIN
 -- Strict envelope before any receipt
 IF p_request IS NULL OR pg_catalog.jsonb_typeof(p_request) IS DISTINCT FROM 'object' THEN
  RAISE EXCEPTION 'INVALID_LOYALTY_TERMINAL_REQUEST' USING ERRCODE='22023'; END IF;
 settle_request_hash:=public.loyalty_terminal_request_hash_v1(p_request);
 IF settle_request_hash IS NULL THEN RAISE EXCEPTION 'INVALID_LOYALTY_TERMINAL_REQUEST' USING ERRCODE='22023'; END IF;

 SELECT * INTO STRICT context FROM public.loyalty_admission_context('TERMINAL_SETTLE');
 IF context.configuration_state NOT IN ('ACTIVE','READ_ONLY','PAUSED','ERROR','DISABLED')
  OR context.kill_state IS DISTINCT FROM 'CLEAR' THEN
  RAISE EXCEPTION 'LOYALTY_ADMISSION_DENIED' USING ERRCODE='42501'; END IF;

 settle_command:=(p_request->>'commandId')::UUID;
 settle_order:=(p_request->>'orderId')::BIGINT;
 settle_reservation:=(p_request->>'reservationId')::UUID;
 request_kind:=p_request->>'requestKind';
 source_kind:=p_request->>'sourceKind';
 expected_rev:=(p_request->>'expectedReservationRevision')::BIGINT;
 IF p_request->>'applicationId' IS NULL OR p_request->'applicationId'='null'::JSONB THEN settle_application:=NULL;
 ELSE settle_application:=(p_request->>'applicationId')::BIGINT; END IF;
 IF p_request->>'caseId' IS NULL OR p_request->'caseId'='null'::JSONB THEN settle_case:=NULL; expected_case_rev:=NULL;
 ELSE settle_case:=(p_request->>'caseId')::UUID; expected_case_rev:=(p_request->>'expectedCaseRevision')::BIGINT; END IF;

 PERFORM pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(settle_command::text,0));
 SELECT * INTO binding FROM public.loyalty_command_bindings b WHERE b.command_id=settle_command;
 IF FOUND THEN
  IF ROW(binding.realm,binding.actor_id,binding.operation,binding.aggregate_type,binding.aggregate_ref,binding.request_hash)
     IS DISTINCT FROM ROW('SYSTEM'::varchar,1::bigint,'TERMINAL_SETTLE'::varchar,'ORDER'::varchar,settle_order::text,settle_request_hash) THEN
   RAISE EXCEPTION 'LOYALTY_TERMINAL_IDEMPOTENCY_CONFLICT' USING ERRCODE='23505'; END IF;
  SELECT r.result_json INTO STRICT result_json FROM public.loyalty_terminal_settlement_receipts_e30 r WHERE r.command_id=settle_command;
  RETURN result_json;
 END IF;

 -- Lock order
 SELECT * INTO ord FROM public.orders o WHERE o.id=settle_order FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'LOYALTY_TERMINAL_ORDER_NOT_FOUND' USING ERRCODE='22023'; END IF;
 PERFORM t.id FROM public.mp_checkout_attempts t WHERE t.order_id=settle_order ORDER BY t.id FOR UPDATE;
 PERFORM p.id FROM public.payments p WHERE p.order_id=settle_order ORDER BY p.id FOR UPDATE;
 PERFORM a.id FROM public.mp_order_commercial_applications a WHERE a.order_id=settle_order ORDER BY a.id FOR UPDATE;
 PERFORM i.id FROM public.mp_order_notification_inbox i
  WHERE i.id IN (SELECT a.inbox_id FROM public.mp_order_commercial_applications a WHERE a.order_id=settle_order)
  ORDER BY i.id FOR UPDATE;
 PERFORM r.id FROM public.mp_order_reversal_cases r
  WHERE r.attempt_id IN (SELECT t.id FROM public.mp_checkout_attempts t WHERE t.order_id=settle_order)
  ORDER BY r.id FOR UPDATE;
 PERFORM i.id FROM public.mp_order_incidents i WHERE i.order_id=settle_order ORDER BY i.id FOR UPDATE;
 PERFORM f.order_id FROM public.loyalty_unpaid_retry_fences f WHERE f.order_id=settle_order FOR UPDATE;
 PERFORM b.reservation_id FROM public.loyalty_checkout_bindings b WHERE b.order_id=settle_order AND b.reservation_id=settle_reservation FOR UPDATE;

 -- Wallet before reservation/state/case/lots (matches V45/V46 and E32/E33 lock list).
 SELECT * INTO STRICT wallet FROM public.loyalty_wallets w
  WHERE w.id=(SELECT r.wallet_id FROM public.loyalty_reservations r WHERE r.id=settle_reservation)
  FOR UPDATE;
 SELECT * INTO STRICT reservation FROM public.loyalty_reservations r WHERE r.id=settle_reservation FOR UPDATE;
 SELECT * INTO STRICT state FROM public.loyalty_reservation_states s WHERE s.reservation_id=settle_reservation FOR UPDATE;
 SELECT * INTO case_row FROM public.loyalty_terminal_settlement_cases_e30 c WHERE c.reservation_id=settle_reservation FOR UPDATE;
 PERFORM l.id FROM public.loyalty_lots l JOIN public.loyalty_lot_partitions p ON p.lot_id=l.id
  WHERE l.wallet_id=wallet.id ORDER BY l.id FOR UPDATE OF l,p;
 PERFORM a.lot_id FROM public.loyalty_reservation_allocations a WHERE a.reservation_id=settle_reservation ORDER BY a.lot_id FOR UPDATE;

 -- Post-wait reread
 settle_observed_at:=pg_catalog.clock_timestamp();
 SELECT * INTO STRICT ord FROM public.orders o WHERE o.id=settle_order;
 SELECT * INTO STRICT reservation FROM public.loyalty_reservations r WHERE r.id=settle_reservation;
 SELECT * INTO STRICT wallet FROM public.loyalty_wallets w WHERE w.id=reservation.wallet_id;
 SELECT * INTO STRICT state FROM public.loyalty_reservation_states s WHERE s.reservation_id=settle_reservation;
 SELECT * INTO checkout FROM public.loyalty_checkout_bindings b WHERE b.order_id=settle_order AND b.reservation_id=settle_reservation;
 IF NOT FOUND THEN RAISE EXCEPTION 'LOYALTY_TERMINAL_BINDING_MISSING' USING ERRCODE='23514'; END IF;
 SELECT * INTO STRICT quote FROM public.loyalty_quote_snapshots q WHERE q.reservation_id=settle_reservation;
 SELECT * INTO case_row FROM public.loyalty_terminal_settlement_cases_e30 c WHERE c.reservation_id=settle_reservation;
 truncated:=date_trunc('second',settle_observed_at);

 -- Terminal probe after replay check
 IF state.state IN ('COMMITTED','RELEASED') THEN
  RAISE EXCEPTION 'LOYALTY_TERMINAL_STATE_REFUSED' USING ERRCODE='22023'; END IF;
 IF request_kind='BOUND_SETTLEMENT' THEN
  IF state.state<>'PAYMENT_PENDING' OR state.revision<>1 OR expected_rev<>1 THEN
   RAISE EXCEPTION 'LOYALTY_TERMINAL_STATE_MISMATCH' USING ERRCODE='22023'; END IF;
 ELSIF request_kind='BOUND_RECHECK' THEN
  IF state.state<>'RECONCILIATION_REQUIRED' OR state.revision<>2 OR expected_rev<>2 OR case_row.id IS NULL THEN
   RAISE EXCEPTION 'LOYALTY_TERMINAL_STATE_MISMATCH' USING ERRCODE='22023'; END IF;
 ELSE RAISE EXCEPTION 'INVALID_LOYALTY_TERMINAL_REQUEST' USING ERRCODE='22023'; END IF;

 obs:=public.loyalty_terminal_rebuild_observation_v1(settle_order,settle_reservation);
 IF obs IS NULL THEN RAISE EXCEPTION 'LOYALTY_TERMINAL_OBSERVATION_INVALID' USING ERRCODE='23514'; END IF;
 settle_obs_hash:=public.loyalty_terminal_observation_hash_v1(obs);
 IF settle_obs_hash IS DISTINCT FROM p_request->>'observationHash' THEN
  settle_rejection:='STALE_OBSERVATION';
  IF request_kind='BOUND_RECHECK' THEN
   case_before:=jsonb_build_object('id',case_row.id::text,'orderId',case_row.order_id::text,'reservationId',case_row.reservation_id::text,
    'state',case_row.state,'reason',case_row.reason,'resolution',COALESCE(case_row.resolution,'NONE'),
    'revision',case_row.revision::text,'observationHash',case_row.observation_hash);
   case_after:=case_before;
  ELSE case_before:='null'::JSONB; case_after:='null'::JSONB; END IF;
  result_json:=jsonb_build_object('kind','loyalty-bound-terminal-command-result-v1','schema',1,'commandId',settle_command::text,
   'requestHash',settle_request_hash,'outcome','REJECTED','rejection',settle_rejection,'snapshot','null'::JSONB,
   'caseBefore',case_before,'caseAfter',case_after,'recordedAt',public.loyalty_terminal_instant_v1(settle_observed_at));
  IF public.loyalty_terminal_result_wire_v1(result_json,p_request) IS NULL THEN
   RAISE EXCEPTION 'LOYALTY_TERMINAL_RESULT_INVALID' USING ERRCODE='23514'; END IF;
  INSERT INTO public.loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash)
   VALUES(settle_command,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',settle_order::text,settle_request_hash);
  INSERT INTO public.loyalty_terminal_settlement_receipts_e30(
   command_id,order_id,reservation_id,request_kind,request_hash,observation_hash,outcome,rejection,request_json,result_json,recorded_at,creation_xid)
  VALUES(settle_command,settle_order,settle_reservation,request_kind,settle_request_hash,p_request->>'observationHash','REJECTED',settle_rejection,p_request,result_json,settle_observed_at,pg_catalog.pg_current_xact_id());
  INSERT INTO public.loyalty_terminal_settlement_audit_e30(command_id,order_id,reservation_id,recorded_at,creation_xid)
  VALUES(settle_command,settle_order,settle_reservation,settle_observed_at,pg_catalog.pg_current_xact_id());
  RETURN result_json;
 END IF;

 -- Recheck rejections against existing OPEN case
 IF request_kind='BOUND_RECHECK' THEN
  IF case_row.id IS DISTINCT FROM settle_case THEN RAISE EXCEPTION 'LOYALTY_TERMINAL_CASE_MISMATCH' USING ERRCODE='22023'; END IF;
  IF case_row.revision IS DISTINCT FROM expected_case_rev THEN
   settle_rejection:='STALE_CASE';
   case_before:=jsonb_build_object('id',case_row.id::text,'orderId',case_row.order_id::text,'reservationId',case_row.reservation_id::text,
    'state',case_row.state,'reason',case_row.reason,'resolution',COALESCE(case_row.resolution,'NONE'),
    'revision',case_row.revision::text,'observationHash',case_row.observation_hash);
   result_json:=jsonb_build_object('kind','loyalty-bound-terminal-command-result-v1','schema',1,'commandId',settle_command::text,
    'requestHash',settle_request_hash,'outcome','REJECTED','rejection',settle_rejection,'snapshot','null'::JSONB,
    'caseBefore',case_before,'caseAfter',case_before,'recordedAt',public.loyalty_terminal_instant_v1(settle_observed_at));
   INSERT INTO public.loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash)
    VALUES(settle_command,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',settle_order::text,settle_request_hash);
   INSERT INTO public.loyalty_terminal_settlement_receipts_e30(
    command_id,order_id,reservation_id,request_kind,request_hash,observation_hash,outcome,rejection,request_json,result_json,case_id,recorded_at,creation_xid)
   VALUES(settle_command,settle_order,settle_reservation,request_kind,settle_request_hash,settle_obs_hash,'REJECTED',settle_rejection,p_request,result_json,settle_case,settle_observed_at,pg_catalog.pg_current_xact_id());
   INSERT INTO public.loyalty_terminal_settlement_audit_e30(command_id,order_id,reservation_id,recorded_at,creation_xid)
   VALUES(settle_command,settle_order,settle_reservation,settle_observed_at,pg_catalog.pg_current_xact_id());
   RETURN result_json;
  END IF;
  IF case_row.observation_hash=settle_obs_hash THEN
   settle_rejection:='UNCHANGED';
   case_before:=jsonb_build_object('id',case_row.id::text,'orderId',case_row.order_id::text,'reservationId',case_row.reservation_id::text,
    'state',case_row.state,'reason',case_row.reason,'resolution',COALESCE(case_row.resolution,'NONE'),
    'revision',case_row.revision::text,'observationHash',case_row.observation_hash);
   result_json:=jsonb_build_object('kind','loyalty-bound-terminal-command-result-v1','schema',1,'commandId',settle_command::text,
    'requestHash',settle_request_hash,'outcome','REJECTED','rejection',settle_rejection,'snapshot','null'::JSONB,
    'caseBefore',case_before,'caseAfter',case_before,'recordedAt',public.loyalty_terminal_instant_v1(settle_observed_at));
   INSERT INTO public.loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash)
    VALUES(settle_command,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',settle_order::text,settle_request_hash);
   INSERT INTO public.loyalty_terminal_settlement_receipts_e30(
    command_id,order_id,reservation_id,request_kind,request_hash,observation_hash,outcome,rejection,request_json,result_json,case_id,recorded_at,creation_xid)
   VALUES(settle_command,settle_order,settle_reservation,request_kind,settle_request_hash,settle_obs_hash,'REJECTED',settle_rejection,p_request,result_json,settle_case,settle_observed_at,pg_catalog.pg_current_xact_id());
   INSERT INTO public.loyalty_terminal_settlement_audit_e30(command_id,order_id,reservation_id,recorded_at,creation_xid)
   VALUES(settle_command,settle_order,settle_reservation,settle_observed_at,pg_catalog.pg_current_xact_id());
   RETURN result_json;
  END IF;
 END IF;

 selected:=reservation.points;
 -- Recovery admission: allow REDEEM; unsupported unknown movements => UNSUPPORTED
 IF wallet.owner_realm<>'CUSTOMER' OR wallet.policy_version<>'loyalty-policy-v1' OR wallet.revision=9223372036854775807
  OR EXISTS(SELECT 1 FROM public.loyalty_ledger e WHERE e.wallet_id=wallet.id
            AND e.movement NOT IN ('EARN','MANUAL_ADJUSTMENT','EXPIRE','REDEEM')) THEN
  recovery:='UNSUPPORTED';
 END IF;

 -- Uncertain / live / recoverable remote work refuses verified-unpaid release (RED item 8).
 in_flight:=EXISTS(
  SELECT 1 FROM public.mp_checkout_attempts t WHERE t.order_id=settle_order AND t.state IN (
   'CREATED','POSTING','RECOVERY_REQUIRED','READY_FOR_REDIRECT','AWAITING_RESULT','QUARANTINED'));

 -- Order-wide authority (LoyaltyTerminalAuthorityPolicy): not caller-selected alone.
 SELECT count(*) INTO STRICT credit_count FROM public.mp_order_commercial_applications
  WHERE order_id=settle_order AND transition='PAYMENT_ACCREDITED';
 SELECT count(*) INTO STRICT unpaid_app_count FROM public.mp_order_commercial_applications
  WHERE order_id=settle_order AND transition IN ('PAYMENT_CANCELLED','PAYMENT_REJECTED');
 IF source_kind='NO_APPLICATION' THEN
  IF EXISTS(SELECT 1 FROM public.mp_order_commercial_applications WHERE order_id=settle_order) THEN
   case_reason:='AUTHORITY_CONFLICT'; authority:='PENDING';
  ELSE case_reason:='AUTHORITY_PENDING'; authority:='PENDING'; END IF;
 ELSIF source_kind='CONTRADICTORY_SET' OR credit_count>1 OR (credit_count=1 AND unpaid_app_count>0) THEN
  case_reason:='AUTHORITY_CONFLICT'; authority:='PENDING';
 ELSIF source_kind='APPLICATION' THEN
  IF EXISTS(SELECT 1 FROM public.mp_order_reversal_cases r JOIN public.mp_checkout_attempts t ON t.id=r.attempt_id WHERE t.order_id=settle_order)
   OR EXISTS(SELECT 1 FROM public.payments p WHERE p.order_id=settle_order AND p.status IN ('REFUNDED','CHARGED_BACK'))
   OR EXISTS(SELECT 1 FROM public.mp_order_incidents i WHERE i.order_id=settle_order
             AND i.review_status IN ('OPEN','UNDER_REVIEW')) THEN
   case_reason:='AUTHORITY_CONFLICT'; authority:='PENDING';
  ELSIF credit_count=1 THEN
   SELECT id INTO STRICT credit_application_id FROM public.mp_order_commercial_applications
    WHERE order_id=settle_order AND transition='PAYMENT_ACCREDITED';
   IF settle_application IS DISTINCT FROM credit_application_id THEN
    case_reason:='AUTHORITY_CONFLICT'; authority:='PENDING';
   ELSE
    SELECT * INTO STRICT application FROM public.mp_order_commercial_applications WHERE id=credit_application_id;
    SELECT * INTO STRICT attempt FROM public.mp_checkout_attempts WHERE id=application.attempt_id AND order_id=settle_order;
    SELECT * INTO STRICT payment FROM public.payments WHERE id=attempt.payment_id AND order_id=settle_order;
    SELECT * INTO STRICT inbox FROM public.mp_order_notification_inbox WHERE id=application.inbox_id;
    -- Amount/currency disagreement is AUTHORITY_CONFLICT (reconciliation receipt), not a bare abort.
    IF attempt.currency IS DISTINCT FROM 'ARS' OR payment.currency IS DISTINCT FROM 'ARS'
     OR attempt.amount IS DISTINCT FROM ord.total OR payment.amount IS DISTINCT FROM ord.total
     OR application.confirmed_currency IS DISTINCT FROM 'ARS'
     OR public.loyalty_terminal_ars_minor_v1(application.confirmed_amount,'ARS')
        IS DISTINCT FROM public.loyalty_terminal_ars_minor_v1(ord.total,'ARS') THEN
     case_reason:='AUTHORITY_CONFLICT'; authority:='PENDING';
    ELSIF attempt.state='ACCREDITED' AND payment.status='APPROVED'
     AND application.applied_at<=settle_observed_at
     AND inbox.disposition='PROCESSABLE'
     AND attempt.provider_order_id IS NOT DISTINCT FROM application.provider_order_id
     AND inbox.provider_order_id_candidate IS NOT DISTINCT FROM application.provider_order_id
     AND inbox.query_data_id IS NOT DISTINCT FROM application.provider_order_id
     AND (SELECT count(*) FROM public.mp_order_commercial_applications a WHERE a.attempt_id=attempt.id)=1
     AND NOT EXISTS(SELECT 1 FROM public.payments p WHERE p.order_id=settle_order
                    AND NOT EXISTS(SELECT 1 FROM public.mp_checkout_attempts t WHERE t.payment_id=p.id AND t.order_id=settle_order))
     AND NOT EXISTS(
      SELECT 1 FROM public.mp_checkout_attempts t WHERE t.order_id=settle_order AND t.id<>attempt.id AND (
       (SELECT count(*) FROM public.mp_order_commercial_applications a WHERE a.attempt_id=t.id)<>1
       OR NOT EXISTS(
        SELECT 1 FROM public.mp_order_commercial_applications a
        JOIN public.mp_order_notification_inbox i ON i.id=a.inbox_id
        WHERE a.attempt_id=t.id AND a.order_id=settle_order AND a.transition IN ('PAYMENT_CANCELLED','PAYMENT_REJECTED')
          AND a.confirmed_amount=0 AND a.applied_at<=settle_observed_at AND t.state='TERMINAL_UNPAID_VERIFIED'
          AND t.currency='ARS' AND t.amount=ord.total
          AND i.disposition='PROCESSABLE'
          AND t.provider_order_id IS NOT DISTINCT FROM a.provider_order_id
          AND i.provider_order_id_candidate IS NOT DISTINCT FROM a.provider_order_id
          AND i.query_data_id IS NOT DISTINCT FROM a.provider_order_id)))
     AND NOT EXISTS(
      SELECT 1 FROM public.payments p WHERE p.order_id=settle_order AND p.id IS DISTINCT FROM payment.id
        AND p.status NOT IN ('REJECTED','CANCELLED'))
     AND NOT EXISTS(
      SELECT 1 FROM public.payments p WHERE p.order_id=settle_order AND p.id IS DISTINCT FROM payment.id
        AND EXISTS(
         SELECT 1 FROM LATERAL (
          SELECT a.transition FROM public.mp_checkout_attempts t
          JOIN public.mp_order_commercial_applications a ON a.attempt_id=t.id AND a.order_id=settle_order
          WHERE t.payment_id=p.id AND t.order_id=settle_order
          ORDER BY a.applied_at DESC, a.id DESC LIMIT 1
         ) latest
         WHERE (latest.transition='PAYMENT_CANCELLED' AND p.status IS DISTINCT FROM 'CANCELLED')
            OR (latest.transition='PAYMENT_REJECTED' AND p.status IS DISTINCT FROM 'REJECTED'))) THEN
     authority:='ACCREDITED';
    ELSE case_reason:='AUTHORITY_PENDING'; authority:='PENDING'; END IF;
   END IF;
  ELSIF credit_count=0 THEN
   -- Domain source is the latest unpaid application (applied_at, then id), not an arbitrary request pointer.
   SELECT id INTO credit_application_id FROM public.mp_order_commercial_applications
    WHERE order_id=settle_order AND transition IN ('PAYMENT_CANCELLED','PAYMENT_REJECTED')
    ORDER BY applied_at DESC, id DESC LIMIT 1;
   IF credit_application_id IS NULL THEN case_reason:='AUTHORITY_PENDING'; authority:='PENDING';
   ELSIF settle_application IS DISTINCT FROM credit_application_id THEN
    case_reason:='AUTHORITY_CONFLICT'; authority:='PENDING';
   ELSE
    SELECT * INTO STRICT application FROM public.mp_order_commercial_applications WHERE id=credit_application_id;
    SELECT * INTO STRICT attempt FROM public.mp_checkout_attempts WHERE id=application.attempt_id AND order_id=settle_order;
    SELECT * INTO STRICT payment FROM public.payments WHERE id=attempt.payment_id AND order_id=settle_order;
    SELECT * INTO STRICT inbox FROM public.mp_order_notification_inbox WHERE id=application.inbox_id;
    -- Fence requires the fenced attempt's payment to be the checkout binding payment; classify before release.
    IF payment.id IS DISTINCT FROM checkout.payment_id THEN
     case_reason:='AUTHORITY_CONFLICT'; authority:='PENDING';
    ELSIF application.transition NOT IN ('PAYMENT_CANCELLED','PAYMENT_REJECTED')
     OR attempt.state<>'TERMINAL_UNPAID_VERIFIED' OR application.confirmed_amount<>0
     OR application.applied_at>settle_observed_at
     OR inbox.disposition IS DISTINCT FROM 'PROCESSABLE'
     OR attempt.provider_order_id IS DISTINCT FROM application.provider_order_id
     OR inbox.provider_order_id_candidate IS DISTINCT FROM application.provider_order_id
     OR inbox.query_data_id IS DISTINCT FROM application.provider_order_id
     OR attempt.currency IS DISTINCT FROM 'ARS' OR payment.currency IS DISTINCT FROM 'ARS'
     OR attempt.amount IS DISTINCT FROM ord.total OR payment.amount IS DISTINCT FROM ord.total
     OR (application.transition='PAYMENT_CANCELLED' AND payment.status IS DISTINCT FROM 'CANCELLED')
     OR (application.transition='PAYMENT_REJECTED' AND payment.status IS DISTINCT FROM 'REJECTED') THEN
     case_reason:='AUTHORITY_PENDING'; authority:='PENDING';
    ELSIF in_flight OR EXISTS(SELECT 1 FROM public.mp_checkout_attempts t WHERE t.order_id=settle_order AND t.state='ACCREDITED') THEN
     case_reason:='PAYMENT_IN_FLIGHT'; authority:='PENDING';
    ELSIF EXISTS(SELECT 1 FROM public.mp_order_commercial_applications a WHERE a.order_id=settle_order AND a.applied_at>settle_observed_at)
     OR EXISTS(SELECT 1 FROM public.mp_checkout_attempts t WHERE t.order_id=settle_order AND (
           (SELECT count(*) FROM public.mp_order_commercial_applications a WHERE a.attempt_id=t.id)<>1
           OR NOT EXISTS(
            SELECT 1 FROM public.mp_order_commercial_applications a
            JOIN public.mp_order_notification_inbox i ON i.id=a.inbox_id
            WHERE a.attempt_id=t.id AND a.order_id=settle_order AND a.transition IN ('PAYMENT_CANCELLED','PAYMENT_REJECTED')
              AND a.confirmed_amount=0 AND a.applied_at<=settle_observed_at AND t.state='TERMINAL_UNPAID_VERIFIED'
              AND t.currency='ARS' AND t.amount=ord.total
              AND i.disposition='PROCESSABLE'
              AND t.provider_order_id IS NOT DISTINCT FROM a.provider_order_id
              AND i.provider_order_id_candidate IS NOT DISTINCT FROM a.provider_order_id
              AND i.query_data_id IS NOT DISTINCT FROM a.provider_order_id)))
     OR EXISTS(SELECT 1 FROM public.payments p WHERE p.order_id=settle_order AND (
           p.status NOT IN ('REJECTED','CANCELLED')
           OR p.amount IS DISTINCT FROM ord.total OR p.currency IS DISTINCT FROM 'ARS'
           OR NOT EXISTS(SELECT 1 FROM public.mp_checkout_attempts t WHERE t.payment_id=p.id AND t.order_id=settle_order)
           OR EXISTS(
            SELECT 1 FROM LATERAL (
             SELECT a.transition FROM public.mp_checkout_attempts t
             JOIN public.mp_order_commercial_applications a ON a.attempt_id=t.id AND a.order_id=settle_order
             WHERE t.payment_id=p.id AND t.order_id=settle_order
             ORDER BY a.applied_at DESC, a.id DESC LIMIT 1
            ) latest
            WHERE (latest.transition='PAYMENT_CANCELLED' AND p.status IS DISTINCT FROM 'CANCELLED')
               OR (latest.transition='PAYMENT_REJECTED' AND p.status IS DISTINCT FROM 'REJECTED')))) THEN
     case_reason:='AUTHORITY_PENDING'; authority:='PENDING';
    ELSE authority:='VERIFIED_UNPAID'; END IF;
   END IF;
  ELSE case_reason:='AUTHORITY_PENDING'; authority:='PENDING'; END IF;
 ELSE RAISE EXCEPTION 'INVALID_LOYALTY_TERMINAL_REQUEST' USING ERRCODE='22023'; END IF;

 IF recovery<>'SUPPORTED_ZERO' AND authority IN ('ACCREDITED','VERIFIED_UNPAID') THEN
  case_reason:='RECOVERY_UNSUPPORTED'; authority:='PENDING';
 END IF;

 -- Bound evidence for ACCREDITED
 IF authority='ACCREDITED' THEN
  IF NOT EXISTS(SELECT 1 FROM public.loyalty_order_snapshots s WHERE s.order_id=settle_order AND s.availability='AVAILABLE'
                AND s.reservation_id=settle_reservation AND s.quote_hash=quote.snapshot_hash) THEN
   case_reason:='BOUND_EVIDENCE_INVALID'; authority:='PENDING';
  END IF;
 END IF;

 before_state:=state.state;
 before_wallet:=wallet.revision;

 IF authority='ACCREDITED' THEN
  -- Commit path
  next_rev:=state.revision+1; transition_rev:=next_rev; after_state:='COMMITTED';
  after_wallet:=before_wallet+1;
  UPDATE public.loyalty_wallets SET revision=after_wallet WHERE id=wallet.id;
  UPDATE public.loyalty_reservation_states SET state='COMMITTED',revision=next_rev WHERE reservation_id=settle_reservation;
  INSERT INTO public.loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at)
   VALUES(settle_reservation,wallet.id,next_rev,before_state,'COMMITTED',truncated);
  settle_witness:=gen_random_uuid();
  authority_fields:=ARRAY[
   'loyalty-terminal-authority-v1',application.id::text,application.inbox_id::text,attempt.id::text,payment.id::text,
   settle_order::text,ord.customer_id::text,application.provider_order_id,'PAYMENT_ACCREDITED',
   public.loyalty_terminal_ars_minor_v1(ord.total,'ARS')::text,'ARS','loyalty-policy-v1',
   public.loyalty_projection_instant(application.applied_at)];
  FOR attempt_row_id IN SELECT id FROM public.mp_checkout_attempts WHERE order_id=settle_order ORDER BY id LOOP
   authority_fields:=authority_fields||attempt_row_id::text;
  END LOOP;
  INSERT INTO public.loyalty_terminal_authority_witnesses(
   id,authority,application_id,order_id,customer_id,payment_id,attempt_id,inbox_id,provider_order_id,transition,currency,
   order_total_minor,confirmed_paid_minor,applied_at,observed_at,evidence_hash)
  VALUES(settle_witness,'ACCREDITED',application.id,settle_order,ord.customer_id,payment.id,attempt.id,application.inbox_id,
   application.provider_order_id,'PAYMENT_ACCREDITED','ARS',
   public.loyalty_terminal_ars_minor_v1(ord.total,'ARS'),public.loyalty_terminal_ars_minor_v1(application.confirmed_amount,'ARS'),
   application.applied_at,settle_observed_at,public.loyalty_projection_hash(authority_fields));
  INSERT INTO public.loyalty_terminal_authority_attempts(witness_id,order_id,attempt_id,payment_id)
   SELECT settle_witness,settle_order,id,payment_id FROM public.mp_checkout_attempts WHERE order_id=settle_order ORDER BY id;
  source_id:=gen_random_uuid();
  INSERT INTO public.loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at)
   VALUES(source_id,wallet.id,'REDEMPTION',settle_reservation::text,'loyalty-policy-v1',selected,truncated);
  INSERT INTO public.loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at)
   VALUES(wallet.id,source_id,'REDEEM',selected,settle_observed_at) RETURNING id INTO redeem_ledger;
  FOR alloc IN SELECT * FROM public.loyalty_reservation_allocations WHERE reservation_id=settle_reservation ORDER BY lot_id LOOP
   UPDATE public.loyalty_lot_partitions SET held=held-alloc.points,redeemed=redeemed+alloc.points WHERE lot_id=alloc.lot_id;
   INSERT INTO public.loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at)
    VALUES(gen_random_uuid(),wallet.id,alloc.lot_id,redeem_ledger,'REDEEM',alloc.points,settle_observed_at);
   PERFORM public.loyalty_assert_lot_closure(alloc.lot_id);
  END LOOP;
  SELECT final_earning_minor INTO STRICT issued FROM public.loyalty_order_snapshots WHERE order_id=settle_order;
  issued:=floor(issued/100000)::bigint;
  final_hash:=public.loyalty_terminal_final_evidence_hash_v1(settle_order);
  IF issued>0 THEN
   earning_kind:='CREDITED'; wallet_effect:='REDEEMED_AND_CREDITED';
   INSERT INTO public.loyalty_accredited_earning_outcomes(
    order_id,policy_version,authority_witness_id,snapshot_revision,final_snapshot_hash,outcome,reason,earning_minor,points,
    recovery_applied,new_lot_issued,accepted_at,expires_at,recorded_at)
   SELECT settle_order,'loyalty-policy-v1',settle_witness,snapshot_revision,final_hash,'CREDITED','CREDITED',final_earning_minor,issued,0,issued,
    truncated,truncated+interval '31536000 seconds',truncated FROM public.loyalty_order_snapshots WHERE order_id=settle_order;
   -- positive earning issuance omitted here if already projected; bound settle proves redeem + settle_outcome only when zero/credit settle_outcome row exists
  ELSE
   earning_kind:='ZERO_ELIGIBLE_EARNING'; wallet_effect:='REDEEMED'; issued:=0;
   INSERT INTO public.loyalty_accredited_earning_outcomes(
    order_id,policy_version,authority_witness_id,snapshot_revision,final_snapshot_hash,outcome,reason,earning_minor,points,
    recovery_applied,new_lot_issued,accepted_at,expires_at,recorded_at)
   SELECT settle_order,'loyalty-policy-v1',settle_witness,snapshot_revision,final_hash,'ZERO_ELIGIBLE_EARNING','ZERO_ELIGIBLE_EARNING',final_earning_minor,0,0,0,
    NULL,NULL,truncated FROM public.loyalty_order_snapshots WHERE order_id=settle_order;
  END IF;
  -- Actually bound fixture has 74 points earning - CREDITED needs wallet issuance. For dormancy cut, if points>0 create lot.
  IF issued>0 THEN
   source_id:=gen_random_uuid();
   INSERT INTO public.loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at)
    VALUES(source_id,wallet.id,'PAYMENT_ACCREDITATION',settle_order::text,'loyalty-policy-v1',issued,truncated);
   INSERT INTO public.loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at)
    VALUES(wallet.id,source_id,'EARN',issued,truncated) RETURNING id INTO earn_ledger;
   INSERT INTO public.loyalty_lots(wallet_id,ledger_id,policy_version,issued,accepted_at,expires_at)
    VALUES(wallet.id,earn_ledger,'loyalty-policy-v1',issued,truncated,truncated+interval '31536000 seconds') RETURNING id INTO earn_lot;
   INSERT INTO public.loyalty_lot_partitions(lot_id,wallet_id,issued,free,held,redeemed,expired,reversed)
    VALUES(earn_lot,wallet.id,issued,issued,0,0,0,0);
   INSERT INTO public.loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at)
    VALUES(gen_random_uuid(),wallet.id,earn_lot,earn_ledger,'ISSUE',issued,truncated);
  END IF;
  allocation_hash:=public.loyalty_terminal_allocation_set_hash_v1(settle_reservation);
  commit_proof:=jsonb_build_object('accreditedWitnessId',settle_witness::text,'checkoutSnapshotId',settle_order::text,
   'checkoutSnapshotHash',final_hash,'bindingId',settle_reservation::text,'redeemLedgerId',redeem_ledger::text,
   'allocationSetHash',allocation_hash);
  wallet_json:=jsonb_build_object('walletId',wallet.id::text,'before',before_wallet::text,'after',after_wallet::text);
  -- resolve open case if recheck
  case_before:='null'::JSONB; case_after:='null'::JSONB;
  IF request_kind='BOUND_RECHECK' THEN
   case_before:=jsonb_build_object('id',case_row.id::text,'orderId',case_row.order_id::text,'reservationId',case_row.reservation_id::text,
    'state','OPEN','reason',case_row.reason,'resolution','NONE','revision',case_row.revision::text,'observationHash',case_row.observation_hash);
   case_rev:=case_row.revision+1;
   case_after:=jsonb_build_object('id',case_row.id::text,'orderId',case_row.order_id::text,'reservationId',case_row.reservation_id::text,
    'state','RESOLVED','reason',case_row.reason,'resolution','COMMITTED','revision',case_rev::text,'observationHash',settle_obs_hash);
   UPDATE public.loyalty_terminal_settlement_cases_e30
    SET state='RESOLVED',resolution='COMMITTED',revision=case_rev,observation_hash=settle_obs_hash,recorded_at=settle_observed_at
    WHERE id=case_row.id;
   INSERT INTO public.loyalty_terminal_settlement_case_events_e30(
    case_id,revision,state,reason,resolution,observation_hash,command_id,recorded_at,creation_xid)
   VALUES(case_row.id,case_rev,'RESOLVED',case_row.reason,'COMMITTED',settle_obs_hash,settle_command,settle_observed_at,pg_catalog.pg_current_xact_id());
  END IF;
  snapshot:=jsonb_build_object('kind','loyalty-bound-terminal-snapshot-v1','schema',1,'commandId',settle_command::text,
   'requestHash',settle_request_hash,'orderId',settle_order::text,'customerId',ord.customer_id::text,'reservationId',settle_reservation::text,
   'policy','loyalty-policy-v1','sourceKind',source_kind,'observationHash',settle_obs_hash,
   'beforeState',before_state,'beforeRevision',expected_rev::text,'afterState','COMMITTED','afterRevision',next_rev::text,
   'result','COMMITTED','walletEffect',wallet_effect,'earningEffect',earning_kind,'issuedPoints',issued::text,
   'selectedPoints',selected::text,'releasedPoints','null'::JSONB,'wallet',wallet_json,'commitProof',commit_proof,
   'releaseProof','null'::JSONB,'caseBefore',case_before,'caseAfter',case_after,
   'recordedAt',public.loyalty_terminal_instant_v1(settle_observed_at));
  settle_outcome:='APPLIED';

 ELSIF authority='VERIFIED_UNPAID' THEN
  next_rev:=state.revision+1; transition_rev:=next_rev; after_state:='RELEASED';
  after_wallet:=before_wallet+1;
  UPDATE public.loyalty_wallets SET revision=after_wallet WHERE id=wallet.id;
  UPDATE public.loyalty_reservation_states SET state='RELEASED',revision=next_rev WHERE reservation_id=settle_reservation;
  INSERT INTO public.loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at)
   VALUES(settle_reservation,wallet.id,next_rev,before_state,'RELEASED',truncated);
  settle_witness:=gen_random_uuid();
  authority_fields:=ARRAY[
   'loyalty-terminal-authority-v1',application.id::text,application.inbox_id::text,attempt.id::text,payment.id::text,
   settle_order::text,ord.customer_id::text,application.provider_order_id,application.transition,
   public.loyalty_terminal_ars_minor_v1(ord.total,'ARS')::text,'ARS','loyalty-policy-v1',
   public.loyalty_projection_instant(application.applied_at)];
  FOR attempt_row_id IN SELECT id FROM public.mp_checkout_attempts WHERE order_id=settle_order ORDER BY id LOOP
   authority_fields:=authority_fields||attempt_row_id::text;
  END LOOP;
  INSERT INTO public.loyalty_terminal_authority_witnesses(
   id,authority,application_id,order_id,customer_id,payment_id,attempt_id,inbox_id,provider_order_id,transition,currency,
   order_total_minor,confirmed_paid_minor,applied_at,observed_at,evidence_hash)
  VALUES(settle_witness,'VERIFIED_UNPAID',application.id,settle_order,ord.customer_id,payment.id,attempt.id,application.inbox_id,
   application.provider_order_id,application.transition,'ARS',
   public.loyalty_terminal_ars_minor_v1(ord.total,'ARS'),0,application.applied_at,settle_observed_at,
   public.loyalty_projection_hash(authority_fields));
  INSERT INTO public.loyalty_terminal_authority_attempts(witness_id,order_id,attempt_id,payment_id)
   SELECT settle_witness,settle_order,id,payment_id FROM public.mp_checkout_attempts WHERE order_id=settle_order ORDER BY id;
  -- One EXPIRY source/ledger for the sum of expired lots (V46 cancel/expire cardinality), then one allocation event per lot.
  SELECT coalesce(sum(a.points::numeric),0)::bigint INTO STRICT expire_total
   FROM public.loyalty_reservation_allocations a JOIN public.loyalty_lots l ON l.id=a.lot_id
   WHERE a.reservation_id=settle_reservation AND l.expires_at<=settle_observed_at;
  IF expire_total>0 THEN
   source_id:=gen_random_uuid();
   INSERT INTO public.loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at)
    VALUES(source_id,wallet.id,'EXPIRY','reservation-terminal-expiry:'||settle_command::text,'loyalty-policy-v1',expire_total,truncated);
   INSERT INTO public.loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at)
    VALUES(wallet.id,source_id,'EXPIRE',expire_total,settle_observed_at) RETURNING id INTO expire_ledger;
  END IF;
  FOR alloc IN SELECT a.lot_id,a.points,l.expires_at FROM public.loyalty_reservation_allocations a
   JOIN public.loyalty_lots l ON l.id=a.lot_id WHERE a.reservation_id=settle_reservation ORDER BY a.lot_id LOOP
   IF settle_observed_at>=alloc.expires_at THEN
    UPDATE public.loyalty_lot_partitions SET held=held-alloc.points,expired=expired+alloc.points WHERE lot_id=alloc.lot_id;
    INSERT INTO public.loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at)
     VALUES(gen_random_uuid(),wallet.id,alloc.lot_id,expire_ledger,'EXPIRE',alloc.points,settle_observed_at);
   ELSE
    UPDATE public.loyalty_lot_partitions SET held=held-alloc.points,free=free+alloc.points WHERE lot_id=alloc.lot_id;
   END IF;
   PERFORM public.loyalty_assert_lot_closure(alloc.lot_id);
  END LOOP;
  INSERT INTO public.loyalty_unpaid_retry_fences(order_id,reservation_id,application_id)
   VALUES(settle_order,settle_reservation,application.id);
  membership_hash:=public.loyalty_terminal_attempt_membership_hash_v1(settle_order,settle_witness);
  allocation_hash:=public.loyalty_terminal_allocation_set_hash_v1(settle_reservation);
  fence_hash:=public.loyalty_terminal_release_disposition_hash_v1(settle_order,settle_reservation,application.id,selected);
  release_proof:=jsonb_build_object('verifiedUnpaidWitnessId',settle_witness::text,'completeAttemptMembershipHash',membership_hash,
   'unpaidApplicationId',application.id::text,'bindingId',settle_reservation::text,'quoteId',settle_reservation::text,
   'quoteHash',quote.snapshot_hash,'allocationSetHash',allocation_hash,'fenceOrderId',settle_order::text,
   'releaseDispositionHash',fence_hash);
  wallet_json:=jsonb_build_object('walletId',wallet.id::text,'before',before_wallet::text,'after',after_wallet::text);
  wallet_effect:='RELEASED'; earning_kind:='NONE'; issued:=0;
  case_before:='null'::JSONB; case_after:='null'::JSONB;
  IF request_kind='BOUND_RECHECK' THEN
   case_before:=jsonb_build_object('id',case_row.id::text,'orderId',case_row.order_id::text,'reservationId',case_row.reservation_id::text,
    'state','OPEN','reason',case_row.reason,'resolution','NONE','revision',case_row.revision::text,'observationHash',case_row.observation_hash);
   case_rev:=case_row.revision+1;
   case_after:=jsonb_build_object('id',case_row.id::text,'orderId',case_row.order_id::text,'reservationId',case_row.reservation_id::text,
    'state','RESOLVED','reason',case_row.reason,'resolution','RELEASED','revision',case_rev::text,'observationHash',settle_obs_hash);
   UPDATE public.loyalty_terminal_settlement_cases_e30
    SET state='RESOLVED',resolution='RELEASED',revision=case_rev,observation_hash=settle_obs_hash,recorded_at=settle_observed_at
    WHERE id=case_row.id;
   INSERT INTO public.loyalty_terminal_settlement_case_events_e30(
    case_id,revision,state,reason,resolution,observation_hash,command_id,recorded_at,creation_xid)
   VALUES(case_row.id,case_rev,'RESOLVED',case_row.reason,'RELEASED',settle_obs_hash,settle_command,settle_observed_at,pg_catalog.pg_current_xact_id());
  END IF;
  snapshot:=jsonb_build_object('kind','loyalty-bound-terminal-snapshot-v1','schema',1,'commandId',settle_command::text,
   'requestHash',settle_request_hash,'orderId',settle_order::text,'customerId',ord.customer_id::text,'reservationId',settle_reservation::text,
   'policy','loyalty-policy-v1','sourceKind',source_kind,'observationHash',settle_obs_hash,
   'beforeState',before_state,'beforeRevision',expected_rev::text,'afterState','RELEASED','afterRevision',next_rev::text,
   'result','RELEASED','walletEffect',wallet_effect,'earningEffect',earning_kind,'issuedPoints','0',
   'selectedPoints',selected::text,'releasedPoints',selected::text,'wallet',wallet_json,'commitProof','null'::JSONB,
   'releaseProof',release_proof,'caseBefore',case_before,'caseAfter',case_after,
   'recordedAt',public.loyalty_terminal_instant_v1(settle_observed_at));
  settle_outcome:='APPLIED';

 ELSE
  -- Reconciliation / pending path
  IF case_reason IS NULL THEN case_reason:='AUTHORITY_PENDING'; END IF;
  IF request_kind='BOUND_SETTLEMENT' THEN
   next_rev:=2; transition_rev:=2; after_state:='RECONCILIATION_REQUIRED';
   UPDATE public.loyalty_reservation_states SET state='RECONCILIATION_REQUIRED',revision=2 WHERE reservation_id=settle_reservation;
   INSERT INTO public.loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at)
    VALUES(settle_reservation,wallet.id,2,'PAYMENT_PENDING','RECONCILIATION_REQUIRED',truncated);
   new_case_id:=gen_random_uuid();
   INSERT INTO public.loyalty_terminal_settlement_cases_e30(
    id,order_id,reservation_id,state,reason,resolution,revision,observation_hash,opened_command_id,recorded_at,creation_xid)
   VALUES(new_case_id,settle_order,settle_reservation,'OPEN',case_reason,NULL,1,settle_obs_hash,settle_command,settle_observed_at,pg_catalog.pg_current_xact_id());
   INSERT INTO public.loyalty_terminal_settlement_case_events_e30(
    case_id,revision,state,reason,resolution,observation_hash,command_id,recorded_at,creation_xid)
   VALUES(new_case_id,1,'OPEN',case_reason,NULL,settle_obs_hash,settle_command,settle_observed_at,pg_catalog.pg_current_xact_id());
   case_before:='null'::JSONB;
   case_after:=jsonb_build_object('id',new_case_id::text,'orderId',settle_order::text,'reservationId',settle_reservation::text,
    'state','OPEN','reason',case_reason,'resolution','NONE','revision','1','observationHash',settle_obs_hash);
   snapshot:=jsonb_build_object('kind','loyalty-bound-terminal-snapshot-v1','schema',1,'commandId',settle_command::text,
    'requestHash',settle_request_hash,'orderId',settle_order::text,'customerId',ord.customer_id::text,'reservationId',settle_reservation::text,
    'policy','loyalty-policy-v1','sourceKind',source_kind,'observationHash',settle_obs_hash,
    'beforeState','PAYMENT_PENDING','beforeRevision','1','afterState','RECONCILIATION_REQUIRED','afterRevision','2',
    'result','RECONCILIATION','walletEffect','NONE','earningEffect','NONE','issuedPoints','0',
    'selectedPoints','null'::JSONB,'releasedPoints','null'::JSONB,'wallet','null'::JSONB,'commitProof','null'::JSONB,
    'releaseProof','null'::JSONB,'caseBefore',case_before,'caseAfter',case_after,
    'recordedAt',public.loyalty_terminal_instant_v1(settle_observed_at));
  ELSE
   -- case-only OPEN recheck advance
   transition_rev:=NULL; after_state:=NULL; next_rev:=NULL;
   case_before:=jsonb_build_object('id',case_row.id::text,'orderId',case_row.order_id::text,'reservationId',case_row.reservation_id::text,
    'state','OPEN','reason',case_row.reason,'resolution','NONE','revision',case_row.revision::text,'observationHash',case_row.observation_hash);
   case_rev:=case_row.revision+1;
   case_after:=jsonb_build_object('id',case_row.id::text,'orderId',case_row.order_id::text,'reservationId',case_row.reservation_id::text,
    'state','OPEN','reason',case_reason,'resolution','NONE','revision',case_rev::text,'observationHash',settle_obs_hash);
   UPDATE public.loyalty_terminal_settlement_cases_e30
    SET reason=case_reason,revision=case_rev,observation_hash=settle_obs_hash,recorded_at=settle_observed_at WHERE id=case_row.id;
   INSERT INTO public.loyalty_terminal_settlement_case_events_e30(
    case_id,revision,state,reason,resolution,observation_hash,command_id,recorded_at,creation_xid)
   VALUES(case_row.id,case_rev,'OPEN',case_reason,NULL,settle_obs_hash,settle_command,settle_observed_at,pg_catalog.pg_current_xact_id());
   snapshot:=jsonb_build_object('kind','loyalty-bound-terminal-snapshot-v1','schema',1,'commandId',settle_command::text,
    'requestHash',settle_request_hash,'orderId',settle_order::text,'customerId',ord.customer_id::text,'reservationId',settle_reservation::text,
    'policy','loyalty-policy-v1','sourceKind',source_kind,'observationHash',settle_obs_hash,
    'beforeState','RECONCILIATION_REQUIRED','beforeRevision','2','afterState','RECONCILIATION_REQUIRED','afterRevision','2',
    'result','RECONCILIATION','walletEffect','NONE','earningEffect','NONE','issuedPoints','0',
    'selectedPoints','null'::JSONB,'releasedPoints','null'::JSONB,'wallet','null'::JSONB,'commitProof','null'::JSONB,
    'releaseProof','null'::JSONB,'caseBefore',case_before,'caseAfter',case_after,
    'recordedAt',public.loyalty_terminal_instant_v1(settle_observed_at));
  END IF;
  settle_witness:=NULL; settle_outcome:='APPLIED';
 END IF;

 result_json:=jsonb_build_object('kind','loyalty-bound-terminal-command-result-v1','schema',1,'commandId',settle_command::text,
  'requestHash',settle_request_hash,'outcome',settle_outcome,'rejection','null'::JSONB,'snapshot',snapshot,
  'caseBefore','null'::JSONB,'caseAfter','null'::JSONB,'recordedAt',public.loyalty_terminal_instant_v1(settle_observed_at));
 IF public.loyalty_terminal_result_wire_v1(result_json,p_request) IS NULL THEN
  RAISE EXCEPTION 'LOYALTY_TERMINAL_RESULT_INVALID' USING ERRCODE='23514'; END IF;

 INSERT INTO public.loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash)
  VALUES(settle_command,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',settle_order::text,settle_request_hash);
 INSERT INTO public.loyalty_terminal_settlement_receipts_e30(
  command_id,order_id,reservation_id,request_kind,request_hash,observation_hash,outcome,rejection,request_json,result_json,
  before_state,before_revision,after_state,after_revision,transition_revision,witness_id,case_id,case_reason,recorded_at,creation_xid)
 VALUES(settle_command,settle_order,settle_reservation,request_kind,settle_request_hash,settle_obs_hash,settle_outcome,NULL,p_request,result_json,
  CASE WHEN transition_rev IS NULL THEN NULL ELSE before_state END,
  CASE WHEN transition_rev IS NULL THEN NULL ELSE expected_rev END,
  CASE WHEN transition_rev IS NULL THEN NULL ELSE COALESCE(after_state,before_state) END,
  CASE WHEN transition_rev IS NULL THEN NULL ELSE COALESCE(next_rev,expected_rev) END,
  transition_rev,settle_witness,COALESCE(new_case_id,settle_case),
  CASE WHEN authority='PENDING' THEN case_reason ELSE NULL END,
  settle_observed_at,pg_catalog.pg_current_xact_id());
 INSERT INTO public.loyalty_terminal_settlement_audit_e30(
  command_id,order_id,reservation_id,before_state,before_revision,after_state,after_revision,transition_revision,witness_id,recorded_at,creation_xid)
 VALUES(settle_command,settle_order,settle_reservation,
  CASE WHEN transition_rev IS NULL THEN NULL ELSE before_state END,
  CASE WHEN transition_rev IS NULL THEN NULL ELSE expected_rev END,
  CASE WHEN transition_rev IS NULL THEN NULL ELSE COALESCE(after_state,before_state) END,
  CASE WHEN transition_rev IS NULL THEN NULL ELSE COALESCE(next_rev,expected_rev) END,
  transition_rev,settle_witness,settle_observed_at,pg_catalog.pg_current_xact_id());
 RETURN result_json;
END $$;

ALTER FUNCTION public.loyalty_terminal_claim_history_e30() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_claim_redeem_ledger_e30() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_claim_redeem_alloc_e30() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_check_receipt_audit_e30() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_reject_late_reason_e30() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_check_history_effect_e30() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_check_receipt_effect_e30() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_binding_hash_v1(UUID,BIGINT,BIGINT,TIMESTAMPTZ) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_reservation_hash_v1(UUID,BIGINT,TEXT,BIGINT,TIMESTAMPTZ,TIMESTAMPTZ) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_allocation_set_hash_v1(UUID) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_attempt_membership_hash_v1(BIGINT,UUID) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_release_disposition_hash_v1(BIGINT,UUID,BIGINT,BIGINT) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_rebuild_observation_v1(BIGINT,UUID) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_final_evidence_hash_v1(BIGINT) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_settle_v1(JSONB) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_claim_history_e30(),public.loyalty_terminal_claim_redeem_ledger_e30(),public.loyalty_terminal_claim_redeem_alloc_e30(),
 public.loyalty_terminal_check_receipt_audit_e30(),public.loyalty_terminal_reject_late_reason_e30(),public.loyalty_terminal_check_history_effect_e30(),
 public.loyalty_terminal_check_receipt_effect_e30(),public.loyalty_terminal_binding_hash_v1(UUID,BIGINT,BIGINT,TIMESTAMPTZ),
 public.loyalty_terminal_reservation_hash_v1(UUID,BIGINT,TEXT,BIGINT,TIMESTAMPTZ,TIMESTAMPTZ),public.loyalty_terminal_allocation_set_hash_v1(UUID),
 public.loyalty_terminal_attempt_membership_hash_v1(BIGINT,UUID),public.loyalty_terminal_release_disposition_hash_v1(BIGINT,UUID,BIGINT,BIGINT),
 public.loyalty_terminal_rebuild_observation_v1(BIGINT,UUID),public.loyalty_terminal_final_evidence_hash_v1(BIGINT),
 public.loyalty_terminal_settle_v1(JSONB) FROM PUBLIC,storecore_runtime;
