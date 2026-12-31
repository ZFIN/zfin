#!/bin/bash
#
# Format the parsed GenBank files as blast databases in $DB_DIR.
#
set -euo pipefail
cd "$(dirname "$0")"
source ./config.sh

rm -rf "${DB_DIR:?}"
mkdir -p "$DB_DIR"

# build <database> <title> <pattern of the parsed files that go into it>
#
# -Tgb1 indexes the accession only, which is what xdget looks sequences up by.
build() {
    local database="$1" title="$2" pattern="$3"
    local fasta="$DB_DIR/$database.fa"
    local expected actual accession

    find "$PARTS_DIR" -name "$pattern.fa.gz" | sort -V | xargs -r gzip -dc > "$fasta"
    expected=$(grep -c '^>' "$fasta" || true)
    [[ "$expected" -gt 0 ]] || error_exit "no sequences for $database"

    xdformat -n -I -Tgb1 -t "$title" -o "$DB_DIR/$database" -e "$DB_DIR/$database.log" "$fasta" \
        || error_exit "xdformat failed on $database, see $DB_DIR/$database.log"

    actual=$(sequence_count "$DB_DIR/$database")
    [[ "$actual" == "$expected" ]] || error_exit "$database has ${actual:-no} sequences, the fasta file has $expected"

    # ZFIN stores accessions without a version, so look one up that way.
    accession=$(head -1 "$fasta" | sed -E 's/^>gb\|([^.|]+).*/\1/')
    # (grep -c reads to the end; with -q, xdget would fail on the closed pipe.)
    [[ "$(xdget -n "$DB_DIR/$database" "$accession" 2> /dev/null | grep -c '^>')" -gt 0 ]] \
        || error_exit "$database: cannot retrieve $accession, the identifier index is not usable"

    rm "$fasta"
    log_message "$database: $actual sequences"
}

log_message "Formatting the GenBank databases"

build gbk_hs_dna  "Human DNA database"                  "gb*_hs_dna"
build gbk_ms_dna  "Mouse DNA database"                  "gb*_ms_dna"
build gbk_zf_dna  "Zebrafish DNA database"              "gb*_zf_dna"
build gbk_hs_mrna "Human mRNA database"                 "gb*_hs_mrna"
build gbk_ms_mrna "Mouse mRNA database"                 "gb*_ms_mrna"
build gbk_zf_mrna "Zebrafish mRNA database"             "gb*_zf_mrna"
build gbk_est_hs  "EST Human database"                  "gbest*_hs_mrna"
build gbk_est_ms  "EST Mouse database"                  "gbest*_ms_mrna"
build gbk_est_zf  "EST Zebrafish database"              "gbest*_zf_mrna"
build gbk_gss_zf  "GSS Zebrafish database"              "gbgss*_zf_*"
build gbk_htg_zf  "HTG Zebrafish database"              "gbhtg*_zf_*"
build gbk_zf_rna  "GenBank Zebrafish Other RNA database" "gb*_zf_oth_rna"

log_message "Done with formatting"
