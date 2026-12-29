#!/usr/bin/env bash
#
# lc-infra 의 member-env.sh 로 띄운 부하 시험 환경에서 00:00 묶음 캠페인 네 단계를 잰다(#1592).
# 조건과 통과 기준은 docs/design/campaign/loadtest/묶음_캠페인_네_단계_부하_시험_결과.md 가 갖는다.
# 요청을 보내는 시험이 아니라 묶음을 한 번 돌려 단계 행을 읽는 시험이라 k6 와 공통의 version 흐름을 쓰지 않는다.
#
#   AWS_PROFILE=<프로필> loadtest/campaign/run.sh switch <sha> [--fresh-db] [...]   앱과 배치를 그 커밋 이미지로 다시 띄운다. 선택지는 광고 서빙의 switch 와 같다
#   AWS_PROFILE=<프로필> loadtest/campaign/run.sh reset                              데이터베이스를 다시 만들고 Valkey 를 비운다
#   AWS_PROFILE=<프로필> loadtest/campaign/run.sh prepare <규모> <오류 비율>          시험 데이터를 넣고 그날 00:00 묶음을 다시 돌려 네 단계가 끝날 때까지 기다린다
#   AWS_PROFILE=<프로필> loadtest/campaign/run.sh steps <규모> <오류 비율>            네 단계 행을 읽어 걸린 시간과 처리 건수를 보이고 유효 회차인지 가른다
#   AWS_PROFILE=<프로필> loadtest/campaign/run.sh run <규모> <오류 비율>              prepare 와 steps 를 잇는다. 앞에 EBS 대역폭 잔고를 점검한다
#
# 점주 캠페인 API 시험(#1593)은 k6 로 요청을 보낸다. 조건과 통과 기준은 점주_캠페인_API_부하_시험_결과.md 가 갖는다. 순서는 reset, owner-run 이다.
#
#   AWS_PROFILE=<프로필> loadtest/campaign/run.sh owner-seed                        점주 시험 데이터를 넣고 포스터 이미지를 S3 에 올린다
#   AWS_PROFILE=<프로필> loadtest/campaign/run.sh owner-run <이름>                  owner-seed 뒤 정상 부하와 동시 요청을 이어서 돌고 캡처한다
#
# 한 회차의 순서는 reset, run 이다. 환경 한 벌에서 돌 회차 수와 캡처 시점은 결과 문서 7장이 갖는다.
# 규모는 1000 또는 10000, 오류 비율은 0, 0.001, 0.01 이다.
# 시드 생성기와 읽기 쿼리는 이 작업 트리의 파일을 원격 명령에 실어 보낸다. 저장소에 올리지 않은 채로 잰다.
# 그래서 재기 전에 도구 파일을 커밋하고 그 해시를 결과 문서의 측정 환경에 적는다.
# 영업일은 실행 시점의 한국 오늘이다. 재실행 API 가 그 날짜로 도므로 시드와 재실행 사이에 00:00(KST)을 넘기지 않는다.
set -euo pipefail

LOCAL=""
[ "${1:-}" = --local ] && { LOCAL=1; shift; }
[ -z "$LOCAL" ] || { echo "ERROR: 캠페인 시험은 부하 시험 환경에서만 돈다" >&2; exit 1; }
DOMAIN_EVENT_PREFIX=CAMPAIGN_
. "$(dirname "$0")/../lib/common.sh"

# gen_data.py 의 B + 1 이다. 재실행 API 를 부르는 관리자 번호다
ADMIN_ID=50000001
# 네 단계가 모두 끝나기를 기다리는 상한(초)이다. 로컬 합계가 10,000건에 약 68초라 넉넉히 준다
WAIT_SECONDS=900
STEP_JOBS='CAMPAIGN_END_EXPIRED CAMPAIGN_START_SCHEDULED CAMPAIGN_STORE_SUMMARY CAMPAIGN_APPLY_PENDING_BUDGET'

# 이 작업 트리의 파일을 원격에 그대로 풀어 놓는 명령이다
ship() {
  local f
  for f in "$@"; do
    printf 'mkdir -p %q && echo %s | base64 -d > %q\n' "$(dirname "$f")" "$(base64 < "$ROOT/$f" | tr -d '\n')" "$f"
  done
}

check_args() {
  case "${1:-}" in 1000|10000) ;; *) die "규모는 1000 또는 10000 이다: ${1:-}" ;; esac
  case "${2:-}" in 0|0.001|0.01) ;; *) die "오류 비율은 0, 0.001, 0.01 가운데 하나다: ${2:-}" ;; esac
}

