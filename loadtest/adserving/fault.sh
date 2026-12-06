#!/usr/bin/env bash
#
# 광고 서빙 장애 주입 시험의 회차 하나를 돈다(#1567). 부하를 건 채 유지 구간에서 장애 하나를 일으키고 되돌린다.
# 조건과 순서와 판정은 docs/design/adserving/faulttest/adserving_장애_주입_시험.md 가 갖는다.
#
#   AWS_PROFILE=<프로필> loadtest/adserving/fault.sh <시나리오> [--rate 초당 피드] [--hold 유지 시간] [--at 유지 몇 초째] [--down 초]
#
#   F0  장애를 일으키지 않는다. 같은 조건에서 장애 회차와 견줄 기준 회차다
#   F1  RDS Primary 페일오버(reboot-db-instance --force-failover). 다시 available 이 될 때까지 기다린다
#   F2  Valkey 다운. API 서버와 배치 서버에서 6379 로 가는 연결을 --down 초 동안 끊는다(iptables REJECT)
#   F3  API 서버 한 대의 자바를 강제로 죽인다(kill -9). 재시작 정책(unless-stopped)이 다시 띄우는지 본다
#   F4  API 서버 한 대의 앱 컨테이너를 정상 종료하고(docker stop, 운영 compose 의 stop_grace_period 45초) --down 초 뒤 다시 띄운다
#   F5  릴레이를 맡은 배치 서버의 자바를 강제로 죽인다(kill -9). 재시작 정책이 다시 띄우는지 본다
#
# 강제 종료는 호스트에서 systemd-run 을 거쳐 자바에 kill -9 를 보낸다(crash). 재시작 정책이 20초 안에 다시 띄우지 않으면
# 손으로 띄우고 그 시각을 fault.txt 에 남긴다.
#
# 회차 이름은 fault-<시나리오> 다. 캡처와 이 스크립트가 남기는 fault.txt 는 docs/design/adserving/faulttest/captures/<회차 이름>/ 에 남고,
# 경고 로그 건수는 그 시나리오의 결과 문서에 적힌다. 회차 앞에 reset 과 prepare 를 하고 API 서버를 3대로 묶는다.
#
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
# shellcheck source=../lib/common.sh
. "$HERE/../lib/common.sh"

scenario="${1:?시나리오(F1 ~ F5)를 준다}"; shift
rate=50; hold=""; at=180; down=120
while [ $# -gt 0 ]; do
  case "$1" in
    --rate) rate="$2"; shift 2 ;;
    --hold) hold="$2"; shift 2 ;;
    --at) at="$2"; shift 2 ;;
    --down) down="$2"; shift 2 ;;
    *) die "모르는 인자다: $1" ;;
  esac
done
# F1 은 RDS 가 요청을 받고 페일오버를 시작하기까지 12분이 걸린 적이 있다. 그래도 페일오버가 유지 구간 안에 들게 유지를 길게 둔다
[ -n "$hold" ] || { [ "$scenario" = F1 ] && hold=24m || hold=10m; }

case "$scenario" in
  F0) doc="" ;;
  F1) doc="DB_페일오버" ;;
  F2) doc="Valkey_다운" ;;
  F3) doc="API_서버_강제_종료" ;;
  F4) doc="API_서버_정상_종료" ;;
  F5) doc="릴레이_배치_서버_종료" ;;
  *) die "시나리오는 F0 ~ F5 다" ;;
esac
name="fault-$scenario"
# 기준 회차는 결과 문서가 따로 없다. 경고 로그는 계획 문서에 절이 없어 적히지 않고 캡처에만 남는다
export RESULT_DOC="docs/design/adserving/faulttest/${doc:+${doc}_장애_주입_시험_결과.md}"
[ -n "$doc" ] || RESULT_DOC="docs/design/adserving/faulttest/adserving_장애_주입_시험.md"
export SNAPSHOT_OUT="$ROOT/docs/design/adserving/faulttest/captures"
[ -f "$ROOT/$RESULT_DOC" ] || die "결과 문서가 없다: $RESULT_DOC"
# 캡처가 회차 폴더를 새로 만들므로 회차 동안의 기록은 build 에 두고 끝에 회차 폴더로 옮긴다
out="$ROOT/build/faulttest/$name"
rm -rf "$out"; mkdir -p "$out"
log="$out/fault.txt"
: > "$log"
note() { echo "$(kst_now) $*" | tee -a "$log"; }

