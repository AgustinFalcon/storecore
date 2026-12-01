-- E31 forward reconciliation. Published V41-V52 stay byte-for-byte unchanged.
-- The V49 stub and the V52 inert loyalty_terminal_settle_v1 body are not replaced.
-- E2 stays unactivated: this migration grants nothing to storecore_runtime.

-- Historical V51 settlement and reconciliation rows are scaffold, never operational success.
DO $$
DECLARE evidence TEXT;
BEGIN
 FOREACH evidence IN ARRAY ARRAY['loyalty_settlement_receipts','loyalty_settlement_audit','loyalty_reconciliation_cases','loyalty_reconciliation_case_events'] LOOP
  EXECUTE format('ALTER TABLE public.%I ADD COLUMN contract_generation VARCHAR(32) NOT NULL DEFAULT ''V51_SCAFFOLD''', evidence);
  EXECUTE format('ALTER TABLE public.%I ADD CONSTRAINT %I CHECK (contract_generation=''V51_SCAFFOLD'')', evidence, 'ck_'||evidence||'_v51_scaffold');
 END LOOP;
END $$;

-- Residual 1 and fence write order. V51 required RELEASED state but not the history
-- row, and it did not reject a paid or contradictory local payment.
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
   AND p.status IN ('PENDING','REJECTED','CANCELLED')
 ) THEN RAISE EXCEPTION 'unpaid retry fence correlation mismatch' USING ERRCODE='23514'; END IF;
 IF NOT EXISTS (
  SELECT 1 FROM public.loyalty_reservation_states st
  JOIN public.loyalty_reservation_history h ON h.reservation_id=st.reservation_id AND h.revision=st.revision AND h.to_state='RELEASED'
  WHERE st.reservation_id=NEW.reservation_id AND st.state='RELEASED' AND st.revision>=2
 ) THEN RAISE EXCEPTION 'unpaid retry fence requires the released reservation history' USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM public.payments pay WHERE pay.order_id=NEW.order_id AND pay.status IN ('APPROVED','REFUNDED','CHARGED_BACK'))
  OR EXISTS(SELECT 1 FROM public.orders o WHERE o.id=NEW.order_id AND o.status IN ('PAID','PAID_STOCK_REVIEW')) THEN
  RAISE EXCEPTION 'unpaid retry fence rejects paid or contradictory payment authority' USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM public.mp_order_commercial_applications x WHERE x.order_id=NEW.order_id AND x.transition='PAYMENT_ACCREDITED')
  OR EXISTS(SELECT 1 FROM public.loyalty_terminal_authority_witnesses x WHERE x.order_id=NEW.order_id AND x.authority='ACCREDITED') THEN
  RAISE EXCEPTION 'unpaid retry fence is forbidden once any accreditation exists' USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM public.mp_order_reversal_cases rc JOIN public.mp_checkout_attempts t ON t.id=rc.attempt_id WHERE t.order_id=NEW.order_id) THEN
  RAISE EXCEPTION 'unpaid retry fence is forbidden while a reversal case exists' USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM public.mp_checkout_attempts t WHERE t.order_id=NEW.order_id AND t.state<>'TERMINAL_UNPAID_VERIFIED') THEN
  RAISE EXCEPTION 'unpaid retry fence requires every attempt to be unpaid verified' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;

-- Residual 3, on the issuance tables V51 did not guard. Any review state withholds.
CREATE FUNCTION public.loyalty_withhold_positive_issuance_for_reversal() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE source_order TEXT;
BEGIN
 IF TG_TABLE_NAME='loyalty_source_applications' THEN
  IF NEW.source_type='PAYMENT_ACCREDITATION' AND EXISTS(
   SELECT 1 FROM public.mp_order_reversal_cases rc JOIN public.mp_checkout_attempts t ON t.id=rc.attempt_id
   WHERE t.order_id::text=NEW.source_id) THEN
   RAISE EXCEPTION 'reversal case withholds positive earning issuance' USING ERRCODE='23514'; END IF;
 ELSIF TG_TABLE_NAME='loyalty_ledger' AND NEW.movement='EARN' THEN
  SELECT s.source_id INTO source_order FROM public.loyalty_source_applications s
   WHERE s.id=NEW.source_application_id AND s.source_type='PAYMENT_ACCREDITATION';
  IF FOUND AND EXISTS(
   SELECT 1 FROM public.mp_order_reversal_cases rc JOIN public.mp_checkout_attempts t ON t.id=rc.attempt_id
   WHERE t.order_id::text=source_order) THEN
   RAISE EXCEPTION 'reversal case withholds positive earning issuance' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_source_reversal_guard BEFORE INSERT ON public.loyalty_source_applications
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_withhold_positive_issuance_for_reversal();
CREATE TRIGGER trg_loyalty_ledger_reversal_guard BEFORE INSERT ON public.loyalty_ledger
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_withhold_positive_issuance_for_reversal();

