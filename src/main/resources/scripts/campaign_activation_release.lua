-- 활성화 처리 중 표시를 내가 남긴 것일 때만 지운다. TTL 이 지나 다른 요청이 새로 남긴 표시는 지우지 않는다(#1599).
-- KEYS: 1=표시 키
-- ARGV: 1=표시를 남길 때 넣은 값
if redis.call('GET', KEYS[1]) == ARGV[1] then
  return redis.call('DEL', KEYS[1])
end
return 0
