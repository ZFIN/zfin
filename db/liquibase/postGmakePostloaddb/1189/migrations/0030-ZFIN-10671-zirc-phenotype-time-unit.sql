--liquibase formatted sql

-- ZFIN-10671: keep the unit a submitter entered a phenotype's temporal window in.
-- The window itself stays in whole hours (p_hpf_start / p_hpf_end); p_time_unit
-- records whether it was entered in hpf, dpf or mpf, so the form shows it back
-- that way. NULL (rows saved before this column) means the form falls back to
-- the largest unit both values are whole numbers of.

--changeset cmpich:ZFIN-10671-zirc-phenotype-time-unit
ALTER TABLE zirc.phenotype
    ADD COLUMN IF NOT EXISTS p_time_unit TEXT;
ALTER TABLE zirc.phenotype
    DROP CONSTRAINT IF EXISTS p_time_unit_check,
    ADD CONSTRAINT p_time_unit_check CHECK (p_time_unit IN ('hpf', 'dpf', 'mpf'));
--rollback ALTER TABLE zirc.phenotype DROP COLUMN IF EXISTS p_time_unit;