# 장애가 남은 채 끝나지 않게 되돌리는 일을 늘 건다. F2 의 차단과 F4 의 멈춘 컨테이너다
# 장애를 일으키다 멈추면 뒤에서 도는 run 도 끊는다. 남겨 두면 장애 없는 회차가 결과 문서에 적히고 다음 회차와 부하가 겹친다
restore=""; runpid=""
cleanup() {
  [ -z "$restore" ] || { note "되돌린다: $restore"; eval "$restore" || note "되돌리기 실패. 손으로 되돌린다"; restore=""; }
  if [ -n "$runpid" ] && kill -0 "$runpid" 2> /dev/null; then
    note "run 을 끊는다. 부하 생성기의 k6 도 멈춘다"
    pkill -P "$runpid" 2> /dev/null || true; kill "$runpid" 2> /dev/null || true
    remote "$(instance load-test)" 60 "pkill -f 'k6 run' || true" > /dev/null || true
  fi
}
trap cleanup EXIT

# API 서버를 3대로 묶고 그동안 헬스체크 교체를 멈춘다. F3, F4 가 내린 서버를 오토스케일링이 바꾸면 장애가 아니라 교체를 재게 된다.
# APP_PIN 을 주지 않으면 reset 과 run 이 교체를 다시 켜고 운영 대수로 되돌려, 장애를 일으킨 서버를 그룹이 바꿔 버린다
export APP_PIN=3
# 재시작이 든 장애 회차는 늘 무효로 판정되지만 유실과 응답 수는 판정에 써야 해 회차 폴더에 남긴다
export RECORD_INVALID=1
asg="$PROJECT-app"
aws autoscaling update-auto-scaling-group --auto-scaling-group-name "$asg" --min-size 3 --max-size 3 --desired-capacity 3
# shellcheck disable=SC2086
aws autoscaling suspend-processes --auto-scaling-group-name "$asg" --scaling-processes $SCALING_PAUSE
until [ "$(instances app | wc -w | tr -d ' ')" -ge 3 ]; do sleep 10; done
# 새로 뜬 서버는 running 이 되어도 앱 설치가 끝나기 전이라 reset 이 다시 띄우지 못한다. 대상 그룹에서 모두 healthy 가 될 때까지 기다린다
tgs=$(app_target_groups) || die "API 서버 그룹의 대상 그룹을 찾지 못했다"
deadline=$(( $(date +%s) + 900 ))
while :; do
  bad=""
  for id in $(instances app); do
    for tg in $tgs; do
      state=$(aws elbv2 describe-target-health --target-group-arn "$tg" --targets "Id=$id" \
        --query 'TargetHealthDescriptions[0].TargetHealth.State' --output text 2> /dev/null || echo unknown)
      [ "$state" = healthy ] || bad="$bad $id($state)"
    done
  done
  [ -n "$bad" ] || break
  [ "$(date +%s)" -lt "$deadline" ] || die "15분 안에 healthy 가 되지 않은 API 서버가 있다:$bad"
  sleep 15
done
note "API 서버 3대: $(instances app)"

# F1 은 RDS 오류 로그를 CloudWatch Logs 로 내보낸다. 페일오버 뒤에는 API 로 새 주 DB 의 로그만 받을 수 있어 멈춘 주 DB 의 로그가 남지 않는다
if [ "$scenario" = F1 ]; then
  db=$(aws rds describe-db-instances --query "DBInstances[?starts_with(DBInstanceIdentifier, \`$PROJECT\`)].DBInstanceIdentifier | [0]" --output text)
  aws rds modify-db-instance --db-instance-identifier "$db" --apply-immediately \
    --cloudwatch-logs-export-configuration '{"EnableLogTypes":["error"]}' > /dev/null 2>&1 || note "F1 오류 로그 내보내기가 이미 켜져 있거나 켜지 못했다"
  aws rds wait db-instance-available --db-instance-identifier "$db"
fi

"$HERE/run.sh" reset 120000
"$HERE/run.sh" prepare

# 회차는 뒤에서 돌리고, k6 가 시작한 시각(precheck 줄)부터 세어 유지 구간 at 초째에 장애를 일으킨다
runout="$out/run.out"
"$HERE/run.sh" run "$name" 30000001 "$rate" "$hold" > "$runout" 2>&1 &
runpid=$!
until grep -q '^precheck ' "$runout"; do
  kill -0 "$runpid" 2> /dev/null || { cat "$runout"; die "run 이 k6 를 띄우기 전에 끝났다"; }
  sleep 2
