#!/bin/bash
#
# Rebuild the gbk_* blast databases from the current GenBank release.
#
# Does nothing when that release is already published; GENBANK_FORCE=1 rebuilds
# it anyway. After a failure, run it again: files already parsed are kept.
#
set -euo pipefail
cd "$(dirname "$0")"
source ./config.sh

mkdir -p "$GENBANK_WORK_DIR"
exec 9> "$GENBANK_WORK_DIR/lock"
flock -n 9 || error_exit "another GenBank rebuild is using $GENBANK_WORK_DIR"

release=$(current_release) || error_exit "could not read the release number from $GENBANK_URL"
[[ -n "$release" ]] || error_exit "the release number at $GENBANK_URL is empty"

if [[ -z "${GENBANK_FORCE:-}" && -f "$PUBLISHED_RELEASE_FILE" && "$(cat "$PUBLISHED_RELEASE_FILE")" == "$release" ]]; then
    log_message "GenBank release $release is already published, nothing to do"
    exit 0
fi

log_message "Rebuilding the GenBank databases from release $release"
./downloadGenBank.sh
./convertGenBank.sh
./pushGenBank.sh
log_message "Finished GenBank release $release"
