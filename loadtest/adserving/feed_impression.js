import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter } from 'k6/metrics';
import { BASE_URL, FEED_THRESHOLDS, feedOptions, feedSetup, requestFeed } from './feed_common.js';
import { holdThresholds } from '../lib/phases.js';

/*
 * 피드를 받고 받은 카드마다 노출을 보낸다(#997). 쓰기 구조의 버전을 같은 조건으로 비교하는 시나리오다.
 * 노출 수집과 서빙 로그 두 쓰기가 함께 부하를 받는다(docs/design/adserving/adserving_요청_중_쓰기_설계.md).
 * 조건(램프업, 유지 시간, 회원 대역, 요청 이름)은 feed_common.js 가 갖는다.
 */
const impressionResults = new Counter('impression_results');
// 대기열이 차서 503 을 받아 다시 보낸 수와, 다시 보내기를 다 쓰고 포기한 수다(#1573). 포기한 수가 클라이언트 쪽 유실이다
const impressionRetries = new Counter('impression_retries');
const impressionGaveUp = new Counter('impression_gave_up');

/*
 * 명세의 클라이언트 규칙이다(#1573). 503 을 받으면 Retry-After 를 지키고 5, 10, 20초(±20%)를 기다려 최대 3번 더 보낸다.
 * 카드마다 기다리면 반복 하나가 수 분으로 늘어 VU 가 모자라므로 503 을 받은 카드를 모아 한 번에 기다렸다가 다시 보낸다.
 */
const RETRY_DELAYS = [5, 10, 20];

export const options = feedOptions({
  ...FEED_THRESHOLDS,
  ...holdThresholds('impression', 500),
  'impression_results{phase:hold}': ['count>=0'],
  'impression_retries{phase:hold}': ['count>=0'],
  'impression_gave_up{phase:hold}': ['count>=0'],
});

export function setup() {
  feedSetup();
}

export default function () {
  const { cards, headers, lat, lng, phase } = requestFeed();

  let pending = [];
  for (const card of cards) {
    const sent = { card, displayedAt: new Date().toISOString() };
    if (send(sent, headers, lat, lng, phase) === 503) {
      pending.push(sent);
    }
  }
  for (const delay of RETRY_DELAYS) {
    if (pending.length === 0) {
      return;
    }
    sleep(delay * (0.8 + Math.random() * 0.4));
    impressionRetries.add(pending.length, { phase });
    pending = pending.filter((sent) => send(sent, headers, lat, lng, phase) === 503);
  }
  impressionGaveUp.add(pending.length, { phase });
}

function send(sent, headers, lat, lng, phase) {
  const res = http.post(`${BASE_URL}/v1/impressions`, JSON.stringify({
    serveId: sent.card.serveId,
    campaignId: sent.card.campaignId,
    displayedAt: sent.displayedAt,
    latitude: lat,
    longitude: lng,
    viewedMs: 1500,
  }), { headers, tags: { api: 'impression', phase, name: 'POST /v1/impressions' } });
  if (check(res, { 'impression 202': (r) => r.status === 202 })) {
    impressionResults.add(1, { validity: res.json('data.validity'), phase });
  }
  return res.status;
}
