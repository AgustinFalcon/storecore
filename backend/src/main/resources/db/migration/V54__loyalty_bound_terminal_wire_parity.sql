-- PCC-015E31F: pure owner-only SQL wire transformations, never financial authority.
-- Published V41-V52 and both inert settlement entrypoints are unchanged.
-- No table reads, financial writes, writer activation, grants or scaffold adoption.

CREATE FUNCTION public.loyalty_terminal_frame_hash_v1(p_fields TEXT[]) RETURNS TEXT
 LANGUAGE plpgsql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE payload BYTEA; field TEXT; bytes BYTEA;
BEGIN
 IF p_fields IS NULL THEN RETURN NULL; END IF;
 IF pg_catalog.cardinality(p_fields)>0 AND
    (pg_catalog.array_ndims(p_fields)<>1 OR pg_catalog.array_lower(p_fields,1)<>1) THEN RETURN NULL; END IF;
 payload:=pg_catalog.int4send(pg_catalog.cardinality(p_fields));
 FOREACH field IN ARRAY p_fields LOOP
  IF field IS NULL THEN payload:=payload||pg_catalog.int4send(-1);
  ELSE
   bytes:=pg_catalog.convert_to(field,'UTF8');
   payload:=payload||pg_catalog.int4send(pg_catalog.octet_length(bytes))||bytes;
  END IF;
 END LOOP;
 RETURN pg_catalog.encode(pg_catalog.sha256(payload),'hex');
END
$$;
ALTER FUNCTION public.loyalty_terminal_frame_hash_v1(TEXT[]) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_frame_hash_v1(TEXT[]) FROM PUBLIC,storecore_runtime;

CREATE FUNCTION public.loyalty_terminal_ars_minor_v1(p_amount NUMERIC,p_currency TEXT) RETURNS BIGINT
 LANGUAGE plpgsql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE minor NUMERIC;
BEGIN
 IF p_amount IS NULL OR p_currency IS DISTINCT FROM 'ARS' OR
    p_amount::TEXT IN ('NaN','Infinity','-Infinity') THEN RETURN NULL; END IF;
 minor:=p_amount*100;
 IF minor<0 OR minor>9223372036854775807 OR pg_catalog.trunc(minor)<>minor THEN RETURN NULL; END IF;
 RETURN minor::BIGINT;
EXCEPTION WHEN numeric_value_out_of_range THEN RETURN NULL;
END
$$;
ALTER FUNCTION public.loyalty_terminal_ars_minor_v1(NUMERIC,TEXT) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_ars_minor_v1(NUMERIC,TEXT) FROM PUBLIC,storecore_runtime;

CREATE FUNCTION public.loyalty_terminal_instant_v1(p_at TIMESTAMPTZ) RETURNS TEXT
 LANGUAGE plpgsql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE y INTEGER; year_text TEXT; utc TIMESTAMP;
BEGIN
 IF p_at IS NULL OR NOT pg_catalog.isfinite(p_at) THEN RETURN NULL; END IF;
 utc:=p_at AT TIME ZONE 'UTC';
 y:=extract(year FROM utc)::INTEGER;
 IF y<0 THEN y:=y+1; END IF;
 year_text:=CASE WHEN y<0 THEN '-'||pg_catalog.lpad((-y)::TEXT,4,'0')
                 WHEN y>9999 THEN '+'||y::TEXT
                 ELSE pg_catalog.lpad(y::TEXT,4,'0') END;
 RETURN year_text||pg_catalog.to_char(utc,'"-"MM-DD"T"HH24:MI:SS.US"Z"');
END
$$;
ALTER FUNCTION public.loyalty_terminal_instant_v1(TIMESTAMPTZ) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_instant_v1(TIMESTAMPTZ) FROM PUBLIC,storecore_runtime;

CREATE FUNCTION public.loyalty_terminal_parse_instant_v1(p_text TEXT) RETURNS TIMESTAMPTZ
 LANGUAGE plpgsql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE parts TEXT[]; y INTEGER; result TIMESTAMPTZ; micros BIGINT;
