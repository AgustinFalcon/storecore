-- PCC-015D3 boundary authority. Spending remains DISABLED by default.
-- Historical migrations and numeric evidence remain untouched.
-- Promote the reviewed module vocabulary without activating spending. Published
-- configurations and every other module remain byte-for-byte unchanged.
DO $$
DECLARE optional BOOLEAN; c RECORD; updated INTEGER; other_modules JSONB; configurations JSONB;
BEGIN
 LOCK TABLE public.capability_modules IN ACCESS EXCLUSIVE MODE;
 SELECT future_optional INTO STRICT optional FROM public.capability_modules WHERE module_code='LOYALTY';
 SELECT state,config_schema_version,config INTO STRICT c FROM public.module_configurations
  WHERE module_code='LOYALTY' AND scope_kind='INSTALLATION' AND scope_key='DEFAULT' FOR UPDATE;
 IF optional IS DISTINCT FROM TRUE OR c.state IS DISTINCT FROM 'DISABLED' OR c.config_schema_version IS DISTINCT FROM 1 OR c.config IS DISTINCT FROM '{}'::jsonb
 THEN RAISE EXCEPTION 'PCC-015D3 requires untouched DISABLED loyalty configuration'; END IF;
 SELECT jsonb_agg(to_jsonb(m) ORDER BY module_code) INTO other_modules FROM public.capability_modules m WHERE module_code<>'LOYALTY';
 SELECT jsonb_agg(to_jsonb(m) ORDER BY id) INTO configurations FROM public.module_configurations m;
 ALTER TABLE public.capability_modules DISABLE TRIGGER trg_prevent_capability_module_mutation;
 UPDATE public.capability_modules SET future_optional=false WHERE module_code='LOYALTY' AND future_optional;
 GET DIAGNOSTICS updated=ROW_COUNT;
 ALTER TABLE public.capability_modules ENABLE ALWAYS TRIGGER trg_prevent_capability_module_mutation;
 IF updated<>1 OR (SELECT jsonb_agg(to_jsonb(m) ORDER BY module_code) FROM public.capability_modules m WHERE module_code<>'LOYALTY') IS DISTINCT FROM other_modules
  OR (SELECT jsonb_agg(to_jsonb(m) ORDER BY id) FROM public.module_configurations m) IS DISTINCT FROM configurations
 THEN RAISE EXCEPTION 'PCC-015D3 changed configuration or another module'; END IF;
END $$;
INSERT INTO public.capability_actions(module_code,action_code,allows_write,action_kind,allowed_when_paused,customer_allowed) VALUES
 ('LOYALTY','READ_SELF',false,'READ',false,true),
 ('LOYALTY','READ_ADMIN',false,'READ',false,false),
 ('LOYALTY','RESERVE',true,'WRITE',false,true),
 ('LOYALTY','BIND_CHECKOUT',true,'WRITE',false,true),
 ('LOYALTY','CANCEL_HELD',true,'WRITE',false,true),
 ('LOYALTY','EXPIRE_QUOTED',true,'WRITE',false,false),
 ('LOYALTY','ADMIN_ADJUST',true,'WRITE',false,false),
 ('LOYALTY','TERMINAL_SETTLE',true,'WRITE',false,false);

-- Lock the complete module action authority before reading kills: any active
-- loyalty kill blocks all loyalty actions, including safety, until explicit clear.
CREATE FUNCTION public.loyalty_admission_context(p_action TEXT)
RETURNS TABLE(configuration_state TEXT,kill_state TEXT)
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE v_configuration RECORD; v_action RECORD; v_kill RECORD; v_blocked BOOLEAN:=false;
BEGIN
 configuration_state:='UNKNOWN'; kill_state:='UNKNOWN';
 IF p_action IS NULL OR p_action NOT IN
  ('READ_SELF','READ_ADMIN','RESERVE','BIND_CHECKOUT','CANCEL_HELD','EXPIRE_QUOTED','ADMIN_ADJUST','TERMINAL_SETTLE')
 THEN RETURN NEXT; RETURN; END IF;
 PERFORM action_code FROM public.capability_actions WHERE module_code='LOYALTY' ORDER BY action_code FOR SHARE;
 SELECT action_kind,allows_write,allowed_when_paused,customer_allowed INTO v_action
  FROM public.capability_actions WHERE module_code='LOYALTY' AND action_code=p_action;
 IF NOT FOUND OR v_action.action_kind<>(CASE WHEN p_action IN ('READ_SELF','READ_ADMIN') THEN 'READ' ELSE 'WRITE' END)
  OR v_action.allows_write IS DISTINCT FROM (p_action NOT IN ('READ_SELF','READ_ADMIN'))
  OR v_action.allowed_when_paused IS NOT FALSE
  OR v_action.customer_allowed IS DISTINCT FROM (p_action IN ('READ_SELF','RESERVE','BIND_CHECKOUT','CANCEL_HELD'))
 THEN RETURN NEXT; RETURN; END IF;
 SELECT state,config_schema_version,config INTO v_configuration FROM public.module_configurations
  WHERE module_code='LOYALTY' AND scope_kind='INSTALLATION' AND scope_key='DEFAULT' FOR SHARE;
 IF NOT FOUND OR v_configuration.config_schema_version<>1 OR v_configuration.config<>'{}'::jsonb
  OR v_configuration.state NOT IN ('ACTIVE','READ_ONLY','PAUSED','ERROR','DISABLED') THEN RETURN NEXT; RETURN; END IF;
 FOR v_kill IN SELECT owner,reason,created_at,expires_at,removal_ticket,removed_at FROM public.capability_kill_switches
  WHERE module_code='LOYALTY' AND scope_kind='INSTALLATION' AND scope_key='DEFAULT' AND active FOR SHARE
 LOOP
  IF v_kill.owner IS NULL OR btrim(v_kill.owner)='' OR v_kill.reason IS NULL OR btrim(v_kill.reason)=''
   OR v_kill.removal_ticket IS NULL OR btrim(v_kill.removal_ticket)='' OR v_kill.removed_at IS NOT NULL
   OR v_kill.created_at IS NULL OR NOT isfinite(v_kill.created_at) OR v_kill.expires_at IS NULL OR NOT isfinite(v_kill.expires_at)
   OR v_kill.expires_at<=v_kill.created_at THEN RETURN NEXT; RETURN; END IF;
  v_blocked:=true;
 END LOOP;
 configuration_state:=v_configuration.state; kill_state:=CASE WHEN v_blocked THEN 'BLOCKED' ELSE 'CLEAR' END;
 RETURN NEXT;
END $$;
ALTER FUNCTION public.loyalty_admission_context(TEXT) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_admission_context(TEXT) FROM PUBLIC,storecore_runtime;
GRANT EXECUTE ON FUNCTION public.loyalty_admission_context(TEXT) TO storecore_runtime;

