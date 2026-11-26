GRANT SELECT, INSERT ON TABLE public.reports TO authenticated;
GRANT USAGE, SELECT ON SEQUENCE public.reports_report_id_seq TO authenticated;

CREATE POLICY "Active users read reports" ON public.reports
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

CREATE POLICY "Active users insert own reports" ON public.reports
  FOR INSERT
  TO authenticated
  WITH CHECK (
    generated_by = (SELECT auth.uid())
    AND EXISTS (
      SELECT 1
      FROM public.users u
      WHERE u.user_id = (SELECT auth.uid())
        AND u.status = 'ACTIVE'
        AND u.role IN ('ADMIN', 'STAFF')
    )
  );
