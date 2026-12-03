import http from 'k6/http';
import exec from 'k6/execution';
import { check, fail, sleep } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';
import { memberCookie } from '../lib/token.js';

/*
 * 쿠폰 발급의 선착순 몰림을 잰다. 조건은 docs/design/coupon/loadtest/쿠폰_부하_시험.md 가 갖는다.
 * 램프업(warm)은 데우기 이벤트 셋에 초당 0건에서 WARM_RATE 건까지 올려 데운다. 데우기 이벤트는 재고가 남아 소진되지 않는다.
 * 유지 구간(spike)은 2026-10-26 의 쿠폰 시험과 같다. 측정 회원 5,000명이 한 번씩, 처음 100명은 곧바로, 나머지는 10초에 걸쳐 측정 이벤트 20개에 고르게 요청한다.
 * 결과는 유지 구간(phase:hold)만 센다. 소진(409 COUPON-006)은 기대한 결과라 실패로 세지 않는다.
 */
const BASE_URL = __ENV.BASE_URL;
const SECRET = __ENV.JWT_SECRET;
const WARM_SECONDS = Number(__ENV.WARM_SECONDS || 300);
const WARM_RATE = Number(__ENV.WARM_RATE || 90);
// 데우기가 끝나고 몰림이 시작되기 전까지 비우는 초다. 데우기에 쌓인 발급 묶음이 몰림에 섞이지 않게 한다
const GAP_SECONDS = Number(__ENV.GAP_SECONDS || 10);
const SPIKE_SECONDS = Number(__ENV.SPIKE_SECONDS || 10);
const INITIAL = Number(__ENV.INITIAL || 100);
const MEMBERS = Number(__ENV.MEMBERS || 5000);
const MEMBER_BASE = Number(__ENV.MEMBER_BASE || 30000001);
const WARM_MEMBER_BASE = Number(__ENV.WARM_MEMBER_BASE || 30010001);
const TIMEOUT_SECONDS = 60;
// run.sh 가 정한 유지 구간의 길이다. 몰림이 일찍 끝나도 k6 가 이 구간 끝까지 돌아야 회차가 유효하다
const HOLD_MS = Number(__ENV.HOLD_MS || 30000);
// run.sh 가 DB 에서 읽어 캠페인 번호 순으로 넘긴다. 측정 회원 i 는 i mod 20 번째 이벤트를 찜했다(gen_data.py)
const EVENT_IDS = (__ENV.EVENT_IDS || '').split(',').filter(Boolean).map(Number);
const WARM_EVENT_IDS = (__ENV.WARM_EVENT_IDS || '').split(',').filter(Boolean).map(Number);
const STOCK = Number(__ENV.STOCK || 100);
const EXPECTED_ISSUED = Math.min(STOCK, MEMBERS / EVENT_IDS.length) * EVENT_IDS.length;

const issued = new Counter('coupon_issued');
const soldOut = new Counter('coupon_sold_out');
const unexpected = new Rate('coupon_unexpected');
const issuedDuration = new Trend('coupon_issued_duration', true);
const soldOutDuration = new Trend('coupon_sold_out_duration', true);

