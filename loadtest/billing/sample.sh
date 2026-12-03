#!/usr/bin/env bash
#
# 부하 시험 환경의 RDS 에 같은 질의를 1초마다 보내, 돌아온 줄의 숫자를 지우고 같은 모양끼리 센다. 많이 잡힌 순으로 15줄을 낸다.
# 질의를 주지 않으면 실행 중인 쿼리를 떠, 시간을 많이 쓰는 쿼리를 찾는다. performance_schema 가 꺼져 있어도 쓸 수 있다.
# 락 대기를 뜰 때처럼 다른 질의를 주면 그 결과를 센다.
#
#   AWS_PROFILE=<프로필> loadtest/billing/sample.sh [초] [질의]      기본 180초
#
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"

secs="${1:-180}"
query="${2:-SELECT LEFT(REGEXP_REPLACE(info, '[[:space:]]+', ' '), 90) FROM information_schema.processlist WHERE command <> 'Sleep' AND info IS NOT NULL AND info NOT LIKE '%processlist%'}"
remote "$(instance app)" $((secs + 300)) "set -euo pipefail
$DB_ENV
for i in \$(seq 1 $secs); do
  mysql -N <<'LTSQL' || true
$query
LTSQL
  sleep 1
done | sed -E 's/[0-9]+/N/g' | sort | uniq -c | sort -rn | head -15"