-- Internal defense for the two spending writers. The application domain owns
-- actor authorization; these writers separately prove the live CUSTOMER session.
CREATE FUNCTION public.loyalty_require_action(p_action TEXT) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE v_context RECORD;
BEGIN
 SELECT * INTO STRICT v_context FROM public.loyalty_admission_context(p_action);
 IF v_context.configuration_state IS NULL OR v_context.configuration_state='UNKNOWN' OR v_context.kill_state IS DISTINCT FROM 'CLEAR'
  OR p_action IS NULL OR p_action NOT IN ('READ_SELF','READ_ADMIN','RESERVE','BIND_CHECKOUT','CANCEL_HELD','EXPIRE_QUOTED','ADMIN_ADJUST','TERMINAL_SETTLE')
  OR (p_action IN ('RESERVE','BIND_CHECKOUT','ADMIN_ADJUST') AND v_context.configuration_state IS DISTINCT FROM 'ACTIVE') THEN
  RAISE EXCEPTION 'LOYALTY_ACTION_DENIED' USING ERRCODE='42501';
 END IF;
END $$;
ALTER FUNCTION public.loyalty_require_action(TEXT) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_require_action(TEXT) FROM PUBLIC,storecore_runtime;

CREATE OR REPLACE FUNCTION public.loyalty_prepare_checkout(p_actor BIGINT,p_session UUID,p_reservation UUID,p_expected_revision BIGINT,p_fingerprint VARCHAR)
RETURNS BIGINT LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE r RECORD; s RECORD; q RECORD; rev BIGINT; now_at TIMESTAMPTZ; lot BIGINT;
BEGIN
 PERFORM public.loyalty_assert_live_customer_session(p_actor,p_session);
 IF p_fingerprint IS NULL OR p_fingerprint !~ '^[0-9a-f]{64}$' THEN RAISE EXCEPTION 'INVALID_LOYALTY_FINGERPRINT' USING ERRCODE='22023'; END IF;
 IF p_reservation IS NULL THEN
  IF p_expected_revision IS NOT NULL THEN RAISE EXCEPTION 'INVALID_LOYALTY_SELECTION' USING ERRCODE='22023'; END IF;
  RETURN 0;
 END IF;
 PERFORM public.loyalty_require_action('BIND_CHECKOUT');
 SELECT x.*,w.customer_id INTO r FROM public.loyalty_reservations x JOIN public.loyalty_wallets w ON w.id=x.wallet_id WHERE x.id=p_reservation;
 IF NOT FOUND OR r.customer_id<>p_actor THEN RAISE EXCEPTION 'LOYALTY_RESERVATION_NOT_FOUND' USING ERRCODE='P0002'; END IF;
 IF r.cart_fingerprint IS DISTINCT FROM p_fingerprint THEN
  RAISE EXCEPTION 'LOYALTY_QUOTE_CHANGED' USING ERRCODE='23514'; END IF;
 PERFORM public.loyalty_lock_checkout_catalog(p_actor,p_session,ARRAY(SELECT variant_id FROM public.loyalty_quote_lines WHERE reservation_id=p_reservation ORDER BY variant_id));
 SELECT revision INTO STRICT rev FROM public.loyalty_wallets WHERE id=r.wallet_id FOR UPDATE;
 PERFORM 1 FROM public.loyalty_reservations WHERE id=p_reservation FOR UPDATE;
 SELECT * INTO STRICT s FROM public.loyalty_reservation_states WHERE reservation_id=p_reservation FOR UPDATE;
 PERFORM l.id FROM public.loyalty_lots l JOIN public.loyalty_lot_partitions p ON p.lot_id=l.id
  JOIN public.loyalty_reservation_allocations a ON a.lot_id=l.id AND a.reservation_id=p_reservation
  ORDER BY l.accepted_at,l.id FOR UPDATE OF l,p;
 -- Auth locks were acquired before wallet; only reread authority after waiting.
 IF NOT EXISTS(SELECT 1 FROM public.customers WHERE id=p_actor AND active) OR NOT EXISTS(
  SELECT 1 FROM public.identity_sessions WHERE id=p_session AND subject_kind='CUSTOMER' AND customer_id=p_actor
   AND revoked_at IS NULL AND idle_expires_at>clock_timestamp() AND absolute_expires_at>clock_timestamp()) THEN
  RAISE EXCEPTION 'LOYALTY_ACTOR_NOT_AUTHORIZED' USING ERRCODE='42501'; END IF;
 now_at:=date_trunc('second',clock_timestamp());
 IF s.state<>'QUOTED' OR p_expected_revision IS NULL OR s.revision<>p_expected_revision THEN RAISE EXCEPTION 'LOYALTY_RESERVATION_CONFLICT' USING ERRCODE='23514'; END IF;
 IF now_at>=r.expires_at OR now_at<r.created_at THEN RAISE EXCEPTION 'LOYALTY_RESERVATION_EXPIRED' USING ERRCODE='23514'; END IF;
 IF rev=9223372036854775807 THEN RAISE EXCEPTION 'LOYALTY_REVISION_EXHAUSTED' USING ERRCODE='23514'; END IF;
 IF (SELECT coalesce(sum(points::numeric),0) FROM public.loyalty_reservation_allocations WHERE reservation_id=p_reservation)<>r.points::numeric THEN
  RAISE EXCEPTION 'LOYALTY_ALLOCATION_DRIFT' USING ERRCODE='23514'; END IF;
 FOR lot IN SELECT lot_id FROM public.loyalty_reservation_allocations WHERE reservation_id=p_reservation ORDER BY lot_id LOOP
  PERFORM public.loyalty_assert_lot_closure(lot);
 END LOOP;
 SELECT * INTO STRICT q FROM public.loyalty_quote_snapshots WHERE reservation_id=p_reservation;
 IF q.cap_available_points IS NULL OR q.cap_available_points<q.selected_points THEN RAISE EXCEPTION 'LOYALTY_LEGACY_QUOTE_NOT_BINDABLE' USING ERRCODE='23514'; END IF;
 IF r.cart_fingerprint IS DISTINCT FROM p_fingerprint OR q.cart_fingerprint<>p_fingerprint OR EXISTS(
  SELECT 1 FROM public.loyalty_quote_lines l JOIN public.catalog_loyalty_price_profile_heads h ON h.variant_id=l.variant_id
   WHERE l.reservation_id=p_reservation AND (h.id<>l.profile_id OR h.revision<>l.profile_revision)) THEN
  RAISE EXCEPTION 'LOYALTY_QUOTE_CHANGED' USING ERRCODE='23514'; END IF;
 RETURN q.discount_minor;
END $$;