done
start=$(date +%s)
# 데우기는 run.sh 의 WARMUP_SECONDS(240)와 같다
inject=$(( start + 240 + RAMP_SECONDS + at ))
note "k6 시작. 장애는 $(TZ=Asia/Seoul date -r "$inject" '+%H:%M:%S') 에 일으킨다"
while [ "$(date +%s)" -lt "$inject" ]; do sleep 2; done

# 앱 컨테이너를 강제로 죽이고 다시 뜨는지 본다. 20초 안에 다시 돌지 않으면 손으로 띄운다
crash() {
  local id="$1" running
  # docker kill 은 사람이 멈춘 것으로 보여 재시작 정책이 다시 띄우지 않는다. 그래서 자바를 kill -9 해 크래시를 흉내 낸다.
  # SSM 에이전트는 AppArmor 에 묶여 docker-default 로 묶인 컨테이너에 신호를 보내지 못한다. 묶이지 않은 systemd 를 거쳐 보낸다
  remote "$id" 60 "systemd-run --quiet --wait --collect kill -9 \$(docker inspect -f '{{.State.Pid}}' $PROJECT)" > /dev/null
  for _ in 1 2 3 4; do
    sleep 5
    running=$(remote "$id" 60 "docker inspect -f '{{.State.Running}} {{.RestartCount}}' $PROJECT" | tr -d '\r')
    case "$running" in true*) note "$id 재시작 정책이 다시 띄웠다($running)"; return 0 ;; esac
  done
  note "$id 재시작 정책이 20초 안에 다시 띄우지 않아 손으로 띄운다"
  remote "$id" 120 "docker start $PROJECT" > /dev/null
  note "$id 손으로 다시 띄웠다"
}

app1=$(instances app | awk '{print $1}')
case "$scenario" in
  F0)
    note "F0 장애를 일으키지 않는다(기준 회차)"
    ;;
  F1)
    note "F1 페일오버 시작 $db"
    asked=$(date -u +%Y-%m-%dT%H:%M:%S)
    aws rds reboot-db-instance --db-instance-identifier "$db" --force-failover > /dev/null
    # 요청한 때가 아니라 RDS 이벤트의 시작 시각이 장애의 시작이다. 결과 문서는 이 줄로 구간을 자른다
    for _ in $(seq 1 120); do
      started=$(aws rds describe-events --source-identifier "$db" --source-type db-instance --start-time "$asked" \
        --query "Events[?contains(Message, 'failover started')].Date | [0]" --output text 2>/dev/null)
      [ -n "$started" ] && [ "$started" != None ] && break
      started=""
      sleep 10
    done
    note "F1 RDS 가 페일오버를 시작했다: ${started:-20분 안에 찾지 못함} (UTC)"
    aws rds wait db-instance-available --db-instance-identifier "$db"
    note "F1 RDS 가 다시 available"
    ;;
  F2)
    rule='-p tcp --dport 6379 -j REJECT --reject-with tcp-reset'
    targets="$(instances app) $(instances batch)"
    # 맨 wait 는 뒤에서 도는 run 까지 기다린다. 서버마다 띄운 것만 기다린다
    on_all() { local pids=() id; for id in $targets; do remote "$id" 60 "$1" > /dev/null & pids+=($!); done; wait "${pids[@]}"; }
    block() { on_all "iptables -I DOCKER-USER $rule; iptables -I OUTPUT $rule"; }
    unblock() { on_all "iptables -D DOCKER-USER $rule || true; iptables -D OUTPUT $rule || true"; }
    restore=unblock
    note "F2 Valkey 차단 시작 ($targets)"
    block
    sleep "$down"
    unblock; restore=""
    note "F2 Valkey 차단 끝"
    ;;
  F3)
    note "F3 $app1 강제 종료"
    crash "$app1"
    ;;
  F4)
    restore="remote $app1 120 'docker start $PROJECT' > /dev/null"
    note "F4 $app1 정상 종료 시작"
    remote "$app1" 120 "docker stop -t 45 $PROJECT" > /dev/null
    note "F4 $app1 정상 종료 끝"
    sleep "$down"
    remote "$app1" 120 "docker start $PROJECT" > /dev/null; restore=""
    note "F4 $app1 다시 띄움"
    ;;
  F5)
    # 점유 키의 값은 서버마다 다른 UUID 라 서버를 가르지 못한다. 밀린 노출을 세는 서버가 점유한 서버다(다른 서버는 0 으로 비운다)
    holder=$(remote "$(instance monitoring)" 60 "curl -s 'http://localhost:9090/api/v1/query' --data-urlencode 'query=topk(1, adserving_impression_dispatch_backlog > 0)' \
      | python3 -c 'import json,sys; r=json.load(sys.stdin)[\"data\"][\"result\"]; print(r[0][\"metric\"].get(\"instance_id\",\"\") if r else \"\")'")
    holder=$(echo "$holder" | tr -d '[:space:]')
    [ -n "$holder" ] || { holder=$(instances batch | awk '{print $1}'); note "F5 점유한 서버를 찾지 못해 첫 배치 서버를 고른다"; }
    note "F5 $holder 강제 종료"
    crash "$holder"
    ;;
