-- PCC-015E1A: forward-only dormant scaffolding. V48 remains published history.
ALTER TABLE public.loyalty_command_bindings DROP CONSTRAINT ck_loyalty_command_aggregate;
ALTER TABLE public.loyalty_command_bindings ADD CONSTRAINT ck_loyalty_command_aggregate CHECK(
 (aggregate_type IN ('WALLET','CATALOG_VARIANT','ORDER') AND aggregate_ref ~ '^[1-9][0-9]{0,18}$' AND aggregate_ref::numeric<=9223372036854775807)
 OR (aggregate_type='RESERVATION' AND aggregate_ref ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' AND aggregate_ref<>'00000000-0000-0000-0000-000000000000'));
ALTER TABLE public.loyalty_command_bindings DROP CONSTRAINT ck_loyalty_command_authority;
ALTER TABLE public.loyalty_command_bindings ADD CONSTRAINT ck_loyalty_command_authority CHECK(
 (realm='USER' AND operation='ADMIN_ADJUSTMENT' AND aggregate_type='WALLET') OR
 (realm='SYSTEM' AND operation='MATERIALIZE_EXPIRY' AND aggregate_type='WALLET') OR
 (realm='CUSTOMER' AND operation='CREATE_RESERVATION' AND aggregate_type='WALLET') OR
 (realm='CUSTOMER' AND operation='CANCEL_RESERVATION' AND aggregate_type='RESERVATION') OR
 (realm='SYSTEM' AND operation='EXPIRE_RESERVATION' AND aggregate_type='RESERVATION') OR
 (realm='USER' AND operation='APPEND_PRICE_PROFILE' AND aggregate_type='CATALOG_VARIANT') OR
 (realm='SYSTEM' AND operation='TERMINAL_SETTLE' AND aggregate_type='ORDER'));

CREATE TABLE public.loyalty_unpaid_retry_fences (
 order_id BIGINT PRIMARY KEY REFERENCES public.orders(id) ON DELETE RESTRICT,
 reservation_id UUID NOT NULL UNIQUE REFERENCES public.loyalty_reservations(id) ON DELETE RESTRICT,
 application_id BIGINT NOT NULL UNIQUE REFERENCES public.mp_order_commercial_applications(id) ON DELETE RESTRICT,
 FOREIGN KEY(order_id) REFERENCES public.loyalty_checkout_bindings(order_id) ON DELETE RESTRICT,
 FOREIGN KEY(reservation_id) REFERENCES public.loyalty_checkout_bindings(reservation_id) ON DELETE RESTRICT
);
CREATE FUNCTION public.loyalty_validate_unpaid_retry_fence() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
 -- Structural correlation only. E3 must lock/recheck complete live financial
 -- authority and insert the fence atomically with bound release before activation.
 IF NOT EXISTS (
  SELECT 1 FROM public.loyalty_checkout_bindings b
  JOIN public.loyalty_reservations r ON r.id=b.reservation_id
  JOIN public.loyalty_wallets w ON w.id=r.wallet_id
  JOIN public.orders o ON o.id=b.order_id AND o.customer_id=w.customer_id
  JOIN public.payments p ON p.id=b.payment_id AND p.order_id=b.order_id
  JOIN public.mp_order_commercial_applications a ON a.id=NEW.application_id AND a.order_id=b.order_id
  JOIN public.mp_checkout_attempts t ON t.id=a.attempt_id AND t.order_id=b.order_id AND t.payment_id=b.payment_id
  JOIN public.mp_order_notification_inbox i ON i.id=a.inbox_id
  WHERE b.order_id=NEW.order_id AND b.reservation_id=NEW.reservation_id
   AND a.transition IN ('PAYMENT_REJECTED','PAYMENT_CANCELLED') AND a.confirmed_amount=0
   AND a.confirmed_currency='ARS' AND o.currency='ARS' AND p.currency='ARS' AND t.currency='ARS'
   AND t.amount=p.amount AND p.amount=o.total AND t.state='TERMINAL_UNPAID_VERIFIED'
   AND a.provider_order_id=t.provider_order_id AND a.provider_order_id=i.provider_order_id_candidate
   AND a.provider_order_id=i.query_data_id AND i.disposition='PROCESSABLE'
 ) THEN RAISE EXCEPTION 'unpaid retry fence correlation mismatch' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_loyalty_unpaid_retry_fence_validate BEFORE INSERT ON public.loyalty_unpaid_retry_fences
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_validate_unpaid_retry_fence();
CREATE TRIGGER trg_loyalty_unpaid_retry_fence_immutable BEFORE UPDATE OR DELETE ON public.loyalty_unpaid_retry_fences
 FOR EACH ROW EXECUTE FUNCTION public.loyalty_reject_evidence_mutation();
CREATE TRIGGER trg_loyalty_unpaid_retry_fence_truncate BEFORE TRUNCATE ON public.loyalty_unpaid_retry_fences
 FOR EACH STATEMENT EXECUTE FUNCTION public.loyalty_reject_evidence_mutation();
ALTER TABLE public.loyalty_unpaid_retry_fences OWNER TO storecore_migrator;
REVOKE ALL ON public.loyalty_unpaid_retry_fences FROM PUBLIC,storecore_runtime;
GRANT SELECT ON public.loyalty_unpaid_retry_fences TO storecore_runtime;
ALTER FUNCTION public.loyalty_validate_unpaid_retry_fence() OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_validate_unpaid_retry_fence() FROM PUBLIC,storecore_runtime;

-- The signature and JSONB transport are reserved; E3 replaces this body forward.
-- Deliberately not STRICT: null arguments must fail with the same dormant error.
CREATE FUNCTION public.loyalty_terminal_settle(p_command_id UUID,p_order_id BIGINT) RETURNS JSONB
 LANGUAGE plpgsql SECURITY DEFINER CALLED ON NULL INPUT
 SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
 RAISE EXCEPTION 'LOYALTY_TERMINAL_SETTLEMENT_NOT_ACTIVATED' USING ERRCODE='0A000';
END $$;
ALTER FUNCTION public.loyalty_terminal_settle(UUID,BIGINT) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_settle(UUID,BIGINT) FROM PUBLIC,storecore_runtime;
