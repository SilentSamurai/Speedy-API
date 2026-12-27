#!/bin/bash
#
# Sets the version of the next release in every pom.xml.
#
#   major.minor  comes from the root pom.xml. Only people change it.
#   patch        is one more than the highest v<major>.<minor>.* tag, so every release raises it by itself.
#
# After a change to a new major or minor, such as 3.2.0, there is no tag for it yet and the version in pom.xml is
# released as it stands.
#
# Usage: update-patch-version.sh [--dry-run]     --dry-run prints the version and changes nothing

set -euo pipefail

ARTIFACT_ID="speedy-api-parent"
ATTEMPTS=4
RETRY_DELAY="${RETRY_DELAY:-10}"

DRY_RUN=false
if [[ "${1:-}" == "--dry-run" ]]; then
    DRY_RUN=true
elif [[ $# -gt 0 ]]; then
    echo "❌ Unknown argument: $1" >&2
    exit 2
fi

cd "$(dirname "$0")"

# Runs a command again when it fails, for short network failures. Its error output stays visible.
retry() {
    local attempt
    for ((attempt = 1; attempt <= ATTEMPTS; attempt++)); do
        if "$@"; then
            return 0
        fi
        echo "⚠️  Attempt $attempt of $ATTEMPTS failed: $*" >&2
        if ((attempt < ATTEMPTS)); then
            sleep "$((RETRY_DELAY * attempt))"
        fi
    done
    return 1
}

# === MAJOR AND MINOR: FROM pom.xml ===
# Read without Maven, which would have to download a plugin first.
POM_VERSION=$(sed -n "/<artifactId>$ARTIFACT_ID<\/artifactId>/,/<\/version>/s:.*<version>\(.*\)</version>.*:\1:p" pom.xml)

NUMBER='(0|[1-9][0-9]*)'
if [[ ! "$POM_VERSION" =~ ^$NUMBER\.$NUMBER\.$NUMBER(-SNAPSHOT)?$ ]]; then
    echo "❌ The version in pom.xml must look like 3.1.0 or 3.1.0-SNAPSHOT, but is: '$POM_VERSION'" >&2
    exit 1
fi
MAJOR="${BASH_REMATCH[1]}"
MINOR="${BASH_REMATCH[2]}"
PATCH="${BASH_REMATCH[3]}"
echo "Version in pom.xml: $POM_VERSION"

# === PATCH: FROM THE RELEASE TAGS ===
# If the tags cannot be read, stop. A guessed version could be one that is already published.
if ! TAGS=$(retry git ls-remote --tags --refs origin "refs/tags/v$MAJOR.$MINOR.*"); then
    echo "❌ Could not read the release tags" >&2
    exit 1
fi
LAST_PATCH=$(sed -nE "s:.*refs/tags/v$MAJOR\.$MINOR\.$NUMBER\$:\1:p" <<< "$TAGS" | sort -n | tail -n 1)

if [[ -n "$LAST_PATCH" ]]; then
    echo "Last release: $MAJOR.$MINOR.$LAST_PATCH"
    if ((LAST_PATCH >= PATCH)); then
        PATCH=$((LAST_PATCH + 1))
    fi
else
    echo "No release of $MAJOR.$MINOR yet"
fi

NEW_VERSION="$MAJOR.$MINOR.$PATCH"
echo "Next version: $NEW_VERSION"

if [[ "$DRY_RUN" == true ]]; then
    exit 0
fi

# === SET THE VERSION IN ALL MODULES ===
if ! retry mvn --no-transfer-progress --batch-mode versions:set \
    -DnewVersion="$NEW_VERSION" -DprocessAllModules=true -DgenerateBackupPoms=false; then
    echo "❌ Could not set the version in the pom.xml files" >&2
    exit 1
fi
echo "✅ All modules set to $NEW_VERSION"

# Later workflow steps read the version from here
if [[ -n "${GITHUB_OUTPUT:-}" ]]; then
    echo "version=$NEW_VERSION" >> "$GITHUB_OUTPUT"
fi