esac

rc=0
wait "$runpid" || rc=$?
note "run 이 $rc 로 끝났다(3 무효는 장애 회차에서 흔하다. 판정은 결과 문서가 한다)"

# 밀린 노출을 릴레이가 다 넘길 때까지 기다린 뒤, 유효 노출 수와 판정 수를 맞대 본다.
# 판정은 serve_id 에 유일 키가 있어 둘이 될 수 없고 유효 노출만 넘기므로 두 수가 같으면 빠진 판정이 없다.
# 두 표를 serve_id 로 잇는 질의는 회차 뒤 DB 가 바쁠 때 10분을 넘겨 쓰지 않는다
count_sql="select 'valid', count(*) from impression_log where validity = 'VALID' and dispatch_abandoned_at is null;
select 'pending', count(*) from impression_log where dispatched_at is null and dispatch_abandoned_at is null;
select 'abandoned', count(*) from impression_log where dispatch_abandoned_at is not null;
select 'judged', count(*) from deduction_result;"
counts() { remote "$(instance app)" 300 "set -euo pipefail
$DB_ENV
mysql -N -e \"$count_sql\""; }
for _ in $(seq 1 30); do
  c=$(counts) || { note "노출과 판정을 세지 못했다. 손으로 센다"; c=""; break; }
  pending=$(echo "$c" | awk '$1 == "pending" { print $2 }')
  [ "${pending:-1}" = 0 ] && break
  sleep 10
done
note "회차 뒤 노출과 판정"
echo "$c" | tee -a "$log"
"$HERE/run.sh" rows | tee -a "$log"
mkdir -p "$SNAPSHOT_OUT/$name"
cp "$log" "$out/run.out" "$SNAPSHOT_OUT/$name/"

# F1 은 요청한 때부터의 RDS 이벤트와 오류 로그를 남긴다. 페일오버가 왜 늦게 시작했는지 가르는 근거다
if [ "$scenario" = F1 ]; then
  aws rds describe-events --source-identifier "$db" --source-type db-instance --start-time "$asked" \
    --query 'Events[].[Date,Message]' --output text > "$SNAPSHOT_OUT/$name/rds-events.txt" || note "F1 RDS 이벤트를 받지 못했다"
  aws logs filter-log-events --log-group-name "/aws/rds/instance/$db/error" \
    --start-time "$(( $(date -u -j -f %Y-%m-%dT%H:%M:%S "$asked" +%s) * 1000 - 600000 ))" \
    --query 'events[].[logStreamName,message]' --output text > "$SNAPSHOT_OUT/$name/rds-error.log" \
    || note "F1 오류 로그를 받지 못했다"
  note "F1 RDS 이벤트 $(wc -l < "$SNAPSHOT_OUT/$name/rds-events.txt" | tr -d ' ')줄, 오류 로그 $(wc -l < "$SNAPSHOT_OUT/$name/rds-error.log" | tr -d ' ')줄을 남겼다"
fi

# 운영 값으로 되돌린다
# shellcheck disable=SC2086
aws autoscaling resume-processes --auto-scaling-group-name "$asg" --scaling-processes $SCALING_PAUSE
aws autoscaling update-auto-scaling-group --auto-scaling-group-name "$asg" --min-size 2 --max-size 3 --desired-capacity 2
note "API 서버 그룹을 운영 값(min 2, desired 2, max 3)으로 되돌렸다"
exit "$rc"
