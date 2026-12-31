#!/bin/bash
# 在持有原签名的本机发布，不向 GitHub 上传密钥。
set -euo pipefail
cd "$(dirname "$0")"
repo="sandrobina99-cpu/njust-course-lab"
version="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' app/AndroidManifest.xml)"
code="$(sed -n 's/.*android:versionCode="\([0-9]*\)".*/\1/p' app/AndroidManifest.xml)"
[[ "$version" =~ ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ && "$code" =~ ^[1-9][0-9]*$ ]]
tag="v$version"
if [[ "$(git branch --show-current)" != main || -n "$(git status --porcelain)" ]]; then
  echo "请在 main 分支上提交本次版本的改动后再发布。" >&2
  exit 1
fi
test -s release-notes.txt
[[ "$(git remote get-url origin)" = "https://github.com/$repo.git" ]] || {
  echo "当前远程仓库与应用的发布地址不一致。" >&2
  exit 1
}
grep -Fq "REPO = \"$repo\"" app/java/com/sol/coursetable/UpdateClient.java
gh auth status --active --hostname github.com >/dev/null
previous="$(gh api "repos/$repo/releases" --jq '[.[] | select(.draft == false and .prerelease == false) | .assets[].name | select(startswith("NJKYS-") and endswith(".apk")) | split("-")[-1] | split(".")[0] | tonumber] | max // 0')"
if (( code <= previous )); then
  echo "versionCode 必须高于已发布版本 $previous" >&2
  exit 1
fi
./tests/check-update.sh
RELEASE=1 ./build.sh
apk="NJKYS-$version-$code.apk"
cp build/CourseTable.apk "build/$apk"
(cd build && shasum -a 256 "$apk" > SHA256SUMS)
python3 - "$repo" "$tag" "$apk" <<'PYTHON'
import json, sys
from pathlib import Path
repo, tag, name = sys.argv[1:]
url = f"https://github.com/{repo}/releases/download/{tag}/{name}"
data = dict(tag_name=tag, draft=False, prerelease=False,
            body=Path("release-notes.txt").read_text(encoding="utf-8").strip(),
            assets=[dict(name=name, browser_download_url=url, size=(Path("build") / name).stat().st_size)])
Path("build/update.json").write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
PYTHON
git push origin main
if ! git show-ref --verify --quiet "refs/tags/$tag"; then
  git tag "$tag"
fi
test "$(git rev-parse "$tag^{commit}")" = "$(git rev-parse HEAD)"
git push origin "refs/tags/$tag"
gh release create "$tag" -R "$repo" "build/$apk" build/SHA256SUMS build/update.json \
  --title "南理课研所 $tag" --notes-file release-notes.txt --verify-tag --latest
