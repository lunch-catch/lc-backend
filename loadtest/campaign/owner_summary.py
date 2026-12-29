# k6 의 JSON 출력에서 점주 캠페인 시나리오의 요청 수, 지연, 응답 코드 분포를 낸다(#1593).
#
#   python3 loadtest/campaign/owner_summary.py <k6 --out json 파일>
#
# 정상 부하는 유지 구간(phase:hold)만 API 마다 센다. 동시 요청은 조합과 API 마다 센다.
# 지연은 성공한 요청(expected_response:true)의 값이고 k6 와 같이 선형 보간한다.
import collections
import json
import sys

counts = collections.defaultdict(collections.Counter)
durations = collections.defaultdict(list)

with open(sys.argv[1], encoding='utf-8') as f:
    for line in f:
        point = json.loads(line)
        if point.get('type') != 'Point' or point['metric'] not in ('owner_responses', 'http_req_duration'):
            continue
        tags = point['data']['tags']
        if 'combo' not in tags and tags.get('phase') != 'hold':
            continue
        key = (tags.get('combo', ''), tags['api'])
        if point['metric'] == 'owner_responses':
            counts[key][f"{tags['status']}/{tags['code']}"] += int(point['data']['value'])
        elif tags.get('expected_response') == 'true':
            durations[key].append(point['data']['value'])


def percentile(values, p):
    if not values:
        return '-'
    at = (len(values) - 1) * p / 100
    low = int(at)
    high = min(low + 1, len(values) - 1)
    return f'{values[low] + (values[high] - values[low]) * (at - low):.1f}'


print('| 조합 | API | 요청 | p50 | p95 | p99 | 응답(상태/코드) |')
print('|---|---|---|---|---|---|---|')
for key in sorted(counts):
    values = sorted(durations[key])
    distribution = ', '.join(f'{k} {v}' for k, v in sorted(counts[key].items()))
    print(f"| {key[0] or '-'} | {key[1]} | {sum(counts[key].values())} | {percentile(values, 50)} | {percentile(values, 95)} "
          f"| {percentile(values, 99)} | {distribution} |")
