-- 재고 차감 (GET → 비교 → DECRBY를 Redis 안에서 원자적으로 실행)
-- KEYS[1]: 재고 키 (product-Stock:{productId})
-- ARGV[1]: 차감 수량 (1 이상)
-- 반환: 0 이상 = 차감 후 재고, -1 = 재고 부족, -2 = 재고 키 없음
local stock = redis.call('GET', KEYS[1])
if not stock then
    return -2
end
local quantity = tonumber(ARGV[1])
if tonumber(stock) < quantity then
    return -1
end
return redis.call('DECRBY', KEYS[1], quantity)
