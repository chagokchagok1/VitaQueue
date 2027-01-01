-- 한 주문에 담긴 여러 상품의 재고를 전부 차감하거나, 하나라도 안 되면 전부 그대로 둔다
-- KEYS[i]: 재고 키 (product-Stock:{productId}), 서로 달라야 한다
-- ARGV[i]: KEYS[i]의 차감 수량 (1 이상)
-- 반환: 0 = 전부 차감, -1 = 재고 부족인 상품이 있음, -2 = 재고 키가 없는 상품이 있음
-- Lua는 도중에 오류가 나도 앞의 변경을 되돌리지 않으므로, 확인을 모두 끝낸 뒤에만 차감한다
for i = 1, #KEYS do
    local stock = redis.call('GET', KEYS[i])
    if not stock then
        return -2
    end
    if tonumber(stock) < tonumber(ARGV[i]) then
        return -1
    end
end
for i = 1, #KEYS do
    redis.call('DECRBY', KEYS[i], ARGV[i])
end
return 0
