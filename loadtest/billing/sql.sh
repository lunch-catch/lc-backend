#!/usr/bin/env bash
#
# 부하 시험 환경의 RDS 에 SQL 을 보내고 결과를 표로 받는다.
# 부하 생성기와 내 PC 는 DB 에 붙지 못해 common.sh 의 길(SSM 으로 API 서버에 보내 앱 컨테이너의 접속 정보로 붙음)을 쓴다.
#
#   AWS_PROFILE=<프로필> loadtest/billing/sql.sh "SHOW INDEX FROM point_ledger"
#
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"

sql="${1:?돌릴 SQL 을 준다}"
remote "$(instance app)" 1800 "set -euo pipefail
$DB_ENV
mysql -t <<'LTSQL'
$sql
LTSQL"
