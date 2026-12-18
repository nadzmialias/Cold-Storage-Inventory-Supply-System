-- Module J: Harden system_alerts RLS, indexes, status validation, and server-side alert sync/action RPCs

-- 1. Enforce valid alert statuses defensively
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'chk_alert_status'
          AND conrelid = 'public.system_alerts'::regclass
    ) THEN
        ALTER TABLE public.system_alerts
            ADD CONSTRAINT chk_alert_status
            CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED'));
    END IF;
END;
$$;

-- 2. Add missing FK covering index on product_id, sort index on created_at DESC,
--    and partial unique indexes to prevent duplicate active stock/expiry alerts under concurrency.
CREATE INDEX IF NOT EXISTS idx_alert_product
    ON public.system_alerts (product_id)
    WHERE product_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_system_alerts_created_desc
    ON public.system_alerts (created_at DESC, alert_id DESC);

CREATE UNIQUE INDEX IF NOT EXISTS uq_alert_active_low_stock
    ON public.system_alerts (product_id)
    WHERE alert_type = 'LOW_STOCK'
      AND status IN ('OPEN', 'ACKNOWLEDGED');

CREATE UNIQUE INDEX IF NOT EXISTS uq_alert_active_expiry
    ON public.system_alerts (batch_id, alert_type)
    WHERE alert_type IN ('NEAR_EXPIRY', 'EXPIRED')
      AND status IN ('OPEN', 'ACKNOWLEDGED');

-- 3. Expand staff/admin UPDATE policy so active Staff and Admin can acknowledge/resolve
--    all valid alert types (LOW_STOCK, NEAR_EXPIRY, EXPIRED, TEMP_OUT_OF_RANGE, SENSOR_OFFLINE).
DROP POLICY IF EXISTS "Active staff manage temperature alerts" ON public.system_alerts;
DROP POLICY IF EXISTS "Active staff manage alerts" ON public.system_alerts;

CREATE POLICY "Active staff manage alerts"
    ON public.system_alerts
    FOR UPDATE
    TO authenticated
    USING (
        alert_type IN ('LOW_STOCK', 'NEAR_EXPIRY', 'EXPIRED', 'TEMP_OUT_OF_RANGE', 'SENSOR_OFFLINE')
        AND (SELECT public.csiss_inventory_role()) IN ('ADMIN', 'STAFF')
    )
    WITH CHECK (
        alert_type IN ('LOW_STOCK', 'NEAR_EXPIRY', 'EXPIRED', 'TEMP_OUT_OF_RANGE', 'SENSOR_OFFLINE')
        AND (SELECT public.csiss_inventory_role()) IN ('ADMIN', 'STAFF')
    );

