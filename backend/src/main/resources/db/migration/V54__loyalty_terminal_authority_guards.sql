-- Forward-only correction for published V53 terminal evidence guards.
-- No writer, grant, route or activation is introduced.
CREATE OR REPLACE FUNCTION public.loyalty_validate_terminal_timestamp() RETURNS TRIGGER LANGUAGE plpgsql
 SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF NOT isfinite(NEW.recorded_at) THEN
  RAISE EXCEPTION 'loyalty evidence instant must be finite' USING ERRCODE='23514'; END IF;

 IF TG_TABLE_NAME='loyalty_ledger' THEN
  IF NEW.movement='REDEEM' AND EXISTS(
   SELECT 1 FROM public.loyalty_source_applications s
   JOIN public.loyalty_checkout_bindings b ON b.reservation_id::text=s.source_id
   JOIN public.loyalty_reservations r ON r.id=b.reservation_id AND r.wallet_id=NEW.wallet_id
   JOIN public.loyalty_terminal_authority_witnesses w ON w.order_id=b.order_id
    AND w.observed_at=NEW.recorded_at AND w.authority='ACCREDITED'
   WHERE s.id=NEW.source_application_id AND s.wallet_id=NEW.wallet_id AND s.source_type='REDEMPTION'
  ) THEN RETURN NEW; END IF;

  IF NEW.movement='EXPIRE' THEN
   IF EXISTS(
    SELECT 1 FROM public.loyalty_source_applications s
    JOIN public.loyalty_checkout_bindings b ON b.reservation_id::text=s.source_id
    WHERE s.id=NEW.source_application_id AND s.wallet_id=NEW.wallet_id AND s.source_type='EXPIRY'
   ) THEN
    IF EXISTS(
     SELECT 1 FROM public.loyalty_source_applications s
     JOIN public.loyalty_checkout_bindings b ON b.reservation_id::text=s.source_id
     JOIN public.loyalty_reservations r ON r.id=b.reservation_id AND r.wallet_id=NEW.wallet_id
     JOIN public.loyalty_terminal_authority_witnesses w ON w.order_id=b.order_id
      AND w.observed_at=NEW.recorded_at AND w.authority IN ('ACCREDITED','VERIFIED_UNPAID')
     JOIN public.loyalty_lots l ON l.wallet_id=NEW.wallet_id AND NEW.recorded_at>=l.expires_at
     JOIN public.loyalty_lot_partitions p ON p.lot_id=l.id AND p.wallet_id=NEW.wallet_id
      AND (p.free>0 OR p.held>0)
     WHERE s.id=NEW.source_application_id AND s.wallet_id=NEW.wallet_id AND s.source_type='EXPIRY'
    ) THEN RETURN NEW; END IF;
   ELSIF date_trunc('second',NEW.recorded_at)=NEW.recorded_at THEN
    RETURN NEW;
   END IF;
  ELSIF NEW.movement<>'REDEEM' AND date_trunc('second',NEW.recorded_at)=NEW.recorded_at THEN
   RETURN NEW;
  END IF;

 ELSIF TG_TABLE_NAME='loyalty_allocation_events' THEN
  IF NEW.kind='REDEEM' AND EXISTS(
   SELECT 1 FROM public.loyalty_ledger e
   JOIN public.loyalty_source_applications s ON s.id=e.source_application_id
    AND s.wallet_id=e.wallet_id AND s.source_type='REDEMPTION'
   JOIN public.loyalty_checkout_bindings b ON b.reservation_id::text=s.source_id
   JOIN public.loyalty_terminal_authority_witnesses w ON w.order_id=b.order_id
    AND w.observed_at=e.recorded_at AND w.authority='ACCREDITED'
   JOIN public.loyalty_reservation_allocations ra ON ra.reservation_id=b.reservation_id
    AND ra.wallet_id=NEW.wallet_id AND ra.lot_id=NEW.lot_id
   WHERE e.id=NEW.ledger_id AND e.wallet_id=NEW.wallet_id AND e.movement='REDEEM'
    AND e.recorded_at=NEW.recorded_at
  ) THEN RETURN NEW; END IF;

  IF NEW.kind='EXPIRE' THEN
   IF EXISTS(
    SELECT 1 FROM public.loyalty_ledger e
    JOIN public.loyalty_source_applications s ON s.id=e.source_application_id
     AND s.wallet_id=e.wallet_id AND s.source_type='EXPIRY'
    JOIN public.loyalty_checkout_bindings b ON b.reservation_id::text=s.source_id
    WHERE e.id=NEW.ledger_id AND e.wallet_id=NEW.wallet_id AND e.movement='EXPIRE'
   ) THEN
    IF EXISTS(
     SELECT 1 FROM public.loyalty_ledger e
     JOIN public.loyalty_source_applications s ON s.id=e.source_application_id
      AND s.wallet_id=e.wallet_id AND s.source_type='EXPIRY'
     JOIN public.loyalty_checkout_bindings b ON b.reservation_id::text=s.source_id
     JOIN public.loyalty_reservations r ON r.id=b.reservation_id AND r.wallet_id=NEW.wallet_id
     JOIN public.loyalty_terminal_authority_witnesses w ON w.order_id=b.order_id
      AND w.observed_at=e.recorded_at AND w.authority IN ('ACCREDITED','VERIFIED_UNPAID')
     JOIN public.loyalty_lots l ON l.id=NEW.lot_id AND l.wallet_id=NEW.wallet_id
      AND NEW.recorded_at>=l.expires_at
     WHERE e.id=NEW.ledger_id AND e.wallet_id=NEW.wallet_id AND e.movement='EXPIRE'
      AND e.recorded_at=NEW.recorded_at
    ) THEN RETURN NEW; END IF;
   ELSIF date_trunc('second',NEW.recorded_at)=NEW.recorded_at THEN
    RETURN NEW;
   END IF;
  ELSIF NEW.kind<>'REDEEM' AND date_trunc('second',NEW.recorded_at)=NEW.recorded_at THEN
   RETURN NEW;
  END IF;
 END IF;

 RAISE EXCEPTION 'terminal loyalty evidence authority mismatch' USING ERRCODE='23514';
END $$;

ALTER FUNCTION public.loyalty_validate_terminal_timestamp() OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_validate_terminal_timestamp() FROM PUBLIC,storecore_runtime;
