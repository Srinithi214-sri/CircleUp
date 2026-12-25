-- Safely upgrades legacy events_db schema created by ddl-auto=update without losing any rows.
-- All legacy timestamp without time zone columns were written by the UTC container JVM,
-- so AT TIME ZONE 'UTC' preserves the exact recorded instant.

DO $$
DECLARE
    col RECORD;
    fk RECORD;
    has_cascade_fk BOOLEAN := FALSE;
BEGIN
    FOR col IN
        SELECT table_name, column_name
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND ((table_name = 'events' AND column_name IN ('start_date_time', 'end_date_time', 'created_at', 'updated_at'))
            OR (table_name = 'event_rsvps' AND column_name IN ('created_at', 'updated_at')))
          AND data_type = 'timestamp without time zone'
    LOOP
        EXECUTE format(
            'ALTER TABLE public.%I ALTER COLUMN %I TYPE TIMESTAMPTZ USING %I AT TIME ZONE ''UTC''',
            col.table_name, col.column_name, col.column_name
        );
    END LOOP;

    -- Replace non-cascading FK on event_rsvps(event_id) with ON DELETE CASCADE.
    FOR fk IN
        SELECT c.conname, c.confdeltype
        FROM pg_constraint c
        JOIN pg_class t ON c.conrelid = t.oid
        JOIN pg_namespace n ON n.oid = t.relnamespace
        WHERE n.nspname = 'public'
          AND t.relname = 'event_rsvps'
          AND c.contype = 'f'
          AND c.confrelid = 'public.events'::regclass
    LOOP
        IF fk.confdeltype = 'c' THEN
            has_cascade_fk := TRUE;
        ELSE
            EXECUTE format('ALTER TABLE public.event_rsvps DROP CONSTRAINT %I', fk.conname);
        END IF;
    END LOOP;

    IF NOT has_cascade_fk THEN
        ALTER TABLE public.event_rsvps
            ADD CONSTRAINT fk_event_rsvps_event
            FOREIGN KEY (event_id) REFERENCES public.events(event_id) ON DELETE CASCADE;
    END IF;
END $$;

ALTER TABLE public.events DROP COLUMN IF EXISTS event_time;
ALTER TABLE public.events ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

CREATE INDEX IF NOT EXISTS idx_events_group_start ON public.events (group_id, start_date_time);
CREATE INDEX IF NOT EXISTS idx_events_created_by ON public.events (created_by_user_id);
CREATE INDEX IF NOT EXISTS idx_event_rsvps_event_status ON public.event_rsvps (event_id, status);
