-- PCC-015D3 USER ADMIN merchant price evidence; no wallet or spending activation.
ALTER TABLE public.loyalty_command_bindings DROP CONSTRAINT ck_loyalty_command_aggregate;
ALTER TABLE public.loyalty_command_bindings ADD CONSTRAINT ck_loyalty_command_aggregate CHECK(
 (aggregate_type IN ('WALLET','CATALOG_VARIANT') AND aggregate_ref ~ '^[1-9][0-9]{0,18}$' AND aggregate_ref::numeric<=9223372036854775807)
 OR (aggregate_type='RESERVATION' AND aggregate_ref ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' AND aggregate_ref<>'00000000-0000-0000-0000-000000000000'));
ALTER TABLE public.loyalty_command_bindings DROP CONSTRAINT ck_loyalty_command_authority;
ALTER TABLE public.loyalty_command_bindings ADD CONSTRAINT ck_loyalty_command_authority CHECK(
 (realm='USER' AND operation='ADMIN_ADJUSTMENT' AND aggregate_type='WALLET') OR
 (realm='SYSTEM' AND operation='MATERIALIZE_EXPIRY' AND aggregate_type='WALLET') OR
 (realm='CUSTOMER' AND operation='CREATE_RESERVATION' AND aggregate_type='WALLET') OR
 (realm='CUSTOMER' AND operation='CANCEL_RESERVATION' AND aggregate_type='RESERVATION') OR
 (realm='SYSTEM' AND operation='EXPIRE_RESERVATION' AND aggregate_type='RESERVATION') OR
 (realm='USER' AND operation='APPEND_PRICE_PROFILE' AND aggregate_type='CATALOG_VARIANT'));

CREATE TABLE public.loyalty_price_profile_audit (
 command_id UUID PRIMARY KEY REFERENCES public.loyalty_command_receipts(command_id) ON DELETE RESTRICT,
 actor_id BIGINT NOT NULL REFERENCES public.users(id) ON DELETE RESTRICT,
 variant_id BIGINT NOT NULL REFERENCES public.product_variants(id) ON DELETE RESTRICT,
 head_revision BIGINT NOT NULL CHECK(head_revision>=0),
 profile_id BIGINT REFERENCES public.catalog_loyalty_price_profiles(id) ON DELETE RESTRICT,
 recorded_at TIMESTAMPTZ NOT NULL CHECK(isfinite(recorded_at) AND date_trunc('second',recorded_at)=recorded_at)
);
CREATE TRIGGER trg_loyalty_profile_audit_immutable BEFORE UPDATE OR DELETE ON public.loyalty_price_profile_audit FOR EACH ROW EXECUTE FUNCTION public.loyalty_reject_evidence_mutation();
CREATE TRIGGER trg_loyalty_profile_audit_truncate BEFORE TRUNCATE ON public.loyalty_price_profile_audit FOR EACH STATEMENT EXECUTE FUNCTION public.loyalty_reject_evidence_mutation();
REVOKE ALL ON public.loyalty_price_profile_audit FROM PUBLIC,storecore_runtime;
GRANT SELECT ON public.loyalty_price_profile_audit TO storecore_runtime;
GRANT ALL ON public.loyalty_price_profile_audit TO storecore_migrator;

CREATE FUNCTION public.loyalty_profile_authorize(p_actor BIGINT,p_session UUID) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE c RECORD; a RECORD; k RECORD;
BEGIN
 PERFORM public.capability_assert_live_admin_session(p_actor,p_session);
 SELECT * INTO a FROM public.capability_actions WHERE module_code='CATALOG' AND action_code='MANAGE' FOR SHARE;
 IF NOT FOUND OR a.action_kind<>'WRITE' OR a.allows_write IS NOT TRUE OR a.customer_allowed IS NOT FALSE THEN RAISE EXCEPTION 'CATALOG_AUTHORITY_INVALID'; END IF;
 SELECT * INTO c FROM public.module_configurations WHERE module_code='CATALOG' AND scope_kind='INSTALLATION' AND scope_key='DEFAULT' FOR SHARE;
 IF NOT FOUND OR c.state<>'ACTIVE' OR c.config_schema_version<>1 OR c.config<>'{}'::jsonb THEN RAISE EXCEPTION 'CATALOG_AUTHORITY_DENIED'; END IF;
 FOR k IN SELECT * FROM public.capability_kill_switches WHERE module_code='CATALOG' AND action_code='MANAGE' AND active FOR SHARE LOOP
  IF k.expires_at>clock_timestamp() OR NOT isfinite(k.expires_at) OR btrim(k.owner)='' OR btrim(k.reason)='' OR k.removed_at IS NOT NULL THEN RAISE EXCEPTION 'CATALOG_KILL_ACTIVE_OR_CORRUPT'; END IF;
 END LOOP;
END $$;

CREATE FUNCTION public.loyalty_profile_snapshot(p_variant BIGINT) RETURNS JSONB
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
 SELECT jsonb_build_object('schemaVersion',2,'snapshotType','PRICE_PROFILE_COMMAND','variantId',p_variant::text,
 'headRevision',coalesce(x.revision,0)::text,'profile',CASE WHEN x.id IS NULL THEN 'null'::jsonb ELSE
 jsonb_build_object('profileId',x.id::text,'variantId',x.variant_id::text,'revision',x.revision::text,'currency',x.currency,
 'grossUnitMinor',x.gross_unit_minor::text,'merchandiseExcludingTaxUnitMinor',x.merchandise_unit_minor::text,'excludedTaxUnitMinor',x.excluded_tax_unit_minor::text,
 'classification',x.classification,'evidenceKind',x.evidence_kind,'sourceReference',x.source_reference,'authorizingCommandId',x.admin_command_id::text,
 'recordedAt',to_char(x.recorded_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS"Z"')) END)
 FROM (SELECT 1) seed LEFT JOIN LATERAL (SELECT * FROM public.catalog_loyalty_price_profiles WHERE variant_id=p_variant ORDER BY revision DESC LIMIT 1) x ON TRUE
$$;

CREATE FUNCTION public.loyalty_read_price_profile_command(p_actor BIGINT,p_session UUID,p_command UUID) RETURNS JSONB
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE result JSONB;
BEGIN
 PERFORM public.loyalty_profile_authorize(p_actor,p_session);
 SELECT jsonb_build_object('commandId',b.command_id::text,'realm',b.realm,'actorId',b.actor_id::text,'operation',b.operation,
 'aggregateType',b.aggregate_type,'aggregateId',b.aggregate_ref,'outcome',r.outcome,'originalHttpStatus',r.original_http_status::text,
 'before',r.before_snapshot,'after',r.after_snapshot,'recordedAt',to_char(r.recorded_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS"Z"')) INTO result
 FROM public.loyalty_command_bindings b JOIN public.loyalty_command_receipts r ON r.command_id=b.command_id
 WHERE b.command_id=p_command AND b.realm='USER' AND b.actor_id=p_actor AND b.operation='APPEND_PRICE_PROFILE' AND b.aggregate_type='CATALOG_VARIANT';
 IF EXISTS (SELECT 1 FROM public.loyalty_command_bindings b WHERE b.command_id=p_command AND b.realm='USER' AND b.actor_id=p_actor AND b.operation='APPEND_PRICE_PROFILE') AND
 (result IS NULL OR NOT EXISTS (
 SELECT 1 FROM public.loyalty_price_profile_audit a JOIN public.loyalty_command_receipts r ON r.command_id=a.command_id
 JOIN public.loyalty_command_bindings b ON b.command_id=a.command_id
 WHERE a.command_id=p_command AND a.actor_id=p_actor AND a.variant_id::text=b.aggregate_ref AND a.recorded_at=r.recorded_at
 AND a.head_revision::text=r.after_snapshot->>'headRevision'
 AND ((a.profile_id IS NULL AND r.after_snapshot->'profile'='null'::jsonb) OR a.profile_id::text=r.after_snapshot->'profile'->>'profileId')
 )) THEN RAISE EXCEPTION 'PRICE_PROFILE_CORRUPT'; END IF;
 RETURN result;
END $$;

CREATE FUNCTION public.loyalty_append_price_profile(p_actor BIGINT,p_session UUID,p_command UUID,p_variant BIGINT,p_hash TEXT,
 p_expected BIGINT,p_gross BIGINT,p_merchandise BIGINT,p_tax BIGINT,p_class TEXT,p_kind TEXT,p_source TEXT) RETURNS JSONB
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE b public.loyalty_command_bindings%ROWTYPE; v_product BIGINT; v_head BIGINT; v_profile BIGINT;
 v_base NUMERIC; v_effective NUMERIC; o RECORD; v_before JSONB; v_after JSONB; v_at TIMESTAMPTZ; v_outcome TEXT:='APPLIED';
BEGIN
 PERFORM public.loyalty_profile_authorize(p_actor,p_session);
 IF p_command IS NULL OR p_command='00000000-0000-0000-0000-000000000000' OR p_variant IS NULL OR p_variant<=0
 OR p_hash IS NULL OR p_hash!~'^[0-9a-f]{64}$' OR p_expected IS NULL OR p_expected<0 OR p_gross IS NULL OR p_gross<0
 OR p_merchandise IS NULL OR p_merchandise<0 OR p_tax IS NULL OR p_tax<0 OR p_gross::numeric<>p_merchandise::numeric+p_tax::numeric
 OR p_class IS NULL OR p_class NOT IN ('STANDARD','OUTLET','GIFT_VALUE','LOYALTY_VALUE') OR p_kind IS DISTINCT FROM 'MERCHANT_ACCOUNTANT_PROFILE'
 OR p_source IS NULL OR octet_length(p_source) NOT BETWEEN 1 AND 128 OR p_source<>btrim(p_source) OR btrim(p_source)='' OR p_source ~ '[\x01-\x1f\x7f-\x9f]'
 THEN RAISE EXCEPTION 'INVALID_PRICE_PROFILE'; END IF;
 PERFORM pg_advisory_xact_lock(hashtextextended(p_command::text,0));
 SELECT * INTO b FROM public.loyalty_command_bindings WHERE command_id=p_command;
 IF FOUND THEN
  IF ROW(b.realm,b.actor_id,b.operation,b.aggregate_type,b.aggregate_ref,b.request_hash::text) IS DISTINCT FROM
   ROW('USER'::varchar,p_actor,'APPEND_PRICE_PROFILE'::varchar,'CATALOG_VARIANT'::varchar,p_variant::text,p_hash) THEN RAISE EXCEPTION 'LOYALTY_COMMAND_COLLISION'; END IF;
  RETURN public.loyalty_read_price_profile_command(p_actor,p_session,p_command);
 END IF;
 SELECT product_id INTO v_product FROM public.product_variants WHERE id=p_variant;
 IF NOT FOUND THEN RAISE EXCEPTION 'PRICE_PROFILE_NOT_FOUND'; END IF;
 PERFORM 1 FROM public.products WHERE id=v_product FOR UPDATE;
 PERFORM 1 FROM public.product_variants WHERE id=p_variant AND product_id=v_product FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'PRICE_PROFILE_NOT_FOUND'; END IF;
 SELECT coalesce(v.base_price_override,p.base_price) INTO v_base FROM public.products p JOIN public.product_variants v ON v.product_id=p.id WHERE v.id=p_variant;
 SELECT ofr.* INTO o FROM public.offers ofr JOIN public.offer_products op ON op.offer_id=ofr.id
 WHERE op.product_id=v_product AND ofr.status='ACTIVE' AND now() BETWEEN ofr.starts_at AND ofr.ends_at ORDER BY ofr.priority DESC,ofr.id LIMIT 1 FOR SHARE OF ofr;
 v_effective:=v_base;
 IF FOUND THEN
  IF o.discount_type='PERCENT' AND o.discount_value>0 AND o.discount_value<=100 THEN v_effective:=v_base-least(v_base,round(v_base*o.discount_value/100,2));
  ELSIF o.discount_type='FIXED' AND o.discount_value>0 THEN v_effective:=v_base-least(v_base,o.discount_value);
  ELSE RAISE EXCEPTION 'PRICE_AUTHORITY_CORRUPT'; END IF;
 END IF;
 SELECT coalesce(max(revision),0) INTO v_head FROM public.catalog_loyalty_price_profiles WHERE variant_id=p_variant;
 PERFORM 1 FROM public.catalog_loyalty_price_profiles WHERE variant_id=p_variant AND revision=v_head FOR SHARE;
 v_before:=public.loyalty_profile_snapshot(p_variant);v_at:=date_trunc('second',clock_timestamp());
 IF v_head<>p_expected THEN v_outcome:='REVISION_CONFLICT';
 ELSIF v_head=9223372036854775807 THEN v_outcome:='REVISION_EXHAUSTED';
 ELSIF v_effective IS NULL OR v_effective*100<>p_gross THEN v_outcome:='CART_CHANGED'; END IF;
 INSERT INTO public.loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash)
 VALUES(p_command,'USER',p_actor,'APPEND_PRICE_PROFILE','CATALOG_VARIANT',p_variant::text,p_hash);
 IF v_outcome='APPLIED' THEN
  INSERT INTO public.catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at)
  VALUES(p_variant,v_head+1,'ARS',p_gross,p_merchandise,p_tax,p_class,p_kind,p_source,p_command,v_at) RETURNING id INTO v_profile;
  v_head:=v_head+1;
 ELSE SELECT id INTO v_profile FROM public.catalog_loyalty_price_profiles WHERE variant_id=p_variant AND revision=v_head; END IF;
 v_after:=public.loyalty_profile_snapshot(p_variant);
 INSERT INTO public.loyalty_command_receipts(command_id,outcome,original_http_status,before_snapshot,after_snapshot,recorded_at)
 VALUES(p_command,v_outcome,CASE WHEN v_outcome='APPLIED' THEN 200 ELSE 409 END,v_before,v_after,v_at);
 INSERT INTO public.loyalty_price_profile_audit VALUES(p_command,p_actor,p_variant,v_head,v_profile,v_at);
 RETURN public.loyalty_read_price_profile_command(p_actor,p_session,p_command);
END $$;
ALTER FUNCTION public.loyalty_profile_authorize(BIGINT,UUID) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_profile_snapshot(BIGINT) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_read_price_profile_command(BIGINT,UUID,UUID) OWNER TO storecore_migrator;
ALTER FUNCTION public.loyalty_append_price_profile(BIGINT,UUID,UUID,BIGINT,TEXT,BIGINT,BIGINT,BIGINT,BIGINT,TEXT,TEXT,TEXT) OWNER TO storecore_migrator;
REVOKE ALL ON FUNCTION public.loyalty_profile_authorize(BIGINT,UUID),public.loyalty_profile_snapshot(BIGINT),public.loyalty_read_price_profile_command(BIGINT,UUID,UUID),public.loyalty_append_price_profile(BIGINT,UUID,UUID,BIGINT,TEXT,BIGINT,BIGINT,BIGINT,BIGINT,TEXT,TEXT,TEXT) FROM PUBLIC,storecore_runtime;
GRANT EXECUTE ON FUNCTION public.loyalty_read_price_profile_command(BIGINT,UUID,UUID),public.loyalty_append_price_profile(BIGINT,UUID,UUID,BIGINT,TEXT,BIGINT,BIGINT,BIGINT,BIGINT,TEXT,TEXT,TEXT) TO storecore_runtime;
