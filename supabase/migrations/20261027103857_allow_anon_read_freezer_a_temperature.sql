-- Anonymous, read-only CSISS temperature access for Freezer Room A (storage_id=1).
-- Preserve all existing authenticated policies and never grant UPDATE to anon.

GRANT SELECT (storage_id, storage_name, min_temperature, max_temperature)
ON TABLE public.storage_areas TO anon;

GRANT SELECT (log_id, storage_id, temperature, recorded_at, min_limit_at_reading, max_limit_at_reading)
ON TABLE public.temperature_logs TO anon;

GRANT SELECT (alert_id, temperature_log_id, alert_type, title, message, status, created_at)
ON TABLE public.system_alerts TO anon;

CREATE POLICY "Anonymous view Freezer Room A"
ON public.storage_areas
FOR SELECT
TO anon
USING (storage_id = 1);

CREATE POLICY "Anonymous view Freezer Room A temperatures"
ON public.temperature_logs
FOR SELECT
TO anon
USING (storage_id = 1);

CREATE POLICY "Anonymous view Freezer Room A temperature alerts"
ON public.system_alerts
FOR SELECT
TO anon
USING (
  alert_type = 'TEMP_OUT_OF_RANGE'
  AND EXISTS (
    SELECT 1
    FROM public.temperature_logs AS t
    WHERE t.log_id = temperature_log_id
      AND t.storage_id = 1
  )
);
