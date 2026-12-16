CREATE OR REPLACE FUNCTION public.set_reorder_reference()
RETURNS trigger
LANGUAGE plpgsql
SET search_path TO ''
AS $$
BEGIN
    NEW.reference := 'RO-' || NEW.id;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE TRIGGER set_reorder_reference
BEFORE INSERT OR UPDATE OF reference ON public.reorders
FOR EACH ROW
WHEN (btrim(coalesce(NEW.reference, '')) = '')
EXECUTE FUNCTION public.set_reorder_reference();