BEGIN
 IF p_text IS NULL THEN RETURN NULL; END IF;
 parts:=pg_catalog.regexp_match(p_text COLLATE pg_catalog."C",
  '^([0-9]{4}|-[0-9]{4}|[+][0-9]{5,6})-([0-9]{2})-([0-9]{2})T([0-9]{2}):([0-9]{2}):([0-9]{2})[.]([0-9]{6})Z$');
 IF parts IS NULL THEN RETURN NULL; END IF;
 y:=parts[1]::INTEGER;
 IF y<=0 THEN y:=y-1; END IF;
 IF parts[4]::INTEGER>23 OR parts[5]::INTEGER>59 OR parts[6]::INTEGER>59 THEN RETURN NULL; END IF;
 result:=pg_catalog.make_timestamptz(y,parts[2]::INTEGER,parts[3]::INTEGER,parts[4]::INTEGER,parts[5]::INTEGER,0,'UTC');
 micros:=parts[6]::BIGINT*1000000+parts[7]::BIGINT;
 result:=result+(micros::TEXT||' microseconds')::INTERVAL;
 IF public.loyalty_terminal_instant_v1(result) IS DISTINCT FROM p_text THEN RETURN NULL; END IF;
 RETURN result;
EXCEPTION WHEN datetime_field_overflow OR invalid_datetime_format OR numeric_value_out_of_range THEN RETURN NULL;
END
$$;
ALTER FUNCTION public.loyalty_terminal_parse_instant_v1(TEXT) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_parse_instant_v1(TEXT) FROM PUBLIC,storecore_runtime;

CREATE FUNCTION public.loyalty_terminal_shape_v1(p_value JSONB,p_fields TEXT[]) RETURNS BOOLEAN
 LANGUAGE plpgsql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE keys TEXT[];
BEGIN
 IF pg_catalog.jsonb_typeof(p_value) IS DISTINCT FROM 'object' THEN RETURN FALSE; END IF;
 SELECT pg_catalog.array_agg(k ORDER BY k COLLATE pg_catalog."C") INTO keys FROM pg_catalog.jsonb_object_keys(p_value) AS t(k);
 RETURN COALESCE(pg_catalog.cardinality(keys)=pg_catalog.cardinality(p_fields) AND keys @> p_fields AND p_fields @> keys,FALSE);
END
$$;
ALTER FUNCTION public.loyalty_terminal_shape_v1(JSONB,TEXT[]) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_shape_v1(JSONB,TEXT[]) FROM PUBLIC,storecore_runtime;

CREATE FUNCTION public.loyalty_terminal_value_v1(p_value JSONB,p_kind TEXT,p_nullable BOOLEAN DEFAULT FALSE) RETURNS BOOLEAN
 LANGUAGE plpgsql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE s TEXT; i INTEGER; code INTEGER; units INTEGER:=0;