#
# 배치 서버 안에서 그날 00:00 묶음을 다시 돌리고 네 단계의 행이 닫힐 때까지 기다린다.
# ALB 로 부르면 요청용 시간 제한(쿼리 5초)에 걸려, 부하 생성기에서 배치 서버로는 보안 그룹이 닫혀 있어 배치 서버의 localhost 로 부른다(광고 서빙 prepare 와 같다).
# 정산과 광고 서빙 여섯 단계는 이 시험의 데이터로 준비하지 않아 실패할 수 있어 묶음 행의 상태는 보지 않고 네 단계 행만 본다.
# 인자는 앱 주소, 영업일, 기다릴 초, 관리자 번호다. JWT_SECRET 은 환경 변수로 받는다(인자는 프로세스 목록에 보인다)
#
IFS= read -r -d '' RETRY_PY <<'PY' || true
import base64, hashlib, hmac, json, os, sys, time, urllib.error, urllib.request
base, day, wait, admin = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4])
JOBS = {'CAMPAIGN_END_EXPIRED', 'CAMPAIGN_START_SCHEDULED', 'CAMPAIGN_STORE_SUMMARY', 'CAMPAIGN_APPLY_PENDING_BUDGET'}
def b64(b):
    return base64.urlsafe_b64encode(b).rstrip(b'=').decode()
now = int(time.time())
head = b64(json.dumps({'alg': 'HS256', 'typ': 'JWT'}).encode())
body = b64(json.dumps({'sub': str(admin), 'role': 'SUPER_ADMIN', 'iat': now, 'exp': now + 3600}).encode())
sig = b64(hmac.new(os.environ['JWT_SECRET'].encode(), f'{head}.{body}'.encode(), hashlib.sha256).digest())
cookie = f'adminAccessToken={head}.{body}.{sig}'
def call(method, path):
    req = urllib.request.Request(base + path, method=method, headers={'Cookie': cookie})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, r.read()
    except urllib.error.HTTPError as e:
        return e.code, e.read()
    except OSError as e:
        return 0, str(e).encode()
def items(raw):
    try:
        return json.loads(raw).get('data', {}).get('items', []) or []
    except ValueError:
        return []
st, raw = call('POST', f'/v1/admin/batch-executions/DAILY_0000/{day}:retry')
if st != 202:
    print(f'prepare-failed 재실행 접수 실패: {st} {raw[:200]!r}')
    sys.exit(1)
seen = {}
for waited in range(2, wait + 2, 2):
    time.sleep(2)
    st, raw = call('GET', f'/v1/admin/batch-executions?from={day}&to={day}')
    rows = items(raw) if st == 200 else []
    seen = {r.get('jobName'): r.get('status') for r in rows if r.get('jobName') in JOBS}
    if len(seen) == len(JOBS) and all(s in ('SUCCESS', 'FAILED') for s in seen.values()):
        print(f'네 단계가 끝났다({waited}초) {seen}')
        sys.exit(0)
print(f'prepare-failed {wait}초 안에 네 단계가 끝나지 않았다: {seen}')
sys.exit(1)
PY

# 단계 행과 확인 건수(표준 입력)를 읽어 보이고 유효 회차인지 가른다. 인자는 규모와 오류 비율이다
# 묶음 단계는 처리 건수를 processed_count 에 남기지 않아(DailyJob.run 이 void 다) 단계가 바꾼 행을 DB 에서 센 값(CHECK_ 줄)으로 견준다
IFS= read -r -d '' STEPS_PY <<'PY' || true
import sys
scale, ratio = int(sys.argv[1]), float(sys.argv[2])
rows = [l.split('	') for l in sys.stdin.read().splitlines() if l.strip()]
k = scale // 1000
errors = int(scale * ratio + 0.5)
# 단계, 확인 이름, 기대하는 확인 건수의 범위다(결과 문서 4절)
# 종료는 END_ACTIVE 150 + END_SCHEDULED 50, 시작은 START_PLAIN 100 + START_REPLACE 100 이고 1,000건 규모 기준이다
# 가게 요약은 시작일이 오늘이 아닌 ACTIVE(RUNNING 350 + PENDING_BUDGET 100)만 센다. 시작 단계가 켠 캠페인은 시작 단계가 이미 요약을 만든다
# 하루 예산 변경은 예약 100건이 모두 적용되면 남은 예약이 0 이라 적용 건수를 100 - 남은 수로 낸다
# 오류 캠페인은 RUNNING, START_PLAIN, START_REPLACE 에서만 나와 시작과 가게 요약은 오류만큼 덜 처리할 수 있다
expect = {'CAMPAIGN_END_EXPIRED': ('CHECK_END', 200 * k, 200 * k),
          'CAMPAIGN_START_SCHEDULED': ('CHECK_START', 200 * k - errors, 200 * k),
          'CAMPAIGN_STORE_SUMMARY': ('CHECK_SUMMARY', 450 * k - errors, 450 * k),
          'CAMPAIGN_APPLY_PENDING_BUDGET': ('CHECK_BUDGET_LEFT', 100 * k, 100 * k)}
