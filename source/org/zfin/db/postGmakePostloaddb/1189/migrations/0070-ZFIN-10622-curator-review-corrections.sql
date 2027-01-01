--liquibase formatted sql

-- ZFIN-10622: corrections to the complex feature variants added in 1188
-- (0020-ZFIN-10622-complex-feature-variants.sql), after curator review, and the variants of a219.
--
-- 1. No protein consequences after an earlier stop. Variants are read in translation order
--    (5' to 3' on the transcript, which is descending GRCz12tu position for a gene on the - strand).
--    Once a variant ends the protein or shifts the reading frame, later variants get DNA details only.
--    bns497: variant 1 (c.683_689del) stops the protein at codon 229, so variant 2 (c.706T>C,
--    p.Phe236) is not translated: its missense_variant and amino acid substitution are removed.
-- 2. Inferred data is attributed to ZDB-PUB-160331-1 (Mutation Details Curation of Older Features),
--    not to the paper. Inferred: GRCz12tu positions, RefSeq accessions and c./p. positions, exon
--    numbers not given in the paper, and transcript and protein consequences the paper does not
--    state. A row that combines both keeps the paper and also gets ZDB-PUB-160331-1.
-- 3. gl12: the variant details disagree with the authors (stop codon at amino acid 56). They stay,
--    with a curator note asking for review.
-- 4. a219: seven variants from a global alignment of the authors' wild-type and mutant sequences.


-- ─── 1. bns497: no protein consequence for variant 2 ────────────────────
--changeset cmpich:ZFIN-10622-review-bns497-after-stop
--preconditions onFail:HALT onError:HALT
--precondition-sql-check expectedResult:1 SELECT count(*) FROM feature_transcript_mutation_detail JOIN variant ON var_zdb_id = ftmd_variant_zdb_id WHERE var_feature_zdb_id = 'ZDB-ALT-230227-6' AND var_variant_number = 2
--precondition-sql-check expectedResult:1 SELECT count(*) FROM feature_protein_mutation_detail JOIN variant ON var_zdb_id = fpmd_variant_zdb_id WHERE var_feature_zdb_id = 'ZDB-ALT-230227-6' AND var_variant_number = 2
-- Deleting from zdb_active_data cascades to the detail rows and their attributions.
DELETE FROM zdb_active_data
 WHERE zactvd_zdb_id IN (
       SELECT ftmd_zdb_id
         FROM feature_transcript_mutation_detail
         JOIN variant ON var_zdb_id = ftmd_variant_zdb_id
        WHERE var_feature_zdb_id = 'ZDB-ALT-230227-6' AND var_variant_number = 2
        UNION ALL
       SELECT fpmd_zdb_id
         FROM feature_protein_mutation_detail
         JOIN variant ON var_zdb_id = fpmd_variant_zdb_id
        WHERE var_feature_zdb_id = 'ZDB-ALT-230227-6' AND var_variant_number = 2);