BEGIN
 IF p_value IS NULL THEN RETURN FALSE; END IF;
 IF p_value='null'::JSONB THEN RETURN COALESCE(p_nullable,FALSE); END IF;
 IF pg_catalog.jsonb_typeof(p_value) IS DISTINCT FROM 'string' THEN RETURN FALSE; END IF;
 s:=p_value#>>'{}';
 CASE p_kind
 WHEN 'ID','UNITS' THEN
  IF s COLLATE pg_catalog."C" !~ '^(0|[1-9][0-9]*)$' OR pg_catalog.length(s)>19 THEN RETURN FALSE; END IF;
  RETURN s::NUMERIC<=9223372036854775807 AND (p_kind='UNITS' OR s<>'0');
 WHEN 'UUID' THEN RETURN s COLLATE pg_catalog."C" ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
                      AND s<>'00000000-0000-0000-0000-000000000000';
 WHEN 'HASH' THEN RETURN s COLLATE pg_catalog."C" ~ '^[0-9a-f]{64}$';
 WHEN 'INSTANT' THEN RETURN public.loyalty_terminal_parse_instant_v1(s) IS NOT NULL;
 WHEN 'MONEY' THEN
  IF s COLLATE pg_catalog."C" !~ '^[0-9]+([.][0-9]+)?$' THEN RETURN FALSE; END IF;
  RETURN public.loyalty_terminal_ars_minor_v1(s::NUMERIC,'ARS') IS NOT NULL;
 WHEN 'REFERENCE' THEN
  IF pg_catalog.length(s)=0 OR pg_catalog.length(s)>256 THEN RETURN FALSE; END IF;
  FOR i IN 1..pg_catalog.length(s) LOOP
   code:=pg_catalog.ascii(pg_catalog.substr(s,i,1));
   units:=units+CASE WHEN code>65535 THEN 2 ELSE 1 END;
   IF code<32 OR code BETWEEN 127 AND 159 OR units>256 THEN RETURN FALSE; END IF;
   IF i IN (1,pg_catalog.length(s)) AND
      (code IN (32,160,5760,8232,8233,8239,8287,12288) OR code BETWEEN 8192 AND 8202) THEN RETURN FALSE; END IF;
  END LOOP;
  RETURN TRUE;
 WHEN 'ARS' THEN RETURN s='ARS';
 WHEN 'REQUEST_KIND' THEN RETURN s IN ('BOUND_SETTLEMENT','BOUND_RECHECK');
 WHEN 'SOURCE_KIND' THEN RETURN s IN ('APPLICATION','NO_APPLICATION','CONTRADICTORY_SET');
 WHEN 'TRANSITION' THEN RETURN s IN ('PAYMENT_ACCREDITED','PAYMENT_REJECTED','PAYMENT_CANCELLED');
 WHEN 'INBOX' THEN RETURN s IN ('PROCESSABLE','QUARANTINED');
 WHEN 'ATTEMPT' THEN RETURN s IN ('CREATED','POSTING','RECOVERY_REQUIRED','READY_FOR_REDIRECT','AWAITING_RESULT','QUARANTINED','ACCREDITED','SUPERSEDED','TERMINAL_UNPAID_VERIFIED');
 WHEN 'PROVIDER' THEN RETURN s='MERCADO_PAGO';
 WHEN 'PAYMENT' THEN RETURN s IN ('PENDING','APPROVED','REJECTED','CANCELLED','REFUNDED','CHARGED_BACK');
 WHEN 'PROVIDER_STATUS' THEN RETURN s IN ('created','processing','processed','failed','canceled','cancelled','refunded','charged_back');
 WHEN 'PROVIDER_DETAIL' THEN RETURN s IN ('accredited','action_required','rejected','by_collector','refunded','partially_refunded','chargeback','fraud');
 WHEN 'REVERSAL' THEN RETURN s IN ('REFUND_TOTAL','REFUND_PARTIAL','CHARGEBACK','FRAUD');
 WHEN 'REVIEW' THEN RETURN s IN ('OPEN','UNDER_REVIEW','RESOLVED','REJECTED');
 WHEN 'INCIDENT' THEN RETURN s IN ('DUPLICATE_REMOTE_CREDIT','PAID_WITHOUT_STOCK');
 WHEN 'CASE_STATE' THEN RETURN s IN ('OPEN','RESOLVED');
 WHEN 'CASE_REASON' THEN RETURN s IN ('AUTHORITY_PENDING','AUTHORITY_CONFLICT','BOUND_EVIDENCE_INVALID','RECOVERY_UNSUPPORTED','PAYMENT_IN_FLIGHT','LATE_CREDIT_AFTER_RELEASE','LATE_UNPAID_AFTER_COMMIT');
 WHEN 'CASE_RESOLUTION' THEN RETURN s IN ('COMMITTED','RELEASED','NONE');
 WHEN 'RESULT' THEN RETURN s IN ('COMMITTED','RELEASED','RECONCILIATION');
 WHEN 'REJECTION' THEN RETURN s IN ('UNCHANGED','STALE_CASE','STALE_OBSERVATION');
 ELSE RETURN FALSE;
 END CASE;
EXCEPTION WHEN numeric_value_out_of_range THEN RETURN FALSE;
END
$$;
ALTER FUNCTION public.loyalty_terminal_value_v1(JSONB,TEXT,BOOLEAN) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_value_v1(JSONB,TEXT,BOOLEAN) FROM PUBLIC,storecore_runtime;

CREATE FUNCTION public.loyalty_terminal_fields_v1(p_value JSONB,p_fields TEXT[],p_kinds TEXT[]) RETURNS BOOLEAN
 LANGUAGE plpgsql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE i INTEGER; kind TEXT; nullable BOOLEAN;
BEGIN
 IF NOT public.loyalty_terminal_shape_v1(p_value,p_fields) OR pg_catalog.cardinality(p_fields)<>pg_catalog.cardinality(p_kinds) THEN RETURN FALSE; END IF;
 FOR i IN 1..pg_catalog.cardinality(p_fields) LOOP
  kind:=p_kinds[i]; nullable:=pg_catalog.left(kind,1)='?';
  IF nullable THEN kind:=pg_catalog.substr(kind,2); END IF;
  IF NOT public.loyalty_terminal_value_v1(p_value->p_fields[i],kind,nullable) THEN RETURN FALSE; END IF;
 END LOOP;
 RETURN TRUE;
END
$$;
ALTER FUNCTION public.loyalty_terminal_fields_v1(JSONB,TEXT[],TEXT[]) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_fields_v1(JSONB,TEXT[],TEXT[]) FROM PUBLIC,storecore_runtime;

