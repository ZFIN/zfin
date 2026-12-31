# Settings shared by the GenBank blast database scripts. Each can be overridden
# from the environment.

BLAST_PATH="${BLAST_PATH:-/opt/zfin/blastdb}"

# Needs about 120 GB, so it sits beside the databases and not in /tmp.
GENBANK_WORK_DIR="${GENBANK_WORK_DIR:-$BLAST_PATH/genbank_work}"
GENBANK_MIN_FREE_GB="${GENBANK_MIN_FREE_GB:-200}"

GENBANK_URL="${GENBANK_URL:-https://ftp.ncbi.nlm.nih.gov/genbank}"

# Files downloaded and parsed at the same time.
GENBANK_JOBS="${GENBANK_JOBS:-4}"

# A new database with fewer sequences than this share of the current one is not
# published, unless it is listed in GENBANK_ALLOW_SMALLER (space separated).
GENBANK_MIN_PERCENT="${GENBANK_MIN_PERCENT:-95}"
GENBANK_ALLOW_SMALLER="${GENBANK_ALLOW_SMALLER:-}"

DIVISIONS="est gss htc htg sts pri rod vrt"
DATABASES="gbk_hs_dna gbk_ms_dna gbk_zf_dna gbk_hs_mrna gbk_ms_mrna gbk_zf_mrna gbk_est_hs gbk_est_ms gbk_est_zf gbk_gss_zf gbk_htg_zf gbk_zf_rna"

PARTS_DIR="$GENBANK_WORK_DIR/parts"
DB_DIR="$GENBANK_WORK_DIR/db"
PUBLISHED_RELEASE_FILE="$BLAST_PATH/genbank.release"

log_message() {
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] $1"
}

error_exit() {
    echo "ERROR: $1" >&2
    exit 1
}

current_release() {
    wget -q --tries=5 --timeout=60 -O - "$GENBANK_URL/GB_Release_Number" | tr -d '[:space:]'
}

# Number of sequences in a blast database. xdformat reports on stderr.
sequence_count() {
    xdformat -n -i "$1" 2>&1 | sed -n 's/.*No\. of sequences (letters): *\([0-9,]*\) .*/\1/p' | head -1 | tr -d ','
}
