-- 1. Add missing covering FK indexes on reorders and reorder_history
CREATE INDEX IF NOT EXISTS idx_reorders_supplier_id
    ON public.reorders (supplier_id);

CREATE INDEX IF NOT EXISTS idx_reorders_created_by
    ON public.reorders (created_by);

CREATE INDEX IF NOT EXISTS idx_reorder_history_reorder_id
    ON public.reorder_history (reorder_id, id DESC);

-- 2. Make reorder_actor resilient across users.supplier_id and suppliers.user_id
CREATE OR REPLACE FUNCTION public.reorder_actor()
RETURNS TABLE(user_id uuid, role text, supplier_id bigint)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path TO ''
AS $$
    SELECT
        u.user_id,
        u.role,
        COALESCE(
            u.supplier_id,
            (SELECT s.supplier_id FROM public.suppliers s WHERE s.user_id = u.user_id LIMIT 1)
        ) AS supplier_id
    FROM public.users u
    WHERE u.user_id = auth.uid()
      AND u.status = 'ACTIVE';
$$;

-- 3. Harden reorder_options: include supplier active flag and eligible unlinked Stock-In receipts
CREATE OR REPLACE FUNCTION public.reorder_options()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $$
DECLARE
    actor record;
BEGIN
    SELECT * INTO actor FROM public.reorder_actor();
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Reorder access has not been assigned';
    END IF;

    RETURN jsonb_build_object(
        'role', actor.role,
        'userId', actor.user_id,
        'products', COALESCE((
            SELECT jsonb_agg(
                jsonb_build_object(
                    'id', p.product_id,
                    'name', p.product_name,
                    'unit', COALESCE(p.unit, ''),
                    'active', COALESCE(p.is_active, true),
                    'previousSupplierIds', CASE
                        WHEN actor.role IN ('ADMIN', 'STAFF') THEN COALESCE((
                            SELECT jsonb_agg(DISTINCT b.supplier_id)
                            FROM public.inventory_batches b
                            WHERE b.product_id = p.product_id
                              AND b.supplier_id IS NOT NULL
                        ), '[]'::jsonb)
                        ELSE '[]'::jsonb
                    END
                ) ORDER BY p.product_name
            )
            FROM public.products p
            WHERE actor.role <> 'SUPPLIER'
               OR (
                   actor.supplier_id IS NOT NULL
                   AND EXISTS (
                       SELECT 1 FROM public.reorders r
                       WHERE r.product_id = p.product_id
                         AND r.supplier_id = actor.supplier_id
                         AND r.released_to_supplier
                   )
               )
        ), '[]'::jsonb),
        'suppliers', COALESCE((
            SELECT jsonb_agg(
                jsonb_build_object(
                    'id', s.supplier_id,
                    'name', s.supplier_name,
                    'active', COALESCE(s.is_active, true)
                ) ORDER BY s.supplier_name
            )
            FROM public.suppliers s
            WHERE actor.role <> 'SUPPLIER'
               OR (actor.supplier_id IS NOT NULL AND s.supplier_id = actor.supplier_id)
        ), '[]'::jsonb),
        'receipts', CASE
            WHEN actor.role IN ('ADMIN', 'STAFF') THEN COALESCE((
                SELECT jsonb_agg(
                    jsonb_build_object(
                        'movementId', t.movement_id,
                        'batchId', t.batch_id,
                        'batchCode', b.batch_code,
                        'productId', b.product_id,
                        'supplierId', b.supplier_id,
                        'quantity', t.quantity,
                        'referenceCode', t.reference_code,
                        'recordedAt', t.recorded_at
                    ) ORDER BY t.recorded_at DESC
                )
                FROM public.stock_transactions t
                JOIN public.inventory_batches b ON b.batch_id = t.batch_id
                WHERE t.transaction_type = 'IN'
                  AND t.reason = 'PURCHASE_RECEIPT'
                  AND b.supplier_id IS NOT NULL
                  AND NOT EXISTS (
                      SELECT 1 FROM public.reorders r
                      WHERE r.receipt_id = t.movement_id
                  )
                  AND NOT EXISTS (
                      SELECT 1 FROM public.supplier_claims sc
                      WHERE sc.receipt_id = t.movement_id
                  )
            ), '[]'::jsonb)
            ELSE '[]'::jsonb
        END
    );
