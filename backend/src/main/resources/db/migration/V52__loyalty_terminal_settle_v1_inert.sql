-- PCC-015E3 E31. V41-V51 stay published and are not edited.
-- The V49/V51 loyalty_terminal_settle(UUID, BIGINT) stub is not replaced and stays unused.
-- This adds the distinct owner-only loyalty_terminal_settle_v1(JSONB) entrypoint.
-- Its body is inert: every input, including SQL NULL, raises 0A000.
-- E32/E33 may replace only that body later. E2 is not granted or called.
-- Rows already stored in the V51 settlement and reconciliation tables are scaffold,
-- not E30 operational success. New rows in those tables stay scaffold too.

DO $$
DECLARE evidence TEXT;
BEGIN
 FOREACH evidence IN ARRAY ARRAY['loyalty_settlement_receipts','loyalty_settlement_audit','loyalty_reconciliation_cases','loyalty_reconciliation_case_events'] LOOP
  EXECUTE format('ALTER TABLE public.%I ADD COLUMN contract_generation VARCHAR(32) NOT NULL DEFAULT ''V51_SCAFFOLD''', evidence);
  EXECUTE format('ALTER TABLE public.%I ADD CONSTRAINT %I CHECK (contract_generation=''V51_SCAFFOLD'')', evidence, 'ck_'||evidence||'_v51_scaffold');
 END LOOP;
END $$;

CREATE FUNCTION public.loyalty_terminal_settle_v1(p_request JSONB) RETURNS JSONB
 LANGUAGE plpgsql SECURITY DEFINER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 RAISE EXCEPTION 'LOYALTY_TERMINAL_SETTLEMENT_NOT_ACTIVATED' USING ERRCODE='0A000';
END $$;
ALTER FUNCTION public.loyalty_terminal_settle_v1(JSONB) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_settle_v1(JSONB) FROM PUBLIC, storecore_runtime;
