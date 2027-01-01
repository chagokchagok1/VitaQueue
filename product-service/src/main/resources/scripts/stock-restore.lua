-- 한 주문의 재고를 정확히 한 번만 복구한다 (주문 취소·반품)
-- KEYS[1..n-1]: 재고 키 (product-Stock:{productId}), 서로 달라야 한다
-- KEYS[n]: 복구 기록 키 (stock-restored:{orderId})
-- ARGV[1..n-1]: 같은 순서의 복구 수량 (1 이상), ARGV[n]: 복구 기록의 보관 시간(초)
-- 반환: 0 = 전부 복구, 1 = 이미 복구한 주문, -2 = 재고 키가 없는 상품이 있음(아무것도 바꾸지 않음)
-- 확인, 복구, 기록이 한 스크립트 안에 있어 같은 요청이 동시에 와도 한 번만 반영된다
local record = KEYS[#KEYS]
if redis.call('EXISTS', record) == 1 then
    return 1
end
for i = 1, #KEYS - 1 do
    if redis.call('EXISTS', KEYS[i]) == 0 then
        return -2
    end
end
for i = 1, #KEYS - 1 do
    redis.call('INCRBY', KEYS[i], ARGV[i])
end
redis.call('SET', record, '1', 'EX', ARGV[#ARGV])
return 0