END;
$$;

-- 4. Harden reorder_save_v2: validate active supplier, sanitize/bound reference/notes/reason
CREATE OR REPLACE FUNCTION public.reorder_save_v2(
    p_id bigint,
    p_product bigint,
    p_supplier bigint,
    p_quantity numeric,
    p_date date,
    p_reference text,
    p_notes text,
    p_priority text,
    p_reason text
)
RETURNS bigint
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $$
DECLARE
    v_id          bigint;
    v_status      text;
    v_role        text;
    v_previous    public.reorders;
    v_reason      text := coalesce(btrim(p_reason), '');
    v_reference   text := coalesce(btrim(p_reference), '');
    v_notes       text := coalesce(btrim(p_notes), '');
    v_note        text;
    v_supp_active boolean;
BEGIN
    SELECT role INTO v_role FROM public.reorder_actor();
    IF v_role IS NULL OR v_role NOT IN ('ADMIN', 'STAFF') THEN
        RAISE EXCEPTION 'Only Admin or Staff can save reorders';
    END IF;

    IF p_priority IS NULL OR p_priority NOT IN ('NORMAL', 'URGENT') THEN
        RAISE EXCEPTION 'Choose a valid priority';
    END IF;

    IF p_quantity IS NULL OR p_quantity <= 0 OR p_quantity >= 'Infinity'::numeric THEN
        RAISE EXCEPTION 'Enter a valid quantity';
    END IF;

    IF length(v_reference) > 100 THEN
        RAISE EXCEPTION 'Reference must be 100 characters or fewer';
    END IF;

    IF length(v_notes) > 1000 THEN
        RAISE EXCEPTION 'Notes must be 1000 characters or fewer';
    END IF;

    IF length(v_reason) > 500 THEN
        RAISE EXCEPTION 'Additional order reason must be 500 characters or fewer';
    END IF;

    -- Serialize submissions for the same product until the transaction ends.
    PERFORM 1 FROM public.products p
    WHERE p.product_id = p_product AND p.is_active
    FOR NO KEY UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Choose an active product';
    END IF;

    IF p_id IS NOT NULL THEN
        SELECT * INTO v_previous FROM public.reorders WHERE id = p_id FOR UPDATE;
        IF NOT FOUND OR NOT (
            (v_role = 'ADMIN' AND v_previous.status IN ('PENDING_APPROVAL', 'PENDING'))
            OR (v_role = 'STAFF' AND v_previous.status = 'PENDING_APPROVAL'
                AND v_previous.created_by = auth.uid())
        ) THEN
            RAISE EXCEPTION 'This reorder can no longer be edited by your account';
        END IF;
    END IF;

    SELECT s.is_active INTO v_supp_active
    FROM public.suppliers s
    WHERE s.supplier_id = p_supplier;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Choose a valid supplier';
    END IF;
    IF (p_id IS NULL OR v_previous.supplier_id IS DISTINCT FROM p_supplier)
        AND NOT COALESCE(v_supp_active, false) THEN
        RAISE EXCEPTION 'Choose an active supplier';
    END IF;

    IF p_id IS NULL OR v_previous.product_id IS DISTINCT FROM p_product
        OR v_previous.supplier_id IS DISTINCT FROM p_supplier THEN
        IF EXISTS (
            SELECT 1 FROM public.reorders r
            WHERE r.product_id = p_product AND r.id IS DISTINCT FROM p_id
              AND r.status NOT IN ('RECEIVED', 'REJECTED', 'ADMIN_REJECTED', 'CANCELLED')
        ) THEN
            IF v_reason = '' THEN
                RAISE EXCEPTION 'An active reorder already exists for this product. Refresh and review it before adding another.';
            END IF;
        ELSE
            v_reason := '';
        END IF;
    ELSE
        v_reason := v_previous.additional_reason;
    END IF;

    IF p_id IS NULL THEN
        v_status := CASE WHEN v_role = 'ADMIN' THEN 'PENDING' ELSE 'PENDING_APPROVAL' END;
        INSERT INTO public.reorders (
            product_id, supplier_id, quantity, expected_delivery, reference, notes,
            status, released_to_supplier, created_by_role, priority, additional_reason
        ) VALUES (
            p_product, p_supplier, p_quantity, p_date, v_reference,
            v_notes, v_status, v_role = 'ADMIN', v_role, p_priority, v_reason
        ) RETURNING id INTO v_id;
        v_note := CASE
            WHEN v_role = 'ADMIN' THEN 'Submitted by Admin and sent to Supplier'
            ELSE 'Submitted by Staff for Admin approval'
        END;
    ELSE
        UPDATE public.reorders SET
            product_id = p_product,
            supplier_id = p_supplier,
            quantity = p_quantity,
            expected_delivery = p_date,
            reference = v_reference,
            notes = v_notes,
            priority = p_priority,
            additional_reason = v_reason
        WHERE id = p_id
        RETURNING id, status INTO v_id, v_status;

        v_note := CASE
            WHEN v_previous.priority IS DISTINCT FROM p_priority
                THEN 'Priority changed to ' || lower(p_priority)
            ELSE 'Request edited'
        END;
    END IF;

    INSERT INTO public.reorder_history (reorder_id, status, note)
    VALUES (v_id, v_status, v_note);

    RETURN v_id;