export const options = {
  scenarios: {
    warm: {
      executor: 'ramping-arrival-rate',
      exec: 'warm',
      startRate: 0,
      timeUnit: '1s',
      stages: [{ duration: `${WARM_SECONDS}s`, target: WARM_RATE }],
      preAllocatedVUs: 100,
      maxVUs: 1000,
      tags: { phase: 'ramp' },
    },
    spike: {
      executor: 'per-vu-iterations',
      exec: 'spike',
      vus: MEMBERS,
      iterations: 1,
      startTime: `${WARM_SECONDS + GAP_SECONDS}s`,
      maxDuration: `${SPIKE_SECONDS + TIMEOUT_SECONDS + 10}s`,
      gracefulStop: '5s',
      tags: { phase: 'hold' },
    },
  },
  // 목표는 coupon-api-design.md 의 "발급 성능 목표" 와 2026-10-26 시험의 기대 결과다. 시험을 멈추지 않고 결과에 통과 여부만 남긴다
  thresholds: {
    'coupon_issued_duration{phase:hold}': ['p(95)<=700', 'p(99)<=1000'],
    'http_req_failed{api:coupon,phase:hold}': ['rate<=0.001'],
    // 결과 문서의 핵심 수치 칸이 읽는다. 성공에는 기대한 소진(409)이 섞이고, 발급만의 지연은 coupon_issued_duration 이 판정한다
    'http_req_duration{api:coupon,phase:hold,expected_response:true}': ['p(99)<=1000'],
    'http_req_duration{api:coupon,phase:hold,expected_response:false}': ['p(99)>=0'],
    'coupon_issued{phase:hold}': [`count==${EXPECTED_ISSUED}`],
    'coupon_sold_out{phase:hold}': [`count==${MEMBERS - EXPECTED_ISSUED}`],
    'coupon_unexpected{phase:hold}': ['rate==0'],
    'coupon_sold_out_duration{phase:hold}': ['p(99)>=0'],
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
  systemTags: ['proto', 'status', 'method', 'name', 'group', 'check', 'error', 'error_code', 'scenario', 'expected_response'],
};

// 소진(409)은 기대한 응답이다. 업무 코드는 아래에서 따로 가린다
http.setResponseCallback(http.expectedStatuses(201, 409));

export function setup() {
  if (!BASE_URL || !SECRET) {
    fail('BASE_URL 과 JWT_SECRET 이 필요하다');
  }
  if (EVENT_IDS.length === 0 || WARM_EVENT_IDS.length === 0 || MEMBERS % EVENT_IDS.length !== 0) {
    fail(`EVENT_IDS(${EVENT_IDS.length}개)와 WARM_EVENT_IDS 가 필요하고 회원 수가 이벤트 수로 나눠져야 한다`);
  }
  // 시나리오는 setup 이 끝나자마자 시작한다. run.sh 가 이 시각으로 유지 구간의 경계를 계산한다
  console.log(`scenario_start ${Date.now()}`);
}

// 발급을 한 번 보내고 결과를 가른다. 발급(201)과 소진(409 COUPON-006)이 아니면 기대하지 않은 응답이다
function issue(memberId, eventId) {
  const res = http.post(`${BASE_URL}/v1/coupons`, JSON.stringify({ eventId }), {
    headers: { Cookie: memberCookie(SECRET, memberId), 'Content-Type': 'application/json' },
    timeout: `${TIMEOUT_SECONDS}s`,
    tags: { api: 'coupon', name: 'POST /v1/coupons' },
  });
  let code = '';
  try { code = res.json('code') || ''; } catch (_) { code = ''; }
  const ok = res.status === 201 && code === 'SUCCESS';
  const exhausted = res.status === 409 && code === 'COUPON-006';
  check(res, { 'coupon 201 or sold out': () => ok || exhausted });
  issued.add(ok ? 1 : 0);
  soldOut.add(exhausted ? 1 : 0);
  unexpected.add(!ok && !exhausted, { code: code || String(res.status) });
  if (ok) issuedDuration.add(res.timings.duration);
  if (exhausted) soldOutDuration.add(res.timings.duration);
}

// 데우기 회원이 데우기 이벤트 셋을 차례로 받는다. 회원 수 x 3 을 넘는 반복은 중복(409 COUPON-005)이 되지만 램프업이라 결과에 들지 않는다
export function warm() {
  const i = exec.scenario.iterationInTest;
  issue(WARM_MEMBER_BASE + (i % MEMBERS), WARM_EVENT_IDS[Math.floor(i / MEMBERS) % WARM_EVENT_IDS.length]);
}

// 측정 회원 하나가 정해진 시각에 한 번 요청한다
export function spike() {
  // VU 번호는 데우기 시나리오와 섞여 매겨진다. 이 시나리오 안에서 반복마다 하나씩인 번호로 회원을 고른다
  const index = exec.scenario.iterationInTest;
  if (index >= MEMBERS) exec.test.abort(`몰림 반복 번호가 회원 범위를 벗어났다: ${index}`);
  const offsetMs = index < INITIAL ? 0 : (index - INITIAL + 1) / (MEMBERS - INITIAL) * SPIKE_SECONDS * 1000;
  const waitMs = exec.scenario.startTime + offsetMs - Date.now();
  if (waitMs > 0) sleep(waitMs / 1000);
  issue(MEMBER_BASE + index, EVENT_IDS[index % EVENT_IDS.length]);
  // 응답을 받은 뒤 유지 구간 끝까지 기다린다. 요청은 더 보내지 않고 k6 가 구간 끝 전에 끝나 무효가 되는 것만 막는다
  const restMs = exec.scenario.startTime + HOLD_MS + 1000 - Date.now();
  if (restMs > 0) sleep(restMs / 1000);
}
