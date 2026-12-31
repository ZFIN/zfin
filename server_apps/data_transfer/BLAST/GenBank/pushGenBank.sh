#!/bin/bash
#
# Publish the databases in $DB_DIR: check all of them against the current ones,
# back the current ones up, then swap the new ones in.
#
set -euo pipefail
cd "$(dirname "$0")"
source ./config.sh

CURRENT="$BLAST_PATH/Current"
BACKUP="$BLAST_PATH/Backup"
INCOMING="$BLAST_PATH/genbank_incoming"

# The old scripts put some sequences into gbk_zf_rna twice, so count distinct ones
# where that is quick.
published_count() {
    local count
    count=$(sequence_count "$1")
    if [[ -n "$count" && "$count" -lt 10000 ]]; then
        count=$(xdformat -n -r "$1" 2> /dev/null | grep '^>' | sort -u | wc -l | tr -d ' ')
    fi
    echo "$count"
}

failed=0
for database in $DATABASES; do
    new=$(sequence_count "$DB_DIR/$database")
    [[ -n "$new" && "$new" -gt 0 ]] || error_exit "$database is missing or empty in $DB_DIR"

    if [[ ! -f "$CURRENT/$database.xnd" ]]; then
        log_message "$database: $new sequences, not published before"
        continue
    fi
    old=$(published_count "$CURRENT/$database")
    [[ -n "$old" ]] || error_exit "cannot read $CURRENT/$database"
    log_message "$database: $old sequences now, $new in the new database"

    if [[ $((new * 100)) -lt $((old * GENBANK_MIN_PERCENT)) && " $GENBANK_ALLOW_SMALLER " != *" $database "* ]]; then
        echo "ERROR: $database would shrink below $GENBANK_MIN_PERCENT% of its current size" >&2
        failed=1
    fi
done
[[ "$failed" -eq 0 ]] || error_exit "nothing was published. If the smaller databases are right, list them in GENBANK_ALLOW_SMALLER and run pushGenBank.sh"

# Copy first, so that the swap below only renames files within one filesystem.
rm -rf "${INCOMING:?}"
mkdir -p "$INCOMING" "$BACKUP"
for database in $DATABASES; do
    cp "$DB_DIR/$database".xn? "$INCOMING/"
done

log_message "Backing up the current databases"
rm -f "$BACKUP"/gbk_*.xn?
for database in $DATABASES; do
    if [[ -f "$CURRENT/$database.xnd" ]]; then
        cp -p "$CURRENT/$database".xn? "$BACKUP/"
    fi
done

for database in $DATABASES; do
    mv -f "$INCOMING/$database".xn? "$CURRENT/" || error_exit "could not swap in $database, run revertGenBank.sh"
done
rmdir "$INCOMING"

cp "$GENBANK_WORK_DIR/release" "$PUBLISHED_RELEASE_FILE"
rm -rf "${PARTS_DIR:?}" "${DB_DIR:?}"
log_message "Published GenBank release $(cat "$PUBLISHED_RELEASE_FILE")"
