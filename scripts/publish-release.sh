#!/usr/bin/env bash
set -euo pipefail

repo=${GITHUB_REPOSITORY:?}
tag="v${VERSION:?}"
[[ $repo == panandafog/KartingSPb-Android && ${GITHUB_REF:?} == refs/heads/main ]]
# Approval may have taken hours. Recheck the version, commit and tag before writing.
bash scripts/release-version.sh "$VERSION"
if [[ $(gh api "repos/$repo/commits/main" --jq .sha) != "$GITHUB_SHA" ]]; then
    echo "main has moved. Start a new release run." >&2
    exit 1
fi

cd signed
# Keep the README's /releases/latest/download URL valid across versions.
apk="KartingSPb-arm64-v8a.apk"
sha=$(sha256sum "$apk" | cut -d' ' -f1)
printf '%s  %s\n' "$sha" "$apk" | cmp - "$apk.sha256"
{
    printf '%s\n\n' 'Android 9+ · ARM64 (arm64-v8a)'
    if [[ -n ${NOTES:-} ]]; then printf '%s\n\n' "$NOTES"; fi
    printf '[Changes since %s](https://github.com/%s/compare/%s...%s)\n\n' "$PREVIOUS" "$repo" "$PREVIOUS" "$tag"
    printf 'APK SHA-256 %s\n' "$sha"
} > notes.md

gh release create "$tag" -R "$repo" --draft --target "$GITHUB_SHA" \
    --title "Karting SPb for Android $VERSION" --notes-file notes.md "$apk" "$apk.sha256"
# A failed or partial upload must never become the latest public release.
gh release view "$tag" -R "$repo" --json isDraft,targetCommitish,assets | \
    jq -e --arg sha "$GITHUB_SHA" --arg name "$apk" --arg digest "sha256:$sha" \
        --arg checksum "sha256:$(sha256sum "$apk.sha256" | cut -d' ' -f1)" '
        .isDraft and .targetCommitish == $sha and (.assets | length == 2) and
        all(.assets[]; .state == "uploaded") and
        any(.assets[]; .name == $name and .digest == $digest) and
        any(.assets[]; .name == ($name + ".sha256") and .digest == $checksum)'
gh release edit "$tag" -R "$repo" --draft=false --latest | tee -a "$GITHUB_STEP_SUMMARY"
