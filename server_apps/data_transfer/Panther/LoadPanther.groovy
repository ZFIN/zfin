#!/bin/bash
//opt/misc/groovy/bin/groovy -cp "$GROOVY_CLASSPATH" "$0" $@; exit $?
import org.zfin.properties.ZfinProperties
import org.zfin.util.ReportGenerator
import static com.xlson.groovycsv.CsvParser.parseCsv

// TODO: future rewrite could incorporate some of our newer best-practices. See: PR #2175 (branch rtaylorzfin:zfin-10368-panther-load)

ZfinProperties.init("${System.getenv()['ZFIN_PROPERTIES_PATH']}")
// ZFIN-10433: PANTHER retired ftp.pantherdb.org -- the host stopped answering
// on port 21 at the turn of the year, so this download hung until the JVM gave
// up with "Connection timed out" and the job had failed every night since.
// The same files are served from data.pantherdb.org over HTTPS, under an /ftp
// prefix that mirrors the old FTP tree. Note the https:// rather than http://:
// the plain-http URL 301s to https, and URL.openStream() does not follow a
// redirect that changes protocol -- it would hand back the redirect body.
DOWNLOAD_URL = "https://data.pantherdb.org/ftp/sequence_classifications/12.0/PANTHER_Sequence_Classification_files/PTHR12.0_zebrafish"
def file = new FileOutputStream(DOWNLOAD_URL.tokenize("/")[-1])
def out = new BufferedOutputStream(file)
// Explicit timeouts so an unreachable host fails in a minute with a clear
// message instead of hanging on the JVM default (none) as the FTP host did.
def connection = new URL(DOWNLOAD_URL).openConnection()
connection.connectTimeout = 30_000
connection.readTimeout = 120_000
try {
    out << connection.inputStream
} catch (IOException e) {
    throw new RuntimeException("PANTHER download failed: $DOWNLOAD_URL -- $e.message", e)
}
out.close()

static Process dbaccess(String dbname, String sql) {
    sql = sql.replace("\n", "")
    sql = sql.replace("\\copy", "\n  \\copy")
    println sql

    def proc
    proc = "psql -v ON_ERROR_STOP=1 -d $dbname -a".execute()
    proc.getOutputStream().with {
        write(sql.bytes)
        close()
    }
    proc.waitFor()
    proc.getErrorStream().eachLine { println(it) }
    if (proc.exitValue()) {
        throw new RuntimeException("dbaccess call failed")
    }
    proc
}

static Process psql(String dbname, String sql) {
    return dbaccess(dbname, sql)
}


println "done"
File inputFile = new File("PTHR12.0_zebrafish")
OUTFILE = "panther.unl"
PRE_FILE = "prepanther.unl"
POST_FILE = "postpanther.unl"


// ZFIN-10368: the file has no header line. Without columnNames and readFirstLine
// the parser took the first data line for a header and it was never loaded.
def pantherIDs = parseCsv(new FileReader(inputFile), separator: '|',
        columnNames: ['species', 'zfin', 'panther'], readFirstLine: true)
new File(OUTFILE).withWriter { outFile ->
    pantherIDs.each { csv ->

        def zfinID = csv[1].substring(csv[1].lastIndexOf('=') + 1)
        def pantid = csv[2].split('\t')
        def colon = (pantid[2].indexOf(':'))
        def panthid = pantid[2]
        def pantherID = panthid.substring(0, colon)
        def fdbcontid = 'ZDB-FDBCONT'
        if (zfinID.startsWith('ZDB')) {
            outFile.writeLine("$zfinID|$zfinID|$pantherID|$fdbcontid")
        }

    }

}
dbname = System.getenv("DBNAME")
println("Loading terms into $dbname")


// ZFIN-10368: change only the difference, so links that stay keep their ZDB IDs.
// (No SQL comments in the string below: dbaccess() joins the lines.)
// 1. delete the PANTHER links whose (gene, family) is no longer in the file, through
//    zdb_active_data, which takes db_link and record_attribution with it;
// 2. drop from tmp_terms the pairs that already have a link, so only new pairs are inserted.
psql dbname, """

\\copy (SELECT dblink_linked_recid,dblink_acc_num FROM db_link where dblink_fdbcont_zdb_id=(select fdbcont_zdb_id from foreign_db_contains where fdbcont_fdb_db_id=65)) TO $PRE_FILE;

  CREATE TEMP TABLE tmp_terms(
    dblinkid text,
    id text,
    name text,
    fdbcontid text
  ) ;

\\copy tmp_terms FROM '$OUTFILE' delimiter '|' ;


update tmp_terms set fdbcontid = (select fdbcont_zdb_id from foreign_db_contains where fdbcont_fdb_db_id=65);

delete from tmp_terms where id not in (select mrkr_zdb_id from marker where mrkr_type='GENE');

delete from zdb_active_data where zactvd_zdb_id in (
  select dblink_zdb_id from db_link
   where dblink_fdbcont_zdb_id=(select fdbcont_zdb_id from foreign_db_contains where fdbcont_fdb_db_id=65)
     and not exists (select 1 from tmp_terms t where t.id=dblink_linked_recid and t.name=dblink_acc_num));

delete from tmp_terms t where exists (select 1 from db_link
   where dblink_fdbcont_zdb_id=t.fdbcontid and dblink_linked_recid=t.id and dblink_acc_num=t.name);

update tmp_terms set dblinkid = get_id('DBLINK');

insert into zdb_active_data select dblinkid from tmp_terms;

insert into db_link (dblink_linked_recid,dblink_acc_num, dblink_zdb_id ,dblink_acc_num_display,dblink_fdbcont_zdb_id)
  select distinct id,name,dblinkid,name, fdbcontid
    from tmp_terms ;

insert into record_attribution (recattrib_data_zdb_id, recattrib_source_zdb_id)
  select dblinkid,'ZDB-PUB-170810-14' from tmp_terms;


\\copy (SELECT dblink_linked_recid,dblink_acc_num FROM db_link where dblink_fdbcont_zdb_id=(select fdbcont_zdb_id from foreign_db_contains where fdbcont_fdb_db_id=65)) TO $POST_FILE;
"""

if (args) {
    // means we're (probably) running from Jenkins, so make a report.
    preLines = new File(PRE_FILE).readLines()
    postLines = new File(POST_FILE).readLines()

    added = postLines - preLines
    removed = preLines - postLines

    new ReportGenerator().with {
        setReportTitle("Report for ${args[0]}")
        includeTimestamp()
        addDataTable("${added.size()} terms added", ["ID", "Term"], added.collect { it.split("\\|") as List })
        addDataTable("${removed.size()} terms removed", ["ID", "Term"], removed.collect { it.split("\\|") as List })
        writeFiles(new File("."), "loadPantherReport")
    }
}