CREATE FUNCTION public.loyalty_terminal_request_hash_v1(p_request JSONB) RETURNS TEXT
 LANGUAGE plpgsql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE n JSONB:=p_request; hash TEXT;
BEGIN
 IF NOT public.loyalty_terminal_shape_v1(n,ARRAY['kind','schema','requestKind','commandId','actorId','operation','aggregateType','orderId','reservationId','policy','expectedReservationRevision','sourceKind','applicationId','observationHash','caseId','expectedCaseRevision','requestHash']) THEN RETURN NULL; END IF;
 IF (n->>'kind'='loyalty-bound-terminal-request-v1' AND n->'schema'='1'::JSONB AND
     n->>'actorId'='1' AND n->>'operation'='TERMINAL_SETTLE' AND n->>'aggregateType'='ORDER' AND
     n->>'policy'='loyalty-policy-v1' AND
     public.loyalty_terminal_value_v1(n->'requestKind','REQUEST_KIND') AND
     public.loyalty_terminal_value_v1(n->'commandId','UUID') AND
     public.loyalty_terminal_value_v1(n->'actorId','ID') AND
     public.loyalty_terminal_value_v1(n->'orderId','ID') AND
     public.loyalty_terminal_value_v1(n->'reservationId','UUID') AND
     public.loyalty_terminal_value_v1(n->'expectedReservationRevision','ID') AND
     public.loyalty_terminal_value_v1(n->'sourceKind','SOURCE_KIND') AND
     public.loyalty_terminal_value_v1(n->'observationHash','HASH') AND
     public.loyalty_terminal_value_v1(n->'requestHash','HASH')) IS NOT TRUE THEN RETURN NULL; END IF;
 IF n->>'sourceKind'='APPLICATION' THEN
  IF NOT public.loyalty_terminal_value_v1(n->'applicationId','ID') THEN RETURN NULL; END IF;
 ELSIF n->'applicationId'<>'null'::JSONB THEN RETURN NULL;
 END IF;
 IF n->>'requestKind'='BOUND_SETTLEMENT' THEN
  IF n->'caseId'<>'null'::JSONB OR n->'expectedCaseRevision'<>'null'::JSONB THEN RETURN NULL; END IF;
 ELSE
  IF NOT public.loyalty_terminal_value_v1(n->'caseId','UUID') OR
     NOT public.loyalty_terminal_value_v1(n->'expectedCaseRevision','ID') THEN RETURN NULL; END IF;
 END IF;
 hash:=public.loyalty_terminal_frame_hash_v1(ARRAY[n->>'kind','1',n->>'requestKind',n->>'commandId','1',
  'TERMINAL_SETTLE','ORDER',n->>'orderId',n->>'reservationId',n->>'policy',n->>'expectedReservationRevision',
  n->>'sourceKind',n->>'applicationId',n->>'observationHash',n->>'caseId',n->>'expectedCaseRevision']);
 IF hash IS DISTINCT FROM n->>'requestHash' THEN RETURN NULL; END IF;
 RETURN hash;
END
$$;
ALTER FUNCTION public.loyalty_terminal_request_hash_v1(JSONB) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_request_hash_v1(JSONB) FROM PUBLIC,storecore_runtime;

CREATE FUNCTION public.loyalty_terminal_row_frames_v1(p_row JSONB,p_collection TEXT) RETURNS TEXT[]
 LANGUAGE plpgsql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE fields TEXT[]; kinds TEXT[]; result TEXT[]:=ARRAY[]::TEXT[]; i INTEGER;
