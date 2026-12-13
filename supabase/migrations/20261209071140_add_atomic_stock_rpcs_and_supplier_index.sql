CREATE INDEX IF NOT EXISTS idx_users_supplier_id ON public.users (supplier_id);

CREATE OR REPLACE FUNCTION public.stock_receive_batch(
    p_product_id bigint,
    p_supplier_id bigint,
    p_storage_id bigint,
    p_batch_code text,
    p_quantity numeric,
    p_expiry_date date,
    p_reference_code text DEFAULT NULL,
    p_notes text DEFAULT NULL
)
RETURNS public.stock_transactions
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path TO ''
AS $$
DECLARE
    v_user_id uuid;
    v_role text;
    v_batch_code text := btrim(coalesce(p_batch_code, ''));
    v_batch_id bigint;
    v_tx public.stock_transactions;
BEGIN
    v_user_id := auth.uid();
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Authentication required.';
    END IF;

    SELECT u.role INTO v_role
    FROM public.users u
    WHERE u.user_id = v_user_id AND u.status = 'ACTIVE';

    IF v_role IS NULL OR v_role NOT IN ('ADMIN', 'STAFF') THEN
        RAISE EXCEPTION 'Only active Staff or Admin can record Stock In.';
    END IF;

    IF p_quantity IS NULL OR p_quantity <= 0 OR p_quantity >= 'Infinity'::numeric THEN
        RAISE EXCEPTION 'Quantity must be greater than zero.';
    END IF;

    IF v_batch_code = '' OR length(v_batch_code) > 50 THEN
        RAISE EXCEPTION 'Enter a valid batch code (1–50 characters).';
    END IF;

    IF p_expiry_date IS NULL THEN
        RAISE EXCEPTION 'Expiry date is required.';
    END IF;

    PERFORM 1 FROM public.products p
    WHERE p.product_id = p_product_id AND p.is_active = true;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Selected product is not active.';
    END IF;

    PERFORM 1 FROM public.storage_areas s
    WHERE s.storage_id = p_storage_id AND s.is_active = true;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Selected storage zone is not active.';
    END IF;

    IF p_supplier_id IS NOT NULL THEN
        PERFORM 1 FROM public.suppliers sup
        WHERE sup.supplier_id = p_supplier_id AND sup.is_active = true;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Selected supplier is not active.';
        END IF;
    END IF;

    INSERT INTO public.inventory_batches (
        product_id,
        supplier_id,
        storage_id,
        batch_code,
        quantity_remaining,
        expiry_date
    )
    VALUES (
        p_product_id,
        p_supplier_id,
        p_storage_id,
        v_batch_code,
        p_quantity,
        p_expiry_date
    )
    RETURNING batch_id INTO v_batch_id;

    INSERT INTO public.stock_transactions (
        batch_id,
        user_id,
        transaction_type,
        reason,
        quantity,
        reference_code,
        notes
    )
    VALUES (
        v_batch_id,
        v_user_id,
        'IN',
        'PURCHASE_RECEIPT',
        p_quantity,
        nullif(btrim(coalesce(p_reference_code, '')), ''),
        nullif(btrim(coalesce(p_notes, '')), '')
    )
    RETURNING * INTO v_tx;

    RETURN v_tx;
END;
$$;

CREATE OR REPLACE FUNCTION public.stock_record_movement(
    p_batch_id bigint,
    p_mode text,
    p_reason text,
    p_quantity numeric,
    p_reference_code text DEFAULT NULL,
    p_notes text DEFAULT NULL
)
RETURNS public.stock_transactions
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path TO ''
AS $$
DECLARE
    v_user_id uuid;
    v_role text;
    v_mode text := upper(btrim(coalesce(p_mode, '')));
    v_reason_in text := upper(btrim(coalesce(p_reason, '')));
    v_reason text;
    v_batch public.inventory_batches;
    v_tx_type text;
    v_delta numeric;
    v_new_qty numeric;
    v_tx public.stock_transactions;
