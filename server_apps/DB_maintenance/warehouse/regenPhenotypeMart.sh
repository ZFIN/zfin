#!/bin/bash -e
# pipefail so a psql failure in a "psql ... | tee" pipeline still aborts the
# script -- tee always exits 0, which would otherwise mask the failure.
set -o pipefail

# rm old reports
date;

rm -f $ROOT_PATH/server_apps/DB_maintenance/warehouse/phenotypeMart/regenPhenotypeMartReportPostgres.txt

echo "done with file delete" ;

# Rebuild and apply the phenotype mart in one transaction: regen_phenotype_mart()
# builds the new rows into temp tables from the source data, then applies them to
# the live tables incrementally (insert / update / delete by natural key). A failure
# anywhere rolls everything back and leaves the live tables untouched.
# tee so the per-table insert/update/delete NOTICEs show on the Jenkins console as
# well as in the report file. pipefail (above) keeps a psql failure from being
# masked by tee.
${PGBINDIR}/psql -v ON_ERROR_STOP=1 $DBNAME -c 'SELECT regen_phenotype_mart();' 2>&1 | tee $ROOT_PATH/server_apps/DB_maintenance/warehouse/phenotypeMart/regenPhenotypeMartReportPostgres.txt

echo "done regen public phenotype tables" ;
date;

echo "start regen_genox()";
echo "select regen_genox();" | ${PGBINDIR}/psql -v ON_ERROR_STOP=1 $DBNAME;
if [ $? -ne 0 ]; then
 echo "regen phenotype mart failed";
 exit 1;
fi

date;
echo "done with regen_genox()";


echo "start regen_anatomy_counts()";
echo "select regen_anatomy_counts()" | ${PGBINDIR}/psql -v ON_ERROR_STOP=1 $DBNAME
if [ $? -ne 0 ]; then
 echo "regen phenotype mart failed";
 exit 1;
fi

date;
echo "done with regen_anatomy_counts()";

echo "start regen_pheno_term_regen()";
${PGBINDIR}/psql -v ON_ERROR_STOP=1 $DBNAME < $TARGETROOT/server_apps/DB_maintenance/pheno/pheno_term_regen.sql
if [ $? -ne 0 ]; then
 echo "regen phenotype mart failed";
 exit 1;
fi

date;
echo "done with pheno_term_regen()";

echo "start gradle runPhenotypeIndexer";
cd $SOURCEROOT
gradle runPhenotypeIndexer
if [ $? -ne 0 ]; then
 echo "gradle runPhenotypeIndexer failed";
 exit 1;
fi

date;
echo "done with gradle runPhenotypeIndexer";

echo "success" ;

exit 0;
