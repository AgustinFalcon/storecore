-- PCC-015E3-T4. V41-V51 stay published. This replaces only the dormant body of
-- public.loyalty_terminal_settle(UUID, BIGINT). The signature stays singular.
-- Owner remains storecore_migrator. PUBLIC and storecore_runtime keep no EXECUTE.
-- E2 (loyalty_project_unbound_earning) is not granted or called.

CREATE FUNCTION public.loyalty_settlement_recorded_result(p_command UUID) RETURNS JSONB
 LANGUAGE sql STABLE SET search_path=pg_catalog,pg_temp AS $$
 SELECT jsonb_build_object('result','RECORDED','receipt',jsonb_build_object(
  'commandId',b.command_id::text,'outcome',r.outcome,'originalHttpStatus',r.original_http_status,
  'snapshot',s.snapshot,'recordedAt',public.loyalty_projection_instant(r.recorded_at)))
 FROM public.loyalty_command_bindings b
 JOIN public.loyalty_command_receipts r ON r.command_id=b.command_id
 JOIN public.loyalty_settlement_receipts s ON s.command_id=b.command_id
 WHERE b.command_id=p_command
$$;

CREATE OR REPLACE FUNCTION public.loyalty_terminal_settle(p_command_id UUID, p_order_id BIGINT) RETURNS JSONB
 LANGUAGE plpgsql SECURITY DEFINER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE
 context RECORD; binding RECORD; ord RECORD; pay RECORD; reservation RECORD; wallet RECORD; res_state RECORD;
 snapshot_row RECORD; application RECORD; attempt RECORD; open_case UUID; request_hash TEXT;
 now_at TIMESTAMPTZ; recorded TIMESTAMPTZ; payload JSONB; dest TEXT; previous_state TEXT; hold_reason TEXT;
 effect TEXT; earning_kind TEXT; http_status INT; receipt_outcome TEXT; v_revision INT; wallet_before BIGINT;
 earn_points BIGINT; held_points BIGINT; alloc RECORD; lot RECORD; part RECORD; free_move BIGINT; held_move BIGINT;
 expire_total BIGINT:=0; redeem_total BIGINT:=0; lot_ids BIGINT[]:=ARRAY[]::BIGINT[]; lot_expire BIGINT[]:=ARRAY[]::BIGINT[];
 lot_redeem BIGINT[]:=ARRAY[]::BIGINT[]; idx INT; source_id UUID; ledger_id BIGINT; new_lot BIGINT; witness_id UUID;
 evidence_hash TEXT; final_hash TEXT; mode TEXT; bump BOOLEAN:=false; advance BOOLEAN:=false;
