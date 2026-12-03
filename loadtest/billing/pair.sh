#!/usr/bin/env bash
#
# PR 하나의 효과를 병합 직전 커밋과 병합 커밋의 한 쌍으로 잴 때, 쌍이 깨끗한지 먼저 본다.
# 두 커밋과 GHCR 이미지가 있는지, 두 커밋 사이에 바뀐 파일과 마이그레이션을 낸다. 사이에는 그 PR 의 파일만 있어야 한다.
#
#   AWS_PROFILE=<프로필> loadtest/billing/pair.sh <PR 번호>
#
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"

pr="${1:?PR 번호를 준다}"
git -C "$ROOT" fetch -q origin develop
# 부하 시험을 돌리는 WSL 에는 gh 가 없어 develop 의 병합 커밋 메시지로 찾는다
merge=$(git -C "$ROOT" log origin/develop --merges -1 --format=%H --grep="^Merge pull request #$pr from ")
[ -n "$merge" ] || die "PR #$pr 의 병합 커밋이 develop 에 없다. 아직 병합되지 않았다"
before=$(git -C "$ROOT" rev-parse "$merge^1")

image() {
  local rc=0
  image_exists "$1" || rc=$?
  case "$rc" in 0) echo "있음" ;; 1) echo "없음(이미지 공개 Actions 를 본다)" ;; *) echo "확인 실패" ;; esac
}

echo "병합 직전: $before  $(git -C "$ROOT" log -1 --format=%s "$before" | cut -c1-70)"
echo "  이미지: $(image "$before")"
echo "병합 커밋: $merge  $(git -C "$ROOT" log -1 --format=%s "$merge" | cut -c1-70)"
echo "  이미지: $(image "$merge")"
echo
echo "두 커밋 사이에 바뀐 파일:"
git -C "$ROOT" diff --stat "$before" "$merge" | tail -n 20
echo
echo "마이그레이션 변경:"
git -C "$ROOT" diff --name-only "$before" "$merge" -- src/main/resources/db | sed 's/^/  /'
