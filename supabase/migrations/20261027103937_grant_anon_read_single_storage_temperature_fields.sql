grant select (storage_id, storage_name, min_temperature, max_temperature) on public.storage_areas to anon;
grant select (log_id, storage_id, temperature, recorded_at, min_limit_at_reading, max_limit_at_reading) on public.temperature_logs to anon;
grant select (alert_id, alert_type, temperature_log_id, title, message, status, created_at) on public.system_alerts to anon;
