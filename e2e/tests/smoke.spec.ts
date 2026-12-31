import { expect, test } from '@playwright/test';

const APP = process.env.APP_URL ?? 'http://localhost:8080';
const STUB = process.env.STUB_URL ?? 'http://localhost:8090';
const MAIL = process.env.MAIL_URL ?? 'http://localhost:8025';

test('アプリの健康確認が UP で、現在日時は日本時間で返る', async ({ request }) => {
  const health = await request.get(`${APP}/actuator/health`);
  expect(health.status()).toBe(200);
  expect(await health.json()).toMatchObject({ status: 'UP' });
  const clock = await (await request.get(`${APP}/api/clock`)).json();
  expect(clock.zone).toBe('Asia/Tokyo');
  expect(clock.now).toMatch(/\+09:00$/);
});

test('決済スタブの支払画面で「支払う」を押すと支払済みになり return_url へ戻る', async ({ page, request }) => {
  const created = await request.post(`${STUB}/payments`, {
    data: { order_id: 'E2E-0001', amount: 3600, return_url: `${APP}/api/clock` },
  });
  expect(created.status()).toBe(200);
  const { payment_id, pay_url } = await created.json();

  await page.goto(pay_url);
  await expect(page.locator('#amount')).toHaveText('金額 3600 円');
  await page.getByRole('button', { name: '支払う（成功）' }).click();

  await expect(page).toHaveURL(new RegExp(`/api/clock\\?payment_id=${payment_id}$`));
  const view = await (await request.get(`${STUB}/payments/${payment_id}`)).json();
  expect(view).toEqual({ status: 'succeeded', amount: 3600, refunded_amount: 0 });
});

test('メールのテストスタブが動いている', async ({ request }) => {
  const res = await request.get(`${MAIL}/api/v1/messages`);
  expect(res.status()).toBe(200);
});
