-- Module K: Clean up redundant reports SELECT policy and add accurate server-side report summary + history RPCs

-- 1. Drop redundant SELECT policy ("Active users read reports" already covers ACTIVE ADMIN and STAFF)
DROP POLICY IF EXISTS "Admins read reports" ON public.reports;

-- 2. Exact server-side temperature summary across full date range (prevents 500-row client truncation bias)
CREATE OR REPLACE FUNCTION public.reports_temperature_summary(
    p_start_at timestamptz DEFAULT NULL,
    p_end_at   timestamptz DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY INVOKER
SET search_path TO ''
AS $$
DECLARE
    v_role            text;
    v_total           bigint;
    v_avg_temp        numeric;
    v_min_temp        numeric;
    v_max_temp        numeric;
    v_abnormal_count  bigint;
BEGIN
    v_role := public.csiss_inventory_role();
    IF v_role IS NULL OR v_role NOT IN ('ADMIN', 'STAFF') THEN
        RAISE EXCEPTION 'Reports are restricted to active Staff and Admin accounts';
    END IF;

    SELECT
        count(*),
        round(avg(l.temperature), 2),
        min(l.temperature),
        max(l.temperature),
        count(*) FILTER (
            WHERE l.temperature < l.min_limit_at_reading
               OR l.temperature > l.max_limit_at_reading
        )
    INTO v_total, v_avg_temp, v_min_temp, v_max_temp, v_abnormal_count
    FROM public.temperature_logs l
    WHERE (p_start_at IS NULL OR l.recorded_at >= p_start_at)
      AND (p_end_at IS NULL OR l.recorded_at < p_end_at);

    RETURN jsonb_build_object(
        'total_readings', COALESCE(v_total, 0),
        'avg_temp', v_avg_temp,
        'min_temp', v_min_temp,
        'max_temp', v_max_temp,
        'abnormal_count', COALESCE(v_abnormal_count, 0)
    );
END;
$$;

-- 3. Exact server-side stock movement summary across full date range
CREATE OR REPLACE FUNCTION public.reports_stock_movement_summary(
    p_start_at timestamptz DEFAULT NULL,
    p_end_at   timestamptz DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY INVOKER
SET search_path TO ''
AS $$
DECLARE
    v_role      text;
    v_total     bigint;
    v_in_count  bigint;
    v_out_count bigint;
BEGIN
    v_role := public.csiss_inventory_role();
    IF v_role IS NULL OR v_role NOT IN ('ADMIN', 'STAFF') THEN
        RAISE EXCEPTION 'Reports are restricted to active Staff and Admin accounts';
    END IF;

    SELECT
        count(*),
        count(*) FILTER (WHERE upper(t.transaction_type) = 'IN'),
        count(*) FILTER (WHERE upper(t.transaction_type) <> 'IN')
    INTO v_total, v_in_count, v_out_count
    FROM public.stock_transactions t
    WHERE (p_start_at IS NULL OR t.recorded_at >= p_start_at)
      AND (p_end_at IS NULL OR t.recorded_at < p_end_at);

    RETURN jsonb_build_object(
        'total_movements', COALESCE(v_total, 0),
        'in_count', COALESCE(v_in_count, 0),
        'out_count', COALESCE(v_out_count, 0)
    );
END;
$$;

-- 4. Report history joined with generator display name (SECURITY DEFINER solely to resolve users.full_name for Staff;
--    explicitly verifies caller auth.uid() is an ACTIVE ADMIN or STAFF).
CREATE OR REPLACE FUNCTION public.reports_list_history(p_limit integer DEFAULT 100)
RETURNS TABLE (
    report_id         bigint,
    report_name       varchar,
    report_type       text,
    start_date        date,
    end_date          date,
    file_format       text,
    generated_by      uuid,
    generated_by_name text,
    generated_at      timestamptz
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path TO ''
AS $$
DECLARE
    v_user_id uuid;
    v_role    text;
    v_limit   integer;
BEGIN
    v_user_id := auth.uid();
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    SELECT u.role::text
    INTO v_role
    FROM public.users u
    WHERE u.user_id = v_user_id
      AND u.status = 'ACTIVE';

    IF v_role IS NULL OR v_role NOT IN ('ADMIN', 'STAFF') THEN
        RAISE EXCEPTION 'Reports are restricted to active Staff and Admin accounts';
    END IF;

    v_limit := LEAST(GREATEST(COALESCE(p_limit, 100), 1), 200);

    RETURN QUERY
    SELECT
        r.report_id,
        r.report_name,
        r.report_type,
        r.start_date,
        r.end_date,
        r.file_format,
        r.generated_by,
        COALESCE(NULLIF(btrim(author.full_name), ''), NULLIF(btrim(author.username), ''), 'CSISS User')::text AS generated_by_name,
        r.generated_at
    FROM public.reports r
    LEFT JOIN public.users author ON author.user_id = r.generated_by
    ORDER BY r.generated_at DESC, r.report_id DESC
    LIMIT v_limit;
END;
$$;

REVOKE ALL ON FUNCTION public.reports_temperature_summary(timestamptz, timestamptz) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.reports_temperature_summary(timestamptz, timestamptz) TO authenticated;

REVOKE ALL ON FUNCTION public.reports_stock_movement_summary(timestamptz, timestamptz) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.reports_stock_movement_summary(timestamptz, timestamptz) TO authenticated;

REVOKE ALL ON FUNCTION public.reports_list_history(integer) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.reports_list_history(integer) TO authenticated;