BEGIN
 IF p_command_id IS NULL OR p_command_id='00000000-0000-0000-0000-000000000000' OR p_order_id IS NULL OR p_order_id<=0 THEN
  RAISE EXCEPTION 'INVALID_LOYALTY_SETTLEMENT_REQUEST' USING ERRCODE='22023'; END IF;
 SELECT * INTO STRICT context FROM public.loyalty_admission_context('TERMINAL_SETTLE');
 IF context.configuration_state NOT IN ('ACTIVE','READ_ONLY','PAUSED','ERROR','DISABLED') OR context.configuration_state IS NULL
  OR context.kill_state IS DISTINCT FROM 'CLEAR' THEN RETURN jsonb_build_object('result','ADMISSION_DENIED'); END IF;
 PERFORM pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(p_command_id::text,0));
 request_hash:=public.loyalty_projection_hash(ARRAY['loyalty-bound-terminal-settle-v1',p_command_id::text,p_order_id::text]);
 SELECT * INTO binding FROM public.loyalty_command_bindings WHERE command_id=p_command_id;
 IF FOUND THEN
  IF binding.realm<>'SYSTEM' OR binding.actor_id<>1 OR binding.operation<>'TERMINAL_SETTLE' OR binding.aggregate_type<>'ORDER'
   OR binding.aggregate_ref<>p_order_id::text OR binding.request_hash::text<>request_hash THEN
   RETURN jsonb_build_object('result','IDEMPOTENCY_CONFLICT'); END IF;
  payload:=public.loyalty_settlement_recorded_result(p_command_id);
  IF payload IS NULL THEN RAISE EXCEPTION 'LOYALTY_SETTLEMENT_RECEIPT_INCOMPLETE' USING ERRCODE='23514'; END IF;
  RETURN payload;
 END IF;

 SELECT * INTO ord FROM public.orders WHERE id=p_order_id FOR UPDATE;
 IF NOT FOUND THEN RETURN jsonb_build_object('result','NOT_FOUND'); END IF;
 PERFORM t.id FROM public.mp_checkout_attempts t WHERE t.order_id=p_order_id ORDER BY t.id FOR UPDATE;
 PERFORM p.id FROM public.payments p WHERE p.order_id=p_order_id ORDER BY p.id FOR UPDATE;
 PERFORM a.id FROM public.mp_order_commercial_applications a WHERE a.order_id=p_order_id ORDER BY a.id FOR UPDATE;
 PERFORM i.id FROM public.mp_order_notification_inbox i
  JOIN public.mp_order_commercial_applications a ON a.inbox_id=i.id AND a.order_id=p_order_id
  ORDER BY i.id FOR UPDATE OF i;
 PERFORM rc.id FROM public.mp_order_reversal_cases rc
  JOIN public.mp_checkout_attempts t ON t.id=rc.attempt_id AND t.order_id=p_order_id
  ORDER BY rc.id FOR UPDATE OF rc;
 PERFORM n.id FROM public.mp_order_incidents n WHERE n.order_id=p_order_id ORDER BY n.id FOR UPDATE;
 PERFORM f.order_id FROM public.loyalty_unpaid_retry_fences f WHERE f.order_id=p_order_id FOR UPDATE;
 SELECT * INTO binding FROM public.loyalty_checkout_bindings b WHERE b.order_id=p_order_id FOR UPDATE;
 IF NOT FOUND THEN RETURN jsonb_build_object('result','NOT_FOUND'); END IF;
 SELECT r.wallet_id INTO wallet_before FROM public.loyalty_reservations r WHERE r.id=binding.reservation_id;
 SELECT * INTO wallet FROM public.loyalty_wallets w WHERE w.id=wallet_before FOR UPDATE;
 SELECT * INTO reservation FROM public.loyalty_reservations r WHERE r.id=binding.reservation_id FOR UPDATE;
 SELECT * INTO res_state FROM public.loyalty_reservation_states s WHERE s.reservation_id=binding.reservation_id FOR UPDATE;
 PERFORM c.id FROM public.loyalty_reconciliation_cases c WHERE c.order_id=p_order_id ORDER BY c.id FOR UPDATE;
 PERFORM l.id FROM public.loyalty_lots l
  JOIN public.loyalty_lot_partitions p ON p.lot_id=l.id
  JOIN public.loyalty_reservation_allocations a ON a.lot_id=l.id AND a.reservation_id=binding.reservation_id
  ORDER BY l.id FOR UPDATE OF l, p;
 PERFORM a.lot_id FROM public.loyalty_reservation_allocations a
  WHERE a.reservation_id=binding.reservation_id ORDER BY a.lot_id FOR UPDATE;

 now_at:=pg_catalog.clock_timestamp();
 recorded:=pg_catalog.date_trunc('second', now_at);
 SELECT * INTO ord FROM public.orders WHERE id=p_order_id;
 SELECT * INTO reservation FROM public.loyalty_reservations WHERE id=binding.reservation_id;
 SELECT * INTO wallet FROM public.loyalty_wallets WHERE id=reservation.wallet_id;
 SELECT * INTO res_state FROM public.loyalty_reservation_states WHERE reservation_id=binding.reservation_id;
 SELECT * INTO pay FROM public.payments WHERE id=binding.payment_id AND order_id=p_order_id;
 SELECT * INTO snapshot_row FROM public.loyalty_order_snapshots WHERE order_id=p_order_id;
 previous_state:=res_state.state;
 v_revision:=res_state.revision;
 wallet_before:=wallet.revision;

 IF EXISTS(SELECT 1 FROM public.loyalty_unpaid_retry_fences f WHERE f.order_id=p_order_id)
  AND EXISTS(SELECT 1 FROM public.mp_order_commercial_applications a WHERE a.order_id=p_order_id AND a.transition='PAYMENT_ACCREDITED')
  AND previous_state='RELEASED' THEN
  mode:='BLOCKED'; hold_reason:='LATE_ACCREDITATION_AFTER_RELEASE'; effect:='BLOCKED_CONFLICT';
 ELSIF EXISTS(SELECT 1 FROM public.loyalty_unpaid_retry_fences f WHERE f.order_id=p_order_id)
  AND EXISTS(SELECT 1 FROM public.mp_order_commercial_applications a WHERE a.order_id=p_order_id AND a.transition='PAYMENT_ACCREDITED') THEN
  mode:='HOLD'; hold_reason:='LATE_ACCREDITATION_AFTER_RELEASE'; effect:='RECONCILIATION';
 ELSIF previous_state IN ('COMMITTED','RELEASED') THEN
  mode:='DONE'; effect:='ALREADY_SETTLED';
 ELSIF previous_state NOT IN ('PAYMENT_PENDING','RECONCILIATION_REQUIRED')
  OR (previous_state='PAYMENT_PENDING' AND v_revision<>1) OR (previous_state='RECONCILIATION_REQUIRED' AND v_revision<>2)
  OR wallet.revision<reservation.wallet_revision OR reservation.points<=0 THEN
  mode:='INVALID'; effect:='INVALID_STATE';
 ELSIF EXISTS(SELECT 1 FROM public.mp_order_reversal_cases rc JOIN public.mp_checkout_attempts t ON t.id=rc.attempt_id WHERE t.order_id=p_order_id)
  OR pay.status IN ('REFUNDED','CHARGED_BACK') THEN
  mode:='HOLD'; hold_reason:='REVERSAL_WITHHELD'; effect:='RECONCILIATION';
 ELSIF (SELECT count(*) FROM public.mp_order_commercial_applications a WHERE a.order_id=p_order_id AND a.transition='PAYMENT_ACCREDITED')=1
  AND NOT EXISTS(SELECT 1 FROM public.mp_order_commercial_applications a WHERE a.order_id=p_order_id AND a.transition IN ('PAYMENT_REJECTED','PAYMENT_CANCELLED'))
  AND NOT EXISTS(SELECT 1 FROM public.mp_checkout_attempts t WHERE t.order_id=p_order_id AND t.state<>'ACCREDITED')
  AND EXISTS(SELECT 1 FROM public.mp_checkout_attempts t WHERE t.order_id=p_order_id) THEN
  mode:='COMMIT'; effect:='COMMITTED';
 ELSIF EXISTS(SELECT 1 FROM public.mp_checkout_attempts t WHERE t.order_id=p_order_id)
  AND NOT EXISTS(SELECT 1 FROM public.mp_checkout_attempts t WHERE t.order_id=p_order_id AND t.state<>'TERMINAL_UNPAID_VERIFIED')
  AND NOT EXISTS(SELECT 1 FROM public.mp_order_commercial_applications a WHERE a.order_id=p_order_id AND a.transition NOT IN ('PAYMENT_REJECTED','PAYMENT_CANCELLED'))
  AND (SELECT count(*) FROM public.mp_order_commercial_applications a WHERE a.order_id=p_order_id)
   =(SELECT count(*) FROM public.mp_checkout_attempts t WHERE t.order_id=p_order_id) THEN
  mode:='RELEASE'; effect:='RELEASED';
 ELSIF previous_state='RECONCILIATION_REQUIRED' THEN
  mode:='UNCHANGED'; effect:='UNCHANGED'; hold_reason:='PAYMENT_PENDING';
 ELSE
  mode:='OPEN'; effect:='RECONCILIATION'; hold_reason:='PAYMENT_PENDING';
 END IF;

 IF mode='COMMIT' THEN
  SELECT * INTO application FROM public.mp_order_commercial_applications WHERE order_id=p_order_id AND transition='PAYMENT_ACCREDITED';
  SELECT * INTO attempt FROM public.mp_checkout_attempts WHERE id=application.attempt_id AND order_id=p_order_id;
  IF pay.status<>'APPROVED' OR attempt.payment_id<>binding.payment_id OR application.applied_at>now_at
   OR snapshot_row.availability<>'AVAILABLE' OR snapshot_row.reservation_id<>binding.reservation_id
   OR snapshot_row.payment_id<>binding.payment_id OR snapshot_row.discount_minor<>reservation.points*100
   OR snapshot_row.final_earning_minor IS NULL OR ord.customer_id<>wallet.customer_id
   OR application.confirmed_amount<>ord.total OR attempt.amount<>pay.amount OR pay.amount<>ord.total THEN
   mode:='HOLD'; hold_reason:='EVIDENCE_UNAVAILABLE'; effect:='RECONCILIATION'; earning_kind:=NULL;
  ELSE
   earn_points:=snapshot_row.final_earning_minor/100000;
   earning_kind:=CASE WHEN earn_points>0 THEN 'CREDITED' ELSE 'ZERO_ELIGIBLE_EARNING' END;
   IF wallet.revision=9223372036854775807 THEN RAISE EXCEPTION 'loyalty wallet revision exhausted' USING ERRCODE='23514'; END IF;
  END IF;
 END IF;

 IF mode IN ('COMMIT','RELEASE') THEN
  SELECT coalesce(sum(a.points),0) INTO held_points FROM public.loyalty_reservation_allocations a WHERE a.reservation_id=binding.reservation_id;
  IF held_points<>reservation.points THEN RAISE EXCEPTION 'loyalty settlement allocation mismatch' USING ERRCODE='23514'; END IF;
  FOR alloc IN SELECT a.lot_id,a.points FROM public.loyalty_reservation_allocations a
   WHERE a.reservation_id=binding.reservation_id ORDER BY a.lot_id LOOP
   SELECT * INTO lot FROM public.loyalty_lots WHERE id=alloc.lot_id;
   SELECT * INTO part FROM public.loyalty_lot_partitions WHERE lot_id=alloc.lot_id FOR UPDATE;
   IF lot.accepted_at>recorded OR part.held<alloc.points THEN
    RAISE EXCEPTION 'loyalty settlement allocation mismatch' USING ERRCODE='23514'; END IF;
   free_move:=CASE WHEN lot.expires_at<=recorded THEN part.free ELSE 0 END;
   held_move:=alloc.points;
   IF mode='RELEASE' AND lot.expires_at<=recorded THEN
    UPDATE public.loyalty_lot_partitions SET held=held-held_move, free=free-free_move, expired=expired+free_move+held_move WHERE lot_id=alloc.lot_id;
    lot_expire:=lot_expire||(free_move+held_move);
    lot_redeem:=lot_redeem||0;
   ELSIF mode='RELEASE' THEN
    UPDATE public.loyalty_lot_partitions SET held=held-held_move, free=free-free_move+held_move, expired=expired+free_move WHERE lot_id=alloc.lot_id;
    lot_expire:=lot_expire||free_move;
    lot_redeem:=lot_redeem||0;
   ELSE
    UPDATE public.loyalty_lot_partitions SET held=held-held_move, free=free-free_move, expired=expired+free_move, redeemed=redeemed+held_move WHERE lot_id=alloc.lot_id;
    lot_expire:=lot_expire||free_move;
    lot_redeem:=lot_redeem||held_move;
   END IF;
   lot_ids:=lot_ids||alloc.lot_id;
   expire_total:=expire_total+lot_expire[cardinality(lot_expire)];
   redeem_total:=redeem_total+lot_redeem[cardinality(lot_redeem)];
  END LOOP;
  dest:=CASE WHEN mode='COMMIT' THEN 'COMMITTED' ELSE 'RELEASED' END;
  advance:=true; bump:=true;
 ELSIF mode='HOLD' OR mode='OPEN' THEN
  IF previous_state='PAYMENT_PENDING' THEN dest:='RECONCILIATION_REQUIRED'; advance:=true; effect:='RECONCILIATION'; END IF;
 END IF;

 IF advance THEN
  UPDATE public.loyalty_reservation_states SET state=dest, revision=v_revision+1 WHERE reservation_id=binding.reservation_id;
  INSERT INTO public.loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at)
   VALUES(binding.reservation_id,wallet.id,v_revision+1,previous_state,dest,recorded);
  previous_state:=dest;
 END IF;

 IF mode IN ('COMMIT','RELEASE') AND expire_total>0 THEN
  source_id:=pg_catalog.gen_random_uuid();
  INSERT INTO public.loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at)
   VALUES(source_id,wallet.id,'EXPIRY',p_command_id::text,'loyalty-policy-v1',expire_total,recorded);
  INSERT INTO public.loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at)
   VALUES(wallet.id,source_id,'EXPIRE',expire_total,recorded) RETURNING id INTO ledger_id;
  FOR idx IN 1..cardinality(lot_ids) LOOP
   IF lot_expire[idx]>0 THEN
    INSERT INTO public.loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at)
     VALUES(pg_catalog.gen_random_uuid(),wallet.id,lot_ids[idx],ledger_id,'EXPIRE',lot_expire[idx],recorded);
   END IF;
  END LOOP;
 END IF;
 IF mode='COMMIT' AND redeem_total>0 THEN
  source_id:=pg_catalog.gen_random_uuid();
  INSERT INTO public.loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at)
   VALUES(source_id,wallet.id,'REDEMPTION',binding.reservation_id::text,'loyalty-policy-v1',redeem_total,recorded);
  INSERT INTO public.loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at)
   VALUES(wallet.id,source_id,'REDEEM',redeem_total,recorded) RETURNING id INTO ledger_id;
  FOR idx IN 1..cardinality(lot_ids) LOOP
   IF lot_redeem[idx]>0 THEN
    INSERT INTO public.loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at)
     VALUES(pg_catalog.gen_random_uuid(),wallet.id,lot_ids[idx],ledger_id,'REDEEM',lot_redeem[idx],recorded);
   END IF;
  END LOOP;
 END IF;
 IF mode='COMMIT' AND earning_kind='CREDITED' THEN
  source_id:=pg_catalog.gen_random_uuid();
  INSERT INTO public.loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at)
   VALUES(source_id,wallet.id,'PAYMENT_ACCREDITATION',p_order_id::text,'loyalty-policy-v1',earn_points,recorded);
  INSERT INTO public.loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at)
   VALUES(wallet.id,source_id,'EARN',earn_points,recorded) RETURNING id INTO ledger_id;
  INSERT INTO public.loyalty_lots(wallet_id,ledger_id,policy_version,issued,accepted_at,expires_at)
   VALUES(wallet.id,ledger_id,'loyalty-policy-v1',earn_points,recorded,recorded+interval '31536000 seconds') RETURNING id INTO new_lot;
  INSERT INTO public.loyalty_lot_partitions(lot_id,wallet_id,issued,free,held,redeemed,expired,reversed)
   VALUES(new_lot,wallet.id,earn_points,earn_points,0,0,0,0);
  INSERT INTO public.loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at)
   VALUES(pg_catalog.gen_random_uuid(),wallet.id,new_lot,ledger_id,'ISSUE',earn_points,recorded);
 END IF;
 IF bump THEN UPDATE public.loyalty_wallets SET revision=revision+1 WHERE id=wallet.id; END IF;

 IF mode='COMMIT' THEN
  witness_id:=pg_catalog.gen_random_uuid();
  evidence_hash:=public.loyalty_projection_hash(ARRAY['loyalty-terminal-authority-v1',application.id::text,p_order_id::text,application.provider_order_id,application.transition]);
  final_hash:=public.loyalty_projection_hash(ARRAY['loyalty-bound-terminal-settlement-v1',p_order_id::text,snapshot_row.final_earning_minor::text,earning_kind]);
  INSERT INTO public.loyalty_terminal_authority_witnesses(id,authority,application_id,order_id,customer_id,payment_id,attempt_id,inbox_id,provider_order_id,transition,currency,order_total_minor,confirmed_paid_minor,applied_at,observed_at,evidence_hash)
   VALUES(witness_id,'ACCREDITED',application.id,p_order_id,ord.customer_id,pay.id,attempt.id,application.inbox_id,application.provider_order_id,'PAYMENT_ACCREDITED','ARS',(ord.total*100)::bigint,(application.confirmed_amount*100)::bigint,application.applied_at,now_at,evidence_hash);
  INSERT INTO public.loyalty_terminal_authority_attempts(witness_id,order_id,attempt_id,payment_id)
   SELECT witness_id,p_order_id,t.id,t.payment_id FROM public.mp_checkout_attempts t WHERE t.order_id=p_order_id ORDER BY t.id;
  INSERT INTO public.loyalty_accredited_earning_outcomes(order_id,policy_version,authority_witness_id,snapshot_revision,final_snapshot_hash,outcome,reason,earning_minor,points,recovery_applied,new_lot_issued,accepted_at,expires_at,recorded_at)
   VALUES(p_order_id,'loyalty-policy-v1',witness_id,snapshot_row.snapshot_revision,final_hash,earning_kind,earning_kind,snapshot_row.final_earning_minor,
    CASE WHEN earning_kind='CREDITED' THEN earn_points ELSE 0 END,0,CASE WHEN earning_kind='CREDITED' THEN earn_points ELSE 0 END,
    CASE WHEN earning_kind='CREDITED' THEN recorded ELSE NULL END,CASE WHEN earning_kind='CREDITED' THEN recorded+interval '31536000 seconds' ELSE NULL END,recorded);
 ELSIF mode='RELEASE' THEN
  SELECT * INTO application FROM public.mp_order_commercial_applications
   WHERE order_id=p_order_id AND transition IN ('PAYMENT_REJECTED','PAYMENT_CANCELLED') AND confirmed_amount=0
   ORDER BY id LIMIT 1;
  INSERT INTO public.loyalty_unpaid_retry_fences(order_id,reservation_id,application_id)
   VALUES(p_order_id,binding.reservation_id,application.id);
 END IF;

 IF mode IN ('COMMIT','RELEASE') THEN
  FOR idx IN 1..cardinality(lot_ids) LOOP PERFORM public.loyalty_assert_lot_closure(lot_ids[idx]); END LOOP;
  IF new_lot IS NOT NULL THEN PERFORM public.loyalty_assert_lot_closure(new_lot); END IF;
 END IF;

 IF bump THEN SELECT revision INTO wallet_before FROM public.loyalty_wallets WHERE id=wallet.id; END IF;
 payload:=jsonb_build_object('schemaVersion',1,'snapshotType','TERMINAL_SETTLEMENT','orderId',p_order_id::text,
  'reservationId',binding.reservation_id::text,'effect',effect,'reservationState',previous_state,
  'earningOutcome',to_jsonb(earning_kind),'reason',to_jsonb(hold_reason),'walletRevision',wallet_before::text);
 IF effect IN ('COMMITTED','RELEASED','ALREADY_SETTLED') THEN receipt_outcome:='APPLIED'; http_status:=200;
 ELSIF effect='INVALID_STATE' THEN receipt_outcome:='INVALID_STATE'; http_status:=409;
 ELSE receipt_outcome:='RECONCILIATION_REQUIRED'; http_status:=409; END IF;
 INSERT INTO public.loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash)
  VALUES(p_command_id,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',p_order_id::text,request_hash);
 INSERT INTO public.loyalty_command_receipts(command_id,outcome,original_http_status,before_snapshot,after_snapshot,recorded_at)
  VALUES(p_command_id,receipt_outcome,http_status,payload,payload,recorded);

 IF mode IN ('OPEN','HOLD') AND advance THEN
  open_case:=pg_catalog.gen_random_uuid();
  INSERT INTO public.loyalty_reconciliation_cases(id,order_id,reservation_id,opened_command_id,reason,opened_at)
   VALUES(open_case,p_order_id,binding.reservation_id,p_command_id,hold_reason,recorded);
  INSERT INTO public.loyalty_reconciliation_case_events(case_id,revision,state,command_id,recorded_at)
   VALUES(open_case,0,'OPEN',p_command_id,recorded);
 ELSIF mode='BLOCKED' AND NOT EXISTS(
   SELECT 1 FROM public.loyalty_reconciliation_cases c WHERE c.order_id=p_order_id AND c.reason='LATE_ACCREDITATION_AFTER_RELEASE') THEN
  open_case:=pg_catalog.gen_random_uuid();
  INSERT INTO public.loyalty_reconciliation_cases(id,order_id,reservation_id,opened_command_id,reason,opened_at)
   VALUES(open_case,p_order_id,binding.reservation_id,p_command_id,hold_reason,recorded);
  INSERT INTO public.loyalty_reconciliation_case_events(case_id,revision,state,command_id,recorded_at)
   VALUES(open_case,0,'BLOCKED_CONFLICT',p_command_id,recorded);
 ELSIF mode IN ('COMMIT','RELEASE') THEN
  SELECT c.id INTO open_case FROM public.loyalty_reconciliation_cases c
   JOIN public.loyalty_reconciliation_case_events e ON e.case_id=c.id AND e.revision=0 AND e.state='OPEN'
   WHERE c.order_id=p_order_id AND NOT EXISTS(SELECT 1 FROM public.loyalty_reconciliation_case_events n WHERE n.case_id=c.id AND n.revision=1)
   ORDER BY c.id LIMIT 1;
  IF open_case IS NOT NULL THEN
   INSERT INTO public.loyalty_reconciliation_case_events(case_id,revision,state,command_id,recorded_at)
    VALUES(open_case,1,CASE WHEN mode='COMMIT' THEN 'RESOLVED_EFFECT_APPLIED' ELSE 'RESOLVED_NO_EFFECT' END,p_command_id,recorded);
  END IF;
 END IF;

 INSERT INTO public.loyalty_settlement_receipts(command_id,order_id,reservation_id,snapshot,recorded_at)
  VALUES(p_command_id,p_order_id,binding.reservation_id,payload,recorded);
 INSERT INTO public.loyalty_settlement_audit(command_id,order_id,recorded_at) VALUES(p_command_id,p_order_id,recorded);
 RETURN public.loyalty_settlement_recorded_result(p_command_id);
END $$;

ALTER FUNCTION public.loyalty_settlement_recorded_result(UUID) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_terminal_settle(UUID,BIGINT) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_settlement_recorded_result(UUID), public.loyalty_terminal_settle(UUID,BIGINT) FROM PUBLIC, storecore_runtime;
