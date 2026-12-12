import { expect, test, request as pwRequest } from '@playwright/test';
import type { APIRequestContext } from '@playwright/test';

/**
 * API-тесты SimplePay Ledger против живого контура.
 * Каждый прогон создаёт собственного пользователя — тесты идемпотентны
 * и не зависят от состояния чужих данных.
 */

const BASE_URL = process.env.BASE_URL ?? 'http://localhost:8000';

interface Ctx {
  username: string;
  password: string;
  token: string;
}

async function api(): Promise<APIRequestContext> {
  return pwRequest.newContext({ baseURL: BASE_URL });
}

async function registerAndLogin(ctx: APIRequestContext): Promise<Ctx> {
  const username = `e2e_${Date.now()}_${Math.floor(Math.random() * 1e6)}`;
  const password = 'e2e-password-123';

  const reg = await ctx.post('/api/auth/register', { data: { username, password } });
  expect(reg.status(), `register ${username}`).toBe(201);

  const login = await ctx.post('/api/auth/login', { data: { username, password } });
  expect(login.status()).toBe(200);
  const body = await login.json();
  expect(body.accessToken).toBeTruthy();
  return { username, password, token: body.accessToken };
}

function authed(ctx: APIRequestContext, token: string) {
  return { headers: { Authorization: `Bearer ${token}` } };
}

test.describe('auth', () => {
  test('регистрация и логин возвращают JWT', async () => {
    const ctx = await api();
    const c = await registerAndLogin(ctx);
    expect(c.token.split('.')).toHaveLength(3);
  });

  test('логин с неверным паролем — 401/403', async () => {
    const ctx = await api();
    const c = await registerAndLogin(ctx);
    const res = await ctx.post('/api/auth/login', {
      data: { username: c.username, password: 'wrong-password' },
    });
    expect([401, 403]).toContain(res.status());
  });

  test('защищённый эндпоинт без токена — 401/403', async () => {
    const ctx = await api();
    const res = await ctx.get('/api/accounts/my');
    expect([401, 403]).toContain(res.status());
  });
});

