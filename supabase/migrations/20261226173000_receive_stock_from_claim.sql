CREATE OR REPLACE FUNCTION public.claim_receive_stock(
    p_claim_id bigint,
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
    claim public.supplier_claims;
    receipt public.stock_transactions;
    batch public.inventory_batches;
    claim_reference text;
BEGIN
    SELECT * INTO actor FROM public.reorder_actor();
    IF NOT FOUND OR actor.role NOT IN ('ADMIN', 'STAFF') THEN
        RAISE EXCEPTION 'Only active Staff or Admin can receive claim replacements.';
    END IF;

    SELECT * INTO claim FROM public.supplier_claims WHERE id = p_claim_id FOR UPDATE;
    IF NOT FOUND OR claim.claim_type <> 'REPLACEMENT' THEN
        RAISE EXCEPTION 'Replacement claim is unavailable.';
    END IF;

    claim_reference := coalesce(nullif(btrim(claim.claim_code), ''), 'CLM-#' || claim.id);

    -- Return the original batch if the client retries after losing the save response.
    IF claim.status = 'CLOSED' THEN
        SELECT * INTO receipt
        FROM public.stock_transactions
        WHERE movement_id = claim.receipt_id
          AND quantity = p_quantity
          AND reference_code = claim_reference
          AND notes IS NOT DISTINCT FROM nullif(btrim(coalesce(p_notes, '')), '');

        SELECT * INTO batch
        FROM public.inventory_batches
        WHERE batch_id = receipt.batch_id
          AND batch_code = btrim(p_batch_code)
          AND storage_id = p_storage_id
          AND expiry_date = p_expiry_date;

        IF FOUND THEN RETURN batch; END IF;
        RAISE EXCEPTION 'This claim has already been closed.';
    END IF;

    IF claim.status <> 'DELIVERED' OR claim.receipt_id IS NOT NULL THEN
        RAISE EXCEPTION 'Only an unreceived, delivered replacement claim can be received.';
    END IF;
    IF p_quantity IS NULL OR p_quantity < claim.affected_quantity THEN
        RAISE EXCEPTION 'Enter at least the affected quantity (%) to receive this replacement.', claim.affected_quantity;
    END IF;
    IF length(btrim(coalesce(p_notes, ''))) > 255 THEN
        RAISE EXCEPTION 'Notes must be 255 characters or fewer.';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.stock_transactions t
        JOIN public.inventory_batches b ON b.batch_id = t.batch_id
        WHERE t.reference_code = claim_reference
          AND t.transaction_type = 'IN'
          AND t.reason = 'PURCHASE_RECEIPT'
          AND b.product_id = claim.product_id
          AND b.supplier_id = claim.supplier_id
    ) THEN
        RAISE EXCEPTION 'A Stock In receipt already uses this claim reference. Check the existing receipt before recording more stock.';
    END IF;

    receipt := public.stock_receive_batch(
        claim.product_id, claim.supplier_id, p_storage_id, p_batch_code,
        p_quantity, p_expiry_date, claim_reference, p_notes
    );
    PERFORM public.supplier_claim_transition(claim.id, 'CLOSED', NULL, NULL, receipt.movement_id);

    SELECT * INTO STRICT batch FROM public.inventory_batches WHERE batch_id = receipt.batch_id;
    RETURN batch;
END;
$$;

REVOKE ALL ON FUNCTION public.claim_receive_stock(bigint, bigint, text, numeric, date, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.claim_receive_stock(bigint, bigint, text, numeric, date, text) TO authenticated;
