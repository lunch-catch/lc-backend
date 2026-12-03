#!/usr/bin/env bash
#
# API 서버 대수를 묶거나 운영 값(min 2, max 3)으로 되돌린다. 묶을지는 시험마다 정한다. 부르지 않으면 run 은 오토스케일링을 켠 채 돈다.
# 묶는 일과 되돌리는 일은 common.sh 의 start_app_count 가 한다. version --servers 와 같은 동작이다(#1417, #1430, #1444).
#
#   AWS_PROFILE=<프로필> loadtest/billing/pin.sh <대수>    묶는다. 대상 그룹에서 모두 healthy 가 되면 헬스체크 교체를 멈춘다
#   AWS_PROFILE=<프로필> loadtest/billing/pin.sh off       되돌린다. 2대만 남으면 교체를 다시 켠다
#   AWS_PROFILE=<프로필> loadtest/billing/pin.sh show      지금 대수와 멈춘 프로세스를 본다
#
# 묶은 동안 switch 와 reset 은 앞에 APP_PIN=<대수> 를 붙여 부른다. 붙이지 않으면 끝에서 교체를 다시 켠다.
# 순서는 묶기 -> switch -> reset -> prepare -> run -> 되돌리기다. 묶기를 switch 앞에 두면 새로 뜬 서버에도 switch 의 설정이 들어간다.
#
#   loadtest/billing/pin.sh 3
#   APP_PIN=3 loadtest/adserving/run.sh switch <커밋>
#   APP_PIN=3 loadtest/adserving/run.sh reset
#   loadtest/adserving/run.sh prepare
#   loadtest/adserving/run.sh run <회차> <회원 시작 번호> 100 10m
#   loadtest/billing/pin.sh off
#
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"

case "${1:?대수, off, show 가운데 하나를 준다}" in
  show)
    aws autoscaling describe-auto-scaling-groups --auto-scaling-group-names "$PROJECT-app" \
      --query 'AutoScalingGroups[0].{min:MinSize,max:MaxSize,desired:DesiredCapacity,suspended:SuspendedProcesses[].ProcessName,instances:Instances[].[InstanceId,LifecycleState,HealthStatus]}' \
      --output json
    ;;
  off)
    unset APP_PIN
    start_app_count
    ;;
  *)
    [[ "$1" =~ ^[1-9][0-9]*$ ]] && [ "$1" -le "$APP_MAX" ] || die "대수는 1 부터 $APP_MAX 까지다(lc-infra 오토스케일링 설계 4절)"
    APP_PIN="$1" start_app_count
    ;;
esac