BEGIN
 CASE p_collection
 WHEN 'applications' THEN
  fields:=ARRAY['id','transition','inboxId','attemptId','providerOrderId','currency','confirmed','appliedAt'];
  kinds:=ARRAY['ID','TRANSITION','ID','ID','REFERENCE','ARS','MONEY','INSTANT'];
 WHEN 'inboxes' THEN
  fields:=ARRAY['id','disposition','queryDataId','providerOrderCandidate']; kinds:=ARRAY['ID','INBOX','REFERENCE','REFERENCE'];
 WHEN 'attempts' THEN
  fields:=ARRAY['id','paymentId','state','providerOrderId','currency','amount']; kinds:=ARRAY['ID','ID','ATTEMPT','?REFERENCE','ARS','MONEY'];
 WHEN 'payments' THEN
  fields:=ARRAY['id','orderId','provider','externalReference','providerPaymentId','status','currency','amount'];
  kinds:=ARRAY['ID','ID','PROVIDER','REFERENCE','?REFERENCE','PAYMENT','ARS','MONEY'];
 WHEN 'transactions' THEN
  fields:=ARRAY['id','attemptId','providerPaymentId','providerOrderId','status','detail','total','paid','currency'];
  kinds:=ARRAY['ID','ID','REFERENCE','REFERENCE','PROVIDER_STATUS','?PROVIDER_DETAIL','MONEY','MONEY','ARS'];
 WHEN 'reversals' THEN
  fields:=ARRAY['id','attemptId','providerOrderId','providerPaymentId','refundId','chargebackId','kind','review'];
  kinds:=ARRAY['ID','ID','REFERENCE','?REFERENCE','?REFERENCE','?REFERENCE','REVERSAL','REVIEW'];
 WHEN 'incidents' THEN
  fields:=ARRAY['id','attemptId','orderId','kind','review']; kinds:=ARRAY['ID','?ID','ID','INCIDENT','REVIEW'];
 ELSE RETURN NULL;
 END CASE;
 IF NOT public.loyalty_terminal_fields_v1(p_row,fields,kinds) THEN RETURN NULL; END IF;
 FOR i IN 1..pg_catalog.cardinality(fields) LOOP
  IF p_collection='transactions' AND fields[i]='currency' THEN CONTINUE; END IF;
  IF kinds[i]='MONEY' THEN result:=pg_catalog.array_append(result,public.loyalty_terminal_ars_minor_v1((p_row->>fields[i])::NUMERIC,'ARS')::TEXT);
  ELSE result:=pg_catalog.array_append(result,p_row->>fields[i]);
  END IF;
 END LOOP;
 RETURN result;
END
$$;
ALTER FUNCTION public.loyalty_terminal_row_frames_v1(JSONB,TEXT) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_row_frames_v1(JSONB,TEXT) FROM PUBLIC,storecore_runtime;

CREATE FUNCTION public.loyalty_terminal_observation_hash_v1(p_observation JSONB) RETURNS TEXT
 LANGUAGE plpgsql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE n JSONB:=p_observation; binding JSONB; fence JSONB; collection TEXT; row JSONB;
 frames TEXT[]; row_frames TEXT[]; previous_id TEXT;
BEGIN
 IF NOT public.loyalty_terminal_shape_v1(n,ARRAY['orderId','binding','applications','inboxes','attempts','payments','transactions','reversals','incidents','fence']) OR
    NOT public.loyalty_terminal_value_v1(n->'orderId','ID') THEN RETURN NULL; END IF;
 binding:=n->'binding'; fence:=n->'fence';
 IF NOT public.loyalty_terminal_fields_v1(binding,
  ARRAY['orderId','reservationId','bindingHash','quoteHash','reservationHash'],ARRAY['ID','UUID','HASH','HASH','HASH']) OR
  binding->'orderId' IS DISTINCT FROM n->'orderId' THEN RETURN NULL; END IF;
 frames:=ARRAY['loyalty-terminal-authority-observation-v1','1',n->>'orderId'];
 FOREACH collection IN ARRAY ARRAY['applications','inboxes','attempts','payments','transactions','reversals','incidents'] LOOP
  IF pg_catalog.jsonb_typeof(n->collection) IS DISTINCT FROM 'array' THEN RETURN NULL; END IF;
  frames:=pg_catalog.array_append(frames,pg_catalog.jsonb_array_length(n->collection)::TEXT);
  previous_id:=NULL;
  FOR row IN SELECT value FROM pg_catalog.jsonb_array_elements(n->collection) AS t(value) ORDER BY (value->>'id')::BIGINT LOOP
   row_frames:=public.loyalty_terminal_row_frames_v1(row,collection);
   IF row_frames IS NULL OR previous_id=row->>'id' THEN RETURN NULL; END IF;
   previous_id:=row->>'id';
   frames:=frames||row_frames;
  END LOOP;
 END LOOP;
 IF fence='null'::JSONB THEN frames:=frames||ARRAY[NULL,NULL,NULL]::TEXT[];
 ELSE
  IF NOT public.loyalty_terminal_fields_v1(fence,ARRAY['orderId','reservationId','applicationId'],ARRAY['ID','UUID','ID']) THEN RETURN NULL; END IF;
  frames:=frames||ARRAY[fence->>'orderId',fence->>'reservationId',fence->>'applicationId'];
 END IF;
 frames:=frames||ARRAY[binding->>'reservationId',binding->>'bindingHash',binding->>'reservationId',binding->>'quoteHash',binding->>'reservationId',binding->>'reservationHash'];
 RETURN public.loyalty_terminal_frame_hash_v1(frames);
