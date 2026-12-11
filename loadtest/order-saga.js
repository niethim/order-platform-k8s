import http from 'k6/http';
import { check, sleep } from 'k6';
import crypto from 'k6/crypto';
import encoding from 'k6/encoding';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:30080';
const JWT_SECRET = __ENV.JWT_SECRET || 'local-dev-jwt-secret-at-least-32-bytes';
const SKU = __ENV.LOADTEST_SKU || 'SKU-LOAD-1';

export const options = {
  vus: Number(__ENV.K6_VUS || 5),
  iterations: Number(__ENV.K6_ITERATIONS || 20),
  thresholds: {
    http_req_duration: ['p(95)<500'],
    checks: ['rate>0.99'],
  },
};

function generateHs256Jwt(customerId, email) {
  const now = Math.floor(Date.now() / 1000);
  const header = encoding.b64encode(JSON.stringify({ alg: 'HS256', typ: 'JWT' }), 'rawurl');
  const payload = encoding.b64encode(
    JSON.stringify({
      iss: 'capstone-auth',
      sub: customerId,
      email: email,
      role: 'ADMIN',
      iat: now,
      exp: now + 3600,
    }),
    'rawurl',
  );
  const signingInput = `${header}.${payload}`;
  const signature = crypto.hmac('sha256', JWT_SECRET, signingInput, 'base64rawurl');
  return `${signingInput}.${signature}`;
}

function vuCustomerId(vu) {
  const suffix = String(vu).padStart(12, '0');
  return `11111111-1111-4111-8111-${suffix}`;
}

export function setup() {
  const adminToken = generateHs256Jwt('00000000-0000-4000-8000-000000000001', 'admin@example.com');
  const res = http.put(
    `${BASE_URL}/api/inventory/${SKU}`,
    JSON.stringify({ availableQty: 100000 }),
    {
      headers: {
        Authorization: `Bearer ${adminToken}`,
        'Content-Type': 'application/json',
      },
      tags: { endpoint: 'seed_inventory' },
    },
  );
  check(res, {
    'seed inventory returns 200': (r) => r.status === 200,
  });
  return { seededAt: Date.now() };
}

export default function () {
  const customerId = vuCustomerId(__VU);
  const token = generateHs256Jwt(customerId, `customer-${__VU}@example.com`);
  const idempotencyKey = `k6-${__VU}-${__ITER}-${Date.now()}`;
  const payload = JSON.stringify({ sku: SKU, quantity: 1 });

  const headers = {
    Authorization: `Bearer ${token}`,
    'Content-Type': 'application/json',
    'Idempotency-Key': idempotencyKey,
  };

  // 1. Create order (expected 202 Accepted)
  const createRes = http.post(`${BASE_URL}/api/orders`, payload, {
    headers,
    tags: { endpoint: 'create_order' },
  });
  const createdOk = check(createRes, {
    'POST /api/orders returns 202': (r) => r.status === 202,
    'POST /api/orders returns orderId': (r) => Boolean(r.json('orderId')),
  });
  if (!createdOk) {
    return;
  }
  const orderId = createRes.json('orderId');

  // 2. Duplicate Idempotency-Key burst (expected 200 OK with identical orderId)
  const burstReqs = [1, 2].map(() => ({
    method: 'POST',
    url: `${BASE_URL}/api/orders`,
    body: payload,
    params: { headers, tags: { endpoint: 'idempotent_replay' } },
  }));
  const burstRes = http.batch(burstReqs);
  for (let i = 0; i < burstRes.length; i++) {
    check(burstRes[i], {
      'duplicate Idempotency-Key returns 200': (r) => r.status === 200,
      'duplicate Idempotency-Key returns same orderId': (r) => r.json('orderId') === orderId,
    });
  }

  // 3. Poll GET /api/orders/{id} until CONFIRMED
  let finalStatus = '';
  for (let attempt = 0; attempt < 50; attempt++) {
    const pollRes = http.get(`${BASE_URL}/api/orders/${orderId}`, {
      headers: { Authorization: `Bearer ${token}` },
      tags: { endpoint: 'poll_order' },
    });
    if (pollRes.status === 200) {
      finalStatus = pollRes.json('status');
      if (finalStatus === 'CONFIRMED' || finalStatus === 'REJECTED') {
        break;
      }
    }
    sleep(0.2);
  }

  check(finalStatus, {
    'order saga reaches CONFIRMED': (s) => s === 'CONFIRMED',
  });
}
