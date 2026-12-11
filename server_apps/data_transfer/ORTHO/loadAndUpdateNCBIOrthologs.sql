begin work ;

create temporary table tmp_orthos (taxonId integer, 
       	    	  	      ncbiGeneId text,
			      chromosome text,
			      position text,
			      symbol text,
			      name text,
			      xrefDbname text,
			      xrefAccNum text,
			      xref text,
			      lastUpdated text);

--have to tab delimit the file because pipes are used throughout 
--the chromosome and position fields

\copy tmp_orthos from 'parsedOrthos.txt' (delimiter '	');

delete from tmp_orthos
 where taxonId not in ('10090','7227','9606');

update tmp_orthos
  set xrefDbname= 'OMIM'
 where xrefdbname = 'MIM';

create temporary table just_ncbi_info (taxonId integer, 
       	    	  	      ncbiGeneId text,
			      chromosome text,
			      position text,
			      symbol text,
			      name text);

create index tmp_chrom_index
 on just_ncbi_info (chromosome);

create index tmp_position_index
 on just_ncbi_info (position);

create index tmp_symbol_index
 on just_ncbi_info(symbol);

create index tmp_name_index
 on just_ncbi_info(name);

create index tmp_ncbigeneid_index
 on just_ncbi_info(ncbigeneid);


insert into just_ncbi_info 
  select distinct taxonId, 
       	    	  	      ncbiGeneId,
			      chromosome,
			      position,
			      symbol,
			      name
  from tmp_orthos;

--update statistics high for table just_ncbi_info;
--update statistics high for table ncbi_ortholog;

create view changedSymbols as
select ncbiGeneId, name, symbol
  from tmp_orthos, ncbi_ortholog
 where ncbiGeneId = noi_ncbi_gene_id
 and symbol != noi_symbol;
 
\copy (select * from changedSymbols) to 'changedSymbols.txt' with delimiter as '|' null as '';

drop view changedSymbols;

update ortholog
  set ortho_other_species_chromosome = (Select distinct chromosome
				from just_ncbi_info
				where ortho_other_species_ncbi_gene_id = ncbiGeneId)
where exists (Select 'x' from just_ncbi_info
      	     	     where ortho_other_species_ncbi_Gene_id = ncbiGeneId);


update ortholog
  set ortho_other_species_taxid = (Select distinct taxonid
				from just_ncbi_info
				where ortho_other_species_ncbi_gene_id = ncbiGeneId)
where exists (Select 'x' from just_ncbi_info
      	     	     where ortho_other_species_ncbi_Gene_id = ncbiGeneId);

update ortholog
  set ortho_other_species_name = (Select distinct name
				from just_ncbi_info
				where ortho_other_species_ncbi_gene_id = ncbiGeneId)
where exists (Select 'x' from just_ncbi_info
      	     	     where ortho_other_species_ncbi_Gene_id = ncbiGeneId);



update ortholog
  set ortho_other_species_symbol = (Select distinct symbol
				from just_ncbi_info
				where ortho_other_species_ncbi_gene_id = ncbiGeneId)
where exists (Select 'x' from just_ncbi_info
      	     	     where ortho_other_species_ncbi_Gene_id = ncbiGeneId);


update ncbi_ortholog
  set noi_chromosome = (Select distinct chromosome
				from just_ncbi_info
				where noi_ncbi_gene_id = ncbiGeneId)
where exists (Select 'x' from just_ncbi_info
      	     	     where noi_ncbi_Gene_id = ncbiGeneId);



update ncbi_ortholog
  set noi_symbol = (Select distinct symbol
				from just_ncbi_info
				where noi_ncbi_gene_id = ncbiGeneId)
where exists (Select 'x' from just_ncbi_info
      	     	     where noi_ncbi_Gene_id = ncbiGeneId);


update ncbi_ortholog
  set noi_name = (Select distinct name
				from just_ncbi_info
				where noi_ncbi_gene_id = ncbiGeneId)
where exists (Select 'x' from just_ncbi_info
      	     	     where noi_ncbi_Gene_id = ncbiGeneId);

delete from ncbi_ortholog_alias
 where not exists (Select 'x' from just_ncbi_info
                          where ncbiGeneId = noa_ncbi_gene_id);

delete from ncbi_ortholog
 where not exists (Select 'x' from just_ncbi_info
       	   	  	  where ncbiGeneId = noi_ncbi_gene_id);
       	   	  	  

create view missingNcbiGeneIdsWithOrthos as
  select * from ortholog
 where not exists (Select 'x' from ncbi_ortholog
       	   	  	  where noi_ncbi_gene_id = ortho_other_species_ncbi_gene_id);
\copy (select * from missingNcbiGeneIdsWithOrthos) to 'missingNcbiGeneIdsWithOrthos.txt' with delimiter as '|' null as '';
drop view missingNcbiGeneIdsWithOrthos;


update ortholog
  set ortho_other_species_ncbi_gene_is_obsolete = 't'
  where not exists (Select 'x' from ncbi_ortholog
  	    	   	   where noi_ncbi_gene_id = ortho_other_species_ncbi_gene_id);