END;
$$;

-- 5. Harden reorder_transition: require rejection reasons, prevent cross-linking claim receipts,
--    allow any active Staff/Admin to link a matching unused Stock-In Purchase Receipt.
CREATE OR REPLACE FUNCTION public.reorder_transition(
    p_id bigint,
    p_status text,
    p_note text,
    p_receipt bigint
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $$
DECLARE
    actor        record;
    request      public.reorders;
    v_clean_note text := coalesce(btrim(p_note), '');
    v_target     text := upper(coalesce(btrim(p_status), ''));
BEGIN
    SELECT * INTO actor FROM public.reorder_actor();
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Reorder access has not been assigned';
    END IF;

    SELECT * INTO request FROM public.reorders WHERE id = p_id FOR UPDATE;
    IF NOT FOUND OR (
        actor.role = 'SUPPLIER' AND (
            actor.supplier_id IS DISTINCT FROM request.supplier_id
            OR NOT request.released_to_supplier
            OR request.status IN ('PENDING_APPROVAL', 'ADMIN_REJECTED')
        )
    ) THEN
        RAISE EXCEPTION 'Request unavailable';
    END IF;

    IF actor.role = 'SUPPLIER' THEN
        IF NOT COALESCE(
            (request.status = 'PENDING' AND v_target IN ('ACCEPTED', 'REJECTED'))
            OR (request.status = 'ACCEPTED' AND v_target = 'PREPARING')
            OR (request.status = 'PREPARING' AND v_target = 'DISPATCHED')
            OR (request.status = 'DISPATCHED' AND v_target = 'DELIVERED'),
            false
        ) THEN
            RAISE EXCEPTION 'Invalid supplier action';
        END IF;
        IF v_target = 'REJECTED' AND v_clean_note = '' THEN
            RAISE EXCEPTION 'Enter a rejection reason';
        END IF;
        IF v_clean_note = '' THEN
            v_clean_note := CASE v_target
                WHEN 'ACCEPTED' THEN 'Accepted by Supplier'
                WHEN 'PREPARING' THEN 'Supplier started preparation'
                WHEN 'DISPATCHED' THEN 'Dispatched by Supplier'
                WHEN 'DELIVERED' THEN 'Marked delivered by Supplier'
                ELSE ''
            END;
        END IF;
    ELSIF actor.role = 'ADMIN' AND request.status = 'PENDING_APPROVAL'
        AND v_target IN ('APPROVED', 'ADMIN_REJECTED') THEN
        IF v_target = 'ADMIN_REJECTED' AND v_clean_note = '' THEN
            RAISE EXCEPTION 'Enter a rejection reason';
        END IF;
        IF v_target = 'APPROVED' THEN
            v_target := 'PENDING';
            v_clean_note := coalesce(nullif(v_clean_note, ''), 'Approved by Admin and sent to Supplier');
        END IF;
    ELSIF v_target = 'CANCELLED' AND (
        (actor.role = 'ADMIN' AND request.status IN ('PENDING_APPROVAL', 'PENDING'))
        OR (actor.role = 'STAFF' AND request.status = 'PENDING_APPROVAL' AND request.created_by = auth.uid())
    ) THEN
        IF v_clean_note = '' THEN
            RAISE EXCEPTION 'Enter a cancellation reason';
        END IF;
    ELSIF actor.role IN ('ADMIN', 'STAFF') AND v_target = 'RECEIVED' AND request.status = 'DELIVERED' THEN
        IF p_receipt IS NULL OR p_receipt <= 0 THEN
            RAISE EXCEPTION 'Select or enter a valid Stock In movement ID';
        END IF;
        IF NOT EXISTS (
            SELECT 1
            FROM public.stock_transactions t
            JOIN public.inventory_batches b ON b.batch_id = t.batch_id
            WHERE t.movement_id = p_receipt
              AND t.transaction_type = 'IN'
              AND t.reason = 'PURCHASE_RECEIPT'
              AND b.product_id = request.product_id
              AND b.supplier_id = request.supplier_id
              AND t.quantity = request.quantity
        ) THEN
            RAISE EXCEPTION 'Stock In Movement #% must be a Purchase Receipt matching this product, supplier, and exact quantity (%)', p_receipt, request.quantity;
        END IF;
        IF EXISTS (
            SELECT 1 FROM public.supplier_claims sc
            WHERE sc.receipt_id = p_receipt
        ) THEN
            RAISE EXCEPTION 'Stock In Movement #% is already linked to a supplier claim', p_receipt;
        END IF;
        IF v_clean_note = '' THEN
            v_clean_note := 'Confirmed received (Stock In Movement #' || p_receipt::text || ')';
        END IF;
    ELSE
        RAISE EXCEPTION 'Invalid reorder action';
    END IF;

    UPDATE public.reorders
    SET status = v_target,
        released_to_supplier = released_to_supplier OR v_target = 'PENDING',
        receipt_id = CASE WHEN v_target = 'RECEIVED' THEN p_receipt ELSE receipt_id END
    WHERE id = p_id;

    INSERT INTO public.reorder_history (reorder_id, status, note)
    VALUES (p_id, v_target, v_clean_note);
EXCEPTION
    WHEN unique_violation THEN
        RAISE EXCEPTION 'That Stock In movement is already linked to another reorder';
END;
$$;

-- 6. Lock down legacy unused reorder_save / reorder_add_supplier and restrict execute privileges
REVOKE ALL ON FUNCTION public.reorder_save(bigint, bigint, bigint, numeric, date, text, text) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.reorder_add_supplier(text) FROM PUBLIC, anon, authenticated;

REVOKE ALL ON FUNCTION public.reorder_options() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.reorder_options() TO authenticated;

REVOKE ALL ON FUNCTION public.reorder_requester(bigint) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.reorder_requester(bigint) TO authenticated;

REVOKE ALL ON FUNCTION public.reorder_save_v2(bigint, bigint, bigint, numeric, date, text, text, text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.reorder_save_v2(bigint, bigint, bigint, numeric, date, text, text, text, text) TO authenticated;

REVOKE ALL ON FUNCTION public.reorder_transition(bigint, text, text, bigint) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.reorder_transition(bigint, text, text, bigint) TO authenticated;
