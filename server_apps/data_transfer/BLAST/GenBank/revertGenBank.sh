#!/bin/bash
#
# Put the databases that pushGenBank.sh backed up back in place. The release stays
# marked as published, so the next run waits for a newer one.
#
set -euo pipefail
cd "$(dirname "$0")"
source ./config.sh

INCOMING="$BLAST_PATH/genbank_incoming"

for database in $DATABASES; do
    [[ -f "$BLAST_PATH/Backup/$database.xnd" ]] || error_exit "no backup of $database, nothing was reverted"
done

rm -rf "${INCOMING:?}"
mkdir -p "$INCOMING"
cp -p "$BLAST_PATH"/Backup/gbk_*.xn? "$INCOMING/"
mv -f "$INCOMING"/gbk_*.xn? "$BLAST_PATH/Current/"
rmdir "$INCOMING"
log_message "Reverted the GenBank databases to the backup"
