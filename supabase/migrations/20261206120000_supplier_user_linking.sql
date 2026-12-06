-- =============================================================================
-- Migration: 20261206120000_supplier_user_linking.sql
-- Database: https://zujynwdptdmnopfhbuxn.supabase.co
-- Description:
--   1. Allow 'SUPPLIER' role in public.users
--   2. Link public.suppliers -> public.users(user_id) (1-to-1)
--   3. Scope supplier_claims & supplier_claim_history RLS + RPCs to linked supplier
--   4. Harden anon permissions on inventory tables & supplier_claim RPCs
-- =============================================================================

SET local check_function_bodies = off;

-- -----------------------------------------------------------------------------
-- 1. Allow SUPPLIER role in public.users
-- -----------------------------------------------------------------------------
DO $$
DECLARE
    r RECORD;
BEGIN
    FOR r IN
        SELECT conname
        FROM pg_constraint
        WHERE conrelid = 'public.users'::regclass
          AND contype = 'c'
          AND pg_get_constraintdef(oid) ~* '\mrole\M'
    LOOP
        EXECUTE format('ALTER TABLE public.users DROP CONSTRAINT IF EXISTS %I', r.conname);
    END LOOP;
END $$;

ALTER TABLE public.users
    ADD CONSTRAINT users_role_check
    CHECK (role = ANY (ARRAY['ADMIN'::text, 'STAFF'::text, 'SUPPLIER'::text]));

-- -----------------------------------------------------------------------------
-- 2. Link public.suppliers to public.users(user_id)
-- -----------------------------------------------------------------------------
ALTER TABLE public.suppliers
    ADD COLUMN IF NOT EXISTS user_id UUID;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'suppliers_user_id_key'
    ) THEN
        ALTER TABLE public.suppliers
            ADD CONSTRAINT suppliers_user_id_key UNIQUE (user_id);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'suppliers_user_id_fkey'
    ) THEN
        ALTER TABLE public.suppliers
            ADD CONSTRAINT suppliers_user_id_fkey
            FOREIGN KEY (user_id) REFERENCES public.users(user_id) ON DELETE SET NULL;
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_suppliers_user_id
    ON public.suppliers USING btree (user_id);

-- -----------------------------------------------------------------------------
-- 3. Scope supplier_claims & supplier_claim_history RLS to the linked supplier
-- -----------------------------------------------------------------------------
DROP POLICY IF EXISTS "Suppliers can read their own claims" ON public.supplier_claims;

CREATE POLICY "Suppliers can read their own claims"
ON public.supplier_claims
FOR SELECT
TO authenticated
USING (
    EXISTS (
        SELECT 1
        FROM public.users u
        JOIN public.suppliers s ON s.user_id = u.user_id
        WHERE u.user_id = (SELECT auth.uid())
          AND u.status = 'ACTIVE'
          AND u.role = 'SUPPLIER'
          AND s.supplier_id = supplier_claims.supplier_id
    )
);

DROP POLICY IF EXISTS "Active users can read claim history" ON public.supplier_claim_history;
DROP POLICY IF EXISTS "Staff and Admin can read all claim history" ON public.supplier_claim_history;

CREATE POLICY "Staff and Admin can read all claim history"
ON public.supplier_claim_history
FOR SELECT
TO authenticated
USING (
    EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.user_id = (SELECT auth.uid())
          AND u.status = 'ACTIVE'
          AND u.role IN ('ADMIN', 'STAFF')
    )
);

DROP POLICY IF EXISTS "Suppliers can read their own claim history" ON public.supplier_claim_history;

CREATE POLICY "Suppliers can read their own claim history"
ON public.supplier_claim_history
FOR SELECT
TO authenticated
USING (
    EXISTS (
        SELECT 1
        FROM public.users u
        JOIN public.suppliers s ON s.user_id = u.user_id
        JOIN public.supplier_claims c ON c.id = supplier_claim_history.claim_id
        WHERE u.user_id = (SELECT auth.uid())
          AND u.status = 'ACTIVE'
          AND u.role = 'SUPPLIER'
          AND s.supplier_id = c.supplier_id
    )
);

-- -----------------------------------------------------------------------------
-- 4. Update supplier_claim_options() to scope suppliers for SUPPLIER users
-- -----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.supplier_claim_options()
RETURNS JSON
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_user_id     UUID;
    v_role        TEXT;
    v_supplier_id BIGINT;
    v_products    JSON;
    v_suppliers   JSON;
    v_batches     JSON;
