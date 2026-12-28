# 점주 캠페인 시험이 끝난 뒤 DB 의 최종 상태를 확인하는 SQL 을 만든다(#1593).
#
#   python3 loadtest/campaign/owner_verify.py [--trials 100] | mysql -N
#
# 마지막 줄이 PASS 면 아래가 모두 0 건이다. 정상 부하와 동시 요청을 둘 다 돈 뒤에 부른다.
#   state    묶음마다 허용하는 (최종 상태, 상태 이력 수)를 벗어난 캠페인. 같은 전이가 두 번 처리되면 이력 수가 어긋난다
#   count    점주의 캠페인 수가 기대와 다른 점주
#   chain    이력의 from_status 가 앞 이력의 to_status(첫 이력은 처음 상태)와 다르거나, 마지막 to_status 가 캠페인 상태와 다른 이력
# changed 열은 이력이 하나라도 생긴 캠페인 수다. k6 의 성공 응답 수와 견준다.
import argparse
import json
import pathlib

config = json.loads((pathlib.Path(__file__).parent / 'owner_groups.json').read_text(encoding='utf-8'))
p = argparse.ArgumentParser()
p.add_argument('--trials', type=int, default=None, help='owner_conflict.js 의 TRIALS 다. 주지 않으면 묶음 전체다')
args = p.parse_args()

# 정상 부하 묶음은 일부만 써서 처음 상태 그대로인 것도 허용한다
NORMAL = {
    'patch': [('DRAFT', 0)],
    'activate': [('DRAFT', 0), ('SCHEDULED', 1)],
    'pause': [('ACTIVE', 0), ('PAUSED', 1)],
    'resume': [('PAUSED', 0), ('ACTIVE', 1)],
    'end': [('PAUSED', 0), ('ENDED', 1)],
    'cancel': [('SCHEDULED', 0), ('DRAFT', 1)],
    'create': [('DRAFT', 0)],
}
# 동시 요청 묶음에서 시도한 캠페인의 기대다(결과 문서 3.2절)
CONFLICT = {
    'conflict_create_2': [('DRAFT', 0)],
    'conflict_create_5': [('DRAFT', 0)],
    'conflict_pause': [('PAUSED', 1)],
    'conflict_resume': [('ACTIVE', 1)],
    'conflict_end': [('ENDED', 1)],
    'conflict_cancel': [('DRAFT', 1)],
    'conflict_activate': [('SCHEDULED', 1)],
    'conflict_resume_end': [('ACTIVE', 1), ('ENDED', 1)],
    'conflict_pause_resume': [('PAUSED', 1), ('ACTIVE', 2)],
    'conflict_patch_activate': [('SCHEDULED', 1)],
}

# (묶음, 첫 번호, 끝 번호, 처음 상태, 점주마다의 캠페인 수 하한, 상한, 허용)
parts = []
next_id = config['idBase'] + 1
for group in config['groups']:
    name, count, status = group['name'], group['count'], group['status']
    low, high = next_id, next_id + count - 1
    next_id += count
    if name in NORMAL:
        parts.append((name, low, high, status, 0 if status is None else 1, 1, NORMAL[name]))
        continue
    tried = count if args.trials is None else min(args.trials, count)
    if tried > 0:
        parts.append((name, low, low + tried - 1, status, 1, 1, CONFLICT[name]))
    if tried < count:
        rest = 0 if status is None else 1
        parts.append((name, low + tried, high, status, rest, rest, [] if status is None else [(status, 0)]))

grp = ',\n'.join(f"ROW('{n}', {lo}, {hi}, {'NULL' if s is None else repr(s)}, {a}, {b})" for n, lo, hi, s, a, b, _ in parts)
allowed = ',\n'.join(f"ROW({lo}, '{s}', {logs})" for _, lo, _, _, _, _, pairs in parts for s, logs in pairs)

head = f'''WITH grp(name, lo, hi, init_status, min_count, max_count) AS (VALUES
{grp}),
allowed(lo, status, logs) AS (VALUES
{allowed}),
c AS (
    SELECT g.name, g.lo, g.init_status, c.campaign_id, c.status,
           (SELECT COUNT(*) FROM campaign_status_log l WHERE l.campaign_id = c.campaign_id) AS logs
    FROM grp g JOIN campaign c ON c.owner_id BETWEEN g.lo AND g.hi)'''

print(f'''CREATE TEMPORARY TABLE r (kind VARCHAR(10), name VARCHAR(40), checked INT, violations INT, changed INT);

INSERT INTO r
{head}
SELECT 'state', c.name, COUNT(*),
       SUM(NOT EXISTS (SELECT 1 FROM allowed a WHERE a.lo = c.lo AND a.status = c.status AND a.logs = c.logs)),
       SUM(c.logs > 0)
FROM c GROUP BY c.name;

SET SESSION cte_max_recursion_depth = 100000;
INSERT INTO r
WITH RECURSIVE grp(name, lo, hi, init_status, min_count, max_count) AS (VALUES
{grp}),
owners(name, owner_id, hi, min_count, max_count) AS (
    SELECT name, lo, hi, min_count, max_count FROM grp
    UNION ALL
    SELECT name, owner_id + 1, hi, min_count, max_count FROM owners WHERE owner_id < hi)
SELECT 'count', o.name, COUNT(*), SUM(o.campaigns NOT BETWEEN o.min_count AND o.max_count), NULL
FROM (SELECT w.name, w.min_count, w.max_count, COUNT(c.campaign_id) AS campaigns
      FROM owners w LEFT JOIN campaign c ON c.owner_id = w.owner_id
      GROUP BY w.name, w.owner_id, w.min_count, w.max_count) o
GROUP BY o.name;

INSERT INTO r
{head},
h AS (
    SELECT c.name, l.from_status, l.to_status, c.status,
           COALESCE(LAG(l.to_status) OVER w, c.init_status) AS previous,
           LEAD(l.campaign_status_log_id) OVER w AS next_id
    FROM c JOIN campaign_status_log l ON l.campaign_id = c.campaign_id
    WINDOW w AS (PARTITION BY l.campaign_id ORDER BY l.campaign_status_log_id))
SELECT 'chain', name, COUNT(*), SUM(NOT (from_status <=> previous) OR (next_id IS NULL AND to_status <> status)), NULL
FROM h GROUP BY name;

SELECT kind, name, checked, violations, IFNULL(changed, '-') FROM r ORDER BY kind, name;
SELECT CONCAT('verify ', IF(SUM(violations) = 0, 'PASS', 'FAIL'), ' violations ', SUM(violations)) FROM r;''')
