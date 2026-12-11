# 00:00 묶음 캠페인 네 단계 부하 시험의 원천 데이터 SQL 을 만든다(#1592).
#
#   python3 loadtest/campaign/gen_data.py --date 2026-12-12 --scale 1000 --error-ratio 0.001 > build/loadtest-campaign.sql
#
# 번호는 5,000만 대역(B = 50000000)이다. 광고 서빙과 쿠폰(3,000만), 정산(4,000만), 기본 세계(2,000만)와 겹치지 않는다.
# 다시 돌리면 그 대역의 행과 그날 배치 기록을 지우고 다시 넣는다.
# 부하 시험 DB 에서만 쓴다. 공유 환경의 배치 기록을 지우므로 개발과 운영에 넣지 않는다.
#
# 종류별 비율과 값의 규칙은 로컬 측정(src/integrationTest/.../CampaignScaleFixture.java)을 따른다.
# 난수 구현이 달라 할인율과 하루 예산 같은 행 값은 로컬과 같지 않다.
import argparse
import math
import random

B = 50_000_000
CHUNK = 1000
# 종류의 순서는 로컬 측정과 같다. 이 순서로 캠페인을 늘어놓은 뒤 섞는다
KINDS = ['END_ACTIVE', 'END_SCHEDULED', 'START_PLAIN', 'START_REPLACE', 'REPLACED_ACTIVE', 'RUNNING', 'PENDING_BUDGET',
         'PAUSED']
RATIOS = {'END_ACTIVE': 15, 'END_SCHEDULED': 5, 'START_PLAIN': 10, 'START_REPLACE': 10, 'REPLACED_ACTIVE': 10,
          'PENDING_BUDGET': 10, 'PAUSED': 5}
STATUS = {'END_ACTIVE': 'ACTIVE', 'REPLACED_ACTIVE': 'ACTIVE', 'RUNNING': 'ACTIVE', 'PENDING_BUDGET': 'ACTIVE',
          'END_SCHEDULED': 'SCHEDULED', 'START_PLAIN': 'SCHEDULED', 'START_REPLACE': 'SCHEDULED', 'PAUSED': 'PAUSED'}
# 영업일(@d)에서 시작일과 종료일까지의 일수다. 음수는 지난 날이다
START_DAYS = {'END_ACTIVE': -30, 'END_SCHEDULED': -10, 'START_PLAIN': 0, 'START_REPLACE': 0, 'REPLACED_ACTIVE': -20,
              'RUNNING': -10, 'PENDING_BUDGET': -10, 'PAUSED': -5}
END_DAYS = {'END_ACTIVE': -1, 'END_SCHEDULED': -1, 'START_PLAIN': 14, 'START_REPLACE': 14, 'REPLACED_ACTIVE': 10,
            'RUNNING': 10, 'PENDING_BUDGET': 10, 'PAUSED': 5}
ERROR_CANDIDATE_KINDS = {'RUNNING', 'START_PLAIN', 'START_REPLACE'}

p = argparse.ArgumentParser()
p.add_argument('--date', required=True, help='측정하는 영업일(YYYY-MM-DD). run.sh 가 실행 시점의 KST 오늘을 넘긴다')
p.add_argument('--scale', type=int, required=True, help='캠페인 수(1000 또는 10000)')
p.add_argument('--error-ratio', type=float, default=0.0, help='데이터 오류 캠페인의 비율(0, 0.001, 0.01)')
p.add_argument('--seed', type=int, default=1091)
args = p.parse_args()
if args.scale < 2:
    raise SystemExit('규모는 2 이상이어야 한다')
if not 0 <= args.error_ratio <= 1:
    raise SystemExit('오류 비율은 0 이상 1 이하여야 한다')

out = []


def w(s):
    out.append(s)


def q(s):
    return 'NULL' if s is None else "'" + str(s).replace("'", "''") + "'"


def rows(table, cols, values):
    for i in range(0, len(values), CHUNK):
        part = values[i:i + CHUNK]
        w(f'INSERT INTO {table} ({", ".join(cols)})\nVALUES\n'
          + ',\n'.join('    (' + ', '.join(v) + ')' for v in part) + ';\n')


