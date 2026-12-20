#!/usr/bin/env bash
# Publish this repository to GitHub and attach the signed APK to a release.
#
#   GITHUB_TOKEN=ghp_xxx scripts/publish.sh <owner> [repo] [apk-path]
#
# Needs a token with `repo` scope (classic) or Contents+Administration write on
# the target (fine-grained). The token is passed as an argument to git/curl and
# is never written to .git/config or to disk.
set -euo pipefail

owner=${1:?usage: GITHUB_TOKEN=... scripts/publish.sh <owner> [repo] [apk]}
repo=${2:-cockpit-pocket}
apk=${3:-}
tag=$(git describe --tags --abbrev=0)
token=${GITHUB_TOKEN:?set GITHUB_TOKEN first}

api=https://api.github.com
auth=(-H "Authorization: Bearer $token" -H "Accept: application/vnd.github+json")

echo "==> ensuring repository $owner/$repo"
if ! curl -fsS "${auth[@]}" "$api/repos/$owner/$repo" >/dev/null 2>&1; then
  curl -fsS "${auth[@]}" -X POST "$api/user/repos" \
    -d "{\"name\":\"$repo\",\"description\":\"Cockpit Tools 的 Android 移植版：本机 OpenAI 兼容接口\",\"private\":false}" >/dev/null
  echo "    created"
else
  echo "    exists"
fi

echo "==> pushing $tag and the current branch"
git push "https://x-access-token:$token@github.com/$owner/$repo.git" HEAD:refs/heads/main
git push "https://x-access-token:$token@github.com/$owner/$repo.git" "refs/tags/$tag"

if [ -n "$apk" ]; then
  [ -f "$apk" ] || { echo "APK not found: $apk" >&2; exit 1; }
  echo "==> uploading $(basename "$apk") to release $tag"
  if ! curl -fsS "${auth[@]}" "$api/repos/$owner/$repo/releases/tags/$tag" >/dev/null 2>&1; then
    body=$(python3 - "$tag" <<'PY'
import json,sys
notes=open('CHANGELOG.md',encoding='utf-8').read().split('\n## ',1)[0]
print(json.dumps({"tag_name":sys.argv[1],"name":sys.argv[1],"body":notes}))
PY
)
    curl -fsS "${auth[@]}" -X POST "$api/repos/$owner/$repo/releases" -d "$body" >/dev/null
  fi
  id=$(curl -fsS "${auth[@]}" "$api/repos/$owner/$repo/releases/tags/$tag" |
       python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])')
  curl -fsS "${auth[@]}" -H "Content-Type: application/vnd.android.package-archive" \
    --data-binary "@$apk" \
    "https://uploads.github.com/repos/$owner/$repo/releases/$id/assets?name=$(basename "$apk")" >/dev/null
  echo "    done"
fi

echo "published: https://github.com/$owner/$repo/releases/tag/$tag"
