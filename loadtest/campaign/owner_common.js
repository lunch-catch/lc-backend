import http from 'k6/http';
import { Counter } from 'k6/metrics';
import { ownerCookie } from '../lib/token.js';

/*
 * 점주 캠페인 시나리오 둘(owner_normal.js, owner_conflict.js)이 함께 쓰는 것이다(#1593).
 * 점주 번호는 owner_groups.json 의 묶음 순서대로 이어지고 시드 생성기(gen_owner_data.py)도 같은 파일을 읽는다.
 */
const BASE_URL = __ENV.BASE_URL;
const SECRET = __ENV.JWT_SECRET;
const config = JSON.parse(open('./owner_groups.json'));

const GROUPS = {};
let next = config.idBase + 1;
for (const group of config.groups) {
  GROUPS[group.name] = { first: next, count: group.count };
  next += group.count;
}

// 응답마다 1 을 더한다. 결과의 상태 코드와 오류 코드 분포를 이 꼬리표로 센다
const responses = new Counter('owner_responses');

// 묶음의 index 번째 점주 번호다. 점주 번호는 그 점주의 가게 번호와 처음 넣은 캠페인 번호이기도 하다
export function ownerAt(name, index) {
  const group = GROUPS[name];
  if (index >= group.count) {
    throw new Error(`묶음 ${name} 의 점주 ${group.count}명을 다 썼다. owner_groups.json 의 수를 늘린다`);
  }
  return group.first + index;
}

export function groupSize(name) {
  return GROUPS[name].count;
}

// http.batch 에도 넣을 수 있게 요청 하나를 객체로 만든다
export function request(owner, method, path, body, tags) {
  const sessionKey = `00000000-0000-4000-8000-${String(owner).padStart(12, '0')}`;
  return {
    method,
    url: `${BASE_URL}${path}`,
    body: body ? JSON.stringify(body) : null,
    params: {
      headers: { Cookie: ownerCookie(SECRET, owner, sessionKey), 'Content-Type': 'application/json' },
      tags,
      timeout: '30s',
    },
  };
}

export function send(spec) {
  return http.request(spec.method, spec.url, spec.body, spec.params);
}

// 응답 본문의 code 와 data 다. 본문이 JSON 이 아니면 비어 있다
export function envelope(response) {
  try {
    return response.json() || {};
  } catch (e) {
    return {};
  }
}

export function record(response, tags) {
  responses.add(1, { ...tags, status: String(response.status), code: String(envelope(response).code || '-') });
}

export function createBody(owner) {
  return {
    storeId: owner,
    discountTargetType: 'ALL',
    discountType: 'AMOUNT',
    discountValue: 1000,
    issueQuantity: 100,
    usableStartTime: '11:30',
    usableEndTime: '13:00',
  };
}

// 노출 대상 세 값은 함께 보내야 한다. 성별을 번갈아 바꿔 실제 UPDATE 가 나게 한다
export function patchBody(index) {
  return {
    targetRadius: 1000,
    targetGender: index % 2 === 0 ? 'MALE' : 'ALL',
    targetAgeGroups: ['AGE_20S', 'AGE_30S'],
  };
}
