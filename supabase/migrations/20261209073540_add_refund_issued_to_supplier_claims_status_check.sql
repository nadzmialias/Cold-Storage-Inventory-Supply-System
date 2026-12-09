ALTER TABLE public.supplier_claims
    DROP CONSTRAINT IF EXISTS supplier_claims_status_check;

ALTER TABLE public.supplier_claims
    ADD CONSTRAINT supplier_claims_status_check
    CHECK ((status)::text = ANY ((ARRAY[
        'PENDING'::character varying,
        'APPROVED'::character varying,
        'REJECTED'::character varying,
        'PROCESSING'::character varying,
        'DISPATCHED'::character varying,
        'DELIVERED'::character varying,
        'REFUND_ISSUED'::character varying,
        'CLOSED'::character varying,
        'CANCELLED'::character varying
    ])::text[]));
