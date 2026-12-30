--liquibase formatted sql

-- ZFIN-10672: lethality moves from the mutation to each phenotype.
--
-- Homozygous Lethal and its detail questions were asked once per mutation, in
-- their own Lethality section. Curators asked for them inside the phenotype,
-- recorded separately for each one, because a line can die at a different
-- stage depending on the phenotype (e.g. zygotic vs maternal-zygotic).
--
-- Same column shapes as the mutation columns they replace (0050-ZFIN-10162,
-- 0010-ZFIN-10617), including the unknown flag and its CHECK pairing.
--
-- Existing answers are copied into every phenotype of their mutation, which is
-- what the mutation-level answer meant. A mutation with lethality answers but
-- no phenotype yet gets one phenotype to hold them, so no submitter's answer is
-- dropped; its description is left empty for the submitter to fill in (the
-- form marks it Missing).
--
-- Mutation-level "Lethality" section approvals go too: the section no longer
-- exists, so nothing could show or change them.

--changeset cmpich:ZFIN-10672-zirc-lethality-per-phenotype
ALTER TABLE zirc.phenotype
    ADD COLUMN p_homozygous_lethal            BOOLEAN,
    ADD COLUMN p_homozygous_lethal_unknown    BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN p_lethality_stage_typical      VARCHAR(255),
    ADD COLUMN p_lethality_specific_timepoint VARCHAR(255),
    ADD COLUMN p_lethality_window_start       VARCHAR(255),
    ADD COLUMN p_lethality_window_end         VARCHAR(255),
    ADD COLUMN p_lethality_additional_info    TEXT,
    ADD CONSTRAINT p_homozygous_lethal_unknown_excl
        CHECK (NOT p_homozygous_lethal_unknown OR p_homozygous_lethal IS NULL);

-- A mutation "has lethality answers" when any of the seven columns is set.
INSERT INTO zirc.phenotype (p_mutation_id, p_sort_order)
SELECT m.m_id, 1
  FROM zirc.mutation m
 WHERE (m.m_homozygous_lethal IS NOT NULL
        OR m.m_homozygous_lethal_unknown
        OR m.m_lethality_stage_typical IS NOT NULL
        OR m.m_lethality_specific_timepoint IS NOT NULL
        OR m.m_lethality_window_start IS NOT NULL
        OR m.m_lethality_window_end IS NOT NULL
        OR m.m_lethality_additional_info IS NOT NULL)
   AND NOT EXISTS (SELECT 1 FROM zirc.phenotype p WHERE p.p_mutation_id = m.m_id);

UPDATE zirc.phenotype p
   SET p_homozygous_lethal            = m.m_homozygous_lethal,
       p_homozygous_lethal_unknown    = m.m_homozygous_lethal_unknown,
       p_lethality_stage_typical      = m.m_lethality_stage_typical,
       p_lethality_specific_timepoint = m.m_lethality_specific_timepoint,
       p_lethality_window_start       = m.m_lethality_window_start,
       p_lethality_window_end         = m.m_lethality_window_end,
       p_lethality_additional_info    = m.m_lethality_additional_info
  FROM zirc.mutation m
 WHERE p.p_mutation_id = m.m_id;

DELETE FROM zirc.line_submission_section_approval
 WHERE lssa_rec_id LIKE 'ZIRC-MUT-%'
   AND lower(lssa_section_name) = 'lethality';

ALTER TABLE zirc.mutation
    DROP CONSTRAINT IF EXISTS m_homozygous_lethal_unknown_excl,
    DROP COLUMN m_homozygous_lethal,
    DROP COLUMN m_homozygous_lethal_unknown,
    DROP COLUMN m_lethality_stage_typical,
    DROP COLUMN m_lethality_specific_timepoint,
    DROP COLUMN m_lethality_window_start,
    DROP COLUMN m_lethality_window_end,
    DROP COLUMN m_lethality_additional_info;
