#!/usr/bin/env bash
# Resolves the release tag from the single-sourced app version and finds the
# previous release tag, exporting both to $GITHUB_ENV for later steps.
set -euo pipefail

build_file="app/build.gradle.kts"
version=$(sed -nE 's/^val appVersionName = "([0-9]+\.[0-9]+\.[0-9]+)"$/\1/p' "$build_file" | head -n 1)
if [ -z "$version" ]; then
  echo "::error::Could not read appVersionName from $build_file"
  exit 1
fi

tag="v$version"
# Sort tags by version, newest first. Exclude the tag for the current version
# so re-running a release still compares against the previous release.
previous_tag=$(git tag -l 'v*' --sort=-v:refname | grep -vxF -- "$tag" | head -n 1 || true)

{
  echo "RELEASE_TAG=$tag"
  echo "PREVIOUS_TAG=$previous_tag"
} >> "$GITHUB_ENV"

echo "Version $version -> tag $tag (previous: ${previous_tag:-none})"
