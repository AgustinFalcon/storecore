-- PCC-015E3-T3: forward-only dormant schema for bound terminal settlement.
-- V41-V50 stay published history. Nothing here grants runtime DML or activates
-- loyalty_terminal_settle (its body is replaced by E3-T4; runtime keeps no EXECUTE).
-- Every function touched or created below pins search_path=pg_catalog,pg_temp and
-- schema-qualifies every object, so a caller-controlled pg_temp/public cannot shadow it.

-- Residual 4: the V49 dormant stub still resolved public through search_path.
ALTER FUNCTION public.loyalty_terminal_settle(UUID,BIGINT) SET search_path=pg_catalog,pg_temp;

-- Redemption evidence vocabulary (closed sets, extended forward only).
ALTER TABLE public.loyalty_source_applications DROP CONSTRAINT loyalty_source_applications_source_type_check;
ALTER TABLE public.loyalty_source_applications ADD CONSTRAINT ck_loyalty_source_type_e3
 CHECK(source_type IN ('PAYMENT_ACCREDITATION','ADMIN_ADJUSTMENT','EXPIRY','REDEMPTION'));
ALTER TABLE public.loyalty_ledger DROP CONSTRAINT loyalty_ledger_movement_check;
ALTER TABLE public.loyalty_ledger ADD CONSTRAINT ck_loyalty_ledger_movement_e3
 CHECK(movement IN ('EARN','MANUAL_ADJUSTMENT','EXPIRE','REDEEM'));
ALTER TABLE public.loyalty_allocation_events DROP CONSTRAINT loyalty_allocation_events_kind_check;
ALTER TABLE public.loyalty_allocation_events ADD CONSTRAINT ck_loyalty_allocation_kind_e3
 CHECK(kind IN ('ISSUE','REVERSE','EXPIRE','REDEEM'));

CREATE OR REPLACE FUNCTION public.loyalty_validate_evidence() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF TG_TABLE_NAME='loyalty_ledger' THEN
  IF NOT EXISTS(SELECT 1 FROM public.loyalty_source_applications s WHERE s.id=NEW.source_application_id AND s.wallet_id=NEW.wallet_id AND s.accepted_at<=NEW.recorded_at
   AND ((NEW.movement='EARN' AND s.source_type='PAYMENT_ACCREDITATION') OR (NEW.movement='MANUAL_ADJUSTMENT' AND s.source_type='ADMIN_ADJUSTMENT')
     OR (NEW.movement='EXPIRE' AND s.source_type='EXPIRY') OR (NEW.movement='REDEEM' AND s.source_type='REDEMPTION'))) THEN
   RAISE EXCEPTION 'loyalty movement source mismatch' USING ERRCODE='23514'; END IF;
 ELSIF TG_TABLE_NAME='loyalty_lots' THEN
  IF NOT EXISTS(SELECT 1 FROM public.loyalty_ledger e JOIN public.loyalty_source_applications s ON s.id=e.source_application_id
   WHERE e.id=NEW.ledger_id AND e.wallet_id=NEW.wallet_id AND s.accepted_at=NEW.accepted_at
    AND (e.movement='EARN' OR (e.movement='MANUAL_ADJUSTMENT' AND e.direction='CREDIT'))) THEN
   RAISE EXCEPTION 'loyalty lot requires positive issuance evidence' USING ERRCODE='23514'; END IF;
 ELSIF TG_TABLE_NAME='loyalty_allocation_events' THEN
  IF NOT EXISTS(SELECT 1 FROM public.loyalty_ledger e JOIN public.loyalty_lots l ON l.id=NEW.lot_id AND l.wallet_id=e.wallet_id
   WHERE e.id=NEW.ledger_id AND e.wallet_id=NEW.wallet_id AND NEW.recorded_at=e.recorded_at AND NEW.points<=e.points AND NEW.points<=l.issued
    AND ((NEW.kind='ISSUE' AND l.ledger_id=e.id AND NEW.points=l.issued)
     OR (NEW.kind='REVERSE' AND e.movement='MANUAL_ADJUSTMENT' AND e.direction='DEBIT')
     OR (NEW.kind='EXPIRE' AND e.movement='EXPIRE' AND NEW.recorded_at>=l.expires_at)
     OR (NEW.kind='REDEEM' AND e.movement='REDEEM'))) THEN
   RAISE EXCEPTION 'loyalty allocation evidence mismatch' USING ERRCODE='23514'; END IF;
 ELSIF TG_TABLE_NAME='loyalty_audit' THEN
  IF NOT EXISTS(SELECT 1 FROM public.loyalty_command_bindings b JOIN public.loyalty_command_receipts r ON r.command_id=b.command_id
   WHERE b.command_id=NEW.command_id AND r.recorded_at=NEW.recorded_at AND (
    (b.aggregate_type='WALLET' AND b.aggregate_ref=NEW.wallet_id::text)
    OR (b.aggregate_type='RESERVATION' AND EXISTS(SELECT 1 FROM public.loyalty_reservations x
        WHERE x.id::text=b.aggregate_ref AND x.wallet_id=NEW.wallet_id))
   )) THEN RAISE EXCEPTION 'loyalty audit command mismatch' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END $$;