update ortholog
    set ortho_other_species_ncbi_gene_is_obsolete = 'f'
   where  exists (Select 'x' from ncbi_ortholog
  	    	   	   where noi_ncbi_gene_id = ortho_other_species_ncbi_gene_id)
   and ortho_other_species_ncbi_gene_is_obsolete = 't';


select distinct taxonid
  from just_ncbi_info
 where not exists (Select 'x' from organism
       	   	  	  where organism_taxid = taxonid);


insert into ncbi_ortholog (noi_ncbi_gene_id, noi_chromosome,noi_symbol, noi_name, noi_taxid)
 select distinct ncbiGeneId, chromosome, symbol, name, taxonid
   from just_ncbi_info
  where not exists (Select 'x' from ncbi_ortholog
  	    	   	   where ncbigeneid = noi_ncbi_gene_id);


---Now we do external references.

create temporary table tmp_ortho_xref (ortho_zdb_id text, ncbigeneid text, fdbcont_id text, xrefDbname text, xrefaccnum text, taxonid text);

insert into tmp_ortho_xref (ncbigeneid, xrefdbname, xrefaccnum, taxonid)
 select distinct ncbigeneid, xrefdbname, xrefaccnum, taxonid
   from tmp_orthos;

insert into tmp_ortho_xref (ncbigeneid, xrefdbname, xrefaccnum, taxonid)
 select distinct ncbigeneid, 'Gene', ncbigeneid, taxonid
   from tmp_orthos;

create index tmp_ortho_index 
 on tmp_ortho_xref (ortho_Zdb_id);

create index tmp_ncbigeneid_xref_index 
 on tmp_ortho_xref (ncbigeneid);

create index tmp_fdbcontid_index 
 on tmp_ortho_xref (fdbcont_id);

create index tmp_orthoref_index 
 on tmp_ortho_xref (ncbigeneid, xrefaccnum, fdbcont_id);

update tmp_ortho_xref
  set taxonid = 'Mouse'
 where taxonid = '10090'
;

update tmp_ortho_xref
  set taxonid = 'Human'
 where taxonid = '9606'
;

update tmp_ortho_xref
  set taxonid = 'Fruit fly'
 where taxonid = '7227'
;


update tmp_ortho_xref
  set fdbcont_id = (select fdbcont_zdb_id	
      		     from foreign_db_contains, foreign_db, foreign_db_data_type
		     where fdbcont_fdb_db_id = fdb_db_pk_id
		     and fdbcont_Fdbdt_id = fdbdt_pk_id
		     and fdbdt_data_type = 'ortholog'
		     and fdb_db_name = xrefDbname
		     and fdbcont_organism_common_name = taxonid)
 where fdbcont_id is null;


delete from tmp_ortho_xref
 where fdbcont_id is null;

--unload to orthologExternalReferencesGoingAway.txt
-- select ortho_zdb_id, noi_symbol, oef_accession_number 
--   from ortholog, ortholog_external_reference, ncbi_ortholog
--   where ortho_zdb_id = oef_ortho_Zdb_id
--   and ortho_other_species_ncbi_gene_id = noi_ncbi_gene_id
--   and not exists (Select 'x' from tmp_ortho_xref
--       	   	  	  where oef_accession_number = xrefaccnum
--			  and oef_fdbcont_zdb_id = fdbcont_id);


