-- Fix Pack 1: Restore missing csiss_inventory_product_action RPC (archive / restore / delete)
-- and add storage.objects DELETE policy for products/ so image rollback & replacement cleanup works.

CREATE OR REPLACE FUNCTION public.csiss_inventory_product_action(
    p_product_id bigint,
    p_action text
)
RETURNS void
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path TO ''
AS $$
DECLARE
    v_user_id uuid;
    v_role text;
    v_action text := lower(btrim(coalesce(p_action, '')));
    v_product_id bigint;
    v_remaining numeric;
    v_has_history boolean;
BEGIN
    v_user_id := auth.uid();
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Authentication required.' USING ERRCODE = '42501';
    END IF;

    v_role := public.csiss_inventory_role();
    IF v_role IS DISTINCT FROM 'ADMIN' THEN
        RAISE EXCEPTION 'Only active administrators can archive, restore, or delete products.'
            USING ERRCODE = '42501';
    END IF;

    IF v_action NOT IN ('archive', 'restore', 'delete') THEN
        RAISE EXCEPTION 'Unsupported product action: %', coalesce(p_action, '');
    END IF;

    SELECT p.product_id
    INTO v_product_id
    FROM public.products p
    WHERE p.product_id = p_product_id
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Product not found.';
    END IF;

    IF v_action = 'archive' THEN
        SELECT coalesce(sum(b.quantity_remaining), 0)
        INTO v_remaining
        FROM public.inventory_batches b
        WHERE b.product_id = p_product_id;

        IF v_remaining > 0 THEN
            RAISE EXCEPTION 'Clear remaining stock before archiving this product.';
        END IF;

        UPDATE public.products
        SET is_active = false
        WHERE product_id = p_product_id;

    ELSIF v_action = 'restore' THEN
        UPDATE public.products
        SET is_active = true
        WHERE product_id = p_product_id;

    ELSIF v_action = 'delete' THEN
        SELECT (
            EXISTS (SELECT 1 FROM public.inventory_batches b WHERE b.product_id = p_product_id)
            OR EXISTS (SELECT 1 FROM public.reorders r WHERE r.product_id = p_product_id)
            OR EXISTS (SELECT 1 FROM public.supplier_claims c WHERE c.product_id = p_product_id)
            OR EXISTS (SELECT 1 FROM public.system_alerts a WHERE a.product_id = p_product_id)
        )
        INTO v_has_history;

        IF v_has_history THEN
            RAISE EXCEPTION 'This product has linked batches, reorders, claims, or alerts and cannot be deleted. Archive it instead.';
        END IF;

        DELETE FROM public.products
        WHERE product_id = p_product_id;
    END IF;
END;
$$;

REVOKE ALL ON FUNCTION public.csiss_inventory_product_action(bigint, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.csiss_inventory_product_action(bigint, text) TO authenticated;

-- Allow active Admin and Staff to delete product images under products/ (rollback & photo replacement cleanup).
DROP POLICY IF EXISTS "CSISS active staff delete product images" ON storage.objects;
CREATE POLICY "CSISS active staff delete product images"
    ON storage.objects
    FOR DELETE
    TO authenticated
    USING (
        bucket_id = 'product-images'
        AND (storage.foldername(name))[1] = 'products'
        AND EXISTS (
            SELECT 1
            FROM public.users u
            WHERE u.user_id = (SELECT auth.uid())
              AND u.status = 'ACTIVE'
              AND u.role = ANY (ARRAY['ADMIN'::text, 'STAFF'::text])
        )
    );