-- Forward terminal states. RELEASED/COMMITTED after a payment binding keep revision >= 2.
ALTER TABLE public.loyalty_reservation_states DROP CONSTRAINT ck_loyalty_reservation_state_d;
ALTER TABLE public.loyalty_reservation_states ADD CONSTRAINT ck_loyalty_reservation_state_e3 CHECK
 ((state='QUOTED' AND revision=0)
 OR (state IN ('EXPIRED','PAYMENT_PENDING') AND revision=1)
 OR (state='RELEASED' AND revision BETWEEN 1 AND 3)
 OR (state='COMMITTED' AND revision IN (2,3))
 OR (state='RECONCILIATION_REQUIRED' AND revision=2));
ALTER TABLE public.loyalty_reservation_history DROP CONSTRAINT ck_loyalty_reservation_history_d;
ALTER TABLE public.loyalty_reservation_history ADD CONSTRAINT ck_loyalty_reservation_history_e3 CHECK
 ((revision=0 AND from_state IS NULL AND to_state='QUOTED')
 OR (revision=1 AND from_state='QUOTED' AND to_state IN ('RELEASED','EXPIRED','PAYMENT_PENDING'))
 OR (revision=2 AND from_state='PAYMENT_PENDING' AND to_state IN ('RECONCILIATION_REQUIRED','COMMITTED','RELEASED'))
 OR (revision=3 AND from_state='RECONCILIATION_REQUIRED' AND to_state IN ('COMMITTED','RELEASED')));

CREATE OR REPLACE FUNCTION public.loyalty_protect_reservation_state() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'loyalty reservation projection is durable' USING ERRCODE='23514'; END IF;
 IF TG_OP='INSERT' THEN
  IF NEW.state<>'QUOTED' OR NEW.revision<>0 THEN RAISE EXCEPTION 'reservation starts quoted' USING ERRCODE='23514'; END IF;
 ELSIF ROW(NEW.reservation_id,NEW.wallet_id) IS DISTINCT FROM ROW(OLD.reservation_id,OLD.wallet_id)
  OR NOT ((OLD.state='QUOTED' AND OLD.revision=0 AND NEW.state IN ('RELEASED','EXPIRED','PAYMENT_PENDING') AND NEW.revision=1)
   OR (OLD.state='PAYMENT_PENDING' AND OLD.revision=1 AND NEW.state IN ('RECONCILIATION_REQUIRED','COMMITTED','RELEASED') AND NEW.revision=2)
   OR (OLD.state='RECONCILIATION_REQUIRED' AND OLD.revision=2 AND NEW.state IN ('COMMITTED','RELEASED') AND NEW.revision=3)) THEN
  RAISE EXCEPTION 'invalid reservation transition or identity' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION public.loyalty_validate_reservation_history() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE created TIMESTAMPTZ; expires TIMESTAMPTZ; previous_state VARCHAR; previous_at TIMESTAMPTZ;
BEGIN
 SELECT r.created_at,r.expires_at INTO STRICT created,expires FROM public.loyalty_reservations r
  WHERE r.id=NEW.reservation_id AND r.wallet_id=NEW.wallet_id;
 IF (NEW.revision=0 AND NEW.recorded_at<>created) OR NEW.recorded_at<created
  OR (NEW.to_state='EXPIRED' AND NEW.recorded_at<expires) THEN
  RAISE EXCEPTION 'reservation history instant mismatch' USING ERRCODE='23514'; END IF;
 IF NEW.revision>=1 THEN
  SELECT h.to_state,h.recorded_at INTO previous_state,previous_at FROM public.loyalty_reservation_history h
   WHERE h.reservation_id=NEW.reservation_id AND h.revision=NEW.revision-1;
  IF NOT FOUND OR previous_state IS DISTINCT FROM NEW.from_state OR NEW.recorded_at<previous_at THEN
   RAISE EXCEPTION 'reservation history must extend the previous revision monotonically' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END $$;

