// 선착순 판매 전체 흐름 (API Gateway 경유, JWT 인증 포함)
//  - buyers : 서로 다른 사용자 ORDERS명(기본 10,000)이 1개씩 주문 → 그중 80%가 결제 진입 → 결제
//  - readers: 판매 중 남은 수량 조회 (초당 READ_RPS건)
//
// 환경변수: BASE_URL(기본 http://apigateway-service:8000), JWT_SECRET(필수), STOCK(10000), ORDERS(10000),
//          VUS(200), PAY_RATIO(0.8), READ_RPS(100)
import http from 'k6/http';
import exec from 'k6/execution';
import { check, fail } from 'k6';
import { Counter, Trend } from 'k6/metrics';
import { makeToken } from './lib/jwt.js';

const BASE_URL = __ENV.BASE_URL || 'http://apigateway-service:8000';
const SECRET = __ENV.JWT_SECRET;
const STOCK = Number(__ENV.STOCK || 10000);
const ORDERS = Number(__ENV.ORDERS || 10000);
const VUS = Number(__ENV.VUS || 200);
const PAY_RATIO = Number(__ENV.PAY_RATIO || 0.8);
const READ_RPS = Number(__ENV.READ_RPS || 100);

const ordered = new Counter('order_created');
const orderSoldOut = new Counter('order_sold_out');
const orderFailed = new Counter('order_failed');
const entered = new Counter('payment_entered');
const paid = new Counter('payment_paid');
const payFailed = new Counter('payment_failed');
const purchaseFlow = new Trend('purchase_flow_duration', true);
// 구매 구간 길이: 각 구매 반복이 끝난 시각(테스트 시작 기준)의 max = 마지막 구매가 끝난 시각.
// 조회 시나리오는 고정 시간 동안 돌기 때문에 k6 기본 처리량(/s)은 전체 시간 기준이라 구매 처리량으로 쓸 수 없다.
const buyersElapsed = new Trend('buyers_elapsed', true);

export const options = {
  setupTimeout: '2m',
  scenarios: {
    buyers: { executor: 'shared-iterations', exec: 'buy', vus: VUS, iterations: ORDERS, maxDuration: '15m' },
    readers: { executor: 'constant-arrival-rate', exec: 'read', rate: READ_RPS, timeUnit: '1s',
               duration: __ENV.READ_DURATION || '30s', preAllocatedVUs: 50, maxVUs: 200 },
  },
  // 엔드포인트별 지연 시간을 요약에 따로 보이게 하려고 태그별 기준을 건다 (기준 자체는 느슨하게)
  thresholds: {
    'http_req_duration{name:order}': ['p(95)<3000'],
    'http_req_duration{name:enter}': ['p(95)<3000'],
    'http_req_duration{name:pay}': ['p(95)<3000'],
    'http_req_duration{name:read_stock}': ['p(95)<3000'],
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
};

const auth = (userId, role = 'ROLE_USER') => ({
  headers: { Authorization: `Bearer ${makeToken(SECRET, userId, role)}`, 'Content-Type': 'application/json' },
});

export function setup() {
  if (!SECRET) fail('JWT_SECRET 환경변수가 필요합니다');
  const name = `flash-sale-${Date.now()}`;
  const created = http.post(`${BASE_URL}/product-service/products/post`, JSON.stringify({
    name, price: 10000, descript: '부하 테스트 상품', category: 'test', stock: STOCK, isFlashSale: true,
    startAt: new Date(Date.now() - 60000).toISOString(),   // 이미 오픈한 상품
  }), auth(1, 'ROLE_ADMIN'));
  if (created.status !== 200) fail(`상품 등록 실패: ${created.status} ${created.body}`);
  const list = http.get(`${BASE_URL}/product-service/products?cursorId=0&size=1&event=true`).json('result');
  if (!list.length || list[0].name !== name) fail('등록한 상품을 찾지 못함');
  return { productId: list[0].id, startedAt: Date.now() };
}

export function buy(data) {
  try {
    purchase(data);
  } finally {
    buyersElapsed.add(Date.now() - data.startedAt);
  }
}

function purchase(data) {
  const userId = 100000 + exec.scenario.iterationInTest;   // 반복마다 다른 사용자
  const params = auth(userId);
  const start = Date.now();

  const order = http.post(`${BASE_URL}/order-service/orders`, JSON.stringify([{
    productId: data.productId, quantity: 1, address: '서울특별시 강남구 테헤란로 123', phone: '010-1234-5678',
  }]), { ...params, tags: { name: 'order' } });

  if (order.status === 409) { orderSoldOut.add(1); return; }
  if (!check(order, { '주문 200': (r) => r.status === 200 })) { orderFailed.add(1); return; }
  ordered.add(1);

  // 주문한 사람 중 PAY_RATIO만 결제로 넘어간다 (나머지는 이탈)
  if (exec.scenario.iterationInTest % 100 >= PAY_RATIO * 100) return;

  const orderId = order.json('result.orderId');
  const enter = http.post(`${BASE_URL}/order-service/orders/${orderId}/enter`, null, { ...params, tags: { name: 'enter' } });
  if (enter.status !== 200) { payFailed.add(1); return; }
  entered.add(1);

  const pay = http.post(`${BASE_URL}/order-service/orders/${orderId}/pay`, null, { ...params, tags: { name: 'pay' } });
  if (pay.status !== 200) { payFailed.add(1); return; }
  paid.add(1);
  purchaseFlow.add(Date.now() - start);
}

export function read(data) {
  const res = http.get(`${BASE_URL}/product-service/products/${data.productId}`, { tags: { name: 'read_stock' } });
  check(res, { '조회 200': (r) => r.status === 200 });
}

export function teardown(data) {
  const res = http.get(`${BASE_URL}/product-service/products/${data.productId}`);
  console.log(`productId=${data.productId} 남은 재고=${res.json('result.stock')}`);
}
