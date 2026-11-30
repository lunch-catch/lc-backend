# 쿠폰 발급 부하 시험의 원천 데이터 SQL 을 만든다. 그날 회차와 재고는 넣지 않고 COUPON_PREPARE 가 만든다.
#
#   python3 loadtest/coupon/gen_data.py --date 2026-11-30 > build/loadtest-coupon.sql
#
# 번호는 3,000만 대역(B = 30000000)이다. 조건은 docs/design/coupon/loadtest/쿠폰_부하_시험.md 가 갖는다.
# 측정 이벤트 20개(재고 100장)와 측정 회원 5,000명은 2026-10-26 의 쿠폰 시험과 같다. 데우기 이벤트 3개와 데우기 회원 5,000명은 램프업이 쓴다.
# 부하 시험 DB 와 로컬에서만 쓴다. reset 이 데이터베이스째 다시 만든 뒤 넣는다.
import argparse

B = 30_000_000
EVENTS = 20
STOCK = 100
MEMBERS = 5000
WARM_EVENTS = 3
# 데우기 회원 한 명이 데우기 이벤트 셋에서 한 장씩 받는다. 일일 한도 3장과 같다
WARM_STOCK = 5000
WARM_MEMBER_BASE = B + 10_000
CHUNK = 1000

p = argparse.ArgumentParser()
p.add_argument('--date', required=True, help='측정하는 영업일(YYYY-MM-DD)')
args = p.parse_args()
out = []


def w(s):
    out.append(s)


def q(s):
    return "'" + str(s).replace("'", "''") + "'"


def rows(table, cols, values):
    for i in range(0, len(values), CHUNK):
        part = values[i:i + CHUNK]
        w(f'INSERT INTO {table} ({", ".join(cols)})\nVALUES\n'
          + ',\n'.join('    (' + ', '.join(v) + ')' for v in part) + ';\n')


# 측정 캠페인은 B+1 ~ B+20, 데우기 캠페인은 B+21 ~ B+23 이다. 점주, 가게, 메뉴, 캠페인 번호가 같다
campaigns = [(B + i, STOCK) for i in range(1, EVENTS + 1)] + [(B + EVENTS + i, WARM_STOCK) for i in range(1, WARM_EVENTS + 1)]
members = list(range(B + 1, B + MEMBERS + 1))
warm_members = list(range(WARM_MEMBER_BASE + 1, WARM_MEMBER_BASE + MEMBERS + 1))
at = "TIMESTAMP(DATE_SUB(@d, INTERVAL 30 DAY), '09:00:00')"

w(f'''-- 쿠폰 발급 부하 시험 원천 데이터(loadtest/coupon/gen_data.py 가 만든다)
SET @d = DATE('{args.date}');
''')

rows('member', ['member_id', 'provider_user_id', 'nickname', 'status', 'last_login_at', 'created_at', 'updated_at',
                'withdrawn_at', 'notification_opt_in', 'location_opt_in', 'location_opt_in_at', 'suspended_at',
                'suspended_until', 'suspension_reason'],
     [[str(m), q(f'loadtest-coupon-{m}'), q(f'쿠폰{m - B}'), "'ACTIVE'", at, at, at, 'NULL', '1', '1', at, 'NULL', 'NULL',
       'NULL'] for m in members + warm_members])
rows('member_profile', ['member_profile_id', 'member_id', 'gender', 'age_group', 'location_nickname', 'road_address',
                        'latitude', 'longitude', 'onboarding_completed_at', 'created_at', 'updated_at'],
     [[str(m), str(m), "'MALE'", "'AGE_20S'", "'회사'", q(f'서울 마포구 쿠폰로 {m - B}'), '37.5563000', '126.9220000', at, at, at]
      for m in members + warm_members])

rows('owner', ['owner_id', 'email', 'password_hash', 'role', 'status', 'tutorial_viewed', 'suspended_at', 'suspension_reason',
               'withdrawn_at', 'last_login_at', 'created_at', 'updated_at'],
     [[str(c), q(f'loadtest-coupon-{c}@lunchcatch.test'), "'loadtest'", "'OWNER'", "'ACTIVE'", '1', 'NULL', 'NULL', 'NULL',
       'NULL', at, at] for c, _ in campaigns])
