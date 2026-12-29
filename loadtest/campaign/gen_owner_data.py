# 점주 캠페인 API 부하 시험의 원천 데이터 SQL 을 만든다(#1593).
#
#   python3 loadtest/campaign/gen_owner_data.py --date 2026-12-28 > build/loadtest-owner-campaign.sql
#
# 점주 묶음마다의 수와 처음 상태는 owner_groups.json 이 갖고 k6 시나리오도 같은 파일을 읽는다.
# 번호는 6,000만 대역이다. 점주, 가게, 처음 넣는 캠페인이 같은 번호를 쓰고 묶음 순서대로 이어진다.
# 다시 돌리면 그 대역 점주의 행을 지우고 다시 넣는다. 부하 시험 DB 와 로컬에만 넣는다.
import argparse
import json
import pathlib
import sys

CHUNK = 1000

p = argparse.ArgumentParser()
p.add_argument('--date', required=True, help='측정하는 날(YYYY-MM-DD). 집행 기간을 이 날짜에서 센다')
p.add_argument('--image-key', default='loadtest/campaign/poster.png', help='포스터 이미지의 S3 키')
args = p.parse_args()

config = json.loads((pathlib.Path(__file__).parent / 'owner_groups.json').read_text(encoding='utf-8'))
B = config['idBase']
# 상태마다의 (시작일, 종료일)이다. 영업일에서의 일수다
DAYS = {'DRAFT': (1, 14), 'SCHEDULED': (1, 14), 'ACTIVE': (-1, 30), 'PAUSED': (-5, 30)}

owners = []
next_id = B + 1
for group in config['groups']:
    for _ in range(group['count']):
        owners.append((next_id, group))
        next_id += 1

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


def session_key(owner_id):
    return f'00000000-0000-4000-8000-{owner_id:012d}'


at = 'NOW(6)'

w(f'''-- 점주 캠페인 API 부하 시험 원천 데이터(loadtest/campaign/gen_owner_data.py 가 만든다)
SET @d = DATE('{args.date}');
SET @lo = {B + 1};
SET @hi = {B + 999_999};

-- 1. 지우기. 시험 중에 API 로 만든 캠페인은 번호가 대역 밖일 수 있어 점주 번호로 지운다
DELETE r FROM poster_moderation_result r JOIN poster p ON p.poster_id = r.poster_id
    JOIN campaign c ON c.campaign_id = p.campaign_id WHERE c.owner_id BETWEEN @lo AND @hi;
DELETE p FROM poster p JOIN campaign c ON c.campaign_id = p.campaign_id WHERE c.owner_id BETWEEN @lo AND @hi;
DELETE l FROM campaign_status_log l JOIN campaign c ON c.campaign_id = l.campaign_id WHERE c.owner_id BETWEEN @lo AND @hi;
DELETE FROM campaign WHERE owner_id BETWEEN @lo AND @hi;
DELETE FROM template WHERE template_id = @lo;
DELETE FROM store_campaign_summary WHERE store_id BETWEEN @lo AND @hi;
DELETE FROM store WHERE store_id BETWEEN @lo AND @hi;
DELETE FROM owner_session WHERE owner_id BETWEEN @lo AND @hi;
DELETE FROM owner WHERE owner_id BETWEEN @lo AND @hi;
''')

w(f'\n-- 2. 점주, 로그인 세션, 가게 {len(owners)}개씩\n')
rows('owner', ['owner_id', 'email', 'password_hash', 'status', 'created_at', 'updated_at'],
     [[str(o), q(f'loadtest-owner-{o}@lunchcatch.test'), "'loadtest'", "'ACTIVE'", at, at] for o, _ in owners])
rows('owner_session', ['session_key', 'owner_id', 'generation', 'refresh_token_hash', 'expires_at', 'created_at',
                       'updated_at'],
     [[q(session_key(o)), str(o), '0', f'SHA2({q(session_key(o))}, 256)', 'DATE_ADD(NOW(6), INTERVAL 2 DAY)', at, at]
      for o, _ in owners])
rows('store', ['store_id', 'owner_id', 'name', 'category_code', 'representative_name', 'business_verification_status',
               'business_verified_at', 'latitude', 'longitude', 'finalized', 'finalized_at', 'created_at', 'updated_at'],
     [[str(o), str(o), q(f'부하가게{o - B}'), "'KOREAN'", q('대표자'), "'VERIFIED'", at, '37.5', '127.0', '1', at, at, at]
      for o, _ in owners])

campaigns = []
posters = []
for o, group in owners:
    status = group['status']
    if status is None:
        continue
    start, end = DAYS[status]
    campaigns.append([
        str(o), str(o), str(o), q(status), at, "'OWNER'" if status == 'PAUSED' else 'NULL',
        "'ALL'", "'AMOUNT'", '1000', '100', "'11:30:00'", "'13:00:00'", '1000', "'ALL'",
        q('AGE_20S,AGE_30S,AGE_40S,AGE_50_PLUS'), '10000',
        f'DATE_ADD(@d, INTERVAL {start} DAY)', f'DATE_ADD(@d, INTERVAL {end} DAY)', at, at])
    if group.get('poster'):
        posters.append([str(o), '@lo', q('부하 시험 포스터'),
                        q(json.dumps({'headline': {'type': 'TEXT', 'value': '점심 할인'}}, ensure_ascii=False)),
                        q('<div>점심 할인</div>'), q(args.image_key), at, at])

w(f'\n-- 3. 캠페인 {len(campaigns)}건\n')
rows('campaign', ['campaign_id', 'owner_id', 'store_id', 'status', 'status_changed_at', 'paused_reason',
                  'discount_target_type', 'discount_type', 'discount_value', 'issue_quantity', 'usable_start_time',
                  'usable_end_time', 'target_radius', 'target_gender', 'target_age_groups', 'daily_budget',
                  'start_date', 'end_date', 'created_at', 'updated_at'], campaigns)

w(f'\n-- 4. 활성화 대상의 포스터 {len(posters)}건\n')
w(f"INSERT INTO template (template_id, name, status, active, created_at, updated_at)\n"
  f"VALUES (@lo, '부하 시험 템플릿', 'DRAFT', FALSE, {at}, {at});\n")
rows('poster', ['campaign_id', 'template_id', 'title', 'slot_values', 'html_content', 'image_object_key', 'created_at',
                'updated_at'], posters)

# Windows 의 기본 출력 인코딩은 cp949 라 한글이 깨진다
sys.stdout.reconfigure(encoding='utf-8')
print('\n'.join(out))