problems = []
got = {r[0]: r for r in rows if r[0].startswith('CAMPAIGN_')}
checks = {r[0]: int(r[1]) for r in rows if r[0].startswith('CHECK_')}
print('%-32s %-8s %4s %6s %8s %10s' % ('단계', '상태', '세대', '재실행', '확인', '걸린 ms'))
total = 0
for job, (check, low, high) in expect.items():
    r = got.get(job)
    if r is None:
        problems.append(f'{job} 행이 없다')
        continue
    if check not in checks:
        problems.append(f'{job} 의 확인 건수 {check} 를 읽지 못했다')
        continue
    status, attempt, retry, ms = r[1], int(r[2]), int(r[3]), int(r[5])
    count = 100 * k - checks[check] if check == 'CHECK_BUDGET_LEFT' else checks[check]
    print('%-32s %-8s %4d %6d %8d %10d' % (job, status, attempt, retry, count, ms))
    total += max(ms, 0)
    if status != 'SUCCESS':
        problems.append(f'{job} 상태가 {status} 다. 사유: {r[8]}')
    if attempt != 1 or retry != 0:
        problems.append(f'{job} 가 이어받기나 재실행을 거쳤다(세대 {attempt}, 재실행 {retry})')
    if not low <= count <= high:
        problems.append(f'{job} 확인 건수 {count} 가 기대 {low} ~ {high} 밖이다')
# 오류 캠페인 하나는 시작이나 가게 요약 한쪽에서만 빠지므로 두 부족분의 합이 오류 수와 같아야 한다
if 'CHECK_START' in checks and 'CHECK_SUMMARY' in checks:
    lost = (200 * k - checks['CHECK_START']) + (450 * k - checks['CHECK_SUMMARY'])
    if lost != errors:
        problems.append(f'시작과 가게 요약의 부족분 합 {lost} 이 오류 캠페인 {errors} 와 다르다')
print('합계 %d ms (%.1f초)' % (total, total / 1000))
if problems:
    print('INVALID 이 회차는 무효다:')
    for p in problems:
        print('  - ' + p)
    sys.exit(1)
print('VALID')
PY

seed() {
  check_args "$1" "$2"
  step seed
  remote "$(instance app)" 900 "set -euo pipefail
$DB_ENV
rm -rf /tmp/lt && mkdir -p /tmp/lt && cd /tmp/lt
$(ship loadtest/campaign/gen_data.py)
docker run --rm -v /tmp/lt:/w python:3.12-slim python /w/loadtest/campaign/gen_data.py --date \"\$D\" --scale $1 --error-ratio $2 > seed.sql
# 앞 회차의 단계 행이 남으면 재실행이 그 단계를 건너뛰거나 곧바로 끝난 것으로 읽는다
mysql -e \"delete from batch_execution_log where business_date = '\$D' and job_name like 'CAMPAIGN\\_%';\"
mysql < seed.sql
mysql -N -e \"select 'campaign', status, count(*) from campaign where campaign_id between 50000001 and 50999999 group by status;
select 'store', count(*) from store where store_id between 50000001 and 50999999;
select 'batch', job_name, status from batch_execution_log where business_date = '\$D' and job_name = 'DAILY_0000';\""
}