EXCEPTION WHEN invalid_text_representation OR numeric_value_out_of_range THEN RETURN NULL;
END
$$;
ALTER FUNCTION public.loyalty_terminal_observation_hash_v1(JSONB) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_observation_hash_v1(JSONB) FROM PUBLIC,storecore_runtime;

CREATE FUNCTION public.loyalty_terminal_case_wire_v1(p_case JSONB) RETURNS JSONB
 LANGUAGE plpgsql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 IF NOT public.loyalty_terminal_fields_v1(p_case,
  ARRAY['id','orderId','reservationId','state','reason','resolution','revision','observationHash'],
  ARRAY['UUID','ID','UUID','CASE_STATE','CASE_REASON','CASE_RESOLUTION','ID','HASH']) THEN RETURN NULL; END IF;
 IF p_case->>'state'='OPEN' THEN
  IF p_case->>'resolution'<>'NONE' THEN RETURN NULL; END IF;
 ELSE
  IF p_case->>'resolution' NOT IN ('COMMITTED','RELEASED') OR (p_case->>'revision')::BIGINT<2 THEN RETURN NULL; END IF;
 END IF;
 RETURN p_case;
END
$$;
ALTER FUNCTION public.loyalty_terminal_case_wire_v1(JSONB) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_case_wire_v1(JSONB) FROM PUBLIC,storecore_runtime;

CREATE FUNCTION public.loyalty_terminal_snapshot_wire_v1(p_snapshot JSONB,p_request JSONB) RETURNS JSONB
 LANGUAGE plpgsql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE n JSONB:=p_snapshot; result TEXT; prior JSONB; next_case JSONB; proof JSONB; wallet JSONB;
 expected_before TEXT; expected_after TEXT; resolution TEXT;