-- Fingerprint quotes require NULL legacy cart_revision; there is no numeric surrogate.
CREATE OR REPLACE FUNCTION public.loyalty_quote_checkout_reservation(
 p_actor BIGINT,p_session UUID,p_command UUID,p_reservation UUID,p_wallet BIGINT,p_cart_revision BIGINT,
 p_expected_wallet_revision BIGINT,p_points BIGINT,p_eligible_minor BIGINT,p_discount_present BOOLEAN,p_request_hash VARCHAR,
 p_fingerprint VARCHAR,p_snapshot_hash VARCHAR,p_lines JSONB
) RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE
 v_binding RECORD; v_outcome TEXT; v_recorded TIMESTAMPTZ; v_before JSONB; v_after JSONB;
 v_wallet_revision BIGINT; v_customer BIGINT; v_policy TEXT; v_available NUMERIC; v_cap BIGINT;
 v_revision_matches BOOLEAN;
 v_expiry_total NUMERIC; v_source UUID; v_ledger BIGINT; v_expiry_command UUID; v_expiry_before JSONB; v_expiry_after JSONB;
 v_row RECORD; v_remaining BIGINT; v_take BIGINT; v_ordinal INTEGER:=0; v_result UUID;
BEGIN
 IF p_actor IS NULL OR p_session IS NULL OR p_command IS NULL OR p_reservation IS NULL OR p_wallet IS NULL
  OR p_cart_revision IS NOT NULL OR p_expected_wallet_revision IS NULL OR p_points IS NULL OR p_eligible_minor IS NULL
  OR p_discount_present IS NULL OR p_request_hash IS NULL
  OR p_command='00000000-0000-0000-0000-000000000000'::uuid OR p_reservation='00000000-0000-0000-0000-000000000000'::uuid
  OR p_wallet<=0 OR p_expected_wallet_revision<0 OR p_points<=0 OR p_eligible_minor<=0
  OR p_request_hash !~ '^[0-9a-f]{64}$' THEN
  RAISE EXCEPTION 'INVALID_LOYALTY_QUOTE' USING ERRCODE='22023';
 END IF;
 PERFORM public.loyalty_assert_live_customer_session(p_actor,p_session);
 PERFORM pg_advisory_xact_lock(hashtextextended(p_command::text,0));
 IF p_fingerprint IS NULL OR p_fingerprint !~ '^[0-9a-f]{64}$'
 OR p_lines IS NULL OR jsonb_typeof(p_lines)<>'array' OR jsonb_array_length(p_lines)=0 THEN
 RAISE EXCEPTION 'INVALID_LOYALTY_QUOTE_EVIDENCE' USING ERRCODE='22023'; END IF;
 PERFORM public.loyalty_lock_checkout_catalog(p_actor,p_session,ARRAY(SELECT variant_id FROM jsonb_to_recordset(p_lines) x(variant_id BIGINT)));

 SELECT * INTO v_binding FROM public.loyalty_command_bindings b WHERE b.command_id=p_command;
 IF FOUND THEN
  IF v_binding.realm<>'CUSTOMER' OR v_binding.actor_id<>p_actor OR v_binding.operation<>'CREATE_RESERVATION'
   OR v_binding.aggregate_type<>'WALLET' OR v_binding.aggregate_ref<>p_wallet::text OR v_binding.request_hash<>p_request_hash THEN
   RAISE EXCEPTION 'LOYALTY_IDEMPOTENCY_CONFLICT' USING ERRCODE='23505';
  END IF;
  IF NOT EXISTS(SELECT 1 FROM public.loyalty_command_receipts recorded WHERE recorded.command_id=p_command
   AND recorded.before_snapshot->>'schemaVersion'='2' AND recorded.before_snapshot->>'snapshotType'='CUSTOMER_RESERVATION_COMMAND')
  THEN RAISE EXCEPTION 'LOYALTY_IDEMPOTENCY_CONFLICT' USING ERRCODE='23505'; END IF;
  SELECT r.outcome,x.reservation_id INTO STRICT v_outcome,v_result
   FROM public.loyalty_command_receipts r JOIN public.loyalty_reservation_command_results x ON x.command_id=r.command_id
   WHERE r.command_id=p_command;
  RETURN jsonb_build_object('outcome',v_outcome,'reservationId',v_result);
 END IF;

 PERFORM public.loyalty_require_action('RESERVE');
 SELECT w.revision,w.customer_id,w.policy_version INTO v_wallet_revision,v_customer,v_policy
  FROM public.loyalty_wallets w WHERE w.id=p_wallet AND w.customer_id=p_actor FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'LOYALTY_WALLET_NOT_FOUND' USING ERRCODE='P0002'; END IF;
 FOR v_row IN SELECT l.id FROM public.loyalty_lots l JOIN public.loyalty_lot_partitions p ON p.lot_id=l.id
  WHERE l.wallet_id=p_wallet ORDER BY l.accepted_at,l.id FOR UPDATE OF l,p LOOP NULL; END LOOP;
 PERFORM public.loyalty_assert_live_customer_session(p_actor,p_session);
 v_recorded:=date_trunc('second',clock_timestamp());
 v_before:=public.loyalty_wallet_snapshot(p_wallet,v_recorded);
 v_revision_matches:=v_wallet_revision=p_expected_wallet_revision;

 SELECT coalesce(sum(p.free::numeric),0) INTO v_expiry_total
  FROM public.loyalty_lots l JOIN public.loyalty_lot_partitions p ON p.lot_id=l.id
  WHERE l.wallet_id=p_wallet AND l.expires_at<=v_recorded AND p.free>0;
 IF v_expiry_total>0 THEN
  IF v_wallet_revision=9223372036854775807 THEN
   v_outcome:=CASE WHEN v_revision_matches THEN 'REVISION_EXHAUSTED' ELSE 'REVISION_CONFLICT' END;
  ELSE
   v_expiry_before:=v_before; v_source:=gen_random_uuid(); v_expiry_command:=gen_random_uuid();
   INSERT INTO public.loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at)
    VALUES(v_source,p_wallet,'EXPIRY','reservation-quote-expiry:'||p_command::text,v_policy,v_expiry_total::bigint,v_recorded);
   INSERT INTO public.loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at)
    VALUES(p_wallet,v_source,'EXPIRE',NULL,v_expiry_total::bigint,v_recorded) RETURNING id INTO v_ledger;
   FOR v_row IN SELECT l.id,p.free FROM public.loyalty_lots l JOIN public.loyalty_lot_partitions p ON p.lot_id=l.id
     WHERE l.wallet_id=p_wallet AND l.expires_at<=v_recorded AND p.free>0 ORDER BY l.accepted_at,l.id LOOP
    INSERT INTO public.loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at)
     VALUES(gen_random_uuid(),p_wallet,v_row.id,v_ledger,'EXPIRE',v_row.free,v_recorded);
    UPDATE public.loyalty_lot_partitions SET free=0,expired=expired+v_row.free WHERE lot_id=v_row.id;
   END LOOP;
   UPDATE public.loyalty_wallets SET revision=revision+1 WHERE id=p_wallet RETURNING revision INTO v_wallet_revision;
   v_expiry_after:=public.loyalty_wallet_snapshot(p_wallet,v_recorded);
   INSERT INTO public.loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash)
    VALUES(v_expiry_command,'SYSTEM',1,'MATERIALIZE_EXPIRY','WALLET',p_wallet::text,
     md5('expiry:'||p_command::text)||md5('expiry-result:'||p_command::text));
   INSERT INTO public.loyalty_command_receipts(command_id,outcome,original_http_status,before_snapshot,after_snapshot,recorded_at)
    VALUES(v_expiry_command,'APPLIED',200,v_expiry_before,v_expiry_after,v_recorded);
   INSERT INTO public.loyalty_audit(id,command_id,wallet_id,recorded_at) VALUES(gen_random_uuid(),v_expiry_command,p_wallet,v_recorded);
   v_before:=v_expiry_after;
  END IF;
 END IF;

 IF v_outcome IS NULL THEN
  SELECT coalesce(sum(p.free::numeric),0) INTO v_available FROM public.loyalty_lot_partitions p WHERE p.wallet_id=p_wallet;
  v_cap:=least(v_available::bigint,p_eligible_minor/100,p_eligible_minor/1000,10000);
  IF p_points>v_available THEN v_outcome:='INSUFFICIENT_BALANCE';
  ELSIF NOT v_revision_matches THEN v_outcome:='REVISION_CONFLICT';
  ELSIF p_discount_present THEN v_outcome:='STACKING_FORBIDDEN';
  ELSIF p_points>v_cap THEN v_outcome:='INVALID_DEFINITION';
  ELSIF v_wallet_revision=9223372036854775807 THEN v_outcome:='REVISION_EXHAUSTED';
  ELSE v_outcome:='APPLIED'; END IF;
 END IF;

 v_before:=public.loyalty_customer_command_snapshot(p_wallet,NULL,v_recorded);
 INSERT INTO public.loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash)
  VALUES(p_command,'CUSTOMER',p_actor,'CREATE_RESERVATION','WALLET',p_wallet::text,p_request_hash);
 IF v_outcome<>'APPLIED' THEN
  INSERT INTO public.loyalty_command_receipts(command_id,outcome,original_http_status,before_snapshot,after_snapshot,recorded_at)
   VALUES(p_command,v_outcome,409,v_before,v_before,v_recorded);
  INSERT INTO public.loyalty_audit(id,command_id,wallet_id,recorded_at) VALUES(gen_random_uuid(),p_command,p_wallet,v_recorded);
  INSERT INTO public.loyalty_reservation_command_results(command_id,reservation_id) VALUES(p_command,NULL);
  RETURN jsonb_build_object('outcome',v_outcome,'reservationId',NULL);
 END IF;

 IF p_snapshot_hash IS NULL OR p_snapshot_hash !~ '^[0-9a-f]{64}$' THEN RAISE EXCEPTION 'INVALID_LOYALTY_QUOTE_HASH' USING ERRCODE='22023'; END IF;
 INSERT INTO public.loyalty_reservations(id,wallet_id,policy_version,cart_revision,wallet_revision,points,created_at,expires_at,cart_fingerprint)
  VALUES(p_reservation,p_wallet,v_policy,p_cart_revision,v_wallet_revision,p_points,v_recorded,v_recorded+interval '900 seconds',p_fingerprint);
 v_remaining:=p_points;
 FOR v_row IN SELECT l.id,p.free FROM public.loyalty_lots l JOIN public.loyalty_lot_partitions p ON p.lot_id=l.id
   WHERE l.wallet_id=p_wallet AND l.expires_at>v_recorded AND p.free>0 ORDER BY l.accepted_at,l.id LOOP
  EXIT WHEN v_remaining=0; v_take:=least(v_remaining,v_row.free); v_ordinal:=v_ordinal+1;
  INSERT INTO public.loyalty_reservation_allocations(reservation_id,wallet_id,lot_id,ordinal,points)
   VALUES(p_reservation,p_wallet,v_row.id,v_ordinal,v_take);
  UPDATE public.loyalty_lot_partitions SET free=free-v_take,held=held+v_take WHERE lot_id=v_row.id;
  v_remaining:=v_remaining-v_take;
 END LOOP;
 IF v_remaining<>0 THEN RAISE EXCEPTION 'LOYALTY_ALLOCATION_DRIFT' USING ERRCODE='23514'; END IF;
 INSERT INTO public.loyalty_reservation_states(reservation_id,wallet_id,state,revision) VALUES(p_reservation,p_wallet,'QUOTED',0);
 INSERT INTO public.loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at)
  VALUES(p_reservation,p_wallet,0,NULL,'QUOTED',v_recorded);
 UPDATE public.loyalty_wallets SET revision=revision+1 WHERE id=p_wallet;

 INSERT INTO public.loyalty_quote_snapshots(reservation_id,cart_fingerprint,snapshot_hash,policy_version,wallet_revision_before,wallet_revision_after,selected_points,discount_minor,cap_available_points)
 VALUES(p_reservation,p_fingerprint,p_snapshot_hash,v_policy,v_wallet_revision,v_wallet_revision+1,p_points,p_points*100,v_available::bigint);
 INSERT INTO public.loyalty_quote_lines(reservation_id,cart_item_id,variant_id,profile_id,profile_revision,quantity,original_unit_minor,effective_unit_minor,
 gross_minor,merchandise_minor,excluded_tax_minor,eligible_minor,classification,existing_discount_state)
 SELECT p_reservation,x.* FROM jsonb_to_recordset(p_lines) x(cart_item_id BIGINT,variant_id BIGINT,profile_id BIGINT,profile_revision BIGINT,
 quantity INTEGER,original_unit_minor BIGINT,effective_unit_minor BIGINT,gross_minor BIGINT,merchandise_minor BIGINT,excluded_tax_minor BIGINT,
 eligible_minor BIGINT,classification VARCHAR,existing_discount_state VARCHAR);
 v_after:=public.loyalty_customer_command_snapshot(p_wallet,p_reservation,v_recorded);
 INSERT INTO public.loyalty_command_receipts(command_id,outcome,original_http_status,before_snapshot,after_snapshot,recorded_at)
  VALUES(p_command,'APPLIED',200,v_before,v_after,v_recorded);
 INSERT INTO public.loyalty_audit(id,command_id,wallet_id,recorded_at) VALUES(gen_random_uuid(),p_command,p_wallet,v_recorded);
 INSERT INTO public.loyalty_reservation_command_results(command_id,reservation_id) VALUES(p_command,p_reservation);
 RETURN jsonb_build_object('outcome','APPLIED','reservationId',p_reservation);