-- A payment binding must exist exactly while the reservation is, or was, payment-bound.
CREATE OR REPLACE FUNCTION public.loyalty_check_binding_state() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE target UUID; current_state TEXT; current_revision BIGINT; b RECORD; r RECORD;
BEGIN
 target:=NEW.reservation_id;
 SELECT state,revision INTO STRICT current_state,current_revision FROM public.loyalty_reservation_states WHERE reservation_id=target;
 SELECT * INTO b FROM public.loyalty_checkout_bindings WHERE reservation_id=target;
 IF (current_state IN ('PAYMENT_PENDING','RECONCILIATION_REQUIRED','COMMITTED') OR (current_state='RELEASED' AND current_revision>=2))
  IS DISTINCT FROM (b.reservation_id IS NOT NULL) THEN
  RAISE EXCEPTION 'payment state requires exact durable binding' USING ERRCODE='23514'; END IF;
 IF b.reservation_id IS NOT NULL THEN
  SELECT * INTO STRICT r FROM public.loyalty_reservations WHERE id=target;
  IF b.bound_at<r.created_at OR b.bound_at>=r.expires_at OR NOT EXISTS(
   SELECT 1 FROM public.loyalty_reservation_history h WHERE h.reservation_id=target AND h.revision=1
    AND h.to_state='PAYMENT_PENDING' AND h.recorded_at=b.bound_at) THEN
   RAISE EXCEPTION 'binding history or quote TTL mismatch' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NULL;
END $$;

CREATE OR REPLACE FUNCTION public.loyalty_check_order_evidence() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE target BIGINT; s RECORD; o RECORD; p RECORD; n BIGINT; item_count BIGINT;
 net NUMERIC; discount NUMERIC; earning NUMERIC; base NUMERIC; floors NUMERIC;
