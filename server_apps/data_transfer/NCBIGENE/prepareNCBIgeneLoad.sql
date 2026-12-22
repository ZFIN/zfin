-- prepareNCBIgeneLoad.sql
--
-- This SQL script prepares the following 2 unload files to be used by the code in the Perl script to do the mapping and the final loading script.
--
-- 1) toMap.unl      
-- this is a list of gene zdb ids that are supported by non-loaded GenBank RNA accessions and genes on this list will be processed to map to NCBI gene records
--
-- 2) toDelete.unl      
-- this is a list of db_link zdb ids that are to be deleted before doing the loading with a new list of db_link zdb ids


begin work;

-- The publications the NCBI Gene load treats as its own, from load_publication: records attributed to them are
-- deleted and replaced on each run, and a record attributed to any other publication is treated as curated.
create temp table ncbi_load_managed_pub as
select lp.lp_pub_zdb_id as pub_zdb_id
  from load_publication lp
  join load l on l.ld_id = lp.lp_ld_id
 where l.ld_name = 'NCBI Gene'
   and lp.lp_load_managed;

-- With none, the load would delete nothing and treat every attribution as curated, so stop here instead.
do $$
begin
    if not exists (select 1 from ncbi_load_managed_pub) then
        raise exception 'load_publication has no load-managed publication for the NCBI Gene load';
    end if;
end $$;

create temp table pre_delete (dblink_loaded_zdb_id text);

--!echo 'Prepare the delete list with accession records in record_attribution table attributed to NCBI gene load publications (ZDB-PUB-020723-3, etc.)'
		
insert into pre_delete
select distinct recattrib_data_zdb_id
  from record_attribution
 where recattrib_source_zdb_id in (select pub_zdb_id from ncbi_load_managed_pub);

create index pd_data_id_index
 on pre_delete(dblink_loaded_zdb_id);

--update statistics high for table pre_delete;

create temp table db_link_in_expression_experiment2 (dblink_ee_zdb_id text);

--!echo 'Prepare a list of db_link records also in expression_experiment2 table attributed only to NCBI gene load publications (ZDB-PUB-020723-3, etc.)'

insert into db_link_in_expression_experiment2
select distinct xpatex_dblink_zdb_id
 from expression_experiment2
 where exists (select 1 from record_attribution
               where xpatex_dblink_zdb_id = recattrib_data_zdb_id
               and recattrib_source_zdb_id in (select pub_zdb_id from ncbi_load_managed_pub))
 and not exists (select 1 from record_attribution
                 where xpatex_dblink_zdb_id = recattrib_data_zdb_id
                 and recattrib_source_zdb_id not in (select pub_zdb_id from ncbi_load_managed_pub));

--!echo 'Retain those db_link records that are also in expression_experiment2 table, which are only attributed to the load pub'

delete from pre_delete
 where exists (select 1 from db_link_in_expression_experiment2
                where dblink_loaded_zdb_id = dblink_ee_zdb_id);

--!echo 'Analyze what kinds of data in pre_delete table'

--select distinct dblink_loaded_zdb_id[1,9], count(dblink_loaded_zdb_id) from pre_delete group by dblink_loaded_zdb_id[1,9]; 

--!echo 'Analyze what kinds of dblink_linked_recid in db_link table with dblink_zdb_id in pre_delete table'

--select distinct dblink_linked_recid[1,8], count(dblink_linked_recid) 
  --from pre_delete, db_link
 --where dblink_loaded_zdb_id = dblink_zdb_id
 --group by dblink_linked_recid[1,8]; 
 
--!echo 'Retain those db_link accessions which are not related to gene or pseudogene or lincRNA or miRNA.'
delete from pre_delete
 where exists (select 1 from db_link 
                where dblink_loaded_zdb_id = dblink_zdb_id
                  and dblink_linked_recid not like 'ZDB-GENE%' 
                  and dblink_linked_recid not like '%RNAG%');
		  
--!echo 'Retain those attributed to a publication other than NCBI gene load publication.'

delete from pre_delete
 where exists (select 1 from record_attribution 
                where recattrib_data_zdb_id = dblink_loaded_zdb_id
                  and recattrib_source_zdb_id not in (select pub_zdb_id from ncbi_load_managed_pub));

--!echo 'Analyze what kinds of data in pre_delete table'

--select distinct dblink_loaded_zdb_id[1,9], count(dblink_loaded_zdb_id) from pre_delete group by dblink_loaded_zdb_id[1,9]; 

--!echo 'Analyze what kinds of dblink_linked_recid in db_link table with dblink_zdb_id in pre_delete table'

--select distinct dblink_linked_recid[1,8], count(dblink_linked_recid) 
--  from pre_delete, db_link
-- where dblink_loaded_zdb_id = dblink_zdb_id
-- group by dblink_linked_recid[1,8]; 
 


create temp table backup_accession_length (	
        temp_acc_num	       varchar(30) not null,
	      temp_length            integer,
	      temp_fdbcont_zdb_id    text
	                                  );
                             
--!echo 'Get the list of the genes supported by GenBank RNA sequenecs'

create view genes_supported_by_rna as
select dblink_linked_recid as gene
  from db_link
 where dblink_fdbcont_zdb_id = 'ZDB-FDBCONT-040412-37'
   and (dblink_linked_recid like 'ZDB-GENE%' or dblink_linked_recid like '%RNAG%')
   and not exists(select 1 from pre_delete
                   where dblink_loaded_zdb_id = dblink_zdb_id)
   and not exists(select 1 from marker 
                   where mrkr_abbrev like 'WITHDRAWN%'
                     and dblink_linked_recid = mrkr_zdb_id)