test.describe('ledger', () => {
  test('полный цикл: счёт → депозит → перевод → балансы', async () => {
    const ctx = await api();
    const c = await registerAndLogin(ctx);
    const auth = authed(ctx, c.token);

    // Создаём два счёта в RUB
    const acc1Res = await ctx.post('/api/accounts', { ...auth, data: { currency: 'RUB' } });
    expect(acc1Res.status()).toBe(201);
    const acc1 = await acc1Res.json();

    const acc2Res = await ctx.post('/api/accounts', { ...auth, data: { currency: 'RUB' } });
    expect(acc2Res.status()).toBe(201);
    const acc2 = await acc2Res.json();

    // Счета видны в /my
    const my = await (await ctx.get('/api/accounts/my', auth)).json();
    const ids = my.map((a: { id: string }) => a.id);
    expect(ids).toContain(acc1.id);
    expect(ids).toContain(acc2.id);

    // Депозит 500 на первый счёт
    const dep = await ctx.post(`/api/accounts/${acc1.id}/deposit`, {
      ...auth,
      data: { amount: 500 },
    });
    expect(dep.status()).toBe(200);
    expect(Number((await dep.json()).balance)).toBeCloseTo(500, 2);

    // Перевод 200 на второй счёт (Idempotency-Key обязателен по контракту)
    const tr = await ctx.post('/api/transfers', {
      headers: { ...auth.headers, 'Idempotency-Key': crypto.randomUUID() },
      data: { fromAccountId: acc1.id, toAccountId: acc2.id, amount: 200 },
    });
    expect(tr.status()).toBe(201);
    const trBody = await tr.json();
    expect(trBody.transactionId).toBeTruthy();

    // Балансы сошлись
    const b1 = await (await ctx.get(`/api/accounts/${acc1.id}/balance`, auth)).json();
    const b2 = await (await ctx.get(`/api/accounts/${acc2.id}/balance`, auth)).json();
    expect(Number(b1.balance)).toBeCloseTo(300, 2);
    expect(Number(b2.balance)).toBeCloseTo(200, 2);
  });

  test('идемпотентность: повтор с тем же Idempotency-Key не дублирует перевод', async () => {
    const ctx = await api();
    const c = await registerAndLogin(ctx);
    const auth = authed(ctx, c.token);

    const acc1 = await (
      await ctx.post('/api/accounts', { ...auth, data: { currency: 'RUB' } })
    ).json();
    const acc2 = await (
      await ctx.post('/api/accounts', { ...auth, data: { currency: 'RUB' } })
    ).json();
    await ctx.post(`/api/accounts/${acc1.id}/deposit`, { ...auth, data: { amount: 100 } });

    const key = crypto.randomUUID();
    const payload = { fromAccountId: acc1.id, toAccountId: acc2.id, amount: 40 };
    const first = await (
      await ctx.post('/api/transfers', {
        headers: { ...auth.headers, 'Idempotency-Key': key },
        data: payload,
      })
    ).json();
    const second = await (
      await ctx.post('/api/transfers', {
        headers: { ...auth.headers, 'Idempotency-Key': key },
        data: payload,
      })
    ).json();

    expect(second.transactionId).toBe(first.transactionId);
    const b2 = await (await ctx.get(`/api/accounts/${acc2.id}/balance`, auth)).json();
    expect(Number(b2.balance)).toBeCloseTo(40, 2);
  });

  test('перевод без Idempotency-Key — 400', async () => {
    const ctx = await api();
    const c = await registerAndLogin(ctx);
    const auth = authed(ctx, c.token);
    const acc1 = await (
      await ctx.post('/api/accounts', { ...auth, data: { currency: 'RUB' } })
    ).json();
    const acc2 = await (
      await ctx.post('/api/accounts', { ...auth, data: { currency: 'RUB' } })
    ).json();

    const res = await ctx.post('/api/transfers', {
      ...auth,
      data: { fromAccountId: acc1.id, toAccountId: acc2.id, amount: 10 },
    });
    expect(res.status()).toBe(400);
  });

  test('перевод сверх баланса отклоняется', async () => {
    const ctx = await api();
    const c = await registerAndLogin(ctx);
    const auth = authed(ctx, c.token);

    const acc1 = await (
      await ctx.post('/api/accounts', { ...auth, data: { currency: 'RUB' } })
    ).json();
    const acc2 = await (
      await ctx.post('/api/accounts', { ...auth, data: { currency: 'RUB' } })
    ).json();

    const res = await ctx.post('/api/transfers', {
      headers: { ...auth.headers, 'Idempotency-Key': crypto.randomUUID() },
      data: { fromAccountId: acc1.id, toAccountId: acc2.id, amount: 999_999 },
    });
    expect(res.status()).toBe(422);
  });

  test('валидация: депозит с отрицательной суммой — 400', async () => {
    const ctx = await api();
    const c = await registerAndLogin(ctx);
    const auth = authed(ctx, c.token);
    const acc = await (
      await ctx.post('/api/accounts', { ...auth, data: { currency: 'RUB' } })
    ).json();

    const res = await ctx.post(`/api/accounts/${acc.id}/deposit`, {
      ...auth,
      data: { amount: -10 },
    });
    expect(res.status()).toBe(400);
  });
});

test.describe('analytics', () => {
  test('сводка возвращает агрегаты по транзакциям', async () => {
    const ctx = await api();
    const res = await ctx.get('/api/analytics/summary');
    expect(res.status()).toBe(200);
    const body = await res.json();
    expect(Array.isArray(body.data)).toBeTruthy();
    expect(body.data.length).toBeGreaterThan(0);
    expect(Number(body.data[0].total_tx)).toBeGreaterThan(0);
  });
});