BEGIN
 target:=NEW.order_id;
 SELECT * INTO STRICT s FROM public.loyalty_order_snapshots WHERE order_id=target;
 SELECT * INTO STRICT o FROM public.orders WHERE id=target;
 SELECT * INTO STRICT p FROM public.payments WHERE id=s.payment_id;
 IF o.subtotal*100<>s.net_subtotal_minor OR o.shipping_cost*100<>s.shipping_minor
  OR o.total*100<>s.total_minor OR p.amount*100<>s.total_minor OR o.currency<>'ARS' OR p.currency<>'ARS' THEN
  RAISE EXCEPTION 'frozen order and payment amount mismatch' USING ERRCODE='23514'; END IF;
 SELECT count(*),coalesce(sum(payable_minor::numeric),0),coalesce(sum(allocated_discount_minor::numeric),0),
  coalesce(sum(final_earning_minor::numeric),0),coalesce(sum(eligible_minor::numeric),0)
  INTO n,net,discount,earning,base FROM public.loyalty_order_lines WHERE order_id=target;
 IF s.availability='UNAVAILABLE' THEN
  IF n<>0 THEN RAISE EXCEPTION 'unavailable snapshot cannot fabricate lines' USING ERRCODE='23514'; END IF;
  RETURN NULL;
 END IF;
 SELECT count(*) INTO item_count FROM public.order_items WHERE order_id=target;
 IF n=0 OR n<>item_count OR net<>s.net_subtotal_minor OR discount<>s.discount_minor OR earning<>s.final_earning_minor THEN
  RAISE EXCEPTION 'final lines and order totals mismatch' USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM public.loyalty_order_lines l JOIN public.order_items i ON i.id=l.order_item_id WHERE l.order_id=target
  AND (i.order_id<>target OR i.variant_id<>l.variant_id OR i.quantity<>l.quantity
   OR i.original_unit_price*100<>l.original_unit_minor OR i.effective_unit_price*100<>l.effective_unit_minor
   OR i.subtotal*100<>l.gross_minor OR (l.existing_discount_state='NONE' AND (i.discount_amount<>0 OR i.offer_id IS NOT NULL OR i.campaign_reference IS NOT NULL)))) THEN
  RAISE EXCEPTION 'order item correlation mismatch' USING ERRCODE='23514'; END IF;
 IF s.reservation_id IS NOT NULL THEN
  IF NOT EXISTS(SELECT 1 FROM public.loyalty_checkout_bindings b JOIN public.loyalty_reservation_states st ON st.reservation_id=b.reservation_id
    WHERE b.reservation_id=s.reservation_id AND b.order_id=target AND b.payment_id=s.payment_id AND (st.state IN ('PAYMENT_PENDING','RECONCILIATION_REQUIRED','COMMITTED') OR (st.state='RELEASED' AND st.revision>=2)))
   OR (SELECT count(*) FROM public.loyalty_quote_lines WHERE reservation_id=s.reservation_id)<>n
   OR EXISTS(SELECT 1 FROM public.loyalty_order_lines l LEFT JOIN public.loyalty_quote_lines q
    ON q.reservation_id=s.reservation_id AND q.cart_item_id=l.cart_item_id WHERE l.order_id=target
    AND (q.cart_item_id IS NULL OR ROW(q.variant_id,q.profile_id,q.profile_revision,q.quantity,q.original_unit_minor,q.effective_unit_minor,
      q.gross_minor,q.merchandise_minor,q.excluded_tax_minor,q.eligible_minor,q.classification,q.existing_discount_state)
     IS DISTINCT FROM ROW(l.variant_id,l.profile_id,l.profile_revision,l.quantity,l.original_unit_minor,l.effective_unit_minor,
      l.gross_minor,l.merchandise_minor,l.excluded_tax_minor,l.eligible_minor,l.classification,l.existing_discount_state)))
   OR o.customer_id<>(SELECT w.customer_id FROM public.loyalty_reservations r JOIN public.loyalty_wallets w ON w.id=r.wallet_id WHERE r.id=s.reservation_id)
   OR s.discount_minor<>(SELECT discount_minor FROM public.loyalty_quote_snapshots WHERE reservation_id=s.reservation_id) THEN
   RAISE EXCEPTION 'reservation quote final bijection mismatch' USING ERRCODE='23514'; END IF;
  SELECT sum(floor(s.discount_minor::numeric*eligible_minor/base)) INTO floors FROM public.loyalty_order_lines WHERE order_id=target;
  IF EXISTS(SELECT 1 FROM (
   SELECT allocated_discount_minor, floor(s.discount_minor::numeric*eligible_minor/base) AS f,
    row_number() OVER(ORDER BY order_item_id) AS ordinal
   FROM public.loyalty_order_lines WHERE order_id=target AND eligible_minor>0
  ) allocation WHERE allocated_discount_minor<>f+CASE WHEN ordinal<=s.discount_minor-floors THEN 1 ELSE 0 END) THEN
   RAISE EXCEPTION 'allocation must use exact floors and final item id remainder' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NULL;
END $$;

-- Lot partitions: held covers every live reservation, redeemed equals committed redemptions exactly.
CREATE OR REPLACE FUNCTION public.loyalty_assert_lot_closure(target_lot BIGINT) RETURNS VOID LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE expected BIGINT; issued_events NUMERIC; reversed_events NUMERIC; expired_events NUMERIC; redeemed_events NUMERIC;
 held_allocations NUMERIC; committed_allocations NUMERIC;
