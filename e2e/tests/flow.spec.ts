import { expect, Page, test } from '@playwright/test';

// 住民: 申込 → 決済スタブで支払う → 確定 → 減らす → 取り消す → メール。職員・業者の画面。
// アプリの現在日時を受付期間中（例: APP_CLOCK_START_AT=2027-04-26T10:00:00+09:00）にして動かす。
const APP = process.env.APP_URL ?? 'http://localhost:8080';
const MAIL = process.env.MAIL_URL ?? 'http://localhost:8025';
const INITIAL = process.env.INITIAL_ACCOUNT_PASSWORD ?? '';

test.describe.configure({ mode: 'serial' });

const email = `e2e-${Date.now()}@example.jp`;
let reservationUrl = '';
let receptionNo = '';

async function mailsTo(page: Page, to: string): Promise<{ Subject: string; ID: string }[]> {
  const res = await page.request.get(`${MAIL}/api/v1/search?query=${encodeURIComponent(`to:"${to}"`)}`);
  expect(res.status()).toBe(200);
  return (await res.json()).messages;
}

test('住民: 申し込んで決済会社の画面で支払うと確定し、メールの URL から予約を開ける', async ({ page }) => {
  await page.goto(`${APP}/apply`);
  await page.selectOption('#townId', { label: '朝日町' });
  await expect(page.locator('#district')).toContainText('東');
  const firstDate = page.locator('#collectionDate option:not([value=""])').first();
  await page.selectOption('#collectionDate', await firstDate.getAttribute('value'));
  await page.fill('#qty1', '2');
  await page.fill('#qty9', '1');
  await expect(page.locator('#total')).toHaveText('1,600');
  await page.fill('input[name=applicantName]', '試験 太郎');
  await page.fill('input[name=address]', '1-2-3');
  await page.fill('input[name=phone]', '090-1234-5678');
  await page.fill('input[name=email]', email);
  await page.fill('input[name=putOutPlace]', '玄関前');
  await page.click('#submit');

  await expect(page.locator('#status')).toHaveText('支払待ち');
  receptionNo = (await page.locator('#receptionNo').textContent())!.trim();
  reservationUrl = page.url().split('?')[0];
  expect(reservationUrl).toMatch(/\/r\/[A-Za-z0-9_-]{43}$/);

  await page.click('#pay');
  await expect(page.locator('#amount')).toHaveText('金額 1600 円');
  await page.getByRole('button', { name: '支払う（成功）' }).click();
  await expect(page).toHaveURL((u) => u.href.startsWith(reservationUrl));
  await expect(async () => {
    await page.reload();
    await expect(page.locator('#status')).toHaveText('確定', { timeout: 1000 });
  }).toPass({ timeout: 20_000 });

  await expect.poll(async () => (await mailsTo(page, email)).length, { timeout: 15_000 }).toBeGreaterThanOrEqual(2);
  const first = (await mailsTo(page, email)).at(-1)!;
  const body = await (await page.request.get(`${MAIL}/api/v1/message/${first.ID}`)).json();
  expect(body.Text).toContain(reservationUrl);
});

test('住民: 品目を減らすと差額を返し、全部取り消すと残りを返して取消になる', async ({ page }) => {
  await page.goto(reservationUrl);
  await page.locator('summary', { hasText: '品目を減らす' }).click();
  await page.fill('#reduce1', '1');
  await page.click('#reduce');
  await expect(page.locator('#fee')).toContainText('1,200 円（2 個）');
  await page.click('#cancel');
  await expect(page.locator('#status')).toHaveText('取消');
  await expect(page.locator('#pay')).toHaveCount(0);
  await expect.poll(async () => (await mailsTo(page, email)).map((m) => m.Subject).join('\n'), { timeout: 20_000 })
    .toMatch(/返金/);
});

async function login(page: Page, user: string) {
  for (const pw of [INITIAL, `${INITIAL}-e2e`]) {
    await page.goto(`${APP}/login`);
    await page.fill('input[name=username]', user);
    await page.fill('input[name=password]', pw);
    await page.click('button[type=submit]');
    if (!page.url().includes('/login')) {
      if (page.url().includes('/account/password')) {
        await page.fill('input[name=current]', pw);
        await page.fill('input[name=next]', `${INITIAL}-e2e`);
        await page.click('button[type=submit]');
        await expect(page).not.toHaveURL(/\/account\/password/);
      }
      return;
    }
  }
  throw new Error(`${user} でログインできない`);
}

test('職員: 初回はパスワードを変えさせ、受付番号で探して詳細と送ったメールを見られる', async ({ page }) => {
  test.skip(!INITIAL, 'INITIAL_ACCOUNT_PASSWORD が未設定');
  await login(page, 'staff01');
  await page.goto(`${APP}/staff/reservations?receptionNo=${receptionNo}`);
  await page.getByRole('link', { name: receptionNo }).click();
  await expect(page.locator('main')).toContainText('取消');
  await expect(page.locator('#mails')).toContainText(email);
});

test('業者: 自分の地区の収集リストだけを見られ、職員の画面は開けない', async ({ page }) => {
  test.skip(!INITIAL, 'INITIAL_ACCOUNT_PASSWORD が未設定');
  await login(page, 'vendor-east');
  await page.goto(`${APP}/vendor/collections`);
  await expect(page.locator('h1')).toContainText('架空清掃');
  await expect(page.locator('main')).not.toContainText('@example.jp');
  const res = await page.request.get(`${APP}/staff/reservations`, { maxRedirects: 0 });
  expect(res.status()).toBe(403);
});