-- ─── 2. attribution of inferred data ─────────────────────────────────────
-- Per feature, what each paper states (kept attributed to the paper):
--   bns497, bns426 (ZDB-PUB-220901-7): the base changes (Fig. S11); bns497 "-7 bp (out-of-frame)
--     ... premature termination codon after R228 ... 97 amino acids", fourth exon; bns426 "-9 bp
--     (in-frame) ... loss of D265 G266 and W267" (its "sixth exon" counts coding exons: exon 7 is
--     inferred).
--   gl12 (ZDB-PUB-170407-2), tsu7cd (ZDB-PUB-171007-1): the base changes, as entered in the variant
--     notes on GRCz11; tsu7cd's stop_gained, curated before (its exon number is inferred).
-- Everything else is inferred.
--
--   action  replace: attributed to ZDB-PUB-160331-1 instead of the paper
--           both:    attributed to the paper and ZDB-PUB-160331-1
--changeset cmpich:ZFIN-10622-review-inferred-attribution
--preconditions onFail:HALT onError:HALT
--precondition-sql-check expectedResult:1 SELECT count(*) FROM publication WHERE zdb_id = 'ZDB-PUB-160331-1'
--precondition-sql-check expectedResult:9 SELECT count(*) FROM variant WHERE var_feature_zdb_id IN ('ZDB-ALT-230227-6', 'ZDB-ALT-230227-4', 'ZDB-ALT-170531-3', 'ZDB-ALT-180327-2')
CREATE TEMPORARY TABLE tmp_review_attribution AS
WITH paper (feature_zdb_id, pub_zdb_id) AS (
    VALUES ('ZDB-ALT-230227-6', 'ZDB-PUB-220901-7'),   -- bns497
           ('ZDB-ALT-230227-4', 'ZDB-PUB-220901-7'),   -- bns426
           ('ZDB-ALT-170531-3', 'ZDB-PUB-170407-2'),   -- gl12
           ('ZDB-ALT-180327-2', 'ZDB-PUB-171007-1')    -- tsu7cd
), detail AS (
    -- GRCz12tu locations of the variants: lifted or mapped, never stated
    SELECT sfcl_zdb_id AS data_zdb_id, var_feature_zdb_id, 'replace' AS action
      FROM sequence_feature_chromosome_location
      JOIN variant ON var_zdb_id = sfcl_variant_zdb_id
    UNION ALL
    -- RefSeq accession, c. positions, exon numbers
    SELECT fdmd_zdb_id, var_feature_zdb_id, 'replace'
      FROM feature_dna_mutation_detail
      JOIN variant ON var_zdb_id = fdmd_variant_zdb_id
    UNION ALL
    SELECT ftmd_zdb_id, var_feature_zdb_id,
           CASE
               -- bns497 frameshift and stop: out-of-frame, premature stop, fourth exon (all stated)
               WHEN var_feature_zdb_id = 'ZDB-ALT-230227-6' THEN 'keep'
               -- bns426 inframe_deletion: stated, but exon 7 is inferred
               WHEN var_feature_zdb_id = 'ZDB-ALT-230227-4' THEN 'both'
               -- tsu7cd stop_gained curated before; exon 3 is inferred
               WHEN ftmd_zdb_id = 'ZDB-FTMD-180709-1' THEN 'both'
               ELSE 'replace'
           END
      FROM feature_transcript_mutation_detail
      JOIN variant ON var_zdb_id = ftmd_variant_zdb_id
    UNION ALL
    SELECT fpmd_zdb_id, var_feature_zdb_id,
           CASE
               -- bns497 truncation after R228, 97 aa lost; bns426 loss of D265-W267: stated, but the
               -- RefSeq protein and bns497's Arg>Pro are inferred
               WHEN var_feature_zdb_id IN ('ZDB-ALT-230227-6', 'ZDB-ALT-230227-4') THEN 'both'
               ELSE 'replace'
           END
      FROM feature_protein_mutation_detail
      JOIN variant ON var_zdb_id = fpmd_variant_zdb_id
)
SELECT d.data_zdb_id, d.action, p.pub_zdb_id
  FROM detail d
  JOIN paper p ON p.feature_zdb_id = d.var_feature_zdb_id
 WHERE d.action <> 'keep';

INSERT INTO record_attribution (recattrib_data_zdb_id, recattrib_source_zdb_id)
SELECT data_zdb_id, 'ZDB-PUB-160331-1'
  FROM tmp_review_attribution
ON CONFLICT DO NOTHING;

DELETE FROM record_attribution r
 USING tmp_review_attribution t
 WHERE r.recattrib_data_zdb_id = t.data_zdb_id
   AND r.recattrib_source_zdb_id = t.pub_zdb_id
   AND t.action = 'replace';

DROP TABLE tmp_review_attribution;