BEGIN
 SELECT l.issued INTO STRICT expected FROM public.loyalty_lots l WHERE l.id=target_lot;
 SELECT coalesce(sum(a.points::numeric) FILTER(WHERE a.kind='ISSUE'),0),
        coalesce(sum(a.points::numeric) FILTER(WHERE a.kind='REVERSE'),0),
        coalesce(sum(a.points::numeric) FILTER(WHERE a.kind='EXPIRE'),0),
        coalesce(sum(a.points::numeric) FILTER(WHERE a.kind='REDEEM'),0)
  INTO issued_events,reversed_events,expired_events,redeemed_events
  FROM public.loyalty_allocation_events a WHERE a.lot_id=target_lot;
 SELECT coalesce(sum(a.points::numeric) FILTER(WHERE s.state IN ('QUOTED','PAYMENT_PENDING','RECONCILIATION_REQUIRED')),0),
        coalesce(sum(a.points::numeric) FILTER(WHERE s.state='COMMITTED'),0)
  INTO held_allocations,committed_allocations
  FROM public.loyalty_reservation_allocations a JOIN public.loyalty_reservation_states s
   ON s.reservation_id=a.reservation_id AND s.wallet_id=a.wallet_id
  WHERE a.lot_id=target_lot;
 IF EXISTS(SELECT 1 FROM public.loyalty_allocation_events a
   JOIN public.loyalty_ledger e ON e.id=a.ledger_id
   JOIN public.loyalty_source_applications sa ON sa.id=e.source_application_id
  WHERE a.lot_id=target_lot AND a.kind='REDEEM' AND NOT EXISTS(
   SELECT 1 FROM public.loyalty_reservation_allocations ra JOIN public.loyalty_reservation_states st
    ON st.reservation_id=ra.reservation_id AND st.wallet_id=ra.wallet_id
   WHERE ra.lot_id=target_lot AND ra.wallet_id=a.wallet_id AND ra.points=a.points
    AND sa.source_type='REDEMPTION' AND ra.reservation_id::text=sa.source_id AND st.state='COMMITTED')) THEN
  RAISE EXCEPTION 'redemption event requires its committed reservation allocation' USING ERRCODE='23514'; END IF;
 IF issued_events<>expected::numeric OR redeemed_events<>committed_allocations OR NOT EXISTS(
  SELECT 1 FROM public.loyalty_lot_partitions p WHERE p.lot_id=target_lot
   AND p.issued::numeric=issued_events AND p.reversed::numeric=reversed_events
   AND p.expired::numeric=expired_events AND p.held::numeric=held_allocations AND p.redeemed::numeric=redeemed_events
   AND p.free::numeric=issued_events-reversed_events-expired_events-held_allocations-redeemed_events
 ) THEN RAISE EXCEPTION 'loyalty lot projection requires complete matching evidence' USING ERRCODE='23514'; END IF;
END $$;

-- Residual 1: a fence proves complete unpaid authority, not merely correlated rows.
CREATE OR REPLACE FUNCTION public.loyalty_validate_unpaid_retry_fence() RETURNS TRIGGER LANGUAGE plpgsql
 SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 PERFORM 1 FROM public.orders o WHERE o.id=NEW.order_id FOR UPDATE;
 IF NOT EXISTS (
  SELECT 1 FROM public.loyalty_checkout_bindings b
  JOIN public.loyalty_reservations r ON r.id=b.reservation_id
  JOIN public.loyalty_wallets w ON w.id=r.wallet_id
  JOIN public.orders o ON o.id=b.order_id AND o.customer_id=w.customer_id
  JOIN public.payments p ON p.id=b.payment_id AND p.order_id=b.order_id
  JOIN public.mp_order_commercial_applications a ON a.id=NEW.application_id AND a.order_id=b.order_id
  JOIN public.mp_checkout_attempts t ON t.id=a.attempt_id AND t.order_id=b.order_id AND t.payment_id=b.payment_id
  JOIN public.mp_order_notification_inbox i ON i.id=a.inbox_id
  JOIN public.loyalty_reservation_states st ON st.reservation_id=b.reservation_id
  WHERE b.order_id=NEW.order_id AND b.reservation_id=NEW.reservation_id
   AND a.transition IN ('PAYMENT_REJECTED','PAYMENT_CANCELLED') AND a.confirmed_amount=0
   AND a.confirmed_currency='ARS' AND o.currency='ARS' AND p.currency='ARS' AND t.currency='ARS'
   AND t.amount=p.amount AND p.amount=o.total AND t.state='TERMINAL_UNPAID_VERIFIED'
   AND a.provider_order_id=t.provider_order_id AND a.provider_order_id=i.provider_order_id_candidate
   AND a.provider_order_id=i.query_data_id AND i.disposition='PROCESSABLE'
   AND st.state='RELEASED' AND st.revision>=2
 ) THEN RAISE EXCEPTION 'unpaid retry fence correlation mismatch' USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM public.mp_order_commercial_applications x WHERE x.order_id=NEW.order_id AND x.transition='PAYMENT_ACCREDITED')
  OR EXISTS(SELECT 1 FROM public.loyalty_terminal_authority_witnesses x WHERE x.order_id=NEW.order_id AND x.authority='ACCREDITED') THEN
  RAISE EXCEPTION 'unpaid retry fence is forbidden once any accreditation exists' USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM public.mp_order_reversal_cases rc JOIN public.mp_checkout_attempts t ON t.id=rc.attempt_id WHERE t.order_id=NEW.order_id) THEN
  RAISE EXCEPTION 'unpaid retry fence is forbidden while a reversal case exists' USING ERRCODE='23514'; END IF;
 -- Conservative reading of unpaid-proven: every attempt of the order is terminal unpaid verified.
 IF EXISTS(SELECT 1 FROM public.mp_checkout_attempts t WHERE t.order_id=NEW.order_id AND t.state<>'TERMINAL_UNPAID_VERIFIED') THEN
  RAISE EXCEPTION 'unpaid retry fence requires every attempt to be unpaid verified' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;