# 회차 앞의 점검이다. DB 의 EBS 대역폭 버스트 잔고가 LT_EBS_MIN 보다 낮으면 시작하지 않는다
ebs_precheck() {
  local since balance
  since=$(date -u -d '-15 minutes' +%FT%TZ 2> /dev/null || date -u -v-15M +%FT%TZ)
  balance=$(aws cloudwatch get-metric-statistics --namespace AWS/RDS --metric-name 'EBSByteBalance%' \
    --dimensions "Name=DBInstanceIdentifier,Value=$PROJECT-db" --start-time "$since" --end-time "$(date -u +%FT%TZ)" \
    --period 300 --statistics Minimum --query 'sort_by(Datapoints,&Timestamp)[-1].Minimum' --output text 2> /dev/null || echo None)
  case "$balance" in
    None|"") die "DB 의 EBS 대역폭 잔고를 읽지 못했다. 잠시 뒤 다시 돌린다" ;;
  esac
  awk -v b="$balance" -v m="$LT_EBS_MIN" 'BEGIN { exit !(b >= m) }' \
    || die "DB 의 EBS 대역폭 잔고가 ${balance}% 로 ${LT_EBS_MIN}% 보다 낮다. 환경을 다시 띄우거나 기다린다"
  echo "precheck EBS 대역폭 잔고 ${balance}%"
}

prepare() {
  local batch
  seed "$1" "$2"
  step retry
  batch=$(instances batch | awk '{print $1}') || die "배치 서버를 찾지 못했다"
  [ -n "$batch" ] || die "떠 있는 배치 서버가 없다"
  out=$(remote "$batch" 1200 "cat > /tmp/lt-retry.py <<'PY'
$RETRY_PY
PY
JWT=\$(docker inspect $PROJECT --format '{{range .Config.Env}}{{println .}}{{end}}' | sed -n 's/^JWT_SECRET=//p')
JWT_SECRET=\"\$JWT\" python3 /tmp/lt-retry.py http://localhost:8080 \$(TZ=Asia/Seoul date +%F) $WAIT_SECONDS $ADMIN_ID") || true
  printf '%s\n' "$out"
  grep -q '네 단계가 끝났다' <<< "$out" && ! grep -q 'prepare-failed' <<< "$out" \
    || die "prepare 가 실패했다. 위의 prepare-failed 줄이 원인이다. 배치 서버의 로그도 본다"
}

# 네 단계 행을 읽어 보이고 유효 회차인지 가른다. 유효 조건은 결과 문서 2.3절이다
steps() {
  local scale="$1" ratio="$2" rows
  check_args "$scale" "$ratio"
  rows=$(remote "$(instance app)" 300 "set -euo pipefail
$DB_ENV
$(ship loadtest/campaign/collect_steps.sql)
{ echo \"SET @d = '\$D';\"; cat loadtest/campaign/collect_steps.sql; } | mysql -N") || die "단계 행을 읽지 못했다"
  # 탭으로 나뉜 줄만 남긴다. 그 서버에 mysql 이미지가 없으면 받는 출력이 섞인다
  rows=$(grep -E '^(CAMPAIGN_|CHECK_)' <<< "$rows" || true)
  python3 -c "$STEPS_PY" "$scale" "$ratio" <<< "$rows"
}

# 점주 시험의 데우기 초다. 광고 서빙의 값을 빌린 잠정 값이다
OWNER_WARMUP_SECONDS=240
OWNER_HOLD=5m
OWNER_IMAGE_KEY=loadtest/campaign/poster.png
OWNER_FILES='loadtest/campaign/owner_groups.json loadtest/campaign/owner_common.js loadtest/campaign/owner_normal.js
loadtest/campaign/owner_conflict.js loadtest/campaign/owner_summary.py loadtest/lib/token.js loadtest/lib/phases.js'

# 포스터 검수가 통과할 글자 없는 400 x 400 흰 PNG 를 만든다
IFS= read -r -d '' PNG_PY <<'PY' || true
import struct, sys, zlib
def chunk(kind, data):
    return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))
size = 400
rows = (b'\x00' + b'\xff' * size * 3) * size
sys.stdout.buffer.write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', size, size, 8, 2, 0, 0, 0))
                        + chunk(b'IDAT', zlib.compress(rows)) + chunk(b'IEND', b''))
PY

