-- E31B initial inert slice only. Published V41-V51 are unchanged.
-- This function never reads or adopts V51 scaffolds and never produces effects,
-- cases, receipts or audit. Operational E30 schema/closure remains future work.
CREATE FUNCTION public.loyalty_terminal_settle_v1(p_request JSONB) RETURNS JSONB
 LANGUAGE plpgsql SECURITY DEFINER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 RAISE EXCEPTION 'LOYALTY_BOUND_TERMINAL_SETTLEMENT_NOT_ACTIVATED' USING ERRCODE='0A000';
END $$;
ALTER FUNCTION public.loyalty_terminal_settle_v1(JSONB) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_settle_v1(JSONB) FROM PUBLIC,storecore_runtime;