END $$;

-- Public CUSTOMER projections, frozen as V2 command snapshots. The V1 ledger
-- admits no recovery source or correction writer; unsupported partitions fail.
ALTER TABLE public.loyalty_quote_snapshots ADD COLUMN cap_available_points BIGINT CHECK(cap_available_points>=0);

CREATE FUNCTION public.loyalty_customer_wallet_snapshot(p_wallet BIGINT,p_at TIMESTAMPTZ) RETURNS JSONB
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE v_wallet RECORD; v_lot RECORD; v_available NUMERIC; v_held NUMERIC; v_expiry TIMESTAMPTZ; v_next_points NUMERIC;
BEGIN
 SELECT * INTO STRICT v_wallet FROM public.loyalty_wallets WHERE id=p_wallet;
 IF v_wallet.owner_realm<>'CUSTOMER' OR v_wallet.policy_version<>'loyalty-policy-v1' OR p_at IS NULL OR NOT isfinite(p_at) OR date_trunc('second',p_at)<>p_at
  OR EXISTS(SELECT 1 FROM public.loyalty_ledger WHERE wallet_id=p_wallet AND movement NOT IN ('EARN','MANUAL_ADJUSTMENT','EXPIRE'))
 THEN RAISE EXCEPTION 'LOYALTY_WALLET_EVIDENCE_UNAVAILABLE' USING ERRCODE='23514'; END IF;
 FOR v_lot IN SELECT id,accepted_at,policy_version FROM public.loyalty_lots WHERE wallet_id=p_wallet ORDER BY id LOOP
  IF v_lot.accepted_at>p_at OR v_lot.policy_version<>v_wallet.policy_version THEN RAISE EXCEPTION 'LOYALTY_LOT_EVIDENCE_UNAVAILABLE' USING ERRCODE='23514'; END IF;
  PERFORM public.loyalty_assert_lot_closure(v_lot.id);
 END LOOP;
 SELECT coalesce(sum(CASE WHEN l.expires_at>p_at THEN p.free::numeric ELSE 0 END),0),coalesce(sum(p.held::numeric),0),
  min(l.expires_at) FILTER(WHERE l.expires_at>p_at AND p.free>0) INTO v_available,v_held,v_expiry
  FROM public.loyalty_lots l JOIN public.loyalty_lot_partitions p ON p.lot_id=l.id AND p.wallet_id=l.wallet_id WHERE l.wallet_id=p_wallet;
 SELECT coalesce(sum(p.free::numeric),0) INTO v_next_points FROM public.loyalty_lots l JOIN public.loyalty_lot_partitions p ON p.lot_id=l.id
  WHERE l.wallet_id=p_wallet AND l.expires_at=v_expiry;
 IF EXISTS(SELECT 1 FROM public.loyalty_lot_partitions part WHERE part.wallet_id=p_wallet GROUP BY part.wallet_id
  HAVING greatest(sum(part.issued::numeric),sum(part.free::numeric),sum(part.held::numeric),sum(part.redeemed::numeric),sum(part.expired::numeric),sum(part.reversed::numeric))>9223372036854775807)
  OR greatest(v_available,v_held,v_next_points)>9223372036854775807 THEN RAISE EXCEPTION 'LOYALTY_BALANCE_OVERFLOW' USING ERRCODE='23514'; END IF;
 RETURN jsonb_build_object('walletId',v_wallet.id::text,'revision',v_wallet.revision::text,'policyVersion',v_wallet.policy_version,
  'availablePoints',v_available::bigint::text,'heldPoints',v_held::bigint::text,'recoveryPendingPoints','0',
  'nextExpiryAt',CASE WHEN v_expiry IS NULL THEN NULL ELSE to_char(v_expiry AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS"Z"') END,'nextExpiryPoints',v_next_points::bigint::text);
END $$;

CREATE FUNCTION public.loyalty_customer_reservation_snapshot(p_reservation UUID) RETURNS JSONB
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE v_reservation RECORD; v_quote RECORD; v_eligible NUMERIC; v_quote_json JSONB:=NULL; v_identity JSONB;
BEGIN
 SELECT x.*,s.state,s.revision INTO STRICT v_reservation FROM public.loyalty_reservations x JOIN public.loyalty_reservation_states s ON s.reservation_id=x.id AND s.wallet_id=x.wallet_id WHERE x.id=p_reservation;
 IF v_reservation.cart_fingerprint IS NULL THEN
  IF v_reservation.cart_revision IS NULL THEN RAISE EXCEPTION 'LOYALTY_CART_IDENTITY_UNAVAILABLE' USING ERRCODE='23514'; END IF;
  v_identity:=jsonb_build_object('kind','LEGACY_REVISION','cartRevision',v_reservation.cart_revision::text);
 ELSE
  v_identity:=jsonb_build_object('kind','FINGERPRINT','cartFingerprint',v_reservation.cart_fingerprint);
  SELECT * INTO STRICT v_quote FROM public.loyalty_quote_snapshots WHERE reservation_id=p_reservation;
  IF v_quote.cap_available_points IS NULL THEN RAISE EXCEPTION 'LOYALTY_QUOTE_CAP_UNAVAILABLE' USING ERRCODE='23514'; END IF;
  SELECT coalesce(sum(eligible_minor::numeric),0) INTO v_eligible FROM public.loyalty_quote_lines WHERE reservation_id=p_reservation;
  IF v_eligible>9223372036854775807 THEN RAISE EXCEPTION 'LOYALTY_ELIGIBLE_OVERFLOW' USING ERRCODE='23514'; END IF;
  v_quote_json:=jsonb_build_object('snapshotRevision',v_quote.snapshot_revision::text,'quoteHash',v_quote.snapshot_hash,'currency','ARS',
   'walletRevisionBefore',v_quote.wallet_revision_before::text,'walletRevisionAfter',v_quote.wallet_revision_after::text,
   'eligiblePreRedemptionMinor',v_eligible::bigint::text,'selectedPoints',v_quote.selected_points::text,'monetaryDiscountMinor',v_quote.discount_minor::text,
   'cap',jsonb_build_object('availablePoints',v_quote.cap_available_points::text,'merchandisePoints',(v_eligible::bigint/100)::text,
    'tenPercentPoints',(v_eligible::bigint/1000)::text,'policyLimitPoints','10000',
    'maximumPoints',least(v_quote.cap_available_points,v_eligible::bigint/100,v_eligible::bigint/1000,10000)::text));
 END IF;
 RETURN jsonb_build_object('reservationId',v_reservation.id::text,'revision',v_reservation.revision::text,'state',v_reservation.state,'policyVersion',v_reservation.policy_version,'points',v_reservation.points::text,
  'createdAt',to_char(v_reservation.created_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS"Z"'),'expiresAt',to_char(v_reservation.expires_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS"Z"'),
  'cartIdentity',v_identity,'quote',v_quote_json);
END $$;

CREATE FUNCTION public.loyalty_customer_command_snapshot(p_wallet BIGINT,p_reservation UUID,p_at TIMESTAMPTZ) RETURNS JSONB
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
 SELECT jsonb_build_object('schemaVersion',2,'snapshotType','CUSTOMER_RESERVATION_COMMAND','wallet',public.loyalty_customer_wallet_snapshot(p_wallet,p_at),
  'reservation',CASE WHEN p_reservation IS NULL THEN NULL ELSE public.loyalty_customer_reservation_snapshot(p_reservation) END)
$$;

-- Read-only SECURITY DEFINER readers revalidate CUSTOMER ownership. They do not
-- create wallets, receipts or audit. The caller retains identity/session locks.
CREATE FUNCTION public.loyalty_customer_read_wallet(p_actor BIGINT,p_session UUID) RETURNS JSONB
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE v_wallet_id BIGINT;
BEGIN
 PERFORM public.loyalty_require_action('READ_SELF');
 PERFORM public.loyalty_assert_live_customer_session(p_actor,p_session);
 SELECT id INTO v_wallet_id FROM public.loyalty_wallets WHERE customer_id=p_actor FOR SHARE;
 IF NOT FOUND THEN RETURN NULL; END IF;
 RETURN public.loyalty_customer_wallet_snapshot(v_wallet_id,date_trunc('second',clock_timestamp()));
END $$;
CREATE FUNCTION public.loyalty_customer_read_reservation(p_actor BIGINT,p_session UUID,p_reservation UUID) RETURNS JSONB
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
 PERFORM public.loyalty_require_action('READ_SELF');
 PERFORM public.loyalty_assert_live_customer_session(p_actor,p_session);
 IF NOT EXISTS(SELECT 1 FROM public.loyalty_reservations r JOIN public.loyalty_wallets w ON w.id=r.wallet_id WHERE r.id=p_reservation AND w.customer_id=p_actor) THEN RETURN NULL; END IF;
 RETURN public.loyalty_customer_reservation_snapshot(p_reservation);
END $$;

CREATE FUNCTION public.loyalty_customer_record_rejection(p_actor BIGINT,p_session UUID,p_command UUID,p_wallet BIGINT,p_request_hash VARCHAR,p_outcome VARCHAR) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE v_now TIMESTAMPTZ; v_snapshot JSONB; v_binding RECORD;
BEGIN
 PERFORM public.loyalty_assert_live_customer_session(p_actor,p_session);
 IF p_command IS NULL OR p_command='00000000-0000-0000-0000-000000000000' OR p_request_hash IS NULL OR p_request_hash !~ '^[0-9a-f]{64}$'
  OR p_outcome IS NULL OR p_outcome NOT IN ('CART_CHANGED','INELIGIBLE','STACKING_FORBIDDEN','INVALID_DEFINITION') THEN RAISE EXCEPTION 'INVALID_LOYALTY_REJECTION' USING ERRCODE='22023'; END IF;
 PERFORM pg_advisory_xact_lock(hashtextextended(p_command::text,0));
 SELECT * INTO v_binding FROM public.loyalty_command_bindings WHERE command_id=p_command;
 IF FOUND THEN
  IF v_binding.realm<>'CUSTOMER' OR v_binding.actor_id<>p_actor OR v_binding.operation<>'CREATE_RESERVATION' OR v_binding.aggregate_type<>'WALLET' OR v_binding.aggregate_ref<>p_wallet::text OR v_binding.request_hash<>p_request_hash
  THEN RAISE EXCEPTION 'LOYALTY_IDEMPOTENCY_CONFLICT' USING ERRCODE='23505'; END IF;
  IF NOT EXISTS(SELECT 1 FROM public.loyalty_command_receipts recorded WHERE recorded.command_id=p_command
   AND recorded.before_snapshot->>'schemaVersion'='2' AND recorded.before_snapshot->>'snapshotType'='CUSTOMER_RESERVATION_COMMAND')
  THEN RAISE EXCEPTION 'LOYALTY_IDEMPOTENCY_CONFLICT' USING ERRCODE='23505'; END IF;
  RETURN;
 END IF;
 PERFORM public.loyalty_require_action('RESERVE');
 PERFORM 1 FROM public.loyalty_wallets WHERE id=p_wallet AND customer_id=p_actor FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'LOYALTY_WALLET_NOT_FOUND' USING ERRCODE='P0002'; END IF;
 PERFORM public.loyalty_assert_live_customer_session(p_actor,p_session);
 v_now:=date_trunc('second',clock_timestamp());
 v_snapshot:=public.loyalty_customer_command_snapshot(p_wallet,NULL,v_now);
 INSERT INTO public.loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash)
  VALUES(p_command,'CUSTOMER',p_actor,'CREATE_RESERVATION','WALLET',p_wallet::text,p_request_hash);
 INSERT INTO public.loyalty_command_receipts(command_id,outcome,original_http_status,before_snapshot,after_snapshot,recorded_at) VALUES(p_command,p_outcome,409,v_snapshot,v_snapshot,v_now);
 INSERT INTO public.loyalty_audit(id,command_id,wallet_id,recorded_at) VALUES(gen_random_uuid(),p_command,p_wallet,v_now);
 INSERT INTO public.loyalty_reservation_command_results(command_id,reservation_id) VALUES(p_command,NULL);
END $$;

ALTER FUNCTION public.loyalty_customer_wallet_snapshot(BIGINT,TIMESTAMPTZ) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_customer_reservation_snapshot(UUID) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_customer_command_snapshot(BIGINT,UUID,TIMESTAMPTZ) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_customer_read_wallet(BIGINT,UUID) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_customer_read_reservation(BIGINT,UUID,UUID) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_customer_record_rejection(BIGINT,UUID,UUID,BIGINT,VARCHAR,VARCHAR) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_customer_wallet_snapshot(BIGINT,TIMESTAMPTZ),public.loyalty_customer_reservation_snapshot(UUID),
 public.loyalty_customer_command_snapshot(BIGINT,UUID,TIMESTAMPTZ),public.loyalty_customer_read_wallet(BIGINT,UUID),
 public.loyalty_customer_read_reservation(BIGINT,UUID,UUID),public.loyalty_customer_record_rejection(BIGINT,UUID,UUID,BIGINT,VARCHAR,VARCHAR) FROM PUBLIC,storecore_runtime;
GRANT EXECUTE ON FUNCTION public.loyalty_customer_read_wallet(BIGINT,UUID),public.loyalty_customer_read_reservation(BIGINT,UUID,UUID),
 public.loyalty_customer_record_rejection(BIGINT,UUID,UUID,BIGINT,VARCHAR,VARCHAR) TO storecore_runtime;


CREATE FUNCTION public.loyalty_customer_finish_reservation(
 p_realm VARCHAR,p_actor BIGINT,p_session UUID,p_command UUID,p_reservation UUID,p_expected_revision BIGINT,
 p_operation VARCHAR,p_target VARCHAR,p_require_expired BOOLEAN,p_request_hash VARCHAR
) RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE
 v_binding RECORD; v_definition RECORD; v_state RECORD; v_allocation RECORD; v_result UUID;
 v_wallet BIGINT; v_customer BIGINT; v_wallet_revision BIGINT; v_policy TEXT;
 v_recorded TIMESTAMPTZ; v_before JSONB; v_after JSONB; v_outcome TEXT;
 v_expired_total NUMERIC; v_source UUID; v_ledger BIGINT;
BEGIN
 IF p_realm IS NULL OR p_actor IS NULL OR p_command IS NULL OR p_reservation IS NULL
  OR p_expected_revision IS NULL OR p_operation IS NULL OR p_target IS NULL
  OR p_require_expired IS NULL OR p_request_hash IS NULL
  OR p_command='00000000-0000-0000-0000-000000000000'::uuid
  OR p_reservation='00000000-0000-0000-0000-000000000000'::uuid
  OR p_expected_revision<0 OR p_request_hash !~ '^[0-9a-f]{64}$'
  OR NOT ((p_realm='CUSTOMER' AND p_actor>0 AND p_session IS NOT NULL AND p_operation='CANCEL_RESERVATION' AND p_target='RELEASED' AND NOT p_require_expired)
       OR (p_realm='SYSTEM' AND p_actor=1 AND p_session IS NULL AND p_operation='EXPIRE_RESERVATION' AND p_target='EXPIRED' AND p_require_expired)) THEN
  RAISE EXCEPTION 'INVALID_LOYALTY_TERMINAL_COMMAND' USING ERRCODE='22023';
 END IF;

 PERFORM pg_advisory_xact_lock(hashtextextended(p_command::text,0));
 SELECT * INTO v_binding FROM public.loyalty_command_bindings b WHERE b.command_id=p_command;
 IF FOUND THEN
  IF v_binding.realm<>p_realm OR v_binding.actor_id<>p_actor OR v_binding.operation<>p_operation
   OR v_binding.aggregate_type<>'RESERVATION' OR v_binding.aggregate_ref<>p_reservation::text
   OR v_binding.request_hash<>p_request_hash THEN
   RAISE EXCEPTION 'LOYALTY_IDEMPOTENCY_CONFLICT' USING ERRCODE='23505';
  END IF;
  IF NOT EXISTS(SELECT 1 FROM public.loyalty_command_receipts recorded WHERE recorded.command_id=p_command
   AND recorded.before_snapshot->>'schemaVersion'='2' AND recorded.before_snapshot->>'snapshotType'='CUSTOMER_RESERVATION_COMMAND')
  THEN RAISE EXCEPTION 'LOYALTY_IDEMPOTENCY_CONFLICT' USING ERRCODE='23505'; END IF;
  SELECT r.outcome,x.reservation_id INTO STRICT v_outcome,v_result
   FROM public.loyalty_command_receipts r JOIN public.loyalty_reservation_command_results x ON x.command_id=r.command_id
   WHERE r.command_id=p_command;
  RETURN jsonb_build_object('outcome',v_outcome,'reservationId',v_result);
 END IF;

 PERFORM public.loyalty_require_action(CASE WHEN p_realm='CUSTOMER' THEN 'CANCEL_HELD' ELSE 'EXPIRE_QUOTED' END);
 SELECT r.*,w.customer_id INTO v_definition
  FROM public.loyalty_reservations r JOIN public.loyalty_wallets w ON w.id=r.wallet_id
  WHERE r.id=p_reservation;
 IF NOT FOUND OR (p_realm='CUSTOMER' AND v_definition.customer_id<>p_actor) THEN
  RAISE EXCEPTION 'LOYALTY_RESERVATION_NOT_FOUND' USING ERRCODE='P0002';
 END IF;
 v_wallet:=v_definition.wallet_id;
 SELECT w.revision,w.customer_id,w.policy_version INTO STRICT v_wallet_revision,v_customer,v_policy
  FROM public.loyalty_wallets w WHERE w.id=v_wallet FOR UPDATE;
 PERFORM pg_advisory_xact_lock(hashtextextended(p_command::text,0));
 SELECT * INTO v_binding FROM public.loyalty_command_bindings b WHERE b.command_id=p_command;
 IF FOUND THEN
  IF v_binding.realm<>p_realm OR v_binding.actor_id<>p_actor OR v_binding.operation<>p_operation
   OR v_binding.aggregate_type<>'RESERVATION' OR v_binding.aggregate_ref<>p_reservation::text
   OR v_binding.request_hash<>p_request_hash THEN
   RAISE EXCEPTION 'LOYALTY_IDEMPOTENCY_CONFLICT' USING ERRCODE='23505';
  END IF;
  IF NOT EXISTS(SELECT 1 FROM public.loyalty_command_receipts recorded WHERE recorded.command_id=p_command
   AND recorded.before_snapshot->>'schemaVersion'='2' AND recorded.before_snapshot->>'snapshotType'='CUSTOMER_RESERVATION_COMMAND')
  THEN RAISE EXCEPTION 'LOYALTY_IDEMPOTENCY_CONFLICT' USING ERRCODE='23505'; END IF;
  SELECT r.outcome,x.reservation_id INTO STRICT v_outcome,v_result
   FROM public.loyalty_command_receipts r JOIN public.loyalty_reservation_command_results x ON x.command_id=r.command_id
   WHERE r.command_id=p_command;
  RETURN jsonb_build_object('outcome',v_outcome,'reservationId',v_result);
 END IF;
 SELECT * INTO v_state FROM public.loyalty_reservation_states s
  WHERE s.reservation_id=p_reservation AND s.wallet_id=v_wallet FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'LOYALTY_RESERVATION_CORRUPT' USING ERRCODE='23514'; END IF;
 FOR v_allocation IN SELECT l.id FROM public.loyalty_reservation_allocations a
  JOIN public.loyalty_lots l ON l.id=a.lot_id AND l.wallet_id=a.wallet_id
  JOIN public.loyalty_lot_partitions p ON p.lot_id=l.id AND p.wallet_id=l.wallet_id
  WHERE a.reservation_id=p_reservation ORDER BY l.id FOR UPDATE OF l,p LOOP NULL; END LOOP;
 IF p_realm='CUSTOMER' THEN
  PERFORM public.loyalty_assert_live_customer_session(p_actor,p_session);
 END IF;
 v_recorded:=date_trunc('second',clock_timestamp());
 v_before:=CASE WHEN p_realm='CUSTOMER' THEN public.loyalty_customer_command_snapshot(v_wallet,p_reservation,v_recorded) ELSE public.loyalty_reservation_snapshot(p_reservation,v_recorded) END;

 IF v_state.state<>'QUOTED' THEN v_outcome:='INVALID_STATE';
 ELSIF v_state.revision<>p_expected_revision THEN v_outcome:='REVISION_CONFLICT';
 ELSIF p_require_expired AND v_recorded<v_definition.expires_at THEN v_outcome:='INVALID_STATE';
 ELSIF v_wallet_revision=9223372036854775807 THEN v_outcome:='REVISION_EXHAUSTED';
 ELSE v_outcome:='APPLIED'; END IF;

 INSERT INTO public.loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash)
  VALUES(p_command,p_realm,p_actor,p_operation,'RESERVATION',p_reservation::text,p_request_hash);
 IF v_outcome='APPLIED' THEN
  SELECT coalesce(sum(a.points::numeric),0) INTO v_expired_total
   FROM public.loyalty_reservation_allocations a JOIN public.loyalty_lots l ON l.id=a.lot_id
   WHERE a.reservation_id=p_reservation AND l.expires_at<=v_recorded;
  IF v_expired_total>0 THEN
   v_source:=gen_random_uuid();
   INSERT INTO public.loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at)
    VALUES(v_source,v_wallet,'EXPIRY','reservation-terminal-expiry:'||p_command::text,v_policy,v_expired_total::bigint,v_recorded);
   INSERT INTO public.loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at)
    VALUES(v_wallet,v_source,'EXPIRE',NULL,v_expired_total::bigint,v_recorded) RETURNING id INTO v_ledger;
  END IF;
  FOR v_allocation IN SELECT a.lot_id,a.points,l.expires_at FROM public.loyalty_reservation_allocations a
    JOIN public.loyalty_lots l ON l.id=a.lot_id WHERE a.reservation_id=p_reservation ORDER BY a.lot_id LOOP
   IF v_allocation.expires_at<=v_recorded THEN
    INSERT INTO public.loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at)
     VALUES(gen_random_uuid(),v_wallet,v_allocation.lot_id,v_ledger,'EXPIRE',v_allocation.points,v_recorded);
    UPDATE public.loyalty_lot_partitions SET held=held-v_allocation.points,expired=expired+v_allocation.points
     WHERE lot_id=v_allocation.lot_id AND wallet_id=v_wallet;
   ELSE
    UPDATE public.loyalty_lot_partitions SET held=held-v_allocation.points,free=free+v_allocation.points
     WHERE lot_id=v_allocation.lot_id AND wallet_id=v_wallet;
   END IF;
  END LOOP;
  UPDATE public.loyalty_reservation_states SET state=p_target,revision=1 WHERE reservation_id=p_reservation;
  INSERT INTO public.loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at)
   VALUES(p_reservation,v_wallet,1,'QUOTED',p_target,v_recorded);
  UPDATE public.loyalty_wallets SET revision=revision+1 WHERE id=v_wallet;
 END IF;
 v_after:=CASE WHEN p_realm='CUSTOMER' THEN public.loyalty_customer_command_snapshot(v_wallet,p_reservation,v_recorded) ELSE public.loyalty_reservation_snapshot(p_reservation,v_recorded) END;
 INSERT INTO public.loyalty_command_receipts(command_id,outcome,original_http_status,before_snapshot,after_snapshot,recorded_at)
  VALUES(p_command,v_outcome,CASE WHEN v_outcome='APPLIED' THEN 200 ELSE 409 END,v_before,v_after,v_recorded);
 INSERT INTO public.loyalty_audit(id,command_id,wallet_id,recorded_at) VALUES(gen_random_uuid(),p_command,v_wallet,v_recorded);
 INSERT INTO public.loyalty_reservation_command_results(command_id,reservation_id) VALUES(p_command,p_reservation);
 RETURN jsonb_build_object('outcome',v_outcome,'reservationId',p_reservation);