BEGIN
    v_user_id := auth.uid();
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Not authenticated';
    END IF;

    SELECT role INTO v_role
    FROM public.users
    WHERE user_id = v_user_id AND status = 'ACTIVE';

    IF v_role IS NULL THEN
        RAISE EXCEPTION 'Account is not active';
    END IF;

    IF v_role = 'SUPPLIER' THEN
        SELECT supplier_id INTO v_supplier_id
        FROM public.suppliers
        WHERE user_id = v_user_id
        LIMIT 1;
    END IF;

    SELECT json_agg(
        json_build_object(
            'id', product_id,
            'name', product_name,
            'code', product_code,
            'category', category,
            'unit', unit
        ) ORDER BY product_name ASC
    ) INTO v_products
    FROM public.products
    WHERE is_active = TRUE;

    SELECT json_agg(
        json_build_object(
            'id', supplier_id,
            'name', supplier_name
        ) ORDER BY supplier_name ASC
    ) INTO v_suppliers
    FROM public.suppliers
    WHERE is_active = TRUE
      AND (v_role <> 'SUPPLIER' OR supplier_id = v_supplier_id);

    SELECT json_agg(
        json_build_object(
            'id', b.batch_id,
            'batchCode', b.batch_code,
            'productId', b.product_id,
            'supplierId', b.supplier_id,
            'quantityRemaining', b.quantity_remaining,
            'expiryDate', b.expiry_date
        ) ORDER BY b.received_at DESC
    ) INTO v_batches
    FROM public.inventory_batches b
    WHERE b.quantity_remaining > 0
      AND (v_role <> 'SUPPLIER' OR b.supplier_id = v_supplier_id);

    RETURN json_build_object(
        'userId', v_user_id,
        'role', v_role,
        'products', COALESCE(v_products, '[]'::JSON),
        'suppliers', COALESCE(v_suppliers, '[]'::JSON),
        'batches', COALESCE(v_batches, '[]'::JSON)
    );
END;
$$;