-- Residual 2: no new payment attempt may follow terminal authority for the order.
CREATE FUNCTION public.loyalty_guard_attempt_after_terminal_authority() RETURNS TRIGGER LANGUAGE plpgsql
 SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 PERFORM 1 FROM public.orders o WHERE o.id=NEW.order_id FOR SHARE;
 IF EXISTS(SELECT 1 FROM public.loyalty_unpaid_retry_fences f WHERE f.order_id=NEW.order_id)
  OR EXISTS(SELECT 1 FROM public.loyalty_terminal_authority_witnesses w WHERE w.order_id=NEW.order_id) THEN
  RAISE EXCEPTION 'no checkout attempt may follow terminal payment authority' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_mp_checkout_attempt_terminal_authority_guard BEFORE INSERT ON public.mp_checkout_attempts
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_guard_attempt_after_terminal_authority();

-- Residual 3: any reversal case withholds spendable credit, whatever its review status.
CREATE FUNCTION public.loyalty_withhold_credited_outcome_for_reversal() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF NEW.outcome='CREDITED' AND EXISTS(SELECT 1 FROM public.mp_order_reversal_cases rc
   JOIN public.mp_checkout_attempts t ON t.id=rc.attempt_id WHERE t.order_id=NEW.order_id) THEN
  RAISE EXCEPTION 'reversal case withholds credited earning outcome' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_earning_outcome_reversal_guard BEFORE INSERT ON public.loyalty_accredited_earning_outcomes
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_withhold_credited_outcome_for_reversal();
CREATE FUNCTION public.loyalty_withhold_projection_for_reversal() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF (NEW.wallet_id IS NOT NULL OR NEW.ledger_id IS NOT NULL OR NEW.lot_id IS NOT NULL) AND EXISTS(SELECT 1 FROM public.mp_order_reversal_cases rc
   JOIN public.mp_checkout_attempts t ON t.id=rc.attempt_id WHERE t.order_id=NEW.order_id) THEN
  RAISE EXCEPTION 'reversal case withholds earning issuance' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_earning_projection_reversal_guard BEFORE INSERT ON public.loyalty_earning_projections
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_withhold_projection_for_reversal();

-- Terminal settlement receipt and audit (mirror of the V50 projection pair).
CREATE TABLE public.loyalty_settlement_receipts (
 command_id UUID PRIMARY KEY REFERENCES public.loyalty_command_receipts(command_id) ON DELETE RESTRICT,
 order_id BIGINT NOT NULL REFERENCES public.orders(id) ON DELETE RESTRICT,
 reservation_id UUID NOT NULL REFERENCES public.loyalty_reservations(id) ON DELETE RESTRICT,
 snapshot JSONB NOT NULL CHECK((jsonb_typeof(snapshot)='object' AND snapshot->>'snapshotType'='TERMINAL_SETTLEMENT' AND snapshot->'schemaVersion'='1'::jsonb) IS TRUE),
 recorded_at TIMESTAMPTZ NOT NULL CHECK(isfinite(recorded_at) AND date_trunc('second',recorded_at)=recorded_at),
 UNIQUE(command_id,order_id)
);
CREATE TABLE public.loyalty_settlement_audit (
 command_id UUID PRIMARY KEY,
 order_id BIGINT NOT NULL,
 recorded_at TIMESTAMPTZ NOT NULL CHECK(isfinite(recorded_at) AND date_trunc('second',recorded_at)=recorded_at),
 FOREIGN KEY(command_id,order_id) REFERENCES public.loyalty_settlement_receipts(command_id,order_id) ON DELETE RESTRICT
);
CREATE FUNCTION public.loyalty_validate_settlement_receipt() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF NOT EXISTS (
  SELECT 1 FROM public.loyalty_command_bindings b JOIN public.loyalty_command_receipts r ON r.command_id=b.command_id
  JOIN public.loyalty_checkout_bindings cb ON cb.order_id=NEW.order_id AND cb.reservation_id=NEW.reservation_id
  WHERE b.command_id=NEW.command_id AND b.realm='SYSTEM' AND b.actor_id=1 AND b.operation='TERMINAL_SETTLE'
   AND b.aggregate_type='ORDER' AND b.aggregate_ref=NEW.order_id::text AND r.recorded_at=NEW.recorded_at
   AND r.after_snapshot=NEW.snapshot
 ) THEN RAISE EXCEPTION 'settlement receipt requires matching order command receipt' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_settlement_receipt_validate BEFORE INSERT ON public.loyalty_settlement_receipts
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_validate_settlement_receipt();
CREATE FUNCTION public.loyalty_check_settlement_receipt_closure() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF NOT EXISTS (SELECT 1 FROM public.loyalty_settlement_audit a WHERE a.command_id=NEW.command_id AND a.order_id=NEW.order_id AND a.recorded_at=NEW.recorded_at) THEN
  RAISE EXCEPTION 'settlement receipt requires matching order audit' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_loyalty_settlement_receipt_closure AFTER INSERT ON public.loyalty_settlement_receipts
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_check_settlement_receipt_closure();

