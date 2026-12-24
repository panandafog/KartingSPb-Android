#!/usr/bin/env bash
set -euo pipefail

# The initial 0.1.0 APK shipped with code 1. Subsequent versions sort numerically.
version_code() {
    local pattern='^(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})$'
    if [[ ! $1 =~ $pattern ]]; then
        echo 'Use X.Y.Z with components between 0 and 999 and no leading zeros.' >&2
        return 1
    fi
    echo "$((BASH_REMATCH[1] * 1000000 + BASH_REMATCH[2] * 1000 + BASH_REMATCH[3]))"
}

version=$1
code=$(version_code "$version")
if ! grep -Fxq "kartingVersion=$version" gradle.properties ||
    ! grep -Fxq "kartingVersionCode=$code" gradle.properties; then
    echo "Expected $version ($code) in gradle.properties. Merge the version bump before releasing." >&2
    exit 1
fi
repo=${GITHUB_REPOSITORY:?}
latest=$(gh api "repos/$repo/releases/latest" --jq .tag_name)
previous=$(version_code "${latest#v}")
if ((code <= previous)); then
    echo "Version must be newer than $latest." >&2
    exit 1
fi
# Include both tags without a release and releases left in draft after an upload error.
existing=$(gh api "repos/$repo/git/matching-refs/tags/v$version" --jq '.[].ref')
releases=$(gh api --paginate "repos/$repo/releases?per_page=100" --jq '.[].tag_name')
if grep -Fxq "refs/tags/v$version" <<< "$existing" || grep -Fxq "v$version" <<< "$releases"; then
    echo "Tag or release v$version already exists. Inspect it before retrying." >&2
    exit 1
fi
echo "version=$version"
echo "code=$code"
echo "previous=$latest"
