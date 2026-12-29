import exec from 'k6/execution';
import http from 'k6/http';
import { Counter } from 'k6/metrics';
import { createBody, envelope, groupSize, ownerAt, patchBody, record, request } from './owner_common.js';

/*
 * 같은 캠페인과 같은 가게에 요청을 동시에 보낸다(#1593). 조합과 기대 응답은 점주_캠페인_API_부하_시험_결과.md 의 3장이 갖는다.
 * 한 번의 시도는 점주 하나를 쓰고 요청을 http.batch 로 함께 보낸다. 시도끼리는 겹치지 않게 VU 하나로 차례로 돈다.
 */
const transitions = (action, count) => (owner) => Array(count).fill(['POST', `/v1/owner/campaigns/${owner}:${action}`, action]);
const creates = (count) => (owner) => Array(count).fill(['POST', '/v1/owner/campaigns', 'create', createBody(owner)]);
const sorted = (responses) => responses.map((r) => r.status).sort().join(',');
// 409 는 상태가 맞지 않아 거절한 것만 기대한다
const rejectedByState = (responses) => responses.every((r) => r.status !== 409 || envelope(r).code === 'CAMPAIGN-006');
const scheduled = (response) => (envelope(response).data || {}).status === 'SCHEDULED';

const CASES = {
  conflict_create_2: { requests: creates(2), expect: (r) => sorted(r) === '200,201' },
  conflict_create_5: { requests: creates(5), expect: (r) => sorted(r) === '200,200,200,200,201' },
  conflict_pause: { requests: transitions('pause', 2), expect: (r) => sorted(r) === '200,200' },
  conflict_resume: { requests: transitions('resume', 2), expect: (r) => sorted(r) === '200,200' },
  conflict_end: { requests: transitions('end', 2), expect: (r) => sorted(r) === '200,409' && rejectedByState(r) },
  conflict_cancel: { requests: transitions('cancel', 2), expect: (r) => sorted(r) === '200,200' },
  conflict_activate: {
    requests: transitions('activate', 2),
    expect: (r) => sorted(r) === '200,409' && rejectedByState(r) && r.filter((x) => x.status === 200).every(scheduled),
  },
  conflict_resume_end: {
    requests: (owner) => [...transitions('resume', 1)(owner), ...transitions('end', 1)(owner)],
    expect: (r) => sorted(r) === '200,409' && rejectedByState(r),
  },
  conflict_pause_resume: {
    requests: (owner) => [...transitions('pause', 1)(owner), ...transitions('resume', 1)(owner)],
    expect: (r) => sorted(r) === '200,200',
  },
  conflict_patch_activate: {
    requests: (owner, i) => [
      ['PATCH', `/v1/owner/campaigns/${owner}`, 'patch', patchBody(i)],
      ...transitions('activate', 1)(owner),
    ],
    expect: ([patch, activate]) => activate.status === 200 && scheduled(activate) && [200, 409].includes(patch.status) && rejectedByState([patch]),
  },
};

// TRIALS 는 조합마다의 시도 수다. 묶음의 점주 수를 넘지 않는다
const TRIALS = Number(__ENV.TRIALS || groupSize('conflict_pause'));
const NAMES = Object.keys(CASES);

const mismatches = new Counter('owner_mismatch');
// 409 는 기대한 응답이라 실패로 세지 않는다
http.setResponseCallback(http.expectedStatuses({ min: 200, max: 399 }, 409));

const thresholds = { owner_mismatch: ['count==0'] };
for (const api of ['create', 'patch', 'activate', 'pause', 'resume', 'end', 'cancel']) {
  thresholds[`http_req_duration{api:${api},expected_response:true}`] = ['p(99)<500'];
}
export const options = {
  scenarios: {
    conflict: { executor: 'shared-iterations', vus: 1, iterations: NAMES.length * TRIALS, maxDuration: '20m' },
  },
  thresholds,
  summaryTrendStats: ['p(50)', 'p(95)', 'p(99)', 'max'],
};

export default function () {
  const n = exec.scenario.iterationInTest;
  const name = NAMES[Math.floor(n / TRIALS)];
  const i = n % TRIALS;
  const owner = ownerAt(name, i);
  const specs = CASES[name].requests(owner, i);
  const responses = http.batch(specs.map(([method, path, api, body]) =>
    request(owner, method, path, body, { api, combo: name })));
  responses.forEach((response, k) => record(response, { api: specs[k][2], combo: name }));
  if (!CASES[name].expect(responses)) {
    mismatches.add(1, { combo: name });
    console.warn(`mismatch combo=${name} owner=${owner} responses=${responses.map((r) => `${r.status}:${envelope(r).code}:${(envelope(r).data || {}).status || '-'}`).join(' ')}`);
  }
}
