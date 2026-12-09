-- Fix column references in supplier_claim_options() and supplier_claim_save():
-- 1. inventory_batches has no quantity_received column -> derive received qty from stock_transactions ('IN') / quantity_remaining.
-- 2. stock_transactions uses recorded_at (not created_at).

CREATE OR REPLACE FUNCTION public.supplier_claim_options()
RETURNS json
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
    v_user_id     UUID;
    v_role        TEXT;
    v_supplier_id BIGINT;
    v_products    JSON;
    v_suppliers   JSON;
    v_batches     JSON;
    v_receipts    JSON;
BEGIN
    v_user_id := auth.uid();
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Not authenticated';
    END IF;

    SELECT
        u.role,
        COALESCE(
            u.supplier_id,
            (SELECT s.supplier_id FROM public.suppliers s WHERE s.user_id = v_user_id LIMIT 1)
        )
    INTO v_role, v_supplier_id
    FROM public.users u
    WHERE u.user_id = v_user_id
      AND u.status = 'ACTIVE';

    IF v_role IS NULL THEN
        RAISE EXCEPTION 'Account is not active';
    END IF;

    IF v_role = 'SUPPLIER' THEN
        SELECT json_agg(
            json_build_object(
                'id', p.product_id,
                'name', p.product_name,
                'code', COALESCE(p.product_code, ''),
                'category', COALESCE(p.category, ''),
                'unit', COALESCE(p.unit, ''),
                'active', COALESCE(p.is_active, TRUE)
            ) ORDER BY p.product_name ASC
        ) INTO v_products
        FROM public.products p
        WHERE v_supplier_id IS NOT NULL
          AND (
              EXISTS (
                  SELECT 1 FROM public.supplier_claims sc
                  WHERE sc.product_id = p.product_id
                    AND sc.supplier_id = v_supplier_id
              )
              OR EXISTS (
                  SELECT 1 FROM public.inventory_batches b
                  WHERE b.product_id = p.product_id
                    AND b.supplier_id = v_supplier_id
                    AND b.quantity_remaining > 0
              )
          );

        SELECT json_agg(
            json_build_object(
                'id', s.supplier_id,
                'name', s.supplier_name,
                'active', COALESCE(s.is_active, TRUE)
            ) ORDER BY s.supplier_name ASC
        ) INTO v_suppliers
        FROM public.suppliers s
        WHERE v_supplier_id IS NOT NULL
          AND s.supplier_id = v_supplier_id;

        SELECT json_agg(
            json_build_object(
                'id', b.batch_id,
                'batchCode', b.batch_code,
                'productId', b.product_id,
                'supplierId', b.supplier_id,
                'quantityRemaining', b.quantity_remaining,
                'quantityReceived', GREATEST(
                    b.quantity_remaining,
                    COALESCE((
                        SELECT SUM(t.quantity)
                        FROM public.stock_transactions t
                        WHERE t.batch_id = b.batch_id
                          AND t.transaction_type = 'IN'
                    ), b.quantity_remaining)
                ),
                'expiryDate', b.expiry_date
            ) ORDER BY b.received_at DESC
        ) INTO v_batches
        FROM public.inventory_batches b
        WHERE v_supplier_id IS NOT NULL
          AND b.supplier_id = v_supplier_id
          AND (
              b.quantity_remaining > 0
              OR EXISTS (
                  SELECT 1 FROM public.supplier_claims sc
                  WHERE sc.batch_id = b.batch_id
                    AND sc.supplier_id = v_supplier_id
              )
          );

        v_receipts := '[]'::JSON;
    ELSE
        SELECT json_agg(
            json_build_object(
                'id', p.product_id,
                'name', p.product_name,
                'code', COALESCE(p.product_code, ''),
                'category', COALESCE(p.category, ''),
                'unit', COALESCE(p.unit, ''),
                'active', COALESCE(p.is_active, TRUE)
            ) ORDER BY p.product_name ASC
        ) INTO v_products
        FROM public.products p
        WHERE p.is_active = TRUE
           OR EXISTS (
               SELECT 1 FROM public.supplier_claims sc
               WHERE sc.product_id = p.product_id
           );

        SELECT json_agg(
            json_build_object(
                'id', s.supplier_id,
                'name', s.supplier_name,
                'active', COALESCE(s.is_active, TRUE)
            ) ORDER BY s.supplier_name ASC
        ) INTO v_suppliers
        FROM public.suppliers s
        WHERE s.is_active = TRUE
           OR EXISTS (
               SELECT 1 FROM public.supplier_claims sc
               WHERE sc.supplier_id = s.supplier_id
           );

        SELECT json_agg(
            json_build_object(
                'id', b.batch_id,
                'batchCode', b.batch_code,
                'productId', b.product_id,
                'supplierId', b.supplier_id,
                'quantityRemaining', b.quantity_remaining,
                'quantityReceived', GREATEST(
                    b.quantity_remaining,
                    COALESCE((
                        SELECT SUM(t.quantity)
                        FROM public.stock_transactions t
                        WHERE t.batch_id = b.batch_id
                          AND t.transaction_type = 'IN'
                    ), b.quantity_remaining)
                ),
                'expiryDate', b.expiry_date
            ) ORDER BY b.received_at DESC
        ) INTO v_batches
        FROM public.inventory_batches b
        WHERE b.quantity_remaining > 0
           OR EXISTS (
               SELECT 1 FROM public.supplier_claims sc
               WHERE sc.batch_id = b.batch_id
           );

        SELECT json_agg(
            json_build_object(
                'movementId', t.movement_id,
                'batchId', t.batch_id,
                'batchCode', b.batch_code,
                'productId', b.product_id,
                'supplierId', b.supplier_id,
                'quantity', t.quantity,
                'referenceCode', t.reference_code,
                'createdAt', t.recorded_at
            ) ORDER BY t.recorded_at DESC
        ) INTO v_receipts
        FROM public.stock_transactions t
        JOIN public.inventory_batches b ON b.batch_id = t.batch_id
        WHERE t.transaction_type = 'IN'
          AND t.reason = 'PURCHASE_RECEIPT'
          AND b.supplier_id IS NOT NULL
          AND NOT EXISTS (
              SELECT 1 FROM public.supplier_claims sc
              WHERE sc.receipt_id = t.movement_id
          )
          AND NOT EXISTS (
              SELECT 1 FROM public.reorders r
              WHERE r.receipt_id = t.movement_id
          );
    END IF;

    RETURN json_build_object(
        'userId', v_user_id,
        'role', v_role,
        'products', COALESCE(v_products, '[]'::JSON),
        'suppliers', COALESCE(v_suppliers, '[]'::JSON),
        'batches', COALESCE(v_batches, '[]'::JSON),
        'receipts', COALESCE(v_receipts, '[]'::JSON)
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.supplier_claim_save(
    p_id bigint,
    p_product bigint,
    p_supplier bigint,
    p_batch bigint,
    p_quantity numeric,
    p_type text,
    p_category text,
    p_priority text,
    p_description text,
    p_evidence text
)
RETURNS bigint
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
    v_user_id     UUID;
    v_role        TEXT;
    v_claim_id    BIGINT;
    v_curr_status TEXT;
    v_created_by  UUID;
    v_type        TEXT;
    v_category    TEXT;
    v_priority    TEXT;
    v_desc        TEXT;
    v_evidence    TEXT;
    v_batch_prod  BIGINT;
    v_batch_supp  BIGINT;
    v_batch_rem   NUMERIC;
    v_batch_recv  NUMERIC;
    v_prod_active BOOLEAN;
    v_supp_active BOOLEAN;
BEGIN
    v_user_id := auth.uid();
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Not authenticated';
    END IF;

    SELECT role INTO v_role
    FROM public.users
    WHERE user_id = v_user_id AND status = 'ACTIVE';

    IF v_role IS NULL OR v_role NOT IN ('ADMIN', 'STAFF') THEN
        RAISE EXCEPTION 'Permission denied. Only active Staff or Admin can file or edit claims.';
    END IF;

    IF p_quantity IS NULL OR p_quantity <= 0 THEN
        RAISE EXCEPTION 'Affected quantity must be greater than zero.';
    END IF;

    v_type     := UPPER(TRIM(COALESCE(p_type, '')));
    v_category := UPPER(TRIM(COALESCE(p_category, '')));
    v_priority := UPPER(TRIM(COALESCE(NULLIF(TRIM(COALESCE(p_priority, '')), ''), 'NORMAL')));
    v_desc     := TRIM(COALESCE(p_description, ''));
    v_evidence := NULLIF(TRIM(COALESCE(p_evidence, '')), '');

    IF v_type NOT IN ('REPLACEMENT', 'REFUND') THEN
        RAISE EXCEPTION 'Invalid claim type. Choose REPLACEMENT or REFUND.';
    END IF;

    IF v_category NOT IN (
        'DAMAGED_PACKAGING',
        'TEMPERATURE_ABUSE',
        'EXPIRED_ON_ARRIVAL',
        'WRONG_ITEM',
        'SHORTAGE',
        'QUALITY_DEFECT',
        'OTHER'
    ) THEN
        RAISE EXCEPTION 'Invalid reason category.';
    END IF;

    IF v_priority NOT IN ('LOW', 'NORMAL', 'HIGH', 'URGENT') THEN
        RAISE EXCEPTION 'Invalid priority level.';
    END IF;

    IF v_desc = '' OR LENGTH(v_desc) > 2000 THEN
        RAISE EXCEPTION 'Reason description is required (max 2000 characters).';
    END IF;

    IF v_evidence IS NOT NULL THEN
        IF LENGTH(v_evidence) > 2000 THEN
            RAISE EXCEPTION 'Evidence URL or reference must be 2000 characters or fewer.';
        END IF;
        IF v_evidence ~* '^(javascript|data|file|content|vbscript):' THEN
            RAISE EXCEPTION 'Unsupported evidence link scheme. Use https:// or a plain reference note.';
        END IF;
    END IF;

    SELECT is_active INTO v_prod_active
    FROM public.products
    WHERE product_id = p_product;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Selected product does not exist.';
    END IF;
    IF p_id IS NULL AND COALESCE(v_prod_active, FALSE) = FALSE THEN
        RAISE EXCEPTION 'Cannot file a new claim for an archived product.';
    END IF;

    SELECT is_active INTO v_supp_active
    FROM public.suppliers
    WHERE supplier_id = p_supplier;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Selected supplier does not exist.';
    END IF;
    IF p_id IS NULL AND COALESCE(v_supp_active, FALSE) = FALSE THEN
        RAISE EXCEPTION 'Cannot file a new claim for an inactive supplier.';
    END IF;

    IF p_batch IS NOT NULL THEN
        SELECT product_id, supplier_id, quantity_remaining
        INTO v_batch_prod, v_batch_supp, v_batch_rem
        FROM public.inventory_batches
        WHERE batch_id = p_batch;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Selected batch does not exist.';
        END IF;
        IF v_batch_prod <> p_product THEN
            RAISE EXCEPTION 'Selected batch does not belong to the chosen product.';
        END IF;
        IF v_batch_supp IS NOT NULL AND v_batch_supp <> p_supplier THEN
            RAISE EXCEPTION 'Selected batch does not belong to the chosen supplier.';
        END IF;

        SELECT GREATEST(
            v_batch_rem,
            COALESCE(SUM(t.quantity), v_batch_rem)
        )
        INTO v_batch_recv
        FROM public.stock_transactions t
        WHERE t.batch_id = p_batch
          AND t.transaction_type = 'IN';

        IF v_batch_recv IS NOT NULL AND v_batch_recv > 0 AND p_quantity > v_batch_recv THEN
            RAISE EXCEPTION 'Affected quantity (%) exceeds the batch received quantity (%).', p_quantity, v_batch_recv;
        END IF;
    END IF;

    IF p_id IS NULL THEN
        INSERT INTO public.supplier_claims (
            product_id,
            supplier_id,
            batch_id,
            affected_quantity,
            claim_type,
            reason_category,
            priority,
            reason_description,
            evidence_url,
            status,
            created_by,
            created_by_role
        )
        VALUES (
            p_product,
            p_supplier,
            p_batch,
            p_quantity,
            v_type,
            v_category,
            v_priority,
            v_desc,
            v_evidence,
            'PENDING',
            v_user_id,
            v_role
        )
        RETURNING id INTO v_claim_id;

        INSERT INTO public.supplier_claim_history (
            claim_id,
            status,
            note,
            changed_by,
            changed_by_role
        )
        VALUES (
            v_claim_id,
            'PENDING',
            'Claim created and submitted to supplier',
            v_user_id,
            v_role
        );
    ELSE
        SELECT id, status, created_by
        INTO v_claim_id, v_curr_status, v_created_by
        FROM public.supplier_claims
        WHERE id = p_id
        FOR UPDATE;

        IF v_claim_id IS NULL THEN
            RAISE EXCEPTION 'Claim not found.';
        END IF;
        IF v_curr_status <> 'PENDING' THEN
            RAISE EXCEPTION 'Cannot edit claim. Only PENDING claims can be modified.';
        END IF;
        IF v_role <> 'ADMIN' AND v_created_by <> v_user_id THEN
            RAISE EXCEPTION 'Only an administrator or the staff member who filed this claim can edit it.';
        END IF;

        UPDATE public.supplier_claims
        SET product_id         = p_product,
            supplier_id        = p_supplier,
            batch_id           = p_batch,
            affected_quantity  = p_quantity,
            claim_type         = v_type,
            reason_category    = v_category,
            priority           = v_priority,
            reason_description = v_desc,
            evidence_url       = v_evidence,
            updated_at         = NOW()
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
            'PENDING',
            'Claim details updated by ' || CASE WHEN v_role = 'ADMIN' THEN 'administrator' ELSE 'requester' END,
            v_user_id,
            v_role
        );
    END IF;

    RETURN v_claim_id;
END;
$$;

REVOKE ALL ON FUNCTION public.supplier_claim_options() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.supplier_claim_options() TO authenticated;

REVOKE ALL ON FUNCTION public.supplier_claim_save(bigint, bigint, bigint, bigint, numeric, text, text, text, text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.supplier_claim_save(bigint, bigint, bigint, bigint, numeric, text, text, text, text, text) TO authenticated;
