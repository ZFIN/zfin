#!/bin/bash
#
# Download the GenBank divisions we use and keep only the human, mouse and
# zebrafish sequences. Files are handled one at a time (GENBANK_JOBS in
# parallel) and deleted once parsed: the whole download is about 600 GB
# compressed. Rerunning continues with the files that are still missing.
#
set -euo pipefail
cd "$(dirname "$0")"
source ./config.sh

mkdir -p "$PARTS_DIR"

release=$(current_release) || error_exit "could not read the release number from $GENBANK_URL"
[[ -n "$release" ]] || error_exit "the release number at $GENBANK_URL is empty"

# Files of two releases must not be mixed.
if [[ -f "$GENBANK_WORK_DIR/release" && "$(cat "$GENBANK_WORK_DIR/release")" != "$release" ]]; then
    log_message "Dropping the unfinished work on release $(cat "$GENBANK_WORK_DIR/release")"
    rm -rf "${PARTS_DIR:?}" "${DB_DIR:?}"
    mkdir -p "$PARTS_DIR"
fi
echo "$release" > "$GENBANK_WORK_DIR/release"

listing=$(wget -q --tries=5 --timeout=60 -O - "$GENBANK_URL/") || error_exit "could not list $GENBANK_URL"

# NCBI numbers the files of a division from 1 without gaps, so the highest number
# has to equal the count. A listing that was cut short fails here.
files="$GENBANK_WORK_DIR/files.txt"
: > "$files"
for division in $DIVISIONS; do
    numbers=$(grep -oE "gb$division[0-9]+\.seq\.gz" <<< "$listing" | grep -oE '[0-9]+' | sort -nu || true)
    [[ -n "$numbers" ]] || error_exit "no gb$division files listed at $GENBANK_URL"
    count=$(wc -l <<< "$numbers" | tr -d ' ')
    highest=$(tail -1 <<< "$numbers")
    [[ "$count" -eq "$highest" ]] || error_exit "gb$division has $count files, but the highest number is $highest"
    log_message "gb$division: $count files"
    sed "s/.*/gb$division&/" <<< "$numbers" >> "$files"
done

free_gb=$(df -Pk "$GENBANK_WORK_DIR" | awk 'NR == 2 { print int($4 / 1024 / 1024) }')
if [[ "$free_gb" -lt "$GENBANK_MIN_FREE_GB" ]]; then
    error_exit "$GENBANK_WORK_DIR has $free_gb GB free, $GENBANK_MIN_FREE_GB GB are needed (GENBANK_MIN_FREE_GB)"
fi

log_message "Downloading and parsing $(wc -l < "$files" | tr -d ' ') files of release $release"
xargs -P "$GENBANK_JOBS" -n 1 ./parseGenBankFile.sh < "$files" || error_exit "some files failed, see above; run again to retry them"

# The release may have been replaced while we were downloading it.
[[ "$(current_release)" == "$release" ]] || error_exit "GenBank moved on from release $release during the download, start again"

log_message "Done with download"
