// 재고 차감 경로만 측정: product-service의 재고 차감 API를 직접 호출한다.
// 같은 상품 하나에 요청이 몰리는 선착순 상황에서 락(Redisson) 방식과 Lua 스크립트 방식을 비교하기 위한 스크립트.
//
// 환경변수: BASE_URL(기본 http://product-service:8082), STOCK(10000), ORDERS(10000), VUS(100)
// setup에서 재고 STOCK개짜리 상품을 새로 등록한다 (게이트웨이를 거치지 않으므로 관리자 헤더를 직접 넣는다).
import http from 'k6/http';
import { check, fail } from 'k6';
import exec from 'k6/execution';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://product-service:8082';
const STOCK = Number(__ENV.STOCK || 10000);
const ORDERS = Number(__ENV.ORDERS || 10000);
const VUS = Number(__ENV.VUS || 100);

const decreased = new Counter('stock_decreased');
const soldOut = new Counter('stock_sold_out');
const failed = new Counter('stock_failed');

export const options = {
  scenarios: {
    decrease: { executor: 'shared-iterations', vus: VUS, iterations: ORDERS, maxDuration: '10m' },
  },
  thresholds: { 'http_req_duration{name:decrease}': ['p(95)<3000'] },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  const name = `stock-bench-${Date.now()}`;
  const created = http.post(`${BASE_URL}/products/post`, JSON.stringify({
    name, price: 10000, descript: '재고 차감 벤치마크 상품', category: 'test', stock: STOCK, isFlashSale: true, startAt: '2027-01-01T00:00:00Z',
  }), { headers: { 'Content-Type': 'application/json', 'X-User-Id': '1', 'X-User-Role': 'ROLE_ADMIN' } });
  if (created.status !== 200) fail(`상품 등록 실패: ${created.status} ${created.body}`);
  const list = http.get(`${BASE_URL}/products?cursorId=0&size=1&event=true`).json('result');
  if (!list.length || list[0].name !== name) fail('등록한 상품을 찾지 못함');
  return { productId: list[0].id };
}

export default function (data) {
  const res = http.post(`${BASE_URL}/internal/products/decrease-stock`, JSON.stringify({
    userId: exec.scenario.iterationInTest + 1,   // 1인당 구매 제한에 걸리지 않게 요청마다 다른 사용자
    items: [{ productId: data.productId, quantity: 1 }],
  }), { headers: { 'Content-Type': 'application/json' }, tags: { name: 'decrease' } });
  if (res.status === 200) decreased.add(1);
  else if (res.status === 409) soldOut.add(1);
  else failed.add(1);
  check(res, { '200 또는 409': (r) => r.status === 200 || r.status === 409 });
}

export function teardown(data) {
  console.log(`productId=${data.productId}`);
}
