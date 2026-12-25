-- Batch 2 DB hygiene: remove duplicate index, add missing FK covering indexes on products,
-- remove dead anon policies, and consolidate overlapping permissive RLS policies without
-- changing effective role permissions.

-- 1. Drop exact duplicate index on public.supplier_claim_history
--    (keeps idx_supplier_claim_history_claim on (claim_id, changed_at DESC))
DROP INDEX IF EXISTS public.idx_supplier_claim_history_claim_changed;

-- 2. Add covering FK indexes on public.products
CREATE INDEX IF NOT EXISTS idx_products_category_id
  ON public.products (category_id);

CREATE INDEX IF NOT EXISTS idx_products_unit_id
  ON public.products (unit_id);

-- 3. Drop exact duplicate SELECT policy on public.users
--    (keeps "CSISS users read own profile")
DROP POLICY IF EXISTS "Read own profile" ON public.users;

-- 4. Clean up dead anon policies and redundant SELECT policies on inventory_batches & stock_transactions
--    ("Authenticated full access ..." FOR ALL already grants SELECT to ACTIVE ADMIN/STAFF,
--     and restrictive exclude_supplier_accounts + users_role_check ensure identical scope.)
DROP POLICY IF EXISTS "CSISS temporary development access" ON public.inventory_batches;
DROP POLICY IF EXISTS "Active users read batches" ON public.inventory_batches;

DROP POLICY IF EXISTS "CSISS temporary development access" ON public.stock_transactions;
DROP POLICY IF EXISTS "Active users read transactions" ON public.stock_transactions;

-- 5. Split "Active users manage suppliers" (FOR ALL) into write-only ADMIN policies
--    so SELECT is handled solely by "Active users read suppliers"
DROP POLICY IF EXISTS "Active users manage suppliers" ON public.suppliers;

CREATE POLICY "Active admins insert suppliers"
  ON public.suppliers
  FOR INSERT
  TO authenticated
  WITH CHECK (
    EXISTS (
      SELECT 1
      FROM public.users u
      WHERE u.user_id = (SELECT auth.uid())
        AND u.status = 'ACTIVE'
        AND u.role = 'ADMIN'
    )
  );

CREATE POLICY "Active admins update suppliers"
  ON public.suppliers
  FOR UPDATE
  TO authenticated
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

CREATE POLICY "Active admins delete suppliers"
  ON public.suppliers
  FOR DELETE
  TO authenticated
  USING (
    EXISTS (
      SELECT 1
      FROM public.users u
      WHERE u.user_id = (SELECT auth.uid())
        AND u.status = 'ACTIVE'
        AND u.role = 'ADMIN'
    )
  );

-- 6. Consolidate overlapping INSERT and UPDATE policies on public.products
DROP POLICY IF EXISTS "Active admins can insert products" ON public.products;
DROP POLICY IF EXISTS "CSISS staff insert products" ON public.products;

CREATE POLICY "CSISS active users insert products"
  ON public.products
  FOR INSERT
  TO authenticated
  WITH CHECK (
    (SELECT public.csiss_inventory_role()) = 'ADMIN'
    OR (
      (SELECT public.csiss_inventory_role()) = 'STAFF'
      AND is_active IS TRUE
      AND min_stock_level = 0::numeric
    )
  );

DROP POLICY IF EXISTS "CSISS active admins update products" ON public.products;
DROP POLICY IF EXISTS "CSISS staff edit active products" ON public.products;

CREATE POLICY "CSISS active users update products"
  ON public.products
  FOR UPDATE
  TO authenticated
  USING (
    (SELECT public.csiss_inventory_role()) = 'ADMIN'
    OR (
      (SELECT public.csiss_inventory_role()) = 'STAFF'
      AND is_active IS TRUE
    )
  )
  WITH CHECK (
    (SELECT public.csiss_inventory_role()) = 'ADMIN'
    OR (
      (SELECT public.csiss_inventory_role()) = 'STAFF'
      AND is_active IS TRUE
    )
  );

-- 7. Consolidate overlapping SELECT policies on supplier_claims & supplier_claim_history
DROP POLICY IF EXISTS "Staff and Admin can read all claims" ON public.supplier_claims;
DROP POLICY IF EXISTS "Suppliers can read their own claims" ON public.supplier_claims;

CREATE POLICY "Active users read permitted supplier claims"
  ON public.supplier_claims
  FOR SELECT
  TO authenticated
  USING (
    EXISTS (
      SELECT 1
      FROM public.users u
      WHERE u.user_id = (SELECT auth.uid())
        AND u.status = 'ACTIVE'
        AND (
          u.role = ANY (ARRAY['ADMIN'::text, 'STAFF'::text])
          OR (u.role = 'SUPPLIER'::text AND u.supplier_id = supplier_claims.supplier_id)
        )
    )
  );

DROP POLICY IF EXISTS "Staff and Admin can read all claim history" ON public.supplier_claim_history;
DROP POLICY IF EXISTS "Suppliers can read their own claim history" ON public.supplier_claim_history;

CREATE POLICY "Active users read permitted supplier claim history"
  ON public.supplier_claim_history
  FOR SELECT
  TO authenticated
  USING (
    EXISTS (
      SELECT 1
      FROM public.users u
      WHERE u.user_id = (SELECT auth.uid())
        AND u.status = 'ACTIVE'
        AND (
          u.role = ANY (ARRAY['ADMIN'::text, 'STAFF'::text])
          OR (
            u.role = 'SUPPLIER'::text
            AND EXISTS (
              SELECT 1
              FROM public.supplier_claims c
              WHERE c.id = supplier_claim_history.claim_id
                AND c.supplier_id = u.supplier_id
            )
          )
        )
    )
  );
