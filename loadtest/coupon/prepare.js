import http from 'k6/http';
import { sleep, fail } from 'k6';
import { adminCookie } from '../lib/token.js';

/*
 * 생성기가 FAILED 로 둔 그날 쿠폰 작업 셋을 관리자 재실행 API 로 차례로 돌리고 끝날 때마다 기다린다.
 * COUPON_PREPARE 가 회차와 재고를, COUPON_QUEUE_PREPARE 가 Redis 발급 큐를, COUPON_OPEN 이 오픈 이벤트를 만든다.
 * 셋은 실행 시각만 다른 독립 작업이라 앞 작업이 끝난 뒤에 다음 작업을 부른다.
 *
 *   k6 run -e BASE_URL=http://localhost:8080 -e JWT_SECRET=... -e BUSINESS_DATE=2026-11-30 loadtest/coupon/prepare.js
 */
const BASE_URL = __ENV.BASE_URL;
const DATE = __ENV.BUSINESS_DATE;
const ADMIN_ID = Number(__ENV.ADMIN_ID || 30000001);
const WAIT_SECONDS = Number(__ENV.WAIT_SECONDS || 300);
const JOBS = ['COUPON_PREPARE', 'COUPON_QUEUE_PREPARE', 'COUPON_OPEN'];

export const options = { vus: 1, iterations: 1 };

// 작업 하나를 재실행하고 SUCCESS 가 될 때까지 기다린다
function retry(headers, job) {
  const res = http.post(`${BASE_URL}/v1/admin/batch-executions/${job}/${DATE}:retry`, null, { headers });
  if (res.status !== 202) {
    fail(`${job} 재실행 접수 실패: ${res.status} ${res.body}`);
  }
  const query = `from=${DATE}&to=${DATE}&jobName=${job}`;
  for (let waited = 0; waited < WAIT_SECONDS; waited += 2) {
    sleep(2);
    const page = http.get(`${BASE_URL}/v1/admin/batch-executions?${query}`, { headers });
    const items = page.status === 200 ? page.json('data.items') || [] : [];
    const row = items[0] || {};
    if (row.status === 'SUCCESS') {
      console.log(`level=info ${job} 이 끝났다(${waited + 2}초, 처리 ${row.processedCount})`);
      return;
    }
    if (row.status === 'FAILED') {
      fail(`${job} 이 실패했다: ${row.failureReason}`);
    }
  }
  fail(`${WAIT_SECONDS}초 안에 ${job} 이 끝나지 않았다`);
}

export default function () {
  if (!BASE_URL || !__ENV.JWT_SECRET || !DATE) {
    fail('BASE_URL, JWT_SECRET, BUSINESS_DATE 가 필요하다');
  }
  const headers = { Cookie: adminCookie(__ENV.JWT_SECRET, ADMIN_ID) };
  for (const job of JOBS) {
    retry(headers, job);
  }
}