END $$;
ALTER FUNCTION public.loyalty_customer_finish_reservation(VARCHAR,BIGINT,UUID,UUID,UUID,BIGINT,VARCHAR,VARCHAR,BOOLEAN,VARCHAR) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_customer_finish_reservation(VARCHAR,BIGINT,UUID,UUID,UUID,BIGINT,VARCHAR,VARCHAR,BOOLEAN,VARCHAR) FROM PUBLIC,storecore_runtime;
CREATE FUNCTION public.loyalty_customer_cancel_reservation(p_actor BIGINT,p_session UUID,p_command UUID,p_reservation UUID,p_expected_revision BIGINT,p_request_hash VARCHAR)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
 PERFORM public.loyalty_assert_live_customer_session(p_actor,p_session);
 RETURN public.loyalty_customer_finish_reservation('CUSTOMER',p_actor,p_session,p_command,p_reservation,p_expected_revision,
  'CANCEL_RESERVATION','RELEASED',false,p_request_hash);
END $$;
ALTER FUNCTION public.loyalty_customer_cancel_reservation(BIGINT,UUID,UUID,UUID,BIGINT,VARCHAR) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_customer_cancel_reservation(BIGINT,UUID,UUID,UUID,BIGINT,VARCHAR) FROM PUBLIC,storecore_runtime;
GRANT EXECUTE ON FUNCTION public.loyalty_customer_cancel_reservation(BIGINT,UUID,UUID,UUID,BIGINT,VARCHAR) TO storecore_runtime;