union
select mrel_mrkr_1_zdb_id as gene
  from marker_relationship
 where mrel_type = 'gene encodes small segment'
   and exists(select 1 from db_link
               where dblink_linked_recid = mrel_mrkr_2_zdb_id
                 and dblink_fdbcont_zdb_id = 'ZDB-FDBCONT-040412-37'
                 and not exists(select 1 from pre_delete
                                 where dblink_loaded_zdb_id = dblink_zdb_id))
  and not exists(select 1 from marker 
                  where mrkr_abbrev like 'WITHDRAWN%' 
                    and mrel_mrkr_1_zdb_id = mrkr_zdb_id)
  order by gene;

select count(gene) as numberOfGenesWithRNAevidence from genes_supported_by_rna;

--!echo 'Dump the list of genes supported by GenBank RNA sequenecs, as the start set on ZFIN end for mapping'
create view mappings_of_genes_supported_by_rna as
select g.gene, dblink_acc_num as acc
from genes_supported_by_rna g
         join db_link d
              on d.dblink_fdbcont_zdb_id = 'ZDB-FDBCONT-040412-37'
                  and d.dblink_linked_recid = g.gene
union
select g.gene, dblink_acc_num as acc
from genes_supported_by_rna g
         join db_link d
              on d.dblink_fdbcont_zdb_id = 'ZDB-FDBCONT-040412-37'
                  and d.dblink_linked_recid not like 'ZDB-GENE%'
                  and d.dblink_linked_recid not like '%RNAG%'
         join marker_relationship mr
              on mr.mrel_mrkr_1_zdb_id = g.gene
                  and mr.mrel_type = 'gene encodes small segment'
                  and d.dblink_linked_recid = mr.mrel_mrkr_2_zdb_id;


\copy (select distinct gene, acc from mappings_of_genes_supported_by_rna) to 'toMap.unl' (delimiter '|');

--!echo 'Add every link attributed to an Ensembl supplement publication to the delete list'

-- ZFIN-10368: NCBIDirectPort used to delete these links itself, after this script ran: every db_link of the NCBI Gene
-- ID, Vega, GenBank, GenPept, RefSeq and RefPept foreign dbs that a supplement publication (a load-managed publication
-- that ranks below the RNA publication) attributes, whatever else attributes it. They are on the delete list now, so
-- loadNCBIgeneAccs.sql removes the ones the run does not find again and keeps the ones it does. This comes after
-- toMap.unl on purpose: the genes in that list were chosen while these links were still in place.
--
-- A link that expression_experiment2 uses is left out. The delete of it used to fail on the foreign key
-- (expression_experiment2_dblink_foreign_key, ON DELETE RESTRICT), which aborted the whole load; here it stays.
insert into pre_delete
select distinct dblink_zdb_id
  from db_link
  join record_attribution on recattrib_data_zdb_id = dblink_zdb_id
 where dblink_fdbcont_zdb_id in ('ZDB-FDBCONT-040412-1',   -- NCBI Gene ID
                                 'ZDB-FDBCONT-040412-14',  -- Vega
                                 'ZDB-FDBCONT-040412-37',  -- GenBank RNA
                                 'ZDB-FDBCONT-040412-42',  -- GenPept
                                 'ZDB-FDBCONT-040412-36',  -- GenBank DNA
                                 'ZDB-FDBCONT-040412-38',  -- RefSeq RNA
                                 'ZDB-FDBCONT-040412-39',  -- RefPept
                                 'ZDB-FDBCONT-040527-1')   -- RefSeq DNA
   and recattrib_source_zdb_id in (select lp.lp_pub_zdb_id
                                     from load_publication lp
                                     join load l on l.ld_id = lp.lp_ld_id
                                    where l.ld_name = 'NCBI Gene'
                                      and lp.lp_load_managed
                                      and lp.lp_precedence > (select min(lp2.lp_precedence)
                                                                from load_publication lp2
                                                                where lp2.lp_ld_id = l.ld_id))
   and not exists (select 1 from pre_delete where dblink_loaded_zdb_id = dblink_zdb_id)
   and not exists (select 1 from expression_experiment2 where xpatex_dblink_zdb_id = dblink_zdb_id);

--!echo 'Dump the delete list'

drop table if exists tmp_pre_ncbi_gene_delete;
create table tmp_pre_ncbi_gene_delete (
   dblink_zdb_id    text not null,
   dblink_acc_num          varchar(255)
);
create index tpngd_id_index on tmp_pre_ncbi_gene_delete (dblink_zdb_id);
create index tpngd_id_acc on tmp_pre_ncbi_gene_delete (dblink_acc_num);

insert into tmp_pre_ncbi_gene_delete (select dblink_loaded_zdb_id, dblink_acc_num from pre_delete join db_link on dblink_loaded_zdb_id = dblink_zdb_id order by dblink_loaded_zdb_id);

\copy (select * from tmp_pre_ncbi_gene_delete order by dblink_zdb_id) to 'toDelete.unl' (delimiter '|');


drop view mappings_of_genes_supported_by_rna;
drop view genes_supported_by_rna;

--rollback work;

commit work;



