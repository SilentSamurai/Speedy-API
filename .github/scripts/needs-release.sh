#!/bin/bash
#
# Tells the release workflow whether the checked-out commit has anything that is not released yet.
# Writes release=true to $GITHUB_OUTPUT if so. Needs the full history and all tags.

set -euo pipefail

LAST_TAG=$(git for-each-ref --sort=-creatordate --count=1 --format='%(refname:short)' 'refs/tags/v[0-9]*')

if [[ -n "$LAST_TAG" ]]; then
    # A tag is on a commit of its own that sets the version. The commit of main before it is what was released.
    RELEASED=$(git merge-base "$LAST_TAG" HEAD)

    # Keep these the same as paths-ignore in release.yml
    CHANGED=$(git diff --name-only "$RELEASED" HEAD -- . \
        ':(exclude)docs' ':(exclude)k6-load-test' ':(exclude).github' ':(exclude,glob)**/*.md')
    if [[ -z "$CHANGED" ]]; then
        echo "::notice::Not released: nothing but docs changed since $LAST_TAG, if anything."
        exit 0
    fi
fi

echo "Merged since ${LAST_TAG:-the start}:"
git log --first-parent --format='  %h %s' ${LAST_TAG:+"$RELEASED.."}HEAD
echo "release=true" >> "$GITHUB_OUTPUT"