-- ZFIN-10368: update ncbi_ortholog_external_reference in place rather than emptying and
-- refilling it. Natural key = all three columns (unique constraint noer_ak_index, all NOT NULL),
-- so rows are only deleted (gone) or inserted (new); noer_pk_id and everything unchanged is kept.
-- The notice below counts what changed (compare with the table's ~565k rows).
create temp table tmp_noer_desired as
  select distinct ncbigeneid as noer_other_species_ncbi_gene_id,
         xrefaccnum as noer_other_species_accession_number,
         fdbcont_id as noer_fdbcont_zdb_id
   from tmp_ortho_xref;

create index tmp_noer_desired_idx on tmp_noer_desired
  (noer_other_species_ncbi_gene_id, noer_other_species_accession_number, noer_fdbcont_zdb_id);
analyze tmp_noer_desired;

-- One notice with the three counts, like the other regenerated tables. 'deleted' counts only
-- the rows removed here; noer rows already removed by the cascade from the delete on
-- ncbi_ortholog above (foreign key on noer_other_species_ncbi_gene_id) are not in it.
do $$
declare
  n_desired bigint;
  n_deleted bigint;
  n_inserted bigint;
begin
  select count(*) into n_desired from tmp_noer_desired;

  delete from ncbi_ortholog_external_reference live
   where not exists (select 1 from tmp_noer_desired d
                      where d.noer_other_species_ncbi_gene_id = live.noer_other_species_ncbi_gene_id
                        and d.noer_other_species_accession_number = live.noer_other_species_accession_number
                        and d.noer_fdbcont_zdb_id = live.noer_fdbcont_zdb_id);
  get diagnostics n_deleted = row_count;

  insert into ncbi_ortholog_external_reference (noer_other_species_ncbi_gene_id, noer_other_species_accession_number, noer_fdbcont_zdb_id)
    select d.noer_other_species_ncbi_gene_id, d.noer_other_species_accession_number, d.noer_fdbcont_zdb_id
      from tmp_noer_desired d
     where not exists (select 1 from ncbi_ortholog_external_reference live
                        where live.noer_other_species_ncbi_gene_id = d.noer_other_species_ncbi_gene_id
                          and live.noer_other_species_accession_number = d.noer_other_species_accession_number
                          and live.noer_fdbcont_zdb_id = d.noer_fdbcont_zdb_id);
  get diagnostics n_inserted = row_count;

  raise notice 'ZFIN-10368: ncbi_ortholog_external_reference desired=% deleted=% inserted=%',
      n_desired, n_deleted, n_inserted;
end
$$;

delete from ortholog_external_reference
 where exists (Select 'x' from tmp_ortho_xref, ortholog
       	      	      where ncbigeneid = ortho_other_species_ncbi_gene_id
		      and ortholog.ortho_zdb_id = tmp_ortho_xref.ortho_zdb_id);

--update statistics high for table tmp_ortho_xref;

insert into ortholog_external_reference (oef_ortho_zdb_id, oef_accession_number, oef_fdbcont_zdb_id)
  select distinct ortholog.ortho_zdb_id, xrefaccnum, fdbcont_id
   from ortholog, tmp_ortho_xref
   where ncbigeneid = ortho_other_species_ncbi_gene_id
   and not exists (select 'x' from ortholog_external_reference
       	   	  	  where oef_ortho_zdb_id = ortholog.ortho_zdb_id
			  and oef_accession_number = xrefaccnum
			  and oef_fdbcont_zdb_id = fdbcont_id);


insert into ortholog_load_tracking (olt_load_name,
       	     			    	olt_last_run,
					olt_number_of_mgi_links,
					olt_number_of_hgnc_links,
					olt_number_of_omim_links,
					olt_number_of_gene_links,
					olt_number_of_flybase_links)
select 'ncbi ortho load' as namer, now()::timestamp(0) as dater,
( select count(*) as mgi_count
    from ortholog_external_reference, foreign_db_contains, foreign_db
   where oef_fdbcont_zdb_id = fdbcont_zdb_id
   and fdbcont_fdb_db_id = fdb_db_pk_id
   and fdb_db_name = 'MGI'),
( select count(*) as hgnc_count
   from ortholog_external_reference, foreign_db_contains, foreign_db
   where oef_fdbcont_zdb_id = fdbcont_zdb_id
   and fdbcont_fdb_db_id = fdb_db_pk_id
   and fdb_db_name = 'HGNC'),
 (select count(*) as omim_count
    from ortholog_external_reference, foreign_db_contains, foreign_db
   where oef_fdbcont_zdb_id = fdbcont_zdb_id
   and fdbcont_fdb_db_id = fdb_db_pk_id
   and fdb_db_name = 'OMIM'),
 (select count(*) as gene_count
    from ortholog_external_reference, foreign_db_contains, foreign_db
   where oef_fdbcont_zdb_id = fdbcont_zdb_id
   and fdbcont_fdb_db_id = fdb_db_pk_id
   and fdb_db_name = 'Gene'),
 (select count(*) as flybase_count
    from ortholog_external_reference, foreign_db_contains, foreign_db
   where oef_fdbcont_zdb_id = fdbcont_zdb_id
   and fdbcont_fdb_db_id = fdb_db_pk_id
   and fdb_db_name = 'FLYBASE')
 from single;
 
 create view obsoleteOrthos as
  SELECT DISTINCT mrkr_zdb_id, mrkr_abbrev, mrkr_name, ortho_other_species_symbol, ortho_other_species_ncbi_gene_id,ortho_other_species_name,
                   oev_evidence_code, oev_pub_zdb_id
    FROM ortholog
    INNER JOIN marker ON ortho_zebrafish_gene_zdb_id = mrkr_zdb_id
    INNER JOIN ortholog_evidence ON ortho_zdb_id = oev_ortho_zdb_id
    WHERE ortho_other_species_ncbi_gene_is_obsolete ='t'
    ORDER BY mrkr_zdb_id;

\copy (select * from obsoleteOrthos) to 'ortho_obsolete.txt' with delimiter as '|'  null as '';
drop view obsoleteOrthos;

create view orthoStats as
 select 'load name' as name,now()::timestamp(0),'number of MGI links' as n1,
 	'number of HGNC links' as n2, 'number of OMIM links' as n3,
	'number of GENE links' as n4, 'number of FLYBASE links' as n5
 from single
union
 select olt_load_name,
       	     			    	olt_last_run,
					olt_number_of_mgi_links,
					olt_number_of_hgnc_links,
					olt_number_of_omim_links,
					olt_number_of_gene_links,
					olt_number_of_flybase_links from ortholog_load_tracking
   where olt_last_run > NOW() - INTERVAL '30 days';
   
\copy (select * from orthoStats) to 'ortho_statistics.txt' with delimiter as '	' null as '';
drop view orthoStats;



commit work;



--rollback work;
