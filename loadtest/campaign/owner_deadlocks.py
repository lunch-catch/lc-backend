# 앱의 JSON 로그(표준 입력)에서 교착과 락 대기 시간 초과를 요청별로 센다(#1593).
#
#   docker logs --since <초> --until <초> <컨테이너> | python3 loadtest/campaign/owner_deadlocks.py <구간 이름>
#
# DB 의 카운터는 전체 합만 줘, 동시 생성에서 난 것과 그 밖의 것을 로그로 가른다. Hibernate 가 SQL 예외마다 한 줄을 남긴다.
# 출력은 "구간 종류 메서드 경로 건수" 다. 경로의 번호는 {id} 로 바꾼다. 요청이 아닌 배치와 워커의 것은 job 이름으로 낸다.
import collections
import json
import re
import sys

KINDS = {'Deadlock found': 'deadlock', 'Lock wait timeout exceeded': 'lock_timeout'}
found = collections.Counter()

sys.stdin.reconfigure(encoding='utf-8', errors='replace')
for line in sys.stdin:
    try:
        log = json.loads(line)
    except ValueError:
        continue
    if not isinstance(log, dict) or 'jdbc' not in str(log.get('logger_name', '')):
        continue
    for text, kind in KINDS.items():
        if text in str(log.get('message', '')):
            uri = re.sub(r'/\d+', '/{id}', str(log.get('uri') or log.get('job') or '-'))
            found[(kind, str(log.get('method') or '-'), uri)] += 1

for (kind, method, uri), count in sorted(found.items()):
    print(sys.argv[1], kind, method, uri, count)
