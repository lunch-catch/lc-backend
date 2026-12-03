#!/usr/bin/env bash
#
# 회차 구간의 경고와 오류 로그를 이벤트 접두사로 골라 수준, 이벤트, 예외 종류마다 센다. 많은 순으로 낸다.
# run 은 그 도메인의 접두사(ADSERVING_)만 센다. 퍼널 기록(ANALYTICS_)이나 정산(BILLING_)의 경고는 이것으로 본다.
# 예외 종류는 로그의 exceptionType 값이다. 교착 상태(CannotAcquireLockException)와 쿼리 시간 초과(QueryTimeoutException)를 가른다.
#
#   AWS_PROFILE=<프로필> loadtest/billing/warnings.sh <시작 ms> <끝 ms> <이벤트 접두사>
#   AWS_PROFILE=<프로필> loadtest/billing/warnings.sh 1764650000000 1764650600000 ANALYTICS_
#
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"

start="${1:?시작 ms 를 준다}"
end="${2:?끝 ms 를 준다}"
prefix="${3:?이벤트 접두사를 준다. 예: ANALYTICS_}"

# 고르는 조건은 common.sh 의 WARNINGS_PY 와 같고 예외 종류를 더 나눈다
IFS= read -r -d '' PY <<'PY' || true
import json, sys, urllib.parse, urllib.request
prefix, s, e = sys.argv[1], int(sys.argv[2]) // 1000, int(sys.argv[3]) // 1000
expr = ('sum by (level, ev, ex) (count_over_time({container=~"lunchcatch.*", role=~"app|batch"} |~ "event=%s"'
        ' | json | level=~"WARN|ERROR" | regexp "event=(?P<ev>[A-Z_]+)" | regexp "exceptionType=(?P<ex>[A-Za-z.]+)" [%ds]))') % (prefix, max(e - s, 1))
u = 'http://localhost:3100/loki/api/v1/query?' + urllib.parse.urlencode({'query': expr, 'time': e})
rows = [(x['metric'].get('level', '-'), x['metric'].get('ev', '-'), x['metric'].get('ex', '-'), int(float(x['value'][1])))
        for x in json.load(urllib.request.urlopen(u))['data']['result']]
for level, ev, ex, n in sorted(rows, key=lambda r: (-r[3], r[0], r[1], r[2])):
    print(level, ev, ex, n)
if not rows:
    print('없음')
PY

remote "$(instance monitoring)" 120 "cat > /tmp/lt-billing-warnings.py <<'PY'
$PY
PY
python3 /tmp/lt-billing-warnings.py $prefix $start $end"
