CREATE OR REPLACE FUNCTION public.reorder_receive_stock(
    p_reorder_id bigint,
    p_storage_id bigint,
    p_batch_code text,
    p_quantity numeric,
    p_expiry_date date,
    p_notes text
)
RETURNS public.inventory_batches
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $$
DECLARE
    actor record;
    request public.reorders;
    receipt public.stock_transactions;
    batch public.inventory_batches;
    reorder_reference text;
BEGIN
    SELECT * INTO actor FROM public.reorder_actor();
    IF NOT FOUND OR actor.role NOT IN ('ADMIN', 'STAFF') THEN
        RAISE EXCEPTION 'Only active Staff or Admin can receive a reorder.';
    END IF;

    SELECT * INTO request FROM public.reorders WHERE id = p_reorder_id FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Reorder is unavailable.';
    END IF;

    reorder_reference := coalesce(nullif(btrim(request.reference), ''), 'RO-' || request.id);

    -- If the save response was lost, return the same batch on an identical retry.
    IF request.status = 'RECEIVED' THEN
        SELECT * INTO receipt
        FROM public.stock_transactions
        WHERE movement_id = request.receipt_id
          AND quantity = p_quantity
          AND reference_code = reorder_reference
          AND notes IS NOT DISTINCT FROM nullif(btrim(coalesce(p_notes, '')), '');

        SELECT * INTO batch
        FROM public.inventory_batches
        WHERE batch_id = receipt.batch_id
          AND batch_code = btrim(p_batch_code)
          AND storage_id = p_storage_id
          AND expiry_date = p_expiry_date;

        IF FOUND THEN RETURN batch; END IF;
        RAISE EXCEPTION 'This reorder has already been received.';
    END IF;

    IF request.status <> 'DELIVERED' OR request.receipt_id IS NOT NULL THEN
        RAISE EXCEPTION 'Only a delivered reorder can be received.';
    END IF;
    IF p_quantity IS DISTINCT FROM request.quantity THEN
        RAISE EXCEPTION 'Enter the full ordered quantity (%) to receive this reorder.', request.quantity;
    END IF;
    IF length(btrim(coalesce(p_notes, ''))) > 255 THEN
        RAISE EXCEPTION 'Notes must be 255 characters or fewer.';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.stock_transactions t
        JOIN public.inventory_batches b ON b.batch_id = t.batch_id
        WHERE t.reference_code = reorder_reference
          AND t.transaction_type = 'IN'
          AND t.reason = 'PURCHASE_RECEIPT'
          AND b.product_id = request.product_id
          AND b.supplier_id = request.supplier_id
    ) THEN
        RAISE EXCEPTION 'Stock In with this reorder reference already exists. Use Link Stock In receipt.';
    END IF;

    receipt := public.stock_receive_batch(
        request.product_id, request.supplier_id, p_storage_id, p_batch_code,
        p_quantity, p_expiry_date, reorder_reference, p_notes
    );
    PERFORM public.reorder_transition(request.id, 'RECEIVED', '', receipt.movement_id);

    SELECT * INTO STRICT batch FROM public.inventory_batches WHERE batch_id = receipt.batch_id;
    RETURN batch;
END;
$$;

REVOKE ALL ON FUNCTION public.reorder_receive_stock(bigint, bigint, text, numeric, date, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.reorder_receive_stock(bigint, bigint, text, numeric, date, text) TO authenticated;