-- Reconciliation cases: an append-only open fact plus at most one terminal resolution fact.
CREATE TABLE public.loyalty_reconciliation_cases (
 id UUID PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'),
 order_id BIGINT NOT NULL REFERENCES public.loyalty_checkout_bindings(order_id) ON DELETE RESTRICT,
 reservation_id UUID NOT NULL REFERENCES public.loyalty_checkout_bindings(reservation_id) ON DELETE RESTRICT,
 opened_command_id UUID NOT NULL UNIQUE REFERENCES public.loyalty_command_bindings(command_id) ON DELETE RESTRICT,
 reason VARCHAR(48) NOT NULL CHECK(reason IN ('PAYMENT_PENDING','REVERSAL_WITHHELD','AUTHORITY_UNAVAILABLE','LATE_ACCREDITATION_AFTER_RELEASE','EVIDENCE_UNAVAILABLE')),
 opened_at TIMESTAMPTZ NOT NULL CHECK(isfinite(opened_at) AND date_trunc('second',opened_at)=opened_at)
);
CREATE TABLE public.loyalty_reconciliation_case_events (
 case_id UUID NOT NULL REFERENCES public.loyalty_reconciliation_cases(id) ON DELETE RESTRICT,
 revision SMALLINT NOT NULL CHECK(revision IN (0,1)),
 state VARCHAR(32) NOT NULL CHECK(state IN ('OPEN','BLOCKED_CONFLICT','RESOLVED_EFFECT_APPLIED','RESOLVED_NO_EFFECT')),
 command_id UUID NOT NULL UNIQUE REFERENCES public.loyalty_command_receipts(command_id) ON DELETE RESTRICT,
 recorded_at TIMESTAMPTZ NOT NULL CHECK(isfinite(recorded_at) AND date_trunc('second',recorded_at)=recorded_at),
 PRIMARY KEY(case_id,revision),
 CHECK((revision=0 AND state IN ('OPEN','BLOCKED_CONFLICT')) OR (revision=1 AND state IN ('RESOLVED_EFFECT_APPLIED','RESOLVED_NO_EFFECT')))
);
CREATE FUNCTION public.loyalty_validate_reconciliation_case() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF NOT EXISTS (
  SELECT 1 FROM public.loyalty_checkout_bindings cb
  JOIN public.loyalty_command_bindings b ON b.command_id=NEW.opened_command_id
  WHERE cb.order_id=NEW.order_id AND cb.reservation_id=NEW.reservation_id
   AND b.realm='SYSTEM' AND b.actor_id=1 AND b.operation='TERMINAL_SETTLE'
   AND b.aggregate_type='ORDER' AND b.aggregate_ref=NEW.order_id::text
 ) THEN RAISE EXCEPTION 'reconciliation case requires its bound order and settlement command' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_reconciliation_case_validate BEFORE INSERT ON public.loyalty_reconciliation_cases
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_validate_reconciliation_case();
CREATE FUNCTION public.loyalty_validate_reconciliation_event() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE c RECORD; previous RECORD;
BEGIN
 SELECT * INTO c FROM public.loyalty_reconciliation_cases WHERE id=NEW.case_id;
 IF NOT FOUND OR NEW.revision NOT IN (0,1) OR NEW.recorded_at<c.opened_at
  OR (NEW.revision=0 AND NEW.command_id<>c.opened_command_id)
  OR NOT EXISTS(SELECT 1 FROM public.loyalty_command_bindings b WHERE b.command_id=NEW.command_id AND b.realm='SYSTEM' AND b.actor_id=1
   AND b.operation='TERMINAL_SETTLE' AND b.aggregate_type='ORDER' AND b.aggregate_ref=c.order_id::text) THEN
  RAISE EXCEPTION 'reconciliation event does not extend its case' USING ERRCODE='23514'; END IF;
 IF NEW.revision=1 THEN
  SELECT * INTO previous FROM public.loyalty_reconciliation_case_events e WHERE e.case_id=NEW.case_id AND e.revision=0;
  IF NOT FOUND OR previous.state<>'OPEN' OR NEW.recorded_at<previous.recorded_at THEN
   RAISE EXCEPTION 'only an open reconciliation case can be resolved' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_reconciliation_event_validate BEFORE INSERT ON public.loyalty_reconciliation_case_events
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_validate_reconciliation_event();
CREATE FUNCTION public.loyalty_check_reconciliation_closure() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE c RECORD; reservation_state TEXT; target UUID;
BEGIN
 IF TG_TABLE_NAME='loyalty_reconciliation_cases' THEN
  IF NOT EXISTS(SELECT 1 FROM public.loyalty_reconciliation_case_events e WHERE e.case_id=NEW.id AND e.revision=0) THEN
   RAISE EXCEPTION 'reconciliation case requires its opening event' USING ERRCODE='23514'; END IF;
  RETURN NULL;
 END IF;
 SELECT * INTO STRICT c FROM public.loyalty_reconciliation_cases WHERE id=NEW.case_id;
 SELECT state INTO STRICT reservation_state FROM public.loyalty_reservation_states WHERE reservation_id=c.reservation_id;
 IF NOT ((NEW.state='OPEN' AND reservation_state='RECONCILIATION_REQUIRED')
  OR (NEW.state='BLOCKED_CONFLICT' AND reservation_state='RELEASED' AND EXISTS(
       SELECT 1 FROM public.loyalty_unpaid_retry_fences f WHERE f.order_id=c.order_id AND f.reservation_id=c.reservation_id))
  OR (NEW.state='RESOLVED_EFFECT_APPLIED' AND reservation_state='COMMITTED')
  OR (NEW.state='RESOLVED_NO_EFFECT' AND reservation_state='RELEASED')) THEN
  RAISE EXCEPTION 'reconciliation state contradicts reservation evidence' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_loyalty_reconciliation_case_closure AFTER INSERT ON public.loyalty_reconciliation_cases
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_check_reconciliation_closure();
CREATE CONSTRAINT TRIGGER trg_loyalty_reconciliation_event_closure AFTER INSERT ON public.loyalty_reconciliation_case_events
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.loyalty_check_reconciliation_closure();