BEGIN
 IF public.loyalty_terminal_request_hash_v1(p_request) IS NULL OR
    NOT public.loyalty_terminal_shape_v1(n,ARRAY['kind','schema','commandId','requestHash','orderId','customerId','reservationId','policy','sourceKind','observationHash','beforeState','beforeRevision','afterState','afterRevision','result','walletEffect','earningEffect','issuedPoints','selectedPoints','releasedPoints','wallet','commitProof','releaseProof','caseBefore','caseAfter','recordedAt']) THEN RETURN NULL; END IF;
 result:=n->>'result';
 IF (n->>'kind'='loyalty-bound-terminal-snapshot-v1' AND n->'schema'='1'::JSONB AND
     n->'commandId'=p_request->'commandId' AND n->'requestHash'=p_request->'requestHash' AND
     n->'orderId'=p_request->'orderId' AND n->'reservationId'=p_request->'reservationId' AND
     n->'policy'=p_request->'policy' AND n->'sourceKind'=p_request->'sourceKind' AND
     n->'observationHash'=p_request->'observationHash' AND
     public.loyalty_terminal_value_v1(n->'customerId','ID') AND
     public.loyalty_terminal_value_v1(n->'result','RESULT') AND
     public.loyalty_terminal_value_v1(n->'issuedPoints','UNITS') AND
     public.loyalty_terminal_value_v1(n->'afterRevision','ID') AND
     public.loyalty_terminal_value_v1(n->'recordedAt','INSTANT')) IS NOT TRUE THEN RETURN NULL; END IF;
 IF p_request->>'requestKind'='BOUND_SETTLEMENT' THEN
  IF p_request->>'expectedReservationRevision'<>'1' THEN RETURN NULL; END IF;
  expected_before:='PAYMENT_PENDING';
 ELSE
  IF p_request->>'expectedReservationRevision'<>'2' THEN RETURN NULL; END IF;
  expected_before:='RECONCILIATION_REQUIRED';
 END IF;
 expected_after:=CASE WHEN result='RECONCILIATION' THEN 'RECONCILIATION_REQUIRED' ELSE result END;
 IF (n->>'beforeState'=expected_before AND n->'beforeRevision'=p_request->'expectedReservationRevision' AND
     n->>'afterState'=expected_after AND
     n->>'afterRevision'=CASE WHEN result='RECONCILIATION' THEN '2'
       ELSE ((p_request->>'expectedReservationRevision')::BIGINT+1)::TEXT END) IS NOT TRUE THEN RETURN NULL; END IF;
 prior:=n->'caseBefore'; next_case:=n->'caseAfter';
 IF prior<>'null'::JSONB AND public.loyalty_terminal_case_wire_v1(prior) IS NULL THEN RETURN NULL; END IF;
 IF next_case<>'null'::JSONB AND public.loyalty_terminal_case_wire_v1(next_case) IS NULL THEN RETURN NULL; END IF;
 resolution:=CASE WHEN result='RECONCILIATION' THEN 'NONE' ELSE result END;
 IF p_request->>'requestKind'='BOUND_SETTLEMENT' THEN
  IF prior<>'null'::JSONB THEN RETURN NULL; END IF;
  IF result='RECONCILIATION' THEN
   IF (next_case<>'null'::JSONB AND next_case->>'revision'='1' AND next_case->>'state'='OPEN' AND
       next_case->>'resolution'='NONE' AND next_case->'orderId'=p_request->'orderId' AND
       next_case->'reservationId'=p_request->'reservationId' AND
       next_case->'observationHash'=p_request->'observationHash') IS NOT TRUE THEN RETURN NULL; END IF;
  ELSIF next_case<>'null'::JSONB THEN RETURN NULL;
  END IF;
 ELSE
  IF (prior<>'null'::JSONB AND next_case<>'null'::JSONB AND
      prior->'id'=p_request->'caseId' AND prior->'orderId'=p_request->'orderId' AND
      prior->'reservationId'=p_request->'reservationId' AND prior->>'state'='OPEN' AND
      prior->>'resolution'='NONE' AND prior->'revision'=p_request->'expectedCaseRevision' AND
      next_case->'id'=prior->'id' AND next_case->'orderId'=prior->'orderId' AND
      next_case->'reservationId'=prior->'reservationId' AND
      (next_case->>'revision')::NUMERIC=(prior->>'revision')::NUMERIC+1 AND
      next_case->'observationHash'<>prior->'observationHash' AND
      next_case->'observationHash'=p_request->'observationHash' AND
      next_case->>'resolution'=resolution AND
      next_case->>'state'=CASE WHEN result='RECONCILIATION' THEN 'OPEN' ELSE 'RESOLVED' END AND
      (result='RECONCILIATION' OR next_case->'reason'=prior->'reason')) IS NOT TRUE THEN RETURN NULL; END IF;
 END IF;
 IF result='RECONCILIATION' THEN
  IF (n->>'walletEffect'='NONE' AND n->>'earningEffect'='NONE' AND n->>'issuedPoints'='0' AND
      n->'selectedPoints'='null'::JSONB AND n->'releasedPoints'='null'::JSONB AND
      n->'wallet'='null'::JSONB AND n->'commitProof'='null'::JSONB AND n->'releaseProof'='null'::JSONB) IS NOT TRUE THEN RETURN NULL; END IF;
  RETURN n;
 END IF;
 IF p_request->>'sourceKind'<>'APPLICATION' OR
    NOT public.loyalty_terminal_value_v1(n->'selectedPoints','ID') THEN RETURN NULL; END IF;
 wallet:=n->'wallet';
 IF NOT public.loyalty_terminal_fields_v1(wallet,ARRAY['walletId','before','after'],ARRAY['ID','UNITS','UNITS']) THEN RETURN NULL; END IF;
 IF (wallet->>'after')::NUMERIC<>(wallet->>'before')::NUMERIC+1 THEN RETURN NULL; END IF;
 IF result='COMMITTED' THEN
  proof:=n->'commitProof';
  IF NOT public.loyalty_terminal_fields_v1(proof,
     ARRAY['accreditedWitnessId','checkoutSnapshotId','checkoutSnapshotHash','bindingId','redeemLedgerId','allocationSetHash'],
     ARRAY['UUID','ID','HASH','UUID','ID','HASH']) THEN RETURN NULL; END IF;
  IF (proof->'bindingId'=p_request->'reservationId' AND proof->'checkoutSnapshotId'=p_request->'orderId' AND
      n->'releaseProof'='null'::JSONB AND n->'releasedPoints'='null'::JSONB AND
      ((n->>'issuedPoints'='0' AND n->>'walletEffect'='REDEEMED' AND n->>'earningEffect'='ZERO_ELIGIBLE_EARNING') OR
       ((n->>'issuedPoints')::BIGINT>0 AND n->>'walletEffect'='REDEEMED_AND_CREDITED' AND n->>'earningEffect'='CREDITED'))) IS NOT TRUE THEN RETURN NULL; END IF;
 ELSE
  proof:=n->'releaseProof';
  IF NOT public.loyalty_terminal_fields_v1(proof,
     ARRAY['verifiedUnpaidWitnessId','completeAttemptMembershipHash','unpaidApplicationId','bindingId','quoteId','quoteHash','allocationSetHash','fenceOrderId','releaseDispositionHash'],
     ARRAY['UUID','HASH','ID','UUID','UUID','HASH','HASH','ID','HASH']) THEN RETURN NULL; END IF;
  IF (proof->'bindingId'=p_request->'reservationId' AND proof->'fenceOrderId'=p_request->'orderId' AND
      proof->'unpaidApplicationId'=p_request->'applicationId' AND n->'commitProof'='null'::JSONB AND
      n->'releasedPoints'=n->'selectedPoints' AND n->>'issuedPoints'='0' AND
      n->>'walletEffect'='RELEASED' AND n->>'earningEffect'='NONE') IS NOT TRUE THEN RETURN NULL; END IF;
 END IF;
 RETURN n;
