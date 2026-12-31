import { defineConfig, devices } from '@playwright/test';

export default defineConfig({
  testDir: './tests',
  timeout: 30_000,
  reporter: [['list'], ['html', { open: 'never' }], ['junit', { outputFile: 'test-results/junit.xml' }]],
  use: {
    // 住民の画面はスマートフォンの幅で使う（依頼書 6 章）
    ...devices['Pixel 7'],
  },
});
