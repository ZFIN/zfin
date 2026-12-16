--liquibase formatted sql
--changeset rtaylor:ZFIN-10629-ensembl-load

-- ZFIN-10629: one weekly Ensembl load (Load-Ensembl_w) replaces Load-Ensembl-Mapping and
-- Load-Ensembl-Transcripts-z12ab-z12tu-z13ab.
--
-- The "Ensembl" load owns the Ensembl(<assembly>) gene links that carry one of its managed publications
-- (load_publication.lp_load_managed). ZDB-PUB-261020-6, the publication of the old mapping load (an existing production
-- publication), is inserted here so the 41k links it attributed stay owned and removable. The publication new links and
-- transcripts are attributed to (ZDB-PUB-261208-14, created by the curators; managed, lp_precedence = 1) is attached by
-- 0101-ZFIN-10629-weekly-load-publication.sql. The load refuses to start without both.

insert into load (ld_name, ld_description)
select 'Ensembl',
       'Ensembl gene (ENSDARG) links and transcripts (ENSDARTs) for the current assemblies (Load-Ensembl_w job): ZFIN gene, to its NCBI Gene ID, to NCBI gene2ensembl, to ENSDARG (genes with no NCBI Gene ID: through their GRCz11 ENSDARG and the frozen z11 to z12 mapping), kept only when 1:1 and when Ensembl''s xref and UniProt do not disagree. Manually added links are never removed and win over a conflicting load link.'
 where not exists (select 1 from load where ld_name = 'Ensembl');

insert into load_publication (lp_ld_id, lp_pub_zdb_id, lp_precedence, lp_matching_logic, lp_load_managed)
select ld_id, 'ZDB-PUB-261020-6', 2, 'Gene links of the old Ensembl mapping load: owned by the weekly load, removable', true
  from load
 where ld_name = 'Ensembl'
   and not exists (select 1 from load_publication where lp_ld_id = ld_id and lp_pub_zdb_id = 'ZDB-PUB-261020-6');

-- What the last committed run decided for each ENSDARG and ZFIN gene, for the per-gene page
-- (/action/marker/ensembl-match/{zdbId}). A committed run brings the rows of the assemblies it loaded up to date: rows that are gone are deleted, new ones
-- inserted, identical rows left alone (so elgr_run_date is when a row last changed, not when the last run was).
create table if not exists ensembl_load_gene_result (
    elgr_pk_id                       bigserial primary key,
    elgr_assembly                    text      not null,
    elgr_ensdarg                     text      not null,
    elgr_zdb_id                      text,
    elgr_outcome                     text      not null,
    elgr_detail                      text,
    elgr_source                      text,
    elgr_sorting                     text,
    elgr_ncbi_gene_ids               text,
    elgr_xref_state                  text,
    elgr_xref_zfin_ids               text,
    elgr_uniprot_state               text,
    elgr_uniprot_accessions          text,
    elgr_uniprot_zfin_ids            text,
    elgr_uniprot_agrees_ncbi_not_xref boolean not null default false,
    elgr_gene_biotype                text,
    elgr_zfin_type                   text,
    elgr_build55_only                boolean   not null default false,
    elgr_run_date                    timestamp not null default now()
);
create index if not exists elgr_zdb_id_idx on ensembl_load_gene_result (elgr_zdb_id);
create index if not exists elgr_ensdarg_idx on ensembl_load_gene_result (elgr_ensdarg);
create index if not exists elgr_assembly_idx on ensembl_load_gene_result (elgr_assembly);

-- The "Ensembl Transcripts" load of ZFIN-10613/10567 (job Load-Ensembl-Transcripts-z12ab-z12tu-z13ab, now gone) is
-- replaced by this load. Remove its load_files (the three cDNA URLs and upload://manual), except any that a
-- load_file_log row references (a 10613 job run before this deploys); then the load itself, once it has no load_file
-- or load_publication left. If something is still referenced the load stays, and says it was replaced.
delete from load_file
 where lf_ld_id in (select ld_id from load where ld_name = 'Ensembl Transcripts')
   and not exists (select 1 from load_file_log where lfl_lf_id = lf_id);

delete from load
 where ld_name = 'Ensembl Transcripts'
   and not exists (select 1 from load_file where lf_ld_id = ld_id)
   and not exists (select 1 from load_publication where lp_ld_id = ld_id);

update load
   set ld_description = 'Replaced by the Load-Ensembl_w job (ZFIN-10629), which loads Ensembl genes and transcripts; kept only because load_file_log rows still refer to its files.'
 where ld_name = 'Ensembl Transcripts';

--rollback drop table if exists ensembl_load_gene_result;
--rollback delete from load_publication where lp_pub_zdb_id = 'ZDB-PUB-261020-6' and lp_ld_id in (select ld_id from load where ld_name = 'Ensembl');
--rollback delete from load where ld_name = 'Ensembl' and not exists (select 1 from load_file where lf_ld_id = ld_id);
--rollback insert into load (ld_name, ld_description) select 'Ensembl Transcripts', 'Ensembl transcripts (ENSDARTs) for the current assemblies, from the cDNA FASTA Ensembl publishes for each one (Load-Ensembl-Transcripts job). Each becomes a ZDB-TSCRIPT linked to its gene.' where not exists (select 1 from load where ld_name = 'Ensembl Transcripts');
--rollback update load set ld_description = 'Ensembl transcripts (ENSDARTs) for the current assemblies, from the cDNA FASTA Ensembl publishes for each one (Load-Ensembl-Transcripts job). Each becomes a ZDB-TSCRIPT linked to its gene.' where ld_name = 'Ensembl Transcripts';
--rollback insert into load_file (lf_ld_id, lf_source) select ld_id, src from load, (values ('https://ftp.ebi.ac.uk/pub/ensemblorganisms/GCA/049/306/965/1/ensembl/2025_12/geneset/cdna.fa.bgz'), ('https://ftp.ebi.ac.uk/pub/ensemblorganisms/GCA/052/040/795/1/ensembl/2025_12/geneset/cdna.fa.bgz'), ('https://ftp.ebi.ac.uk/pub/ensemblorganisms/GCA/052/040/795/2/ensembl/2026_09/geneset/cdna.fa.bgz'), ('upload://manual')) as f(src) where ld_name = 'Ensembl Transcripts' and not exists (select 1 from load_file where lf_ld_id = ld_id and lf_source = src);
