import exec from 'k6/execution';

/*
 * 도메인과 상관없는 회차의 단계다(#1468). 시나리오가 목표 속도 하나로 데우기, 램프업, 유지를 만든다.
 *   데우기(phase:warmup) WARMUP_SECONDS 동안. 처음 30초에 초당 0건에서 목표의 절반까지 올리고 남은 시간은 그대로 둔다
 *   램프업(phase:ramp)   RAMP_UP_SECONDS 동안 목표의 절반에서 목표까지 올린다
 *   유지(phase:hold)     DURATION 동안 목표를 유지한다. 결과는 이 구간만 센다
 * 회차마다 reset 으로 앱을 다시 띄워 JIT 가 처음부터 시작하므로 일정한 부하로 데운 뒤 잰다(IBM, Repeatable measurements).
 * 데워지지 않은 JVM 에 첫 초부터 목표 부하를 걸면 처음 쌓인 줄이 끝까지 남아(#1361) 데우기도 처음 30초에 걸쳐 올린다.
 * 데우기 길이는 도메인마다 정한다. 정하는 법은 loadtest/README.md 의 데우기와 램프업 절이 갖는다.
 * 30초와 목표의 절반은 작성자가 정한 처음 값이고, 램프업 1분과 유지 5분은 k6 문서(Average-load)를 따른다
 */
if (__ENV.WARMUP_SECONDS === undefined || __ENV.WARMUP_SECONDS === '') {
  throw new Error('WARMUP_SECONDS 가 없다. 도메인의 run.sh 가 데우기 길이를 정해 넘긴다(loadtest/README.md 의 데우기와 램프업 절)');
}
export const WARMUP_SECONDS = Number(__ENV.WARMUP_SECONDS);
export const RAMP_UP_SECONDS = Number(__ENV.RAMP_UP_SECONDS || 60);
export const DURATION = __ENV.DURATION || '5m';
// 데우기를 처음 값까지 올리는 시간이다. 데우기가 이보다 짧으면 데우기 내내 올린다
const WARMUP_CLIMB_SECONDS = Math.min(30, WARMUP_SECONDS);

// ramping-arrival-rate 의 stages 다. 데우기 속도는 WARMUP_RATE 로 바꿀 수 있고 기본은 목표의 절반이다
export function phaseStages(target) {
  const warmupRate = Number(__ENV.WARMUP_RATE || Math.ceil(target / 2));
  return [
    ...(WARMUP_SECONDS > 0 ? [{ duration: `${WARMUP_CLIMB_SECONDS}s`, target: warmupRate }] : []),
    ...(WARMUP_SECONDS > WARMUP_CLIMB_SECONDS ? [{ duration: `${WARMUP_SECONDS - WARMUP_CLIMB_SECONDS}s`, target: warmupRate }] : []),
    { duration: `${RAMP_UP_SECONDS}s`, target },
    { duration: DURATION, target },
  ];
}

// 지금 반복이 어느 단계인지다. 요청의 phase 꼬리표로 붙여 판정 기준이 유지 구간만 보게 한다
export function currentPhase() {
  const elapsed = exec.instance.currentTestRunDuration;
  if (elapsed < WARMUP_SECONDS * 1000) {
    return 'warmup';
  }
  return elapsed < (WARMUP_SECONDS + RAMP_UP_SECONDS) * 1000 ? 'ramp' : 'hold';
}

/*
 * API 하나의 판정 기준이다. 지연은 성공한 요청(expected_response:true)으로, 오류는 실패율로 따로 판정한다(#1449).
 * 실패한 요청은 응답 시간이 아주 달라 섞으면 시간 초과가 p99 를 끌어 지연과 오류가 서로 덮는다.
 * 실패한 요청의 p99 는 판정에 쓰지 않고 결과에 남긴다. k6 는 기준을 둔 하위 지표만 요약에 남겨 늘 통과하는 기준(p(99)>=0)을 둔다.
 * 실패율 0.1% 는 서버 한 대의 한계를 판정하는 기준과 같다(lc-infra 오토스케일링 설계 8장)
 */
export function holdThresholds(api, p99Ms) {
  return {
    [`http_req_duration{api:${api},phase:hold,expected_response:true}`]: [`p(99)<${p99Ms}`],
    [`http_req_duration{api:${api},phase:hold,expected_response:false}`]: ['p(99)>=0'],
    [`http_req_failed{api:${api},phase:hold}`]: ['rate<0.001'],
  };
}

// 시나리오가 setup 끝에 부른다. 시나리오는 setup 이 끝나자마자 시작하고, common.sh 가 이 시각으로 유지 구간의 경계를 계산한다
export function logScenarioStart() {
  console.log(`scenario_start ${Date.now()}`);
}
