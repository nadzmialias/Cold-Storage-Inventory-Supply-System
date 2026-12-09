-- 1. Harden storage_areas Admin update policy: support any active storage zone and enforce DS18B20 [-55, 125] bounds
ALTER POLICY "CSISS admins update freezer limits" ON public.storage_areas
    USING (
        is_active = true
        AND EXISTS (
            SELECT 1
            FROM public.users u
            WHERE u.user_id = (SELECT auth.uid())
              AND u.status = 'ACTIVE'
              AND u.role = 'ADMIN'
        )
    )
    WITH CHECK (
        is_active = true
        AND min_temperature >= -55
        AND max_temperature <= 125
        AND min_temperature < max_temperature
        AND EXISTS (
            SELECT 1
            FROM public.users u
            WHERE u.user_id = (SELECT auth.uid())
              AND u.status = 'ACTIVE'
              AND u.role = 'ADMIN'
        )
    );

-- 2. Fix check_sensor_offline() so active storage areas with 0 readings are also detected
--    and open/acknowledged offline alerts are never duplicated.
CREATE OR REPLACE FUNCTION public.check_sensor_offline()
RETURNS void
LANGUAGE plpgsql
SET search_path TO ''
AS $$
BEGIN
    INSERT INTO public.system_alerts (storage_id, alert_type, title, message)
    SELECT
        s.storage_id,
        'SENSOR_OFFLINE',
        'Temperature Sensor Offline',
        CASE
            WHEN r.last_reading IS NULL THEN
                format('No temperature reading has been received from %s yet.', s.storage_name)
            ELSE
                format('No temperature reading received from %s for more than 3 minutes.', s.storage_name)
        END
    FROM public.storage_areas s
    CROSS JOIN LATERAL (
        SELECT max(l.recorded_at) AS last_reading
        FROM public.temperature_logs l
        WHERE l.storage_id = s.storage_id
    ) r
    WHERE s.is_active = true
      AND (
          r.last_reading IS NULL
          OR r.last_reading < now() - interval '3 minutes'
      )
      AND NOT EXISTS (
          SELECT 1
          FROM public.system_alerts a
          WHERE a.alert_type = 'SENSOR_OFFLINE'
            AND a.storage_id = s.storage_id
            AND (
                a.status IN ('OPEN', 'ACKNOWLEDGED')
                OR (r.last_reading IS NOT NULL AND a.created_at > r.last_reading)
            )
      );
END;
$$;

-- 3. Add SECURITY INVOKER dashboard RPC for clock-skew-proof server time, multi-zone support,
--    and complete active TEMP_OUT_OF_RANGE + SENSOR_OFFLINE alert counts (no 100-row resolved truncation).
CREATE OR REPLACE FUNCTION public.temperature_dashboard(p_storage_id bigint DEFAULT NULL)
RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY INVOKER
SET search_path TO ''
AS $$
DECLARE
    v_user_id     uuid;
    v_role        text;
    v_storage_id  bigint;
    v_storages    jsonb;
    v_selected    jsonb;
    v_logs        jsonb;
    v_alerts      jsonb;
BEGIN
    v_user_id := auth.uid();
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    SELECT u.role INTO v_role
    FROM public.users u
    WHERE u.user_id = v_user_id
      AND u.status = 'ACTIVE';

    IF v_role IS NULL OR v_role NOT IN ('ADMIN', 'STAFF') THEN
        RAISE EXCEPTION 'Temperature monitoring is restricted to active Staff and Admin accounts';
    END IF;

    SELECT COALESCE(
        jsonb_agg(
            jsonb_build_object(
                'storage_id', s.storage_id,
                'storage_name', s.storage_name,
                'min_temperature', s.min_temperature,
                'max_temperature', s.max_temperature
            ) ORDER BY s.storage_id ASC
        ),
        '[]'::jsonb
    )
    INTO v_storages
    FROM public.storage_areas s
    WHERE s.is_active = true;

    SELECT s.storage_id
    INTO v_storage_id
    FROM public.storage_areas s
    WHERE s.is_active = true
      AND (p_storage_id IS NULL OR s.storage_id = p_storage_id)
    ORDER BY s.storage_id ASC
    LIMIT 1;

    -- Fallback to first active zone if requested storage_id is no longer active
    IF v_storage_id IS NULL AND p_storage_id IS NOT NULL THEN
        SELECT s.storage_id
        INTO v_storage_id
        FROM public.storage_areas s
        WHERE s.is_active = true
        ORDER BY s.storage_id ASC
        LIMIT 1;
    END IF;

    IF v_storage_id IS NULL THEN
        RAISE EXCEPTION 'No active storage area is set up.';
    END IF;

    SELECT jsonb_build_object(
        'storage_id', s.storage_id,
        'storage_name', s.storage_name,
        'min_temperature', s.min_temperature,
        'max_temperature', s.max_temperature
    )
    INTO v_selected
    FROM public.storage_areas s
    WHERE s.storage_id = v_storage_id;

    SELECT COALESCE(
        jsonb_agg(
            jsonb_build_object(
                'log_id', t.log_id,
                'temperature', t.temperature,
                'recorded_at', t.recorded_at,
                'min_limit_at_reading', t.min_limit_at_reading,
                'max_limit_at_reading', t.max_limit_at_reading
            ) ORDER BY t.recorded_at DESC
        ),
        '[]'::jsonb
    )
    INTO v_logs
    FROM (
        SELECT
            l.log_id,
            l.temperature,
            l.recorded_at,
            l.min_limit_at_reading,
            l.max_limit_at_reading
        FROM public.temperature_logs l
        WHERE l.storage_id = v_storage_id
        ORDER BY l.recorded_at DESC
        LIMIT 24
    ) t;

    SELECT COALESCE(
        jsonb_agg(
            jsonb_build_object(
                'alert_id', a.alert_id,
                'alert_type', a.alert_type,
                'title', a.title,
                'message', a.message,
                'status', a.status,
                'created_at', a.created_at
            ) ORDER BY a.created_at DESC
        ),
        '[]'::jsonb
    )
    INTO v_alerts
    FROM public.system_alerts a
    LEFT JOIN public.temperature_logs l ON l.log_id = a.temperature_log_id
    WHERE a.status IN ('OPEN', 'ACKNOWLEDGED')
      AND (
          (a.alert_type = 'TEMP_OUT_OF_RANGE' AND l.storage_id = v_storage_id)
          OR (a.alert_type = 'SENSOR_OFFLINE' AND a.storage_id = v_storage_id)
      );

    RETURN jsonb_build_object(
        'server_now', now(),
        'storage_areas', v_storages,
        'storage', v_selected,
        'logs', v_logs,
        'alerts', v_alerts
    );
END;
$$;

REVOKE ALL ON FUNCTION public.temperature_dashboard(bigint) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.temperature_dashboard(bigint) TO authenticated;
