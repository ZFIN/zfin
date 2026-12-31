#!/bin/bash
#
# Download one GenBank file, e.g. gbvrt12, and reduce it to compressed fasta
# files in $PARTS_DIR/gbvrt12. That directory only appears once the file has been
# parsed completely.
#
set -euo pipefail
scripts="$(cd "$(dirname "$0")" && pwd)"
source "$scripts/config.sh"

name="$1"
part="$PARTS_DIR/$name"
[[ -d "$part" ]] && exit 0

rm -rf "${part:?}.tmp"
mkdir "$part.tmp"
trap 'rm -rf "${part:?}.tmp"' EXIT
cd "$part.tmp"

wget -q --tries=5 --waitretry=30 --timeout=60 -O "$name.seq.gz" "$GENBANK_URL/$name.seq.gz" || error_exit "$name: download failed"
"$scripts/gb2fa.pl" "$name.seq.gz" || error_exit "$name: parsing failed"

rm "$name.seq.gz"
find . -name '*.fa' -size 0 -delete
find . -name '*.fa' -exec gzip -1 {} +
mv "$part.tmp" "$part"