# 종류별 건수다. 합이 규모와 같고 나머지는 RUNNING 이 갖는다
counts = {k: args.scale * RATIOS[k] // 100 for k in RATIOS}
counts['RUNNING'] = args.scale - sum(counts.values())

# (종류, 가게 번호) 목록이다. START_REPLACE 와 REPLACED_ACTIVE 는 가게 하나를 나눠 쓰고 나머지는 캠페인마다 가게 하나다
specs = []
next_store = 0
for kind in KINDS:
    if kind == 'REPLACED_ACTIVE':
        continue
    for _ in range(counts[kind]):
        specs.append((kind, next_store))
        if kind == 'START_REPLACE':
            specs.append(('REPLACED_ACTIVE', next_store))
        next_store += 1
store_count = next_store

rnd = random.Random(args.seed)
rnd.shuffle(specs)

lo, hi = B + 1, B + 999_999
if store_count > hi - lo:
    raise SystemExit('가게가 번호 대역보다 많다')


def sid(index):
    # 점주, 가게, 메뉴가 같은 번호를 쓴다
    return B + 1 + index


def cid(index):
    return B + 1 + index


at = 'NOW(6)'

w(f'''-- 00:00 묶음 캠페인 부하 시험 원천 데이터(loadtest/campaign/gen_data.py 가 만든다)
-- 규모 {args.scale}, 오류 비율 {args.error_ratio}, 시드 {args.seed}
SET @d = DATE('{args.date}');
SET @lo = {lo};
SET @hi = {hi};

-- 1. 이 대역의 행과 그날 배치 기록을 지운다
DELETE FROM store_campaign_summary WHERE store_id BETWEEN @lo AND @hi;
DELETE FROM campaign_status_log WHERE campaign_id BETWEEN @lo AND @hi;
DELETE FROM campaign WHERE campaign_id BETWEEN @lo AND @hi;
DELETE FROM store_menu WHERE store_menu_id BETWEEN @lo AND @hi;
DELETE FROM store WHERE store_id BETWEEN @lo AND @hi;
DELETE FROM owner WHERE owner_id BETWEEN @lo AND @hi;
''')

w(f'\n-- 2. 점주, 가게, 메뉴 {store_count}개씩(확정, 인증 완료, 메뉴 하나)\n')
rows('owner', ['owner_id', 'email', 'password_hash', 'status', 'created_at', 'updated_at'],
     [[str(sid(i)), q(f'loadtest-campaign-{sid(i)}@lunchcatch.test'), "'loadtest'", "'ACTIVE'", at, at]
      for i in range(store_count)])
rows('store', ['store_id', 'owner_id', 'name', 'category_code', 'representative_name', 'business_verification_status',
               'business_verified_at', 'latitude', 'longitude', 'finalized', 'finalized_at', 'created_at', 'updated_at'],
     [[str(sid(i)), str(sid(i)), q(f'부하가게{i}'), "'KOREAN'", q('대표자'), "'VERIFIED'", at, '37.5', '127.0', '1', at, at, at]
      for i in range(store_count)])
rows('store_menu', ['store_menu_id', 'store_id', 'name', 'price', 'sort_order', 'created_at', 'updated_at'],
     [[str(sid(i)), str(sid(i)), q(f'부하메뉴{i}'), '8000', '1', at, at] for i in range(store_count)])

# 3. 캠페인이다. 값을 뽑는 순서는 로컬 측정과 같다
campaign_rows = []
menu_flags = []
for i, (kind, store_index) in enumerate(specs):
    percent = rnd.random() < 0.5
    discount_value = 5 + rnd.randrange(46) if percent else 1000 + rnd.randrange(4001)
    menu = rnd.random() < 0.5
    daily_budget = 10_000 + rnd.randrange(90_000)
    start_hour = 10 + rnd.randrange(4)
    pending = str(daily_budget + 5_000) if kind == 'PENDING_BUDGET' else 'NULL'
    status = STATUS[kind]
    menu_flags.append(menu)
    campaign_rows.append([
        str(cid(i)), str(sid(store_index)), str(sid(store_index)), q(status), at,
        q('OWNER') if status == 'PAUSED' else 'NULL',
        q('MENU' if menu else 'ALL'), q('PERCENT' if percent else 'AMOUNT'), str(discount_value),
        str(sid(store_index)) if menu else 'NULL',
        '100', q(f'{start_hour:02d}:00:00'), q(f'{start_hour + 2:02d}:30:00'), "'ALL'", q('AGE_20S,AGE_30S'),
        str(daily_budget), pending,
        f'DATE_ADD(@d, INTERVAL {START_DAYS[kind]} DAY)', f'DATE_ADD(@d, INTERVAL {END_DAYS[kind]} DAY)', at, at])

# 4. 데이터 오류 캠페인이다. 할인 대상 메뉴를 다른 가게의 메뉴로 바꾼다
# 후보를 고정한 순서로 늘어놓고 앞에서 필요한 만큼 뽑으므로 0.1% 의 오류는 1% 의 오류에 모두 들어 있다
candidates = [i for i, (kind, _) in enumerate(specs) if menu_flags[i] and kind in ERROR_CANDIDATE_KINDS]
random.Random(args.seed + 1).shuffle(candidates)
wanted = math.floor(args.scale * args.error_ratio + 0.5)
if wanted > len(candidates):
    raise SystemExit(f'오류 비율 {args.error_ratio} 는 오류 후보 {len(candidates)}건으로 만들 수 없다(규모 {args.scale})')
TARGET_MENU = 9
for i in candidates[:wanted]:
    # 열 순서가 어긋나면 엉뚱한 열을 고치므로 대상 열이 메뉴 번호인지 먼저 본다
    assert menu_flags[i] and campaign_rows[i][TARGET_MENU] == campaign_rows[i][1]
    other = sid((specs[i][1] + 1) % store_count)
    campaign_rows[i][TARGET_MENU] = str(other)

w(f'\n-- 3. 캠페인 {args.scale}건(오류 {wanted}건은 할인 대상 메뉴가 다른 가게의 메뉴다)\n')
rows('campaign', ['campaign_id', 'owner_id', 'store_id', 'status', 'status_changed_at', 'paused_reason',
                  'discount_target_type', 'discount_type', 'discount_value', 'target_menu_id', 'issue_quantity',
                  'usable_start_time', 'usable_end_time', 'target_gender', 'target_age_groups', 'daily_budget',
                  'pending_daily_budget', 'start_date', 'end_date', 'created_at', 'updated_at'], campaign_rows)

w(f'''
-- 4. 재실행 API 를 부를 관리자(B + 1). 감사 로그가 이 관리자를 남긴다
INSERT INTO admin (admin_id, login_id, password_hash, name, role, status, deleted_at, created_at, updated_at)
SELECT {B + 1}, 'loadtest-admin', 'loadtest', '부하관리자', 'SUPER_ADMIN', 'ACTIVE', NULL, {at}, {at}
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM admin WHERE admin_id = {B + 1});
''')

w('''
/*
 * 5. 그날 00:00 묶음을 실패로 둔다.
 * run.sh 가 관리자 재실행 API 로 이 묶음을 다시 돌린다. 네 단계의 행은 그날 이 묶음이 새로 만든다.
 * 그날 배치 기록을 지우고 넣는 것을 한 트랜잭션으로 한다. 묶음의 행이 비면 배치 서버가 시작하지 못한 묶음으로 보고 돈다(#1516).
 */
START TRANSACTION;
DELETE FROM batch_execution_log WHERE business_date = @d;
INSERT INTO batch_execution_log (job_name, business_date, status, finished_at, failure_reason, processed_count, owner_id, created_at, updated_at)
VALUES ('DAILY_0000', @d, 'FAILED', NOW(6), 'loadtest: 재실행으로 돌린다', NULL, 'loadtest', NOW(6), NOW(6));
COMMIT;
''')

print('\n'.join(out))