DO $$
DECLARE evidence TEXT;
BEGIN
 FOREACH evidence IN ARRAY ARRAY['loyalty_settlement_receipts','loyalty_settlement_audit','loyalty_reconciliation_cases','loyalty_reconciliation_case_events'] LOOP
  EXECUTE format('CREATE TRIGGER trg_loyalty_immutable BEFORE UPDATE OR DELETE ON public.%I FOR EACH ROW EXECUTE FUNCTION public.loyalty_reject_evidence_mutation()',evidence);
  EXECUTE format('CREATE TRIGGER trg_loyalty_immutable_truncate BEFORE TRUNCATE ON public.%I FOR EACH STATEMENT EXECUTE FUNCTION public.loyalty_reject_evidence_mutation()',evidence);
  EXECUTE format('ALTER TABLE public.%I OWNER TO storecore_migrator',evidence);
  EXECUTE format('REVOKE ALL ON public.%I FROM PUBLIC,storecore_runtime',evidence);
 END LOOP;
END $$;

ALTER FUNCTION public.loyalty_guard_attempt_after_terminal_authority() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_withhold_credited_outcome_for_reversal() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_withhold_projection_for_reversal() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_validate_settlement_receipt() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_check_settlement_receipt_closure() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_validate_reconciliation_case() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_validate_reconciliation_event() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_check_reconciliation_closure() OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_guard_attempt_after_terminal_authority(),public.loyalty_withhold_credited_outcome_for_reversal(),
 public.loyalty_withhold_projection_for_reversal(),public.loyalty_validate_settlement_receipt(),public.loyalty_check_settlement_receipt_closure(),
 public.loyalty_validate_reconciliation_case(),public.loyalty_validate_reconciliation_event(),public.loyalty_check_reconciliation_closure()
 FROM PUBLIC,storecore_runtime;
