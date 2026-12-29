import exec from 'k6/execution';
import { Counter } from 'k6/metrics';
import { currentPhase, holdThresholds, logScenarioStart, phaseStages } from '../lib/phases.js';
import { createBody, envelope, groupSize, ownerAt, patchBody, record, request, send } from './owner_common.js';

/*
 * 점주 캠페인 API 의 정상 부하다(#1593). 비율과 판정 기준은 점주_캠페인_API_부하_시험_결과.md 의 1장과 2장이 갖는다.
 * 상태를 바꾸는 요청은 반복마다 다음 점주를 써서 같은 점주를 다시 쓰지 않는다. 조회와 수정은 patch 묶음을 돌려 쓴다.
 */

// 분당 요청 수다. 초당 0.5건을 정수로 나타내려고 분 단위로 둔다
const API = {
  list: { perMinute: 180, p99: 300 },
  detail: { perMinute: 180, p99: 500 },
  patch: { perMinute: 60, p99: 500 },
  create: { perMinute: 30, p99: 500 },
  activate: { perMinute: 30, p99: 500 },
  pause: { perMinute: 30, p99: 500 },
  resume: { perMinute: 30, p99: 500 },
  end: { perMinute: 30, p99: 500 },
  cancel: { perMinute: 30, p99: 500 },
};

// 2xx 지만 기대한 결과가 아닌 응답이다. 검수에 실패한 활성화는 200 이라 실패율에 잡히지 않는다
const unexpected = new Counter('owner_unexpected');

const scenarios = {};
let thresholds = { 'owner_unexpected{phase:hold}': ['count==0'] };
for (const [api, { perMinute, p99 }] of Object.entries(API)) {
  scenarios[api] = {
    executor: 'ramping-arrival-rate',
    exec: api,
    startRate: 0,
    timeUnit: '60s',
    stages: phaseStages(perMinute),
    preAllocatedVUs: 10,
    maxVUs: 100,
  };
  thresholds = { ...thresholds, ...holdThresholds(api, p99) };
}
export const options = { scenarios, thresholds, summaryTrendStats: ['p(50)', 'p(95)', 'p(99)', 'max'] };

export function setup() {
  logScenarioStart();
}

function call(api, owner, method, path, body, expected) {
  const tags = { api, phase: currentPhase() };
  const response = send(request(owner, method, path, body, tags));
  record(response, tags);
  if (!expected(response)) {
    unexpected.add(1, tags);
    console.warn(`unexpected api=${api} phase=${tags.phase} owner=${owner} status=${response.status} body=${String(response.body).slice(0, 200)}`);
  }
}

const ok = (response) => response.status === 200;
// 반복마다 다른 점주를 쓰는 요청의 순번이다
const index = () => exec.scenario.iterationInTest;
const pooled = () => ownerAt('patch', index() % groupSize('patch'));

export function list() {
  call('list', pooled(), 'GET', '/v1/owner/campaigns', null, ok);
}

export function detail() {
  const owner = pooled();
  call('detail', owner, 'GET', `/v1/owner/campaigns/${owner}`, null, ok);
}

export function patch() {
  const owner = pooled();
  // 점주를 돌려 쓰므로 순번이 아니라 점주를 몇 바퀴 돌았는지로 값을 고른다. 순번으로 고르면 같은 점주가 늘 같은 값을 받는다
  call('patch', owner, 'PATCH', `/v1/owner/campaigns/${owner}`, patchBody(Math.floor(index() / groupSize('patch'))), ok);
}

export function create() {
  const owner = ownerAt('create', index());
  call('create', owner, 'POST', '/v1/owner/campaigns', createBody(owner), (response) => response.status === 201);
}

export function activate() {
  const owner = ownerAt('activate', index());
  call('activate', owner, 'POST', `/v1/owner/campaigns/${owner}:activate`, null,
    (response) => response.status === 200 && (envelope(response).data || {}).status === 'SCHEDULED');
}

function transition(api) {
  const owner = ownerAt(api, index());
  call(api, owner, 'POST', `/v1/owner/campaigns/${owner}:${api}`, null, ok);
}

export function pause() {
  transition('pause');
}

export function resume() {
  transition('resume');
}

export function end() {
  transition('end');
}

export function cancel() {
  transition('cancel');
}
