#!/usr/bin/env bash
# Locates the staged GitHub release for $RELEASE_TAG (created by the staging
# pipeline), verifies it was built from a commit that is an ancestor of
# $GITHUB_SHA (main), and optionally promotes it to latest.
#
# Usage:
#   staged-release.sh preflight   fail early if no staged release can be promoted
#   staged-release.sh promote     publish the staged release as latest
#
# Expects RELEASE_TAG (from resolve-version.sh), GITHUB_REPOSITORY, GITHUB_SHA,
# and GH_TOKEN in the environment, plus a full-history checkout for git checks.
set -euo pipefail

mode="${1:-}"
if [ "$mode" != "preflight" ] && [ "$mode" != "promote" ]; then
  echo "usage: $0 preflight|promote" >&2
  exit 2
fi
if [ -z "${RELEASE_TAG:-}" ]; then
  echo "::error::RELEASE_TAG is not set; run resolve-version.sh first."
  exit 1
fi

release=$(gh api "repos/$GITHUB_REPOSITORY/releases?per_page=100" \
  --jq '.[] | select(.tag_name == env.RELEASE_TAG) | "\(.id) \(.draft) \(.target_commitish)"' \
  | tail -n 1)
if [ -z "$release" ]; then
  echo "::error::No staged release exists for $RELEASE_TAG. Run the staging release pipeline first."
  exit 1
fi
read -r release_id is_draft target <<< "$release"

if git rev-parse -q --verify "refs/tags/$RELEASE_TAG" >/dev/null; then
  target_sha=$(git rev-list -n 1 "refs/tags/$RELEASE_TAG")
else
  target_sha=$(git rev-parse -q --verify "${target}^{commit}" 2>/dev/null || true)
fi
if [ -z "${target_sha:-}" ]; then
  echo "::error::Staged release $RELEASE_TAG targets '$target', which is not a known commit."
  exit 1
fi
if ! git merge-base --is-ancestor "$target_sha" "$GITHUB_SHA"; then
  echo "::error::Staged commit $target_sha is not an ancestor of $GITHUB_SHA. Merge staging into main before releasing."
  exit 1
fi

if [ "$mode" = "preflight" ]; then
  echo "Staged release $RELEASE_TAG ($release_id) targets $target_sha, which is included in $GITHUB_SHA."
  exit 0
fi

assets=$(gh api "repos/$GITHUB_REPOSITORY/releases/$release_id" --jq '.assets[].name')
if ! grep -qx 'app-github-release.apk' <<< "$assets"; then
  echo "::error::Staged release $RELEASE_TAG has no app-github-release.apk asset."
  exit 1
fi

gh api -X PATCH "repos/$GITHUB_REPOSITORY/releases/$release_id" \
  -F draft=false \
  -F prerelease=false \
  -f make_latest=true \
  -f name="$RELEASE_TAG"

if [ "$is_draft" = "true" ]; then
  echo "Published $RELEASE_TAG as latest from staged commit $target_sha."
else
  echo "Release $RELEASE_TAG was already published; marked it latest."
fi
