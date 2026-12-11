--liquibase formatted sql

-- ZFIN-10636: "Unknown" answer for Background Changeable, stored the way
-- ZFIN-10617 stores it for Homozygous Lethal: a flag column beside the
-- nullable boolean, so NULL keeps meaning unanswered, and a CHECK that an
-- "unknown" answer never carries a yes/no value as well.
--
-- Re-runnable over a database that already has the column in a nullable form.

--changeset cmpich:ZFIN-10636-zirc-background-changeable-unknown
ALTER TABLE zirc.line_submission
    ADD COLUMN IF NOT EXISTS ls_background_changeable_unknown BOOLEAN;
UPDATE zirc.line_submission SET ls_background_changeable_unknown = false
    WHERE ls_background_changeable_unknown IS NULL;
ALTER TABLE zirc.line_submission
    ALTER COLUMN ls_background_changeable_unknown SET DEFAULT false,
    ALTER COLUMN ls_background_changeable_unknown SET NOT NULL,
    DROP CONSTRAINT IF EXISTS ls_background_changeable_unknown_excl,
    ADD CONSTRAINT ls_background_changeable_unknown_excl
        CHECK (NOT ls_background_changeable_unknown OR ls_background_changeable IS NULL);
--rollback ALTER TABLE zirc.line_submission DROP COLUMN IF EXISTS ls_background_changeable_unknown;
