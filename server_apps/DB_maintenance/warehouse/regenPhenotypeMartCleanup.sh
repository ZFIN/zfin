#!/bin/bash

echo "Dropping tables that were renamed earlier";
for i in clean_expression mutant genotype_figure
do
    TABLE=${i}_fast_search_old_
    echo "Cleaning $TABLE";
    echo "select regen_cleanup_renamed_tables('$TABLE')" | ${PGBINDIR}/psql -v ON_ERROR_STOP=1 $DBNAME;
    if [ $? -ne 0 ]; then
        echo "regen_cleanup_renamed_tables('$TABLE') failed";
        exit 1;
    fi
done

echo "Cleaning all_term_contains_old_ tables";
echo "select regen_cleanup_renamed_tables('all_term_contains_old_')" | ${PGBINDIR}/psql -v ON_ERROR_STOP=1 $DBNAME;
if [ $? -ne 0 ]; then
    echo "regen_cleanup_renamed_tables('all_term_contains_old_') failed";
    exit 1;
fi

# pheno_term_fast_search is now updated in place (ZFIN-10368), so it no longer
# creates *_old_ tables. Copies left from before that change are still dropped
# here; once they are gone this is a no-op.
echo "Cleaning pheno_term_fast_search_old_ tables";
echo "select regen_cleanup_renamed_tables('pheno_term_fast_search_old_')" | ${PGBINDIR}/psql -v ON_ERROR_STOP=1 $DBNAME;
if [ $? -ne 0 ]; then
    echo "regen_cleanup_renamed_tables('pheno_term_fast_search_old_') failed";
    exit 1;
fi

# expression_term_fast_search is now updated in place (ZFIN-10368); the xpatfs_old copy
# the old swap left behind is dropped here (and by migration 1189/0040). A no-op once gone.
echo "Cleaning xpatfs_old";
echo "select regen_cleanup_renamed_tables('xpatfs_old')" | ${PGBINDIR}/psql -v ON_ERROR_STOP=1 $DBNAME;
if [ $? -ne 0 ]; then
    echo "regen_cleanup_renamed_tables('xpatfs_old') failed";
    exit 1;
fi

# The phenotype_*_generated tables are now maintained by an incremental apply
# (refreshPhenotypeMart.sql) rather than rename-and-swap, so they no longer
# create *_old_ tables. Copies left from before that change (4 of each, with
# data, ~380 MB in the October dumps) are still dropped here; once they are
# gone this is a no-op.
for i in phenotype_source_generated phenotype_observation_generated phenotype_generated_curated_mapping
do
    TABLE=${i}_old_
    echo "Cleaning $TABLE";
    echo "select regen_cleanup_renamed_tables('$TABLE')" | ${PGBINDIR}/psql -v ON_ERROR_STOP=1 $DBNAME;
    if [ $? -ne 0 ]; then
        echo "regen_cleanup_renamed_tables('$TABLE') failed";
        exit 1;
    fi
done

date;
echo "done with regen finish cleanup";
