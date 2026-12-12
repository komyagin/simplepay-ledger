import { expect, test, request as pwRequest } from '@playwright/test';

/**
 * UI-тесты SimplePay Ledger.
 * Каждый тест создаёт себе пользователя через API — быстро и без зависимости
 * от фикстурных данных. UI проверяем на реальных пользовательских сценариях.
 */

const BASE_URL = process.env.BASE_URL ?? 'http://localhost:8000';

async function createUser() {
  const username = `e2e_ui_${Date.now()}_${Math.floor(Math.random() * 1e6)}`;
  const password = 'e2e-password-123';
  const ctx = await pwRequest.newContext({ baseURL: BASE_URL });
  const reg = await ctx.post('/api/auth/register', { data: { username, password } });
  expect(reg.status()).toBe(201);
  await ctx.dispose();
  return { username, password };
}

async function login(page: import('@playwright/test').Page, username: string, password: string) {
  await page.goto('/');
  await page.getByTestId('username-input').fill(username);
  await page.getByTestId('password-input').fill(password);
  await page.getByTestId('login-submit').click();
  await expect(page.getByTestId('dashboard')).toBeVisible();
}

test('страница логина открывается и содержит форму', async ({ page }) => {
  await page.goto('/');
  await expect(page.getByTestId('app-title')).toHaveText('SimplePay Ledger');
  await expect(page.getByTestId('login-card')).toBeVisible();
  await expect(page.getByTestId('username-input')).toBeVisible();
  await expect(page.getByTestId('password-input')).toBeVisible();
});

test('логин с неверным паролем показывает ошибку', async ({ page }) => {
  const user = await createUser();
  await page.goto('/');
  await page.getByTestId('username-input').fill(user.username);
  await page.getByTestId('password-input').fill('wrong-password');
  await page.getByTestId('login-submit').click();
  await expect(page.getByTestId('login-error')).toBeVisible();
});

test('полный сценарий: логин → создать счёт → пополнить → баланс обновился', async ({
  page,
}) => {
  const user = await createUser();
  await login(page, user.username, user.password);

  // Счетов нет — плейсхолдер
  await expect(page.getByTestId('accounts-list')).toContainText('Счетов пока нет');

  // Создаём счёт RUB
  await page.getByTestId('new-currency-input').fill('RUB');
  await page.getByTestId('create-account-button').click();
  const accountRow = page.locator('[data-testid^="account-"]').first();
  await expect(accountRow).toBeVisible();
  await expect(accountRow.getByTestId('account-balance')).toContainText('0');

  // Пополняем на 150 через UI
  const accountId = (await accountRow.getAttribute('data-testid'))!.replace('account-', '');
  await page.getByTestId(`deposit-amount-${accountId}`).fill('150');
  await page.getByTestId(`deposit-button-${accountId}`).click();
  await expect(page.getByTestId('dashboard-notice')).toContainText('Пополнение на 150');
  await expect(accountRow.getByTestId('account-balance')).toContainText('150');
});

test('перевод между своими счетами через UI', async ({ page }) => {
  const user = await createUser();

  // Готовим данные через API: два счёта, на первом 300
  const ctx = await pwRequest.newContext({ baseURL: BASE_URL });
  const loginRes = await ctx.post('/api/auth/login', {
    data: { username: user.username, password: user.password },
  });
  const token = (await loginRes.json()).accessToken;
  const auth = { headers: { Authorization: `Bearer ${token}` } };
  const acc1 = await (await ctx.post('/api/accounts', { ...auth, data: { currency: 'RUB' } })).json();
  const acc2 = await (await ctx.post('/api/accounts', { ...auth, data: { currency: 'RUB' } })).json();
  await ctx.post(`/api/accounts/${acc1.id}/deposit`, { ...auth, data: { amount: 300 } });
  await ctx.dispose();

  await login(page, user.username, user.password);

  // Переводим 100 со первого счёта на второй
  await page.getByTestId('transfer-from').selectOption(acc1.id);
  await page.getByTestId('transfer-to').fill(acc2.id);
  await page.getByTestId('transfer-amount').fill('100');
  await page.getByTestId('transfer-submit').click();

  await expect(page.getByTestId('dashboard-notice')).toContainText('Перевод 100');
  await expect(page.locator(`[data-testid="account-${acc1.id}"]`)).toContainText('200');
  await expect(page.locator(`[data-testid="account-${acc2.id}"]`)).toContainText('100');
});

test('logout возвращает на форму входа', async ({ page }) => {
  const user = await createUser();
  await login(page, user.username, user.password);
  await page.getByTestId('logout-button').click();
  await expect(page.getByTestId('login-card')).toBeVisible();
});