-- ─── 3. gl12: flag for curator review ───────────────────────────────────
--changeset cmpich:ZFIN-10622-review-gl12-flag
--preconditions onFail:HALT onError:HALT
--precondition-sql-check expectedResult:3 SELECT count(*) FROM variant WHERE var_feature_zdb_id = 'ZDB-ALT-170531-3'
INSERT INTO data_note (dnote_zdb_id, dnote_data_zdb_id, dnote_curator_zdb_id, dnote_date, dnote_text)
VALUES (get_id_and_insert_active_data('DNOTE'), 'ZDB-ALT-170531-3', 'ZDB-PERS-060413-1', now(),
        'Needs curator review (ZFIN-10622). The three variants and their mutation details were derived '
        || 'from the variant note (three point mutations on GRCz11 chr6) and the sequence in ZDB-PUB-170407-2: '
        || 'two missense changes (p.His26Pro, p.Glu19Asp) and one silent change, no stop codon. The authors '
        || 'state that the mutant protein has a stop codon at amino acid 56 (see also their c.80-87delinsACG '
        || 'in the note above). Confirm which is right before relying on the variant details.');


-- ─── 4. a219: seven variants from the authors' sequences ────────────────
-- a219 (ZDB-ALT-200224-2, Complex, shisa9b), chr3. Source: the wild-type and mutant sequences on the
-- authors' site (genepile.com, shisa9b, Harvard allele a219; Thyme et al. 2019, ZDB-PUB-190402-7).
-- The authors describe the allele as "3bp deletion, 17bp insertion, 7 bp deletion" (feature note); a
-- global alignment of the two sequences gives seven variants. The wild-type sequence matches GRCz12tu
-- chr3 (NC_133178.1) 45266252-45266972 on the - strand, the strand of shisa9b; all changes are in
-- exon 1 of NM_001135975.2 / NP_001129447.2 (433 aa), CDS from 45266884. Bases are on the GRCz12tu
-- + strand; deletions are placed at their 3'-most position on the transcript; insertions are located
-- by their two flanking bases. Variants are numbered by GRCz12tu position, as for the other features,
-- so the transcript reads them from 7 to 1.
--   V1  Small Deletion  45266593-45266599  GACACCT > -            c.286_292del (AGGTGTC)
--   V2  Insertion       45266705-45266706  - > TTT                c.179_180insAAA
--   V3  Point Mutation  45266708           G > C                  c.177C>G
--   V4  Point Mutation  45266710           C > G                  c.175G>C
--   V5  Insertion       45266712-45266713  - > TCTTAATTCTATAT     c.172_173insATATAGAATTAAGA
--   V6  Small Deletion  45266796-45266798  GTT > -                c.87_89del (AAC)
--   V7  Small Deletion  45266820-45266822  GTT > -                c.63_65del (AAC)
-- All of it is inferred from the sequences, so it is attributed to ZDB-PUB-160331-1.
--changeset cmpich:ZFIN-10622-a219-variants
--preconditions onFail:HALT onError:HALT
--precondition-sql-check expectedResult:1 SELECT count(*) FROM feature WHERE feature_zdb_id = 'ZDB-ALT-200224-2' AND feature_abbrev = 'a219'
--precondition-sql-check expectedResult:0 SELECT count(*) FROM variant WHERE var_feature_zdb_id = 'ZDB-ALT-200224-2'
--precondition-sql-check expectedResult:0 SELECT count(*) FROM sequence_feature_chromosome_location WHERE sfcl_feature_zdb_id = 'ZDB-ALT-200224-2'
WITH new_variant AS (
    INSERT INTO variant (var_zdb_id, var_feature_zdb_id, var_variant_number, var_variant_type)
    VALUES (get_id_and_insert_active_data('VAR'), 'ZDB-ALT-200224-2', 1, 'DELETION'),
           (get_id_and_insert_active_data('VAR'), 'ZDB-ALT-200224-2', 2, 'INSERTION'),
           (get_id_and_insert_active_data('VAR'), 'ZDB-ALT-200224-2', 3, 'POINT_MUTATION'),
           (get_id_and_insert_active_data('VAR'), 'ZDB-ALT-200224-2', 4, 'POINT_MUTATION'),
           (get_id_and_insert_active_data('VAR'), 'ZDB-ALT-200224-2', 5, 'INSERTION'),
           (get_id_and_insert_active_data('VAR'), 'ZDB-ALT-200224-2', 6, 'DELETION'),
           (get_id_and_insert_active_data('VAR'), 'ZDB-ALT-200224-2', 7, 'DELETION')
    RETURNING var_zdb_id, var_feature_zdb_id, var_variant_number
), new_genomic_detail AS (
    INSERT INTO feature_genomic_mutation_detail (
        fgmd_zdb_id, fgmd_variant_zdb_id,
        fgmd_sequence_of_reference, fgmd_sequence_of_variation, fgmd_variation_strand)
    SELECT get_id_and_insert_active_data('FGMD'), v.var_zdb_id,
           seq.reference, seq.variation, '+'
      FROM new_variant v
      JOIN (VALUES (1, 'GACACCT', NULL),
                   (2, NULL,      'TTT'),
                   (3, 'G',       'C'),
                   (4, 'C',       'G'),
                   (5, NULL,      'TCTTAATTCTATAT'),
                   (6, 'GTT',     NULL),
                   (7, 'GTT',     NULL)) AS seq (variant_number, reference, variation)
        ON seq.variant_number = v.var_variant_number
    RETURNING fgmd_zdb_id
), new_location AS (
    INSERT INTO sequence_feature_chromosome_location (
        sfcl_zdb_id, sfcl_feature_zdb_id, sfcl_variant_zdb_id,
        sfcl_start_position, sfcl_end_position, sfcl_assembly, sfcl_chromosome,
        sfcl_chromosome_reference_accession_number, sfcl_evidence_code)
    SELECT get_id_and_insert_active_data('SFCL'), v.var_feature_zdb_id, v.var_zdb_id,
           pos.start_position, pos.end_position, 'GRCz12tu', '3',
           'NC_133178.1', 'ZDB-TERM-170419-250'
      FROM new_variant v
      JOIN (VALUES (1, 45266593, 45266599),
                   (2, 45266705, 45266706),
                   (3, 45266708, 45266708),
                   (4, 45266710, 45266710),
                   (5, 45266712, 45266713),
                   (6, 45266796, 45266798),
                   (7, 45266820, 45266822)) AS pos (variant_number, start_position, end_position)
        ON pos.variant_number = v.var_variant_number
    RETURNING sfcl_zdb_id
)
INSERT INTO record_attribution (recattrib_data_zdb_id, recattrib_source_zdb_id)
SELECT sfcl_zdb_id, 'ZDB-PUB-160331-1' FROM new_location
UNION ALL
SELECT fgmd_zdb_id, 'ZDB-PUB-160331-1' FROM new_genomic_detail;
--rollback DELETE FROM zdb_active_data WHERE zactvd_zdb_id IN (SELECT s.sfcl_zdb_id FROM sequence_feature_chromosome_location s JOIN variant v ON v.var_zdb_id = s.sfcl_variant_zdb_id WHERE v.var_feature_zdb_id = 'ZDB-ALT-200224-2');
--rollback DELETE FROM zdb_active_data WHERE zactvd_zdb_id IN (SELECT g.fgmd_zdb_id FROM feature_genomic_mutation_detail g JOIN variant v ON v.var_zdb_id = g.fgmd_variant_zdb_id WHERE v.var_feature_zdb_id = 'ZDB-ALT-200224-2');
--rollback DELETE FROM zdb_active_data WHERE zactvd_zdb_id IN (SELECT var_zdb_id FROM variant WHERE var_feature_zdb_id = 'ZDB-ALT-200224-2');


