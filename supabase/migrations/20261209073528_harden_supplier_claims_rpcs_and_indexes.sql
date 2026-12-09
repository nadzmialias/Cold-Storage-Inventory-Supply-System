-- 1. Fix mutable search_path on trigger function generate_supplier_claim_code
CREATE OR REPLACE FUNCTION public.generate_supplier_claim_code()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
    IF NEW.claim_code IS NULL OR TRIM(NEW.claim_code) = '' THEN
        NEW.claim_code := 'CLM-' || TO_CHAR(NOW(), 'YYYY') || '-' || LPAD(NEXTVAL('public.supplier_claim_code_seq')::TEXT, 5, '0');
    END IF;
    NEW.updated_at := NOW();
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION public.generate_supplier_claim_code() FROM PUBLIC, anon, authenticated;

-- 2. Add covering FK indexes and partial unique index on linked replacement receipt_id
CREATE INDEX IF NOT EXISTS idx_supplier_claims_created_by
    ON public.supplier_claims (created_by);

CREATE INDEX IF NOT EXISTS idx_supplier_claims_receipt_id
    ON public.supplier_claims (receipt_id);

CREATE UNIQUE INDEX IF NOT EXISTS idx_supplier_claims_receipt_unique
    ON public.supplier_claims (receipt_id)
    WHERE receipt_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_supplier_claim_history_changed_by
    ON public.supplier_claim_history (changed_by);

CREATE INDEX IF NOT EXISTS idx_supplier_claim_history_claim_changed
    ON public.supplier_claim_history (claim_id, changed_at DESC);

-- 3. Harden supplier_claim_options: stop leaking full product catalog to SUPPLIER,
--    preserve depleted batches & historical products/suppliers referenced by claims,
--    and return eligible unlinked PURCHASE_RECEIPT movements for Staff/Admin receipt linking.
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
                'quantityReceived', b.quantity_received,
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
                'quantityReceived', b.quantity_received,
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
                'createdAt', t.created_at
            ) ORDER BY t.created_at DESC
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

-- 4. Fix IDOR in supplier_claim_requester: require active auth + supplier ownership check
CREATE OR REPLACE FUNCTION public.supplier_claim_requester(p_claim_id bigint)
RETURNS json
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
    v_user_id     UUID;
    v_role        TEXT;
    v_supplier_id BIGINT;
    v_name        TEXT;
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

    SELECT u.full_name INTO v_name
    FROM public.supplier_claims c
    JOIN public.users u ON u.user_id = c.created_by
    WHERE c.id = p_claim_id
      AND (
          v_role IN ('ADMIN', 'STAFF')
          OR (v_role = 'SUPPLIER' AND v_supplier_id IS NOT NULL AND c.supplier_id = v_supplier_id)
      );

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Claim not found or permission denied.';
    END IF;

    RETURN json_build_object('name', v_name);
END;
$$;

-- 5. Fix NULL NOT IN auth bypass + add validations, row lock, and ownership check in supplier_claim_save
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
        SELECT product_id, supplier_id, quantity_received
        INTO v_batch_prod, v_batch_supp, v_batch_recv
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
        IF v_batch_recv IS NOT NULL AND p_quantity > v_batch_recv THEN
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

