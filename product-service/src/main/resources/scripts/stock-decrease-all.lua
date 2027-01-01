-- 한 주문에 담긴 여러 상품의 재고를 전부 차감하거나, 하나라도 안 되면 전부 그대로 둔다
-- 상품 i(1..n)마다 KEYS 3개: 재고(product-Stock:{productId}), 1인당 구매 제한(purchase-limit:{productId}), 사용자별 산 수량(purchased:{productId}, hash)
-- ARGV[1..n]: 차감 수량 (1 이상), ARGV[n+1]: 구매자 ID. 상품은 서로 달라야 한다
-- 제한이 0이면 제한 없는 상품(일반 상품)이라 산 수량을 세지 않는다
-- 반환: 0 = 전부 차감, -1 = 재고 부족인 상품이 있음, -2 = 재고나 제한 키가 없는 상품이 있음, -3 = 구매 제한을 넘는 상품이 있음
-- 제한 확인과 산 수량 기록이 한 스크립트 안에 있어 같은 사람이 동시에 여러 번 요청해도 제한을 넘지 못한다
-- Lua는 도중에 오류가 나도 앞의 변경을 되돌리지 않으므로, 확인을 모두 끝낸 뒤에만 차감한다
local n = #KEYS / 3
local user = ARGV[n + 1]
local limits = {}
for i = 1, n do
    local stock = redis.call('GET', KEYS[i * 3 - 2])
    local limit = redis.call('GET', KEYS[i * 3 - 1])
    if not stock or not limit then
        return -2
    end
    limits[i] = tonumber(limit)
    local quantity = tonumber(ARGV[i])
    if limits[i] > 0 then
        local bought = tonumber(redis.call('HGET', KEYS[i * 3], user) or 0)
        if bought + quantity > limits[i] then
            return -3
        end
    end
    if tonumber(stock) < quantity then
        return -1
    end
end
for i = 1, n do
    redis.call('DECRBY', KEYS[i * 3 - 2], ARGV[i])
    if limits[i] > 0 then
        redis.call('HINCRBY', KEYS[i * 3], user, ARGV[i])
    end
end
return 0