-- -----------------------------------------------------------------------------
-- 5. Enforce role + supplier ownership in supplier_claim_transition()
-- -----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.supplier_claim_transition(
    p_id          BIGINT,
    p_status      TEXT,
    p_note        TEXT,
    p_reference   TEXT DEFAULT NULL,
    p_receipt_id  BIGINT DEFAULT NULL
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_user_id          UUID;
    v_role             TEXT;
    v_user_supplier_id BIGINT;
    v_claim_supplier   BIGINT;
    v_curr_status      TEXT;
    v_claim_type       TEXT;
BEGIN
    v_user_id := auth.uid();
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Not authenticated';
    END IF;

    SELECT role INTO v_role
    FROM public.users
    WHERE user_id = v_user_id AND status = 'ACTIVE';

    IF v_role IS NULL THEN
        RAISE EXCEPTION 'Account is not active';
    END IF;

    SELECT status, claim_type, supplier_id
    INTO v_curr_status, v_claim_type, v_claim_supplier
    FROM public.supplier_claims
    WHERE id = p_id;

    IF v_curr_status IS NULL THEN
        RAISE EXCEPTION 'Claim with ID % not found.', p_id;
    END IF;

    IF v_role = 'SUPPLIER' THEN
        SELECT supplier_id INTO v_user_supplier_id
        FROM public.suppliers
        WHERE user_id = v_user_id
        LIMIT 1;

        IF v_user_supplier_id IS NULL OR v_user_supplier_id <> v_claim_supplier THEN
            RAISE EXCEPTION 'Permission denied for this supplier claim.';
        END IF;

        IF p_status NOT IN ('APPROVED', 'REJECTED', 'PROCESSING', 'DISPATCHED', 'DELIVERED', 'REFUND_ISSUED') THEN
            RAISE EXCEPTION 'Suppliers cannot transition claim to %.', p_status;
        END IF;
    ELSIF v_role IN ('ADMIN', 'STAFF') THEN
        IF p_status NOT IN ('CANCELLED', 'CLOSED') THEN
            RAISE EXCEPTION 'Staff/Admin cannot transition claim to %.', p_status;
        END IF;
    ELSE
        RAISE EXCEPTION 'Permission denied.';
    END IF;

    CASE p_status
        WHEN 'CANCELLED' THEN
            IF v_curr_status <> 'PENDING' THEN
                RAISE EXCEPTION 'Only PENDING claims can be cancelled.';
            END IF;

        WHEN 'APPROVED' THEN
            IF v_curr_status <> 'PENDING' THEN
                RAISE EXCEPTION 'Claim cannot be approved from current status %.', v_curr_status;
            END IF;

        WHEN 'REJECTED' THEN
            IF v_curr_status <> 'PENDING' THEN
                RAISE EXCEPTION 'Claim cannot be rejected from current status %.', v_curr_status;
            END IF;
            IF p_note IS NULL OR TRIM(p_note) = '' THEN
                RAISE EXCEPTION 'Rejection reason is required.';
            END IF;

        WHEN 'PROCESSING' THEN
            IF v_curr_status <> 'APPROVED' THEN
                RAISE EXCEPTION 'Claim must be APPROVED before processing.';
            END IF;

        WHEN 'DISPATCHED' THEN
            IF v_claim_type <> 'REPLACEMENT' OR v_curr_status <> 'PROCESSING' THEN
                RAISE EXCEPTION 'DISPATCHED is only applicable for PROCESSING REPLACEMENT claims.';
            END IF;

        WHEN 'DELIVERED' THEN
            IF v_claim_type <> 'REPLACEMENT' OR v_curr_status <> 'DISPATCHED' THEN
                RAISE EXCEPTION 'DELIVERED is only applicable for DISPATCHED REPLACEMENT claims.';
            END IF;

        WHEN 'REFUND_ISSUED' THEN
            IF v_claim_type <> 'REFUND' OR v_curr_status <> 'PROCESSING' THEN
                RAISE EXCEPTION 'REFUND_ISSUED is only applicable for PROCESSING REFUND claims.';
            END IF;

        WHEN 'CLOSED' THEN
            IF v_claim_type = 'REPLACEMENT' THEN
                IF v_curr_status <> 'DELIVERED' OR p_receipt_id IS NULL THEN
                    RAISE EXCEPTION 'Linking a Stock-In receipt (movement ID) on a DELIVERED replacement claim is required.';
                END IF;
            ELSIF v_claim_type = 'REFUND' THEN
                IF v_curr_status <> 'REFUND_ISSUED' THEN
                    RAISE EXCEPTION 'Refund must be issued before closing.';
                END IF;
            END IF;

        ELSE
            RAISE EXCEPTION 'Unsupported status %.', p_status;
    END CASE;

    UPDATE public.supplier_claims
    SET status               = p_status,
        resolution_reference = COALESCE(p_reference, resolution_reference),
        resolution_notes     = CASE WHEN p_note IS NOT NULL AND TRIM(p_note) <> '' THEN p_note ELSE resolution_notes END,
        receipt_id           = COALESCE(p_receipt_id, receipt_id),
        updated_at           = NOW()
    WHERE id = p_id;

    INSERT INTO public.supplier_claim_history (
        claim_id,
        status,
        note,
        changed_by,
        changed_by_role
    )
    VALUES (
        p_id,
        p_status,
        COALESCE(p_note, 'Status updated to ' || p_status),
        v_user_id,
        v_role
    );
END;
$$;

-- -----------------------------------------------------------------------------
-- 6. Harden anon permissions on inventory tables & supplier_claim RPCs
-- -----------------------------------------------------------------------------
REVOKE ALL ON FUNCTION public.supplier_claim_options() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.supplier_claim_requester(BIGINT) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.supplier_claim_save(BIGINT, BIGINT, BIGINT, BIGINT, NUMERIC, TEXT, TEXT, TEXT, TEXT, TEXT) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.supplier_claim_transition(BIGINT, TEXT, TEXT, TEXT, BIGINT) FROM PUBLIC, anon;

GRANT EXECUTE ON FUNCTION public.supplier_claim_options() TO authenticated;
GRANT EXECUTE ON FUNCTION public.supplier_claim_requester(BIGINT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.supplier_claim_save(BIGINT, BIGINT, BIGINT, BIGINT, NUMERIC, TEXT, TEXT, TEXT, TEXT, TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.supplier_claim_transition(BIGINT, TEXT, TEXT, TEXT, BIGINT) TO authenticated;

REVOKE ALL ON TABLE public.inventory_batches FROM anon;
REVOKE ALL ON TABLE public.stock_transactions FROM anon;
REVOKE ALL ON TABLE public.products FROM anon;
DO $$
BEGIN
    IF to_regclass('public.categories') IS NOT NULL THEN
        EXECUTE 'REVOKE ALL ON TABLE public.categories FROM anon';
    END IF;
    IF to_regclass('public.units') IS NOT NULL THEN
        EXECUTE 'REVOKE ALL ON TABLE public.units FROM anon';
    END IF;
END $$;