-- 6. Harden supplier_claim_transition: FOR UPDATE locking, supplier_id lookup, strict receipt
--    validation (product, supplier, quantity, unused across claims & reorders), refund ref preservation.
CREATE OR REPLACE FUNCTION public.supplier_claim_transition(
    p_id bigint,
    p_status text,
    p_note text,
    p_reference text DEFAULT NULL::text,
    p_receipt_id bigint DEFAULT NULL::bigint
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
    v_user_id          UUID;
    v_role             TEXT;
    v_user_supplier_id BIGINT;
    v_claim            public.supplier_claims;
    v_target_status    TEXT;
    v_clean_note       TEXT;
    v_clean_ref        TEXT;
    v_final_ref        TEXT;
    v_history_note     TEXT;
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
    INTO v_role, v_user_supplier_id
    FROM public.users u
    WHERE u.user_id = v_user_id
      AND u.status = 'ACTIVE';

    IF v_role IS NULL THEN
        RAISE EXCEPTION 'Account is not active';
    END IF;

    SELECT *
    INTO v_claim
    FROM public.supplier_claims
    WHERE id = p_id
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Claim with ID % not found.', p_id;
    END IF;

    v_target_status := UPPER(TRIM(COALESCE(p_status, '')));
    v_clean_note    := NULLIF(TRIM(COALESCE(p_note, '')), '');
    v_clean_ref     := NULLIF(TRIM(COALESCE(p_reference, '')), '');

    IF v_role = 'SUPPLIER' THEN
        IF v_user_supplier_id IS NULL OR v_user_supplier_id <> v_claim.supplier_id THEN
            RAISE EXCEPTION 'Permission denied for this supplier claim.';
        END IF;

        IF v_target_status NOT IN ('APPROVED', 'REJECTED', 'PROCESSING', 'DISPATCHED', 'DELIVERED', 'REFUND_ISSUED') THEN
            RAISE EXCEPTION 'Suppliers cannot transition claim to %.', v_target_status;
        END IF;
    ELSIF v_role IN ('ADMIN', 'STAFF') THEN
        IF v_target_status NOT IN ('CANCELLED', 'CLOSED') THEN
            RAISE EXCEPTION 'Staff/Admin cannot transition claim to %.', v_target_status;
        END IF;
    ELSE
        RAISE EXCEPTION 'Permission denied.';
    END IF;

    CASE v_target_status
        WHEN 'CANCELLED' THEN
            IF v_claim.status <> 'PENDING' THEN
                RAISE EXCEPTION 'Only PENDING claims can be cancelled.';
            END IF;
            IF v_role <> 'ADMIN' AND v_claim.created_by <> v_user_id THEN
                RAISE EXCEPTION 'Only an administrator or the staff member who filed this claim can cancel it.';
            END IF;

        WHEN 'APPROVED' THEN
            IF v_claim.status <> 'PENDING' THEN
                RAISE EXCEPTION 'Claim cannot be approved from current status %.', v_claim.status;
            END IF;

        WHEN 'REJECTED' THEN
            IF v_claim.status <> 'PENDING' THEN
                RAISE EXCEPTION 'Claim cannot be rejected from current status %.', v_claim.status;
            END IF;
            IF v_clean_note IS NULL THEN
                RAISE EXCEPTION 'Rejection reason is required.';
            END IF;

        WHEN 'PROCESSING' THEN
            IF v_claim.status <> 'APPROVED' THEN
                RAISE EXCEPTION 'Claim must be APPROVED before processing.';
            END IF;

        WHEN 'DISPATCHED' THEN
            IF v_claim.claim_type <> 'REPLACEMENT' OR v_claim.status <> 'PROCESSING' THEN
                RAISE EXCEPTION 'DISPATCHED is only applicable for PROCESSING REPLACEMENT claims.';
            END IF;
            IF v_clean_ref IS NULL THEN
                RAISE EXCEPTION 'Courier tracking reference is required.';
            END IF;

        WHEN 'DELIVERED' THEN
            IF v_claim.claim_type <> 'REPLACEMENT' OR v_claim.status <> 'DISPATCHED' THEN
                RAISE EXCEPTION 'DELIVERED is only applicable for DISPATCHED REPLACEMENT claims.';
            END IF;

        WHEN 'REFUND_ISSUED' THEN
            IF v_claim.claim_type <> 'REFUND' OR v_claim.status <> 'PROCESSING' THEN
                RAISE EXCEPTION 'REFUND_ISSUED is only applicable for PROCESSING REFUND claims.';
            END IF;
            IF v_clean_ref IS NULL THEN
                RAISE EXCEPTION 'Credit note or bank refund reference is required.';
            END IF;

        WHEN 'CLOSED' THEN
            IF v_claim.claim_type = 'REPLACEMENT' THEN
                IF v_claim.status <> 'DELIVERED' OR p_receipt_id IS NULL THEN
                    RAISE EXCEPTION 'Linking a Stock-In receipt (Movement ID) on a DELIVERED replacement claim is required.';
                END IF;

                IF NOT EXISTS (
                    SELECT 1
                    FROM public.stock_transactions t
                    JOIN public.inventory_batches b ON b.batch_id = t.batch_id
                    WHERE t.movement_id = p_receipt_id
                      AND t.transaction_type = 'IN'
                      AND t.reason = 'PURCHASE_RECEIPT'
                      AND b.product_id = v_claim.product_id
                      AND b.supplier_id = v_claim.supplier_id
                      AND t.quantity >= v_claim.affected_quantity
                ) THEN
                    RAISE EXCEPTION 'Stock-In Movement #% must be a Purchase Receipt matching this claim''s product, supplier, and at least the affected quantity (%).', p_receipt_id, v_claim.affected_quantity;
                END IF;

                IF EXISTS (
                    SELECT 1 FROM public.supplier_claims c
                    WHERE c.receipt_id = p_receipt_id
                      AND c.id <> p_id
                ) THEN
                    RAISE EXCEPTION 'Stock-In Movement #% is already linked to another claim.', p_receipt_id;
                END IF;

                IF EXISTS (
                    SELECT 1 FROM public.reorders r
                    WHERE r.receipt_id = p_receipt_id
                ) THEN
                    RAISE EXCEPTION 'Stock-In Movement #% is already linked to a reorder.', p_receipt_id;
                END IF;
            ELSIF v_claim.claim_type = 'REFUND' THEN
                IF v_claim.status <> 'REFUND_ISSUED' THEN
                    RAISE EXCEPTION 'Refund must be issued before closing.';
                END IF;
                IF COALESCE(v_clean_ref, v_claim.resolution_reference) IS NULL THEN
                    RAISE EXCEPTION 'A credit note or bank refund reference is required to close this refund claim.';
                END IF;
            END IF;

        ELSE
            RAISE EXCEPTION 'Unsupported status %.', v_target_status;
    END CASE;

    v_final_ref := CASE
        WHEN v_target_status = 'CLOSED' AND v_claim.claim_type = 'REPLACEMENT' THEN
            COALESCE(v_clean_ref, v_claim.resolution_reference, 'MOV-' || p_receipt_id::TEXT)
        ELSE
            COALESCE(v_clean_ref, v_claim.resolution_reference)
    END;

    v_history_note := COALESCE(
        v_clean_note,
        CASE
            WHEN v_target_status = 'DISPATCHED' THEN 'Dispatched (Ref: ' || v_clean_ref || ')'
            WHEN v_target_status = 'REFUND_ISSUED' THEN 'Refund issued (Ref: ' || v_clean_ref || ')'
            WHEN v_target_status = 'CLOSED' AND v_claim.claim_type = 'REPLACEMENT' THEN 'Closed with Stock-In Movement #' || p_receipt_id::TEXT
            WHEN v_target_status = 'CLOSED' AND v_claim.claim_type = 'REFUND' THEN 'Refund verified and closed (Ref: ' || v_final_ref || ')'
            ELSE 'Status updated to ' || v_target_status
        END
    );

    UPDATE public.supplier_claims
    SET status               = v_target_status,
        resolution_reference = v_final_ref,
        resolution_notes     = COALESCE(v_clean_note, resolution_notes),
        receipt_id           = CASE WHEN v_target_status = 'CLOSED' AND v_claim.claim_type = 'REPLACEMENT' THEN p_receipt_id ELSE receipt_id END,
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
        v_target_status,
        v_history_note,
        v_user_id,
        v_role
    );
EXCEPTION
    WHEN unique_violation THEN
        RAISE EXCEPTION 'That Stock-In movement is already linked to another claim.';
END;
$$;

-- 7. Tighten execute privileges on all claims RPCs
REVOKE ALL ON FUNCTION public.supplier_claim_options() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.supplier_claim_options() TO authenticated;

REVOKE ALL ON FUNCTION public.supplier_claim_requester(bigint) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.supplier_claim_requester(bigint) TO authenticated;

REVOKE ALL ON FUNCTION public.supplier_claim_save(bigint, bigint, bigint, bigint, numeric, text, text, text, text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.supplier_claim_save(bigint, bigint, bigint, bigint, numeric, text, text, text, text, text) TO authenticated;

REVOKE ALL ON FUNCTION public.supplier_claim_transition(bigint, text, text, text, bigint) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.supplier_claim_transition(bigint, text, text, text, bigint) TO authenticated;