-- ─── a219: DNA, transcript and protein details ──────────────────────────
-- In translation order (V7 first): V7 and V6 each remove one threonine in frame (p.Thr22del,
-- p.Thr30del); V5 inserts 14 bases at codon 58, shifting the frame: Cys58Tyr, then a new stop, so
-- the mutant protein is 75 aa (358 aa lost). V4, V3, V2 (in the shifted frame) and V1 (after the
-- stop) get DNA details only.
--   V7  c.63_65del (AAC)              inframe_deletion                 amino_acid_deletion 22, 1 aa removed
--   V6  c.87_89del (AAC)              inframe_deletion                 amino_acid_deletion 30, 1 aa removed
--   V5  c.172_173insATATAGAATTAAGA    frameshift_variant, stop_gained  polypeptide_truncation at 58, Cys>Tyr, 358 aa lost
--   V4  c.175G>C, V3 c.177C>G, V2 c.179_180insAAA, V1 c.286_292del (AGGTGTC): DNA only
--changeset cmpich:ZFIN-10622-a219-mutation-details
--preconditions onFail:HALT onError:HALT
--precondition-sql-check expectedResult:7 SELECT count(*) FROM variant WHERE var_feature_zdb_id = 'ZDB-ALT-200224-2'
--precondition-sql-check expectedResult:0 SELECT count(*) FROM feature_dna_mutation_detail JOIN variant ON var_zdb_id = fdmd_variant_zdb_id WHERE var_feature_zdb_id = 'ZDB-ALT-200224-2'
WITH vocab AS (
    SELECT t.term_ont_id, t.term_zdb_id
      FROM mutation_detail_controlled_vocabulary
      JOIN term t ON t.term_zdb_id = mdcv_term_zdb_id
), new_dna AS (
    INSERT INTO feature_dna_mutation_detail (
        fdmd_zdb_id, fdmd_variant_zdb_id, fdmd_dna_mutation_term_zdb_id,
        fdmd_dna_sequence_of_reference_accession_number, fdmd_fdbcont_zdb_id,
        fdmd_dna_position_start, fdmd_dna_position_end,
        fdmd_number_removed_dna_base_pairs, fdmd_deleted_sequence,
        fdmd_number_additional_dna_base_pairs, fdmd_inserted_sequence,
        fdmd_exon_number, fdmd_gene_localization_term_zdb_id)
    SELECT get_id_and_insert_active_data('FDMD'), v.var_zdb_id,
           (SELECT term_zdb_id FROM vocab WHERE term_ont_id = d.dna_term),
           'NM_001135975.2', 'ZDB-FDBCONT-040412-38',      -- RefSeq RNA
           d.position_start, d.position_end, d.removed, d.deleted_sequence, d.added, d.inserted_sequence, 1,
           (SELECT term_zdb_id FROM vocab WHERE term_ont_id = 'SO:0000147')   -- exon
      FROM (VALUES (1, NULL,         286, 292, 7,    'AGGTGTC', NULL, NULL),
                   (2, NULL,         179, 180, NULL, NULL,      3,    'AAA'),
                   (3, 'SO:1000020', 177, 177, NULL, NULL,      NULL, NULL),              -- C_to_G_transversion
                   (4, 'SO:1000026', 175, 175, NULL, NULL,      NULL, NULL),              -- G_to_C_transversion
                   (5, NULL,         172, 173, NULL, NULL,      14,   'ATATAGAATTAAGA'),
                   (6, NULL,          87,  89, 3,    'AAC',     NULL, NULL),
                   (7, NULL,          63,  65, 3,    'AAC',     NULL, NULL))
           AS d (variant_number, dna_term, position_start, position_end, removed, deleted_sequence, added, inserted_sequence)
      JOIN variant v ON v.var_feature_zdb_id = 'ZDB-ALT-200224-2' AND v.var_variant_number = d.variant_number
    RETURNING fdmd_zdb_id
), new_transcript AS (
    INSERT INTO feature_transcript_mutation_detail (
        ftmd_zdb_id, ftmd_variant_zdb_id, ftmd_transcript_consequence_term_zdb_id, ftmd_exon_number)
    SELECT get_id_and_insert_active_data('FTMD'), v.var_zdb_id,
           (SELECT term_zdb_id FROM vocab WHERE term_ont_id = t.consequence), 1
      FROM (VALUES (5, 'SO:0001589'),    -- frameshift_variant
                   (5, 'SO:0001587'),    -- stop_gained
                   (6, 'SO:0001822'),    -- inframe_deletion
                   (7, 'SO:0001822'))    -- inframe_deletion
           AS t (variant_number, consequence)
      JOIN variant v ON v.var_feature_zdb_id = 'ZDB-ALT-200224-2' AND v.var_variant_number = t.variant_number
    RETURNING ftmd_zdb_id
), new_protein AS (
    INSERT INTO feature_protein_mutation_detail (
        fpmd_zdb_id, fpmd_variant_zdb_id, fpmd_protein_consequence_term_zdb_id,
        fpmd_sequence_of_reference_accession_number, fpmd_fdbcont_zdb_id,
        fpmd_protein_position_start, fpmd_protein_position_end,
        fpmd_wt_protein_term_zdb_id, fpmd_mutant_or_stop_protein_term_zdb_id,
        fpmd_number_amino_acids_removed)
    SELECT get_id_and_insert_active_data('FPMD'), v.var_zdb_id,
           (SELECT term_zdb_id FROM vocab WHERE term_ont_id = p.consequence),
           'NP_001129447.2', 'ZDB-FDBCONT-040412-39',      -- RefSeq Polypeptide
           p.position_start, p.position_end,
           (SELECT term_zdb_id FROM vocab WHERE term_ont_id = p.wt_aa),
           (SELECT term_zdb_id FROM vocab WHERE term_ont_id = p.mutant_aa),
           p.removed
      FROM (VALUES (5, 'SO:0001617', 58, 58, 'SO:0001447', 'SO:0001446', 358),   -- polypeptide_truncation, cysteine > tyrosine
                   (6, 'SO:0001604', 30, 30, NULL,         NULL,         1),     -- amino_acid_deletion (Thr30)
                   (7, 'SO:0001604', 22, 22, NULL,         NULL,         1))     -- amino_acid_deletion (Thr22)
           AS p (variant_number, consequence, position_start, position_end, wt_aa, mutant_aa, removed)
      JOIN variant v ON v.var_feature_zdb_id = 'ZDB-ALT-200224-2' AND v.var_variant_number = p.variant_number
    RETURNING fpmd_zdb_id
)
INSERT INTO record_attribution (recattrib_data_zdb_id, recattrib_source_zdb_id)
SELECT fdmd_zdb_id, 'ZDB-PUB-160331-1' FROM new_dna
UNION ALL
SELECT ftmd_zdb_id, 'ZDB-PUB-160331-1' FROM new_transcript
UNION ALL
SELECT fpmd_zdb_id, 'ZDB-PUB-160331-1' FROM new_protein;
--rollback DELETE FROM zdb_active_data WHERE zactvd_zdb_id IN (SELECT fdmd_zdb_id FROM feature_dna_mutation_detail JOIN variant ON var_zdb_id = fdmd_variant_zdb_id WHERE var_feature_zdb_id = 'ZDB-ALT-200224-2');
--rollback DELETE FROM zdb_active_data WHERE zactvd_zdb_id IN (SELECT ftmd_zdb_id FROM feature_transcript_mutation_detail JOIN variant ON var_zdb_id = ftmd_variant_zdb_id WHERE var_feature_zdb_id = 'ZDB-ALT-200224-2');
--rollback DELETE FROM zdb_active_data WHERE zactvd_zdb_id IN (SELECT fpmd_zdb_id FROM feature_protein_mutation_detail JOIN variant ON var_zdb_id = fpmd_variant_zdb_id WHERE var_feature_zdb_id = 'ZDB-ALT-200224-2');