rows('store', ['store_id', 'owner_id', 'name', 'category_code', 'representative_name', 'phone', 'road_address', 'latitude',
               'longitude', 'kakao_place_id', 'business_registration_number', 'business_verification_status',
               'business_verified_at', 'finalized', 'finalized_at', 'created_at', 'updated_at'],
     [[str(c), str(c), q(f'쿠폰가게{c - B}'), "'KOREAN'", q(f'쿠폰대표{c - B}'), q(f'02-000-{c - B:04d}'),
       q(f'서울 마포구 쿠폰대로 {c - B}'), '37.5563000', '126.9220000', q(f'loadtest-coupon-{c}'), q(f'{c - B:010d}'),
       "'VERIFIED'", at, '1', at, at, at] for c, _ in campaigns])
rows('store_menu', ['store_menu_id', 'store_id', 'name', 'price', 'description', 'sort_order', 'created_at', 'updated_at'],
     [[str(c), str(c), q(f'쿠폰메뉴{c - B}'), '9000', "'쿠폰 부하 시험 메뉴'", '1', at, at] for c, _ in campaigns])

# 쿠폰은 하루 종일 쓸 수 있게 둔다. 사용 종료 시각을 넘으면 발급도 거절된다
start = "DATE_SUB(@d, INTERVAL 1 DAY)"
changed = f"TIMESTAMP({start}, '00:00:00')"
rows('campaign', ['campaign_id', 'owner_id', 'store_id', 'status', 'status_changed_at', 'paused_reason', 'discount_target_type',
                  'discount_type', 'discount_value', 'target_menu_id', 'issue_quantity', 'usable_start_time', 'usable_end_time',
                  'min_order_amount', 'notice', 'target_radius', 'target_gender', 'target_age_groups', 'daily_budget',
                  'pending_daily_budget', 'start_date', 'end_date', 'created_at', 'updated_at'],
     [[str(c), str(c), str(c), "'ACTIVE'", changed, 'NULL', "'ALL'", "'AMOUNT'", '1000', 'NULL', str(n),
       "'00:00:00'", "'23:59:00'", 'NULL', 'NULL', '3000', "'ALL'", "'AGE_20S,AGE_30S,AGE_40S,AGE_50_PLUS'", '1000000', 'NULL',
       start, 'DATE_ADD(@d, INTERVAL 30 DAY)', at, changed] for c, n in campaigns])

# 측정 회원 i 는 측정 캠페인 (i mod 20) 하나를, 데우기 회원은 데우기 캠페인 셋을 찜한다. 찜이 없으면 COUPON-004 로 거절된다
wishes = [[str(m), str(B + 1 + (m - B - 1) % EVENTS), str(B + 1 + (m - B - 1) % EVENTS), at, at] for m in members]
wishes += [[str(m), str(c), str(c), at, at] for m in warm_members for c, _ in campaigns[EVENTS:]]
rows('wishlist', ['member_id', 'campaign_id', 'store_id', 'created_at', 'updated_at'], wishes)

w(f'''
-- 재실행 API 를 부를 관리자(B + 1)
INSERT INTO admin (admin_id, login_id, password_hash, name, role, status, deleted_at, created_at, updated_at)
SELECT {B + 1}, 'loadtest-admin', 'loadtest', '부하관리자', 'SUPER_ADMIN', 'ACTIVE', NULL, {at}, {at}
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM admin WHERE admin_id = {B + 1});

-- 그날 쿠폰 작업을 실패로 둔다. prepare 가 관리자 재실행 API 로 회차와 재고, 발급 큐, 오픈을 차례로 만든다
DELETE FROM batch_execution_log WHERE business_date = @d AND job_name IN ('COUPON_PREPARE', 'COUPON_QUEUE_PREPARE', 'COUPON_OPEN');
INSERT INTO batch_execution_log (job_name, business_date, status, finished_at, failure_reason, processed_count, owner_id,
                                 created_at, updated_at)
VALUES ('COUPON_PREPARE', @d, 'FAILED', NOW(6), 'loadtest: 재실행으로 돌린다', NULL, 'loadtest', NOW(6), NOW(6)),
       ('COUPON_QUEUE_PREPARE', @d, 'FAILED', NOW(6), 'loadtest: 재실행으로 돌린다', NULL, 'loadtest', NOW(6), NOW(6)),
       ('COUPON_OPEN', @d, 'FAILED', NOW(6), 'loadtest: 재실행으로 돌린다', NULL, 'loadtest', NOW(6), NOW(6));
''')

print('\n'.join(out))
