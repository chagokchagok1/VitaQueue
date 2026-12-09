-- 재고 복구 (주문 취소·반품)
-- KEYS[1]: 재고 키 (product-Stock:{productId})
-- ARGV[1]: 복구 수량 (1 이상)
-- 반환: 0 이상 = 복구 후 재고, -2 = 재고 키 없음
if redis.call('EXISTS', KEYS[1]) == 0 then
    return -2
end
return redis.call('INCRBY', KEYS[1], tonumber(ARGV[1]))