END
$$;
ALTER FUNCTION public.loyalty_terminal_snapshot_wire_v1(JSONB,JSONB) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_snapshot_wire_v1(JSONB,JSONB) FROM PUBLIC,storecore_runtime;

CREATE FUNCTION public.loyalty_terminal_result_wire_v1(p_result JSONB,p_request JSONB) RETURNS JSONB
 LANGUAGE plpgsql IMMUTABLE SECURITY INVOKER CALLED ON NULL INPUT
 SET search_path=pg_catalog,pg_temp AS $$
DECLARE n JSONB:=p_result; prior JSONB; reason TEXT; snapshot JSONB;
BEGIN
 IF public.loyalty_terminal_request_hash_v1(p_request) IS NULL OR
    NOT public.loyalty_terminal_shape_v1(n,ARRAY['kind','schema','commandId','requestHash','outcome','rejection','snapshot','caseBefore','caseAfter','recordedAt']) THEN RETURN NULL; END IF;
 IF (n->>'kind'='loyalty-bound-terminal-command-result-v1' AND n->'schema'='1'::JSONB AND
     n->'commandId'=p_request->'commandId' AND n->'requestHash'=p_request->'requestHash' AND
     public.loyalty_terminal_value_v1(n->'recordedAt','INSTANT')) IS NOT TRUE THEN RETURN NULL; END IF;
 CASE n->>'outcome'
 WHEN 'APPLIED' THEN
  snapshot:=public.loyalty_terminal_snapshot_wire_v1(n->'snapshot',p_request);
  IF (snapshot IS NOT NULL AND snapshot->'recordedAt'=n->'recordedAt' AND n->'rejection'='null'::JSONB AND
      n->'caseBefore'='null'::JSONB AND n->'caseAfter'='null'::JSONB) IS NOT TRUE THEN RETURN NULL; END IF;
 WHEN 'REJECTED' THEN
  IF n->'snapshot'<>'null'::JSONB OR NOT public.loyalty_terminal_value_v1(n->'rejection','REJECTION') THEN RETURN NULL; END IF;
  reason:=n->>'rejection'; prior:=n->'caseBefore';
  IF p_request->>'requestKind'='BOUND_SETTLEMENT' THEN
   IF (reason='STALE_OBSERVATION' AND prior='null'::JSONB AND n->'caseAfter'='null'::JSONB) IS NOT TRUE THEN RETURN NULL; END IF;
  ELSE
   IF (public.loyalty_terminal_case_wire_v1(prior) IS NOT NULL AND n->'caseAfter'=prior AND
       prior->'id'=p_request->'caseId' AND prior->'orderId'=p_request->'orderId' AND
       prior->'reservationId'=p_request->'reservationId') IS NOT TRUE THEN RETURN NULL; END IF;
   CASE reason
   WHEN 'UNCHANGED' THEN
    IF (prior->>'state'='OPEN' AND prior->'revision'=p_request->'expectedCaseRevision' AND
        prior->'observationHash'=p_request->'observationHash') IS NOT TRUE THEN RETURN NULL; END IF;
   WHEN 'STALE_CASE' THEN
    IF prior->'revision'=p_request->'expectedCaseRevision' THEN RETURN NULL; END IF;
   WHEN 'STALE_OBSERVATION' THEN
    IF prior->'revision'<>p_request->'expectedCaseRevision' THEN RETURN NULL; END IF;
   ELSE RETURN NULL;
   END CASE;
  END IF;
 ELSE RETURN NULL;
 END CASE;
 RETURN n;
END
$$;
ALTER FUNCTION public.loyalty_terminal_result_wire_v1(JSONB,JSONB) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_terminal_result_wire_v1(JSONB,JSONB) FROM PUBLIC,storecore_runtime;