BEGIN
    v_user_id := auth.uid();
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Authentication required.';
    END IF;

    SELECT u.role INTO v_role
    FROM public.users u
    WHERE u.user_id = v_user_id AND u.status = 'ACTIVE';

    IF v_role IS NULL OR v_role NOT IN ('ADMIN', 'STAFF') THEN
        RAISE EXCEPTION 'Only active Staff or Admin can record stock movements.';
    END IF;

    SELECT * INTO v_batch
    FROM public.inventory_batches
    WHERE batch_id = p_batch_id
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Stock batch not found.';
    END IF;

    IF v_mode = 'OUT' THEN
        IF p_quantity IS NULL OR p_quantity <= 0 OR p_quantity >= 'Infinity'::numeric THEN
            RAISE EXCEPTION 'Quantity must be greater than zero.';
        END IF;
        IF p_quantity > v_batch.quantity_remaining THEN
            RAISE EXCEPTION 'Insufficient stock. Remaining: %', v_batch.quantity_remaining;
        END IF;
        v_tx_type := 'OUT';
        v_delta := p_quantity;
        v_new_qty := v_batch.quantity_remaining - p_quantity;
        v_reason := CASE WHEN v_reason_in IN ('SALE_DISPATCH', 'STOCK_OUT') THEN v_reason_in ELSE 'SALE_DISPATCH' END;

    ELSIF v_mode = 'DISPOSAL' THEN
        IF p_quantity IS NULL OR p_quantity <= 0 OR p_quantity >= 'Infinity'::numeric THEN
            RAISE EXCEPTION 'Disposal quantity must be greater than zero.';
        END IF;
        IF p_quantity > v_batch.quantity_remaining THEN
            RAISE EXCEPTION 'Insufficient stock. Remaining: %', v_batch.quantity_remaining;
        END IF;
        v_tx_type := 'OUT';
        v_delta := p_quantity;
        v_new_qty := v_batch.quantity_remaining - p_quantity;
        v_reason := CASE WHEN v_reason_in IN ('EXPIRED', 'SPOILED') THEN v_reason_in ELSE 'EXPIRED' END;

    ELSIF v_mode = 'ADJUSTMENT' THEN
        IF p_quantity IS NULL OR p_quantity < 0 OR p_quantity >= 'Infinity'::numeric THEN
            RAISE EXCEPTION 'Adjusted quantity must be zero or greater.';
        END IF;
        IF p_quantity = v_batch.quantity_remaining THEN
            RAISE EXCEPTION 'New quantity matches the current batch quantity.';
        END IF;
        IF p_quantity > v_batch.quantity_remaining THEN
            v_tx_type := 'IN';
            v_delta := p_quantity - v_batch.quantity_remaining;
        ELSE
            v_tx_type := 'OUT';
            v_delta := v_batch.quantity_remaining - p_quantity;
        END IF;
        v_new_qty := p_quantity;
        v_reason := CASE WHEN v_reason_in IN ('INVENTORY_AUDIT', 'ADJUSTMENT') THEN v_reason_in ELSE 'INVENTORY_AUDIT' END;

    ELSE
        RAISE EXCEPTION 'Unsupported stock movement mode: %', v_mode;
    END IF;

    UPDATE public.inventory_batches
    SET quantity_remaining = v_new_qty
    WHERE batch_id = p_batch_id;

    INSERT INTO public.stock_transactions (
        batch_id,
        user_id,
        transaction_type,
        reason,
        quantity,
        reference_code,
        notes
    )
    VALUES (
        p_batch_id,
        v_user_id,
        v_tx_type,
        v_reason,
        v_delta,
        nullif(btrim(coalesce(p_reference_code, '')), ''),
        nullif(btrim(coalesce(p_notes, '')), '')
    )
    RETURNING * INTO v_tx;

    RETURN v_tx;
END;
$$;

REVOKE ALL ON FUNCTION public.stock_receive_batch(bigint, bigint, bigint, text, numeric, date, text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.stock_receive_batch(bigint, bigint, bigint, text, numeric, date, text, text) TO authenticated;

REVOKE ALL ON FUNCTION public.stock_record_movement(bigint, text, text, numeric, text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.stock_record_movement(bigint, text, text, numeric, text, text) TO authenticated;