-- REDEEM/EXPIRE vocabulary keeps whole-second evidence for every historical movement.
-- Only a REDEEM or EXPIRE row correlated to a terminal authority witness may store the
-- exact microsecond observed_at. Allocation instants must equal that ledger instant.
DO $$
DECLARE c RECORD;
BEGIN
 FOR c IN
  SELECT conrelid::regclass AS rel, conname FROM pg_constraint
  WHERE conrelid IN ('public.loyalty_ledger'::regclass,'public.loyalty_allocation_events'::regclass)
   AND contype='c' AND pg_get_constraintdef(oid) LIKE '%date_trunc%' AND pg_get_constraintdef(oid) LIKE '%recorded_at%'
 LOOP
  EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I', c.rel, c.conname);
 END LOOP;
END $$;

CREATE FUNCTION public.loyalty_validate_terminal_timestamp() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF NOT isfinite(NEW.recorded_at) THEN
  RAISE EXCEPTION 'loyalty evidence instant must be finite' USING ERRCODE='23514'; END IF;
 IF date_trunc('second',NEW.recorded_at)=NEW.recorded_at THEN RETURN NEW; END IF;
 IF TG_TABLE_NAME='loyalty_ledger' THEN
  IF NEW.movement='REDEEM' AND EXISTS(
   SELECT 1 FROM public.loyalty_source_applications s
   JOIN public.loyalty_checkout_bindings b ON b.reservation_id::text=s.source_id
   JOIN public.loyalty_terminal_authority_witnesses w ON w.order_id=b.order_id AND w.observed_at=NEW.recorded_at
   WHERE s.id=NEW.source_application_id AND s.wallet_id=NEW.wallet_id AND s.source_type='REDEMPTION'
  ) THEN RETURN NEW; END IF;
  IF NEW.movement='EXPIRE' AND EXISTS(
   SELECT 1 FROM public.loyalty_source_applications s
   JOIN public.loyalty_checkout_bindings b ON b.reservation_id::text=s.source_id
   JOIN public.loyalty_terminal_authority_witnesses w ON w.order_id=b.order_id AND w.observed_at=NEW.recorded_at
   JOIN public.loyalty_reservation_allocations ra ON ra.reservation_id=b.reservation_id AND ra.wallet_id=NEW.wallet_id
   JOIN public.loyalty_lots l ON l.id=ra.lot_id AND NEW.recorded_at>=l.expires_at
   WHERE s.id=NEW.source_application_id AND s.wallet_id=NEW.wallet_id AND s.source_type='EXPIRY'
  ) THEN RETURN NEW; END IF;
 ELSIF TG_TABLE_NAME='loyalty_allocation_events' THEN
  IF NEW.kind='REDEEM' AND EXISTS(
   SELECT 1 FROM public.loyalty_ledger e
   WHERE e.id=NEW.ledger_id AND e.wallet_id=NEW.wallet_id AND e.recorded_at=NEW.recorded_at AND e.movement='REDEEM'
  ) THEN RETURN NEW; END IF;
  IF NEW.kind='EXPIRE' AND EXISTS(
   SELECT 1 FROM public.loyalty_ledger e
   JOIN public.loyalty_source_applications s ON s.id=e.source_application_id AND s.wallet_id=e.wallet_id AND s.source_type='EXPIRY'
   JOIN public.loyalty_checkout_bindings b ON b.reservation_id::text=s.source_id
   JOIN public.loyalty_terminal_authority_witnesses w ON w.order_id=b.order_id AND w.observed_at=e.recorded_at
   JOIN public.loyalty_reservation_allocations ra ON ra.reservation_id=b.reservation_id AND ra.wallet_id=NEW.wallet_id AND ra.lot_id=NEW.lot_id
   JOIN public.loyalty_lots l ON l.id=ra.lot_id AND e.recorded_at>=l.expires_at
   WHERE e.id=NEW.ledger_id AND e.wallet_id=NEW.wallet_id AND e.movement='EXPIRE' AND e.recorded_at=NEW.recorded_at
  ) THEN RETURN NEW; END IF;
 END IF;
 RAISE EXCEPTION 'only terminal settlement evidence may use a fractional instant' USING ERRCODE='23514';
END $$;
CREATE TRIGGER trg_loyalty_ledger_terminal_timestamp BEFORE INSERT OR UPDATE ON public.loyalty_ledger
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_validate_terminal_timestamp();
CREATE TRIGGER trg_loyalty_allocation_terminal_timestamp BEFORE INSERT OR UPDATE ON public.loyalty_allocation_events
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_validate_terminal_timestamp();

ALTER FUNCTION public.loyalty_withhold_positive_issuance_for_reversal() OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_validate_terminal_timestamp() OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_withhold_positive_issuance_for_reversal(), public.loyalty_validate_terminal_timestamp()
 FROM PUBLIC, storecore_runtime;
