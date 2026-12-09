-- 1. Backfill live supplier <-> user link (reconciles Reorder & Claims split-brain)
UPDATE public.users u
SET supplier_id = s.supplier_id
FROM public.suppliers s
WHERE s.user_id = u.user_id
  AND u.role = 'SUPPLIER'
  AND u.supplier_id IS DISTINCT FROM s.supplier_id;

UPDATE public.suppliers s
SET user_id = u.user_id
FROM public.users u
WHERE u.supplier_id = s.supplier_id
  AND u.role = 'SUPPLIER'
  AND s.user_id IS NULL;

-- 2. Fix supplier_claims & supplier_claim_history RLS (unblocks Suppliers & fixes initplan)
ALTER POLICY "Staff and Admin can read all claims"
ON public.supplier_claims
USING (
    EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.user_id = (SELECT auth.uid())
          AND u.status = 'ACTIVE'
          AND u.role = ANY (ARRAY['ADMIN'::text, 'STAFF'::text])
    )
);

ALTER POLICY "Suppliers can read their own claims"
ON public.supplier_claims
USING (
    EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.user_id = (SELECT auth.uid())
          AND u.status = 'ACTIVE'
          AND u.role = 'SUPPLIER'
          AND u.supplier_id = supplier_claims.supplier_id
    )
);

ALTER POLICY "Suppliers can read their own claim history"
ON public.supplier_claim_history
USING (
    EXISTS (
        SELECT 1
        FROM public.users u
        JOIN public.supplier_claims c ON c.supplier_id = u.supplier_id
        WHERE u.user_id = (SELECT auth.uid())
          AND u.status = 'ACTIVE'
          AND u.role = 'SUPPLIER'
          AND c.id = supplier_claim_history.claim_id
    )
);

-- 3. Restrict suppliers write policy to Active ADMIN only (Staff keeps SELECT via "Active users read suppliers")
ALTER POLICY "Active users manage suppliers"
ON public.suppliers
USING (
    EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.user_id = (SELECT auth.uid())
          AND u.status = 'ACTIVE'
          AND u.role = 'ADMIN'
    )
)
WITH CHECK (
    EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.user_id = (SELECT auth.uid())
          AND u.status = 'ACTIVE'
          AND u.role = 'ADMIN'
    )
);

ALTER POLICY "Active users read suppliers"
ON public.suppliers
USING (
    EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.user_id = (SELECT auth.uid())
          AND u.status = 'ACTIVE'
          AND u.role = ANY (ARRAY['ADMIN'::text, 'STAFF'::text])
    )
);

-- 4. Lock down leftover dev/open RLS on inventory_batches & stock_transactions
REVOKE ALL ON TABLE public.inventory_batches, public.stock_transactions FROM anon;

ALTER POLICY "CSISS temporary development access"
ON public.inventory_batches
USING (false)
WITH CHECK (false);

ALTER POLICY "Authenticated full access inventory_batches"
ON public.inventory_batches
USING (
    EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.user_id = (SELECT auth.uid())
          AND u.status = 'ACTIVE'
          AND u.role = ANY (ARRAY['ADMIN'::text, 'STAFF'::text])
    )
)
WITH CHECK (
    EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.user_id = (SELECT auth.uid())
          AND u.status = 'ACTIVE'
          AND u.role = ANY (ARRAY['ADMIN'::text, 'STAFF'::text])
    )
);

ALTER POLICY "CSISS temporary development access"
ON public.stock_transactions
USING (false)
WITH CHECK (false);

ALTER POLICY "Authenticated full access stock_transactions"
ON public.stock_transactions
USING (
    EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.user_id = (SELECT auth.uid())
          AND u.status = 'ACTIVE'
          AND u.role = ANY (ARRAY['ADMIN'::text, 'STAFF'::text])
    )
)
WITH CHECK (
    user_id = (SELECT auth.uid())
    AND EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.user_id = (SELECT auth.uid())
          AND u.status = 'ACTIVE'
          AND u.role = ANY (ARRAY['ADMIN'::text, 'STAFF'::text])
    )
);
