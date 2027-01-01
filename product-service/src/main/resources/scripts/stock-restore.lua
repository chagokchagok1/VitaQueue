-- 한 주문의 재고와 구매자의 산 수량을 정확히 한 번만 되돌린다 (주문 취소·만료·반품)
-- 상품 i(1..n)마다 KEYS 2개: 재고(product-Stock:{productId}), 사용자별 산 수량(purchased:{productId}, hash)
-- KEYS[2n+1]: 복구 기록 키 (stock-restored:{orderId})
-- ARGV[1..n]: 복구 수량 (1 이상), ARGV[n+1]: 구매자 ID, ARGV[n+2]: 복구 기록의 보관 시간(초). 상품은 서로 달라야 한다
-- 반환: 0 = 전부 복구, 1 = 이미 복구한 주문, -2 = 재고 키가 없는 상품이 있음(아무것도 바꾸지 않음)
-- 확인, 복구, 기록이 한 스크립트 안에 있어 같은 요청이 동시에 와도 한 번만 반영된다
local record = KEYS[#KEYS]
local n = (#KEYS - 1) / 2
local user = ARGV[n + 1]
if redis.call('EXISTS', record) == 1 then
    return 1
end
for i = 1, n do
    if redis.call('EXISTS', KEYS[i * 2 - 1]) == 0 then
        return -2
    end
end
for i = 1, n do
    redis.call('INCRBY', KEYS[i * 2 - 1], ARGV[i])
    -- 세지 않은 구매(일반 상품, 제한 도입 전 주문)도 있으므로 0 밑으로 내려가지 않게 한다
    local bought = redis.call('HGET', KEYS[i * 2], user)
    if bought then
        if tonumber(bought) > tonumber(ARGV[i]) then
            redis.call('HINCRBY', KEYS[i * 2], user, -tonumber(ARGV[i]))
        else
            redis.call('HDEL', KEYS[i * 2], user)
        end
    end
end
redis.call('SET', record, '1', 'EX', ARGV[n + 2])
return 0
