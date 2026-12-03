#!/usr/bin/env bash
#
# 유입 중 회차 구간에서 run 이 적지 않는 지표를 묻는다. 퍼널 기록, 릴레이, 행 락, 노출 저장, RDS, 부하 생성기를 본다.
# 구간은 run 이 출력한 유지 구간의 시작과 끝(ms)이다.
#
#   AWS_PROFILE=<프로필> loadtest/billing/extra.sh <시작 ms> <끝 ms>
#
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"

start="${1:?시작 ms 를 준다}"
end="${2:?끝 ms 를 준다}"

#
# common.sh 의 질의는 꼬리표를 몇 개만 남겨 결과(result)와 릴레이(relay)마다 한 줄씩 묻는다.
# 행 락은 DB 전체의 값이라 테이블마다 가르려면 performance_schema 를 켜고 sql.sh 로 묻는다.
# 부하 생성기 CPU 는 바쁜 시간과 전체 시간을 같은 표본에서 나눠, 지표 수집이 빠진 구간에서도 크게 나오지 않는다(#1474).
#
prom_metrics "$start" "$end" <<'Q'
funnel_recorded sum(increase(analytics_funnel_event_total{result="recorded"}[$W]))
funnel_duplicate sum(increase(analytics_funnel_event_total{result="duplicate"}[$W]))
funnel_rejected sum(increase(analytics_funnel_event_total{result="rejected"}[$W]))
funnel_failed sum(increase(analytics_funnel_event_total{result="failed"}[$W]))
relay_published_total sum(increase(outbox_relay_publish_delay_seconds_count{relay="adserving.impression"}[$W]))
relay_published_per_s sum(rate(outbox_relay_publish_delay_seconds_count{relay="adserving.impression"}[$W]))
relay_delay_p99_s histogram_quantile(0.99, sum by (le) (increase(outbox_relay_publish_delay_seconds_bucket{relay="adserving.impression"}[$W])))
relay_backlog_max max_over_time(max(outbox_relay_backlog{relay="adserving.impression"})[$W:5s])
impression_dispatch_backlog_max max_over_time(sum(adserving_impression_dispatch_backlog)[$W:5s])
impression_dropped_inc sum(increase(adserving_impression_dropped_total[$W]))
impression_requests sum(increase(http_server_requests_seconds_count{uri=~".*impression.*"}[$W]))
row_lock_waits sum(increase(mysql_global_status_innodb_row_lock_waits[$W]))
row_lock_time_ms sum(increase(mysql_global_status_innodb_row_lock_time[$W]))
loadgen_cpu_max_pct_same_sample max_over_time((100 * sum(increase(node_cpu_seconds_total{role="load-test",mode!="idle"}[1m])) / sum(increase(node_cpu_seconds_total{role="load-test"}[1m])))[$W:15s])
loadgen_samples count_over_time(up{role="load-test"}[$W])
Q

# RDS 의 1분 값들이다. EBS 잔고는 최소가 0 에 닿았는지, CPU 크레딧은 unlimited 모드에서 남는 크레딧을 썼는지 본다
db="Name=DBInstanceIdentifier,Value=$PROJECT-db"
s=$((start / 1000)); e=$((end / 1000))
for m in EBSByteBalance%:Minimum CPUCreditBalance:Minimum CPUSurplusCreditBalance:Maximum CPUUtilization:Average FreeableMemory:Minimum; do
  printf 'rds_%s ' "${m%%:*}"
  cw_points AWS/RDS "${m%%:*}" "$db" "${m##*:}" "$s" "$e" | tr '\t\n' '  '
  echo
done