owner_seed() {
  step seed
  remote "$(instance app)" 900 "set -euo pipefail
$DB_ENV
rm -rf /tmp/lt && mkdir -p /tmp/lt && cd /tmp/lt
$(ship loadtest/campaign/gen_owner_data.py loadtest/campaign/owner_groups.json)
docker run --rm -v /tmp/lt:/w python:3.12-slim python /w/loadtest/campaign/gen_owner_data.py --date \"\$D\" --image-key $OWNER_IMAGE_KEY > seed.sql
mysql --default-character-set=utf8mb4 < seed.sql
mysql -N -e \"select 'campaign', status, count(*) from campaign where owner_id between 60000001 and 60999999 group by status;\"
BUCKET=\$(echo \"\$ENVS\" | grep '^S3_MEDIA_BUCKET=' | cut -d= -f2-)
python3 - > poster.png <<'PY'
$PNG_PY
PY
aws s3 cp --only-show-errors --region $REGION poster.png \"s3://\$BUCKET/$OWNER_IMAGE_KEY\"
echo poster uploaded"
}

# DB 가 서버를 띄운 뒤로 센 교착과 락 대기 시간 초과의 누적 수다. 앞뒤를 빼 회차의 수를 낸다
owner_lock_counters() {
  remote "$(instance app)" 300 "set -euo pipefail
$DB_ENV
mysql -N -e \"select name, count from information_schema.innodb_metrics where name in ('lock_deadlocks', 'lock_timeouts') order by name;\"" \
    | grep -E '^lock_' || die "DB 의 교착 카운터를 읽지 못했다"
}

# API 서버와 배치 서버의 로그에서 구간마다 교착과 락 대기 시간 초과를 요청별로 센다. 인자는 시작, 정상 부하의 끝, 끝 ms 다
owner_lock_logs() {
  local id apps batches
  apps=$(instances app) || die "API 서버를 찾지 못했다"
  batches=$(instances batch) || die "배치 서버를 찾지 못했다"
  for id in $apps $batches; do
    echo "logs $id"
    remote "$id" 600 "set -euo pipefail
rm -rf /tmp/lt-logs && mkdir -p /tmp/lt-logs && cd /tmp/lt-logs
$(ship loadtest/campaign/owner_deadlocks.py)
docker logs --since $(($1 / 1000)) --until $(($2 / 1000)) $PROJECT 2>&1 | python3 loadtest/campaign/owner_deadlocks.py normal
docker logs --since $(($2 / 1000)) --until $(($3 / 1000 + 1)) $PROJECT 2>&1 | python3 loadtest/campaign/owner_deadlocks.py conflict"
  done
}

# 시험 뒤의 캠페인 상태와 상태 이력을 확인한다. 기대는 owner_verify.py 가 갖는다
owner_verify() {
  remote "$(instance app)" 600 "set -euo pipefail
$DB_ENV
rm -rf /tmp/lt && mkdir -p /tmp/lt && cd /tmp/lt
$(ship loadtest/campaign/owner_verify.py loadtest/campaign/owner_groups.json)
docker run --rm -v /tmp/lt:/w python:3.12-slim python /w/loadtest/campaign/owner_verify.py > verify.sql
mysql -N < verify.sql"
}

owner_run() {
  local name="$1" out ws we ne before after failed
  ebs_precheck
  require_snapshot "$name"
  owner_seed
  before=$(owner_lock_counters)
  step load "$name"
  # 화면에 낸 회차 결과를 파일에도 남긴다
  mkdir -p "$ROOT/build/loadtest-results"
  out="$ROOT/build/loadtest-results/campaign-owner-$name.txt"
  # 저장소에 올리지 않은 채로 재도록 이 작업 트리의 시나리오를 받은 저장소 위에 덮어쓴다(위의 도구 설명)
  # shellcheck disable=SC2086
  loadgen "$LOADGEN_TIMEOUT" "$(ship $OWNER_FILES)
ulimit -n 250000 2> /dev/null || true
rm -f \$OUT/$name-normal.* \$OUT/$name-conflict.*
start=\$(ms)
normal_rc=0
conflict_rc=0
k6 run -q -o experimental-prometheus-rw -o json=\$OUT/$name-normal.json --tag testid=campaign-$name \\
  -e BASE_URL=\"\$BASE_URL\" -e JWT_SECRET=\"\$JWT\" -e WARMUP_SECONDS=$OWNER_WARMUP_SECONDS -e RAMP_UP_SECONDS=$RAMP_SECONDS -e DURATION=$OWNER_HOLD \\
  loadtest/campaign/owner_normal.js > \$OUT/$name-normal.log 2>&1 || normal_rc=\$?
echo \"k6-exit normal \$normal_rc\"
echo \"normal-end \$(ms)\"
# 데워진 서버에서 지연을 재려고 다시 띄우지 않고 잇는다
k6 run -q -o experimental-prometheus-rw -o json=\$OUT/$name-conflict.json --tag testid=campaign-$name-conflict \\
  -e BASE_URL=\"\$BASE_URL\" -e JWT_SECRET=\"\$JWT\" loadtest/campaign/owner_conflict.js > \$OUT/$name-conflict.log 2>&1 || conflict_rc=\$?
echo \"k6-exit conflict \$conflict_rc\"
echo \"window \$start \$(ms)\"
$(hold_line_cmd "\$OUT/$name-normal.log" "$OWNER_WARMUP_SECONDS" "$(( $(k6_seconds "$OWNER_HOLD") * 1000 ))")
for round in normal conflict; do
  echo \"== \$round\"
  python3 loadtest/campaign/owner_summary.py \$OUT/$name-\$round.json
  grep -E '✗|level=error|crossed' \$OUT/$name-\$round.log | head -10 || true
  echo \"\$round unexpected \$(grep -cE 'unexpected api=|mismatch combo=' \$OUT/$name-\$round.log || true)\"
  grep -E 'unexpected api=|mismatch combo=' \$OUT/$name-\$round.log | head -10 || true
done" | tee "$out"
  read -r _ ws we < <(grep -m1 '^window ' "$out" || echo "window 0 0")
  read -r _ ne < <(grep -m1 '^normal-end ' "$out" || echo "normal-end 0")
  [ "$ws" -gt 0 ] && [ "$ne" -gt 0 ] || die "k6 구간(window, normal-end 줄)을 읽지 못했다"
  step verify "$name"
  after=$(owner_lock_counters)
  {
    echo "== 교착과 락 대기 시간 초과(DB 카운터, 회차 앞과 뒤)"
    paste <(echo "$before") <(echo "$after") | awk '{ print $1, $4 - $2 }'
    echo "== 교착과 락 대기 시간 초과(로그, 구간 종류 메서드 경로 건수)"
    owner_lock_logs "$ws" "$ne" "$we"
    echo "== 최종 상태 검증(종류 묶음 확인 위반 바뀜)"
    owner_verify
  } | tee -a "$out"
  # k6 는 판정 기준을 넘으면 99 로 끝난다. 그 밖의 코드는 요청을 다 보내지 못한 것이라 상태 검증이 통과해도 미완료다
  failed=$(grep '^k6-exit ' "$out" | awk '$3 != 0 && $3 != 99 { print $2 "=" $3 }' | tr '\n' ' ')
  [ -z "$failed" ] || echo "INCOMPLETE k6 가 끝까지 돌지 못했다: $failed" | tee -a "$out"
  step metrics "$name"
  metrics "$ws" "$we" || echo "WARN: 서버 지표를 다 모으지 못했다" >&2
  step snapshot "$name"
  "$LC_INFRA_DIR/scripts/loadtest-snapshot.sh" --lt --label "$name" --from "$ws" --to "$we"
  [ -z "$failed" ] || die "이 회차는 미완료다. $out 의 INCOMPLETE 줄과 k6 로그를 본다"
}

case "${1:-}" in
  owner-seed)
    owner_seed
    ;;
  owner-run)
    owner_run "${2:?회차 이름을 준다}"
    ;;
  switch)
    # 앱과 배치를 다시 띄우는 일은 도메인과 상관없어 광고 서빙의 switch 를 그대로 쓴다
    shift
    exec "$ROOT/loadtest/adserving/run.sh" switch "$@"
    ;;
  reset)
    # reset_state 는 데이터베이스를 지운 뒤에 교체를 멈춰, 그 사이 헬스체크가 실패하면 서버가 바뀐다. 지우기 전에 먼저 멈춘다
    # shellcheck disable=SC2086
    aws autoscaling suspend-processes --auto-scaling-group-name "$PROJECT-app" --scaling-processes $SCALING_PAUSE
    reset_state
    ;;
  prepare)
    prepare "${2:?규모를 준다(1000 또는 10000)}" "${3:?오류 비율을 준다(0, 0.001, 0.01)}"
    ;;
  steps)
    steps "${2:?규모를 준다(1000 또는 10000)}" "${3:?오류 비율을 준다(0, 0.001, 0.01)}"
    ;;
  run)
    check_args "${2:-}" "${3:-}"
    ebs_precheck
    prepare "$2" "$3"
    steps "$2" "$3"
    ;;
  *)
    sed -n '3,26p' "$0" | sed 's/^# \{0,1\}//'
    exit 2
    ;;
esac