-- 4. Server-side stock & expiry alert sync + ordered fetch RPC.
--    SECURITY DEFINER because client roles intentionally have no direct INSERT access to system_alerts;
--    explicitly verifies auth.uid() belongs to an ACTIVE ADMIN or STAFF account.
CREATE OR REPLACE FUNCTION public.alerts_sync_and_list(p_resolved_limit integer DEFAULT 100)
RETURNS SETOF public.system_alerts
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $$
DECLARE
    v_user_id         uuid;
    v_role            text;
    v_today_myt       date;
    v_resolved_limit  integer;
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
        RAISE EXCEPTION 'Alerts are restricted to active Staff and Admin accounts';
    END IF;

    -- Serialize concurrent sync requests within the transaction to prevent race duplicates.
    PERFORM pg_advisory_xact_lock(739201441);

    v_today_myt := (now() AT TIME ZONE 'Asia/Kuala_Lumpur')::date;
    v_resolved_limit := LEAST(GREATEST(COALESCE(p_resolved_limit, 100), 0), 500);

    -- A1. Auto-resolve active LOW_STOCK alerts when product is replenished above min_stock_level or deactivated.
    WITH product_totals AS (
        SELECT
            p.product_id,
            p.is_active,
            p.min_stock_level,
            COALESCE(
                SUM(CASE WHEN b.quantity_remaining > 0 THEN b.quantity_remaining ELSE 0 END),
                0
            ) AS total_qty
        FROM public.products p
        LEFT JOIN public.inventory_batches b
            ON b.product_id = p.product_id
        GROUP BY p.product_id, p.is_active, p.min_stock_level
    )
    UPDATE public.system_alerts a
    SET status = 'RESOLVED',
        acknowledged_at = COALESCE(a.acknowledged_at, now()),
        resolved_at = now()
    FROM product_totals pt
    WHERE a.alert_type = 'LOW_STOCK'
      AND a.status IN ('OPEN', 'ACKNOWLEDGED')
      AND a.product_id = pt.product_id
      AND (
          pt.is_active = false
          OR pt.min_stock_level <= 0
          OR pt.total_qty > pt.min_stock_level
      );

    -- A2. Update active LOW_STOCK alert copy in place when stock numbers change.
    WITH product_low AS (
        SELECT
            p.product_id,
            CASE
                WHEN COALESCE(SUM(CASE WHEN b.quantity_remaining > 0 THEN b.quantity_remaining ELSE 0 END), 0) <= 0
                    THEN left('Out of Stock: ' || p.product_name, 100)
                ELSE left('Low Stock: ' || p.product_name, 100)
            END AS new_title,
            CASE
                WHEN COALESCE(SUM(CASE WHEN b.quantity_remaining > 0 THEN b.quantity_remaining ELSE 0 END), 0) <= 0
                    THEN format(
                        '%s has 0 %s remaining (minimum stock level: %s %s).',
                        p.product_name,
                        p.unit,
                        pg_catalog.trim_scale(round(p.min_stock_level, 2)),
                        p.unit
                    )
                ELSE format(
                    '%s has only %s %s remaining across active batches (minimum: %s %s).',
                    p.product_name,
                    pg_catalog.trim_scale(round(COALESCE(SUM(CASE WHEN b.quantity_remaining > 0 THEN b.quantity_remaining ELSE 0 END), 0), 2)),
                    p.unit,
                    pg_catalog.trim_scale(round(p.min_stock_level, 2)),
                    p.unit
                )
            END AS new_message
        FROM public.products p
        LEFT JOIN public.inventory_batches b
            ON b.product_id = p.product_id
        WHERE p.is_active = true
          AND p.min_stock_level > 0
        GROUP BY p.product_id, p.product_name, p.unit, p.min_stock_level
        HAVING COALESCE(SUM(CASE WHEN b.quantity_remaining > 0 THEN b.quantity_remaining ELSE 0 END), 0) <= p.min_stock_level
    )
    UPDATE public.system_alerts a
    SET title = pl.new_title,
        message = pl.new_message
    FROM product_low pl
    WHERE a.alert_type = 'LOW_STOCK'
      AND a.status IN ('OPEN', 'ACKNOWLEDGED')
      AND a.product_id = pl.product_id
      AND (a.title IS DISTINCT FROM pl.new_title OR a.message IS DISTINCT FROM pl.new_message);

    -- A3. Insert missing LOW_STOCK alerts (respecting 24h manual-resolve cooldown so resolved items don't immediately bounce back).
    WITH product_low AS (
        SELECT
            p.product_id,
            CASE
                WHEN COALESCE(SUM(CASE WHEN b.quantity_remaining > 0 THEN b.quantity_remaining ELSE 0 END), 0) <= 0
                    THEN left('Out of Stock: ' || p.product_name, 100)
                ELSE left('Low Stock: ' || p.product_name, 100)
            END AS new_title,
            CASE
                WHEN COALESCE(SUM(CASE WHEN b.quantity_remaining > 0 THEN b.quantity_remaining ELSE 0 END), 0) <= 0
                    THEN format(
                        '%s has 0 %s remaining (minimum stock level: %s %s).',
                        p.product_name,
                        p.unit,
                        pg_catalog.trim_scale(round(p.min_stock_level, 2)),
                        p.unit
                    )
                ELSE format(
                    '%s has only %s %s remaining across active batches (minimum: %s %s).',
                    p.product_name,
                    pg_catalog.trim_scale(round(COALESCE(SUM(CASE WHEN b.quantity_remaining > 0 THEN b.quantity_remaining ELSE 0 END), 0), 2)),
                    p.unit,
                    pg_catalog.trim_scale(round(p.min_stock_level, 2)),
                    p.unit
                )
            END AS new_message
        FROM public.products p
        LEFT JOIN public.inventory_batches b
            ON b.product_id = p.product_id
        WHERE p.is_active = true
          AND p.min_stock_level > 0
        GROUP BY p.product_id, p.product_name, p.unit, p.min_stock_level
        HAVING COALESCE(SUM(CASE WHEN b.quantity_remaining > 0 THEN b.quantity_remaining ELSE 0 END), 0) <= p.min_stock_level
    )
    INSERT INTO public.system_alerts (product_id, alert_type, title, message, status)
    SELECT
        pl.product_id,
        'LOW_STOCK',
        pl.new_title,
        pl.new_message,
        'OPEN'
    FROM product_low pl
    WHERE NOT EXISTS (
        SELECT 1
        FROM public.system_alerts a
        WHERE a.alert_type = 'LOW_STOCK'
          AND a.product_id = pl.product_id
          AND (
              a.status IN ('OPEN', 'ACKNOWLEDGED')
              OR (a.status = 'RESOLVED' AND a.resolved_at > now() - interval '24 hours')
          )
    )
    ON CONFLICT DO NOTHING;

    -- B1. Auto-resolve active NEAR_EXPIRY / EXPIRED alerts when batch is depleted, product deactivated,
    --     expiry pushed beyond 7 days, or a NEAR_EXPIRY batch has now graduated to EXPIRED.
    UPDATE public.system_alerts a
    SET status = 'RESOLVED',
        acknowledged_at = COALESCE(a.acknowledged_at, now()),
        resolved_at = now()
    FROM public.inventory_batches b
    JOIN public.products p ON p.product_id = b.product_id
    WHERE a.alert_type IN ('NEAR_EXPIRY', 'EXPIRED')
      AND a.status IN ('OPEN', 'ACKNOWLEDGED')
      AND a.batch_id = b.batch_id
      AND (
          b.quantity_remaining <= 0
          OR p.is_active = false
          OR (a.alert_type = 'NEAR_EXPIRY' AND (b.expiry_date < v_today_myt OR b.expiry_date > v_today_myt + 7))
          OR (a.alert_type = 'EXPIRED' AND b.expiry_date >= v_today_myt)
      );

    -- B2. Update active NEAR_EXPIRY / EXPIRED alert copy in place as days remaining or quantity changes.
    WITH batch_expiry AS (
        SELECT
            b.batch_id,
            CASE
                WHEN b.expiry_date < v_today_myt THEN 'EXPIRED'
                ELSE 'NEAR_EXPIRY'
            END AS calc_type,
            CASE
                WHEN b.expiry_date < v_today_myt THEN left('Expired Batch: ' || p.product_name, 100)
                ELSE left('Expiring Soon: ' || p.product_name, 100)
            END AS new_title,
            CASE
                WHEN b.expiry_date < v_today_myt THEN
                    format(
                        'Batch %s in %s expired on %s (%s). %s %s remaining.',
                        b.batch_code,
                        s.storage_name,
                        to_char(b.expiry_date, 'DD Mon YYYY'),
                        CASE
                            WHEN (v_today_myt - b.expiry_date) = 1 THEN 'expired 1 day ago'
                            ELSE format('expired %s days ago', (v_today_myt - b.expiry_date))
                        END,
                        pg_catalog.trim_scale(round(b.quantity_remaining, 2)),
                        p.unit
                    )
                ELSE
                    format(
                        'Batch %s in %s expires on %s (%s). %s %s remaining.',
                        b.batch_code,
                        s.storage_name,
                        to_char(b.expiry_date, 'DD Mon YYYY'),
                        CASE
                            WHEN (b.expiry_date - v_today_myt) = 0 THEN 'expires today'
                            WHEN (b.expiry_date - v_today_myt) = 1 THEN 'expires tomorrow'
                            ELSE format('expires in %s days', (b.expiry_date - v_today_myt))
                        END,
                        pg_catalog.trim_scale(round(b.quantity_remaining, 2)),
                        p.unit
                    )
            END AS new_message
        FROM public.inventory_batches b
        JOIN public.products p ON p.product_id = b.product_id
        JOIN public.storage_areas s ON s.storage_id = b.storage_id
        WHERE b.quantity_remaining > 0
          AND p.is_active = true
          AND b.expiry_date <= v_today_myt + 7
    )
    UPDATE public.system_alerts a
    SET title = be.new_title,
        message = be.new_message
    FROM batch_expiry be
    WHERE a.batch_id = be.batch_id
      AND a.alert_type = be.calc_type
      AND a.status IN ('OPEN', 'ACKNOWLEDGED')
      AND (a.title IS DISTINCT FROM be.new_title OR a.message IS DISTINCT FROM be.new_message);

    -- B3. Insert missing NEAR_EXPIRY / EXPIRED alerts (respecting 24h cooldown per batch + alert_type).
    WITH batch_expiry AS (
        SELECT
            b.batch_id,
            CASE
                WHEN b.expiry_date < v_today_myt THEN 'EXPIRED'
                ELSE 'NEAR_EXPIRY'
            END AS calc_type,
            CASE
                WHEN b.expiry_date < v_today_myt THEN left('Expired Batch: ' || p.product_name, 100)
                ELSE left('Expiring Soon: ' || p.product_name, 100)
            END AS new_title,
            CASE
                WHEN b.expiry_date < v_today_myt THEN
                    format(
                        'Batch %s in %s expired on %s (%s). %s %s remaining.',
                        b.batch_code,
                        s.storage_name,
                        to_char(b.expiry_date, 'DD Mon YYYY'),
                        CASE
                            WHEN (v_today_myt - b.expiry_date) = 1 THEN 'expired 1 day ago'
                            ELSE format('expired %s days ago', (v_today_myt - b.expiry_date))
                        END,
                        pg_catalog.trim_scale(round(b.quantity_remaining, 2)),
                        p.unit
                    )
                ELSE
                    format(
                        'Batch %s in %s expires on %s (%s). %s %s remaining.',
                        b.batch_code,
                        s.storage_name,
                        to_char(b.expiry_date, 'DD Mon YYYY'),
                        CASE
                            WHEN (b.expiry_date - v_today_myt) = 0 THEN 'expires today'
                            WHEN (b.expiry_date - v_today_myt) = 1 THEN 'expires tomorrow'
                            ELSE format('expires in %s days', (b.expiry_date - v_today_myt))
                        END,
                        pg_catalog.trim_scale(round(b.quantity_remaining, 2)),
                        p.unit
                    )
            END AS new_message
        FROM public.inventory_batches b
        JOIN public.products p ON p.product_id = b.product_id
        JOIN public.storage_areas s ON s.storage_id = b.storage_id
        WHERE b.quantity_remaining > 0
          AND p.is_active = true
          AND b.expiry_date <= v_today_myt + 7
    )
    INSERT INTO public.system_alerts (batch_id, alert_type, title, message, status)
    SELECT
        be.batch_id,
        be.calc_type,
        be.new_title,
        be.new_message,
        'OPEN'
    FROM batch_expiry be
    WHERE NOT EXISTS (
        SELECT 1
        FROM public.system_alerts a
        WHERE a.batch_id = be.batch_id
          AND a.alert_type = be.calc_type
          AND (
              a.status IN ('OPEN', 'ACKNOWLEDGED')
              OR (a.status = 'RESOLVED' AND a.resolved_at > now() - interval '24 hours')
          )
    )
    ON CONFLICT DO NOTHING;

    -- C. Return ALL open/acknowledged alerts plus the latest N resolved alerts, sorted predictably.
    RETURN QUERY
    SELECT combined.*
    FROM (
        (
            SELECT a.*
            FROM public.system_alerts a
            WHERE a.status IN ('OPEN', 'ACKNOWLEDGED')
        )
        UNION ALL
        (
            SELECT a.*
            FROM public.system_alerts a
            WHERE a.status = 'RESOLVED'
            ORDER BY a.resolved_at DESC NULLS LAST, a.created_at DESC, a.alert_id DESC
            LIMIT v_resolved_limit
        )
    ) combined
    ORDER BY
        CASE combined.status
            WHEN 'OPEN' THEN 0
            WHEN 'ACKNOWLEDGED' THEN 1
            ELSE 2
        END ASC,
        combined.created_at DESC,
        combined.alert_id DESC;
END;
$$;

-- 5. Hardened single-alert transition RPC (SECURITY INVOKER, enforces RLS and temperature workflow cleanly).
CREATE OR REPLACE FUNCTION public.alerts_update_status(
    p_alert_id bigint,
    p_action   text
)
RETURNS public.system_alerts
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path TO ''
AS $$
DECLARE
    v_role    text;
    v_action  text;
    v_alert   public.system_alerts;
    v_updated public.system_alerts;
BEGIN
    v_role := public.csiss_inventory_role();
    IF v_role IS NULL OR v_role NOT IN ('ADMIN', 'STAFF') THEN
        RAISE EXCEPTION 'Only active Staff and Admin accounts can update alerts';
    END IF;

    v_action := upper(btrim(COALESCE(p_action, '')));
    IF v_action NOT IN ('ACKNOWLEDGE', 'RESOLVE') THEN
        RAISE EXCEPTION 'Invalid alert action: %', COALESCE(p_action, '');
    END IF;

    SELECT a.*
    INTO v_alert
    FROM public.system_alerts a
    WHERE a.alert_id = p_alert_id
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Alert not found';
    END IF;

    IF v_action = 'ACKNOWLEDGE' THEN
        IF v_alert.status = 'RESOLVED' THEN
            RAISE EXCEPTION 'Resolved alerts cannot be acknowledged';
        END IF;

        IF v_alert.status = 'ACKNOWLEDGED' THEN
            RETURN v_alert;
        END IF;

        UPDATE public.system_alerts
        SET status = 'ACKNOWLEDGED',
            acknowledged_at = now(),
            resolved_at = NULL
        WHERE alert_id = p_alert_id
        RETURNING * INTO v_updated;

        RETURN v_updated;
    END IF;

    -- v_action = 'RESOLVE'
    IF v_alert.status = 'RESOLVED' THEN
        RETURN v_alert;
    END IF;

    IF v_alert.alert_type = 'TEMP_OUT_OF_RANGE' AND v_alert.status = 'OPEN' THEN
        RAISE EXCEPTION 'Temperature alerts must be acknowledged before resolving.';
    END IF;

    UPDATE public.system_alerts
    SET status = 'RESOLVED',
        acknowledged_at = COALESCE(v_alert.acknowledged_at, now()),
        resolved_at = now()
    WHERE alert_id = p_alert_id
    RETURNING * INTO v_updated;

    RETURN v_updated;
END;
$$;

-- 6. Atomic bulk acknowledge RPC (1 round-trip instead of N sequential PATCH calls).
CREATE OR REPLACE FUNCTION public.alerts_acknowledge_all()
RETURNS integer
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path TO ''
AS $$
DECLARE
    v_role  text;
    v_count integer;
BEGIN
    v_role := public.csiss_inventory_role();
    IF v_role IS NULL OR v_role NOT IN ('ADMIN', 'STAFF') THEN
        RAISE EXCEPTION 'Only active Staff and Admin accounts can acknowledge alerts';
    END IF;

    UPDATE public.system_alerts
    SET status = 'ACKNOWLEDGED',
        acknowledged_at = now(),
        resolved_at = NULL
    WHERE status = 'OPEN';

    GET DIAGNOSTICS v_count = ROW_COUNT;
    RETURN v_count;
END;
$$;

REVOKE ALL ON FUNCTION public.alerts_sync_and_list(integer) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.alerts_sync_and_list(integer) TO authenticated;

REVOKE ALL ON FUNCTION public.alerts_update_status(bigint, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.alerts_update_status(bigint, text) TO authenticated;

REVOKE ALL ON FUNCTION public.alerts_acknowledge_all() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.alerts_acknowledge_all() TO authenticated;