CREATE FUNCTION public.loyalty_customer_read_receipt(p_actor BIGINT,p_session UUID,p_command UUID) RETURNS JSONB
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE v_result JSONB;
BEGIN
 PERFORM public.loyalty_require_action('READ_SELF');
 PERFORM public.loyalty_assert_live_customer_session(p_actor,p_session);
 SELECT jsonb_build_object('commandId',b.command_id::text,'realm',b.realm,'actorId',b.actor_id::text,'operation',b.operation,
  'aggregateType',b.aggregate_type,'aggregateId',b.aggregate_ref,'outcome',r.outcome,'status',r.original_http_status,
  'before',r.before_snapshot,'after',r.after_snapshot,'recordedAt',to_char(r.recorded_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS"Z"'),
  'resultReservationId',x.reservation_id::text,'hasCommandResult',x.command_id IS NOT NULL AND (
   (b.operation='CREATE_RESERVATION' AND ((r.outcome<>'APPLIED' AND x.reservation_id IS NULL)
    OR (r.outcome='APPLIED' AND EXISTS(SELECT 1 FROM public.loyalty_reservations own_r JOIN public.loyalty_wallets own_w ON own_w.id=own_r.wallet_id
     WHERE own_r.id=x.reservation_id AND own_r.wallet_id::text=b.aggregate_ref AND own_w.customer_id=p_actor))))
   OR (b.operation='CANCEL_RESERVATION' AND x.reservation_id::text=b.aggregate_ref AND EXISTS(
    SELECT 1 FROM public.loyalty_reservations own_r JOIN public.loyalty_wallets own_w ON own_w.id=own_r.wallet_id
    WHERE own_r.id=x.reservation_id AND own_w.customer_id=p_actor
     AND own_r.wallet_id::text=CASE recorded_schema.before_version
      WHEN '2' THEN r.before_snapshot#>>'{wallet,walletId}' WHEN '1' THEN r.before_snapshot->>'walletId' ELSE NULL END
     AND own_r.wallet_id::text=CASE recorded_schema.after_version
      WHEN '2' THEN r.after_snapshot#>>'{wallet,walletId}' WHEN '1' THEN r.after_snapshot->>'walletId' ELSE NULL END)))) INTO v_result
 FROM public.loyalty_command_bindings b JOIN public.loyalty_command_receipts r ON r.command_id=b.command_id
 LEFT JOIN public.loyalty_reservation_command_results x ON x.command_id=b.command_id
 CROSS JOIN LATERAL (SELECT r.before_snapshot->>'schemaVersion' before_version,r.after_snapshot->>'schemaVersion' after_version) recorded_schema
 WHERE b.command_id=p_command AND b.realm='CUSTOMER' AND b.actor_id=p_actor;
 PERFORM public.loyalty_assert_live_customer_session(p_actor,p_session);
 RETURN v_result;
END $$;
ALTER FUNCTION public.loyalty_customer_read_receipt(BIGINT,UUID,UUID) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_customer_read_receipt(BIGINT,UUID,UUID) FROM PUBLIC,storecore_runtime;
GRANT EXECUTE ON FUNCTION public.loyalty_customer_read_receipt(BIGINT,UUID,UUID) TO storecore_runtime;
