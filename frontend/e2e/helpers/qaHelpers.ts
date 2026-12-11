import fs from 'node:fs';
import path from 'node:path';
import { expect, type Page, type Response } from '@playwright/test';

export interface QaCredentials {
  email: string;
  password: string;
}

export interface TelemetryCollector {
  consoleErrors: string[];
  pageErrors: string[];
  api5xx: string[];
  unexpected403: string[];
  nonRefresh401: string[];
  initialRefresh401Seen: boolean;
  reset: () => void;
  summary: () => string;
}

const SCREENSHOT_DIR = path.resolve(process.cwd(), 'e2e', 'screenshots');

export function sanitizeMessage(input: string): string {
  return input
    .replace(/Bearer\s+[A-Za-z0-9\-._~+/]+=*/gi, 'Bearer [REDACTED]')
    .replace(/"(password|accessToken|refreshToken|externalId)"\s*:\s*"[^"]*"/gi, '"$1":"[REDACTED]"');
}

export function getAdminCredentials(): QaCredentials | null {
  const email = process.env.INFRAXEN_QA_EMAIL?.trim();
  const password = process.env.INFRAXEN_QA_PASSWORD;
  if (!email || !password) return null;
  return { email, password };
}

export function getMemberCredentials(): QaCredentials | null {
  const email = process.env.INFRAXEN_QA_MEMBER_EMAIL?.trim();
  const password = process.env.INFRAXEN_QA_MEMBER_PASSWORD;
  if (!email || !password) return null;
  return { email, password };
}

export function attachNetworkAndConsoleMonitors(page: Page): TelemetryCollector {
  const state: TelemetryCollector = {
    consoleErrors: [],
    pageErrors: [],
    api5xx: [],
    unexpected403: [],
    nonRefresh401: [],
    initialRefresh401Seen: false,
    reset() {
      state.consoleErrors.length = 0;
      state.pageErrors.length = 0;
      state.api5xx.length = 0;
      state.unexpected403.length = 0;
      state.nonRefresh401.length = 0;
      state.initialRefresh401Seen = false;
    },
    summary() {
      return sanitizeMessage(
        JSON.stringify({
          consoleErrors: state.consoleErrors,
          pageErrors: state.pageErrors,
          api5xx: state.api5xx,
          unexpected403: state.unexpected403,
          nonRefresh401: state.nonRefresh401,
          initialRefresh401Seen: state.initialRefresh401Seen,
        }),
      );
    },
  };

  page.on('console', (msg) => {
    if (msg.type() !== 'error') return;
    const text = msg.text();
    if (text.includes('Download the React DevTools')) return;
    if (text.includes('three') && text.toLowerCase().includes('deprecated')) return;
    state.consoleErrors.push(sanitizeMessage(text));
  });

  page.on('pageerror', (err) => {
    state.pageErrors.push(sanitizeMessage(err.message));
  });

  page.on('response', (res: Response) => {
    const url = res.url();
    if (!url.includes('/api/')) return;
    const status = res.status();
    const shortUrl = url.replace(/^https?:\/\/[^/]+/, '');
    if (status >= 500) {
      state.api5xx.push(`${status} ${res.request().method()} ${shortUrl}`);
    } else if (status === 403) {
      state.unexpected403.push(`403 ${res.request().method()} ${shortUrl}`);
    } else if (status === 401) {
      if (shortUrl.includes('/api/v1/auth/refresh') && !state.initialRefresh401Seen) {
        state.initialRefresh401Seen = true;
      } else {
        state.nonRefresh401.push(`401 ${res.request().method()} ${shortUrl}`);
      }
    }
  });

  return state;
}

export async function waitForApiResponse(
  page: Page,
  pathFragment: string,
  method?: string,
): Promise<Response> {
  return page.waitForResponse((res) => {
    const pathname = (() => {
      try {
        return new URL(res.url()).pathname;
      } catch {
        return res.url();
      }
    })();
    return (
      pathname.includes('/api/') &&
      res.url().includes(pathFragment) &&
      (!method || res.request().method().toUpperCase() === method.toUpperCase())
    );
  });
}

export async function captureScreenshot(page: Page, name: string): Promise<string> {
  fs.mkdirSync(SCREENSHOT_DIR, { recursive: true });
  const filePath = path.join(SCREENSHOT_DIR, `${name}.png`);
  await page.screenshot({ path: filePath, fullPage: false });
  return filePath;
}

export async function login(page: Page, creds: QaCredentials): Promise<void> {
  await page.goto('/login');
  await expect(page.locator('#auth-email')).toBeVisible();
  await page.locator('#auth-email').fill(creds.email);
  await page.locator('#auth-pass').fill(creds.password);

  const loginResponsePromise = waitForApiResponse(page, '/api/v1/auth/login', 'POST');
  await page.getByRole('button', { name: 'Sign In' }).click();
  const loginRes = await loginResponsePromise;
  expect(loginRes.status(), 'Login HTTP status').toBe(200);

  await expect(page).toHaveURL(/\/app/);
  await page.waitForLoadState('networkidle');
}

export async function logout(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Account menu' }).click();
  const logoutPromise = waitForApiResponse(page, '/api/v1/auth/logout', 'POST').catch(() => null);
  await page.getByRole('button', { name: 'Sign Out' }).click();
  await logoutPromise;
  await expect(page).toHaveURL(/\/login/);
}

export async function selectOrganization(page: Page, orgNameOrSlug: string): Promise<string | null> {
  const select = page.getByLabel('Select organization');
  await expect(select).toBeVisible();
  const options = await select.locator('option').evaluateAll((els) =>
    els.map((el) => ({
      value: (el as HTMLOptionElement).value,
      text: el.textContent?.trim() ?? '',
    })),
  );
  const match = options.find(
    (o) =>
      o.text.toLowerCase().includes(orgNameOrSlug.toLowerCase()) ||
      o.value === orgNameOrSlug,
  );
  if (!match) return null;

  const currentVal = await select.inputValue();
  if (currentVal !== match.value) {
    const switchPromise = waitForApiResponse(page, '/switch', 'POST');
    await select.selectOption(match.value);
    const res = await switchPromise;
    expect(res.status()).toBe(200);
    await page.waitForLoadState('networkidle');
  }
  return match.value;
}

export async function waitForDiscoveryCompletion(
  page: Page,
  connectionName: string,
  timeoutMs = 120_000,
): Promise<'SUCCESS' | 'FAILED'> {
  const card = page
    .locator('.rounded-xl')
    .filter({ has: page.getByRole('heading', { name: connectionName, exact: true }) })
    .first();

  const startedAt = Date.now();
  const deadline = startedAt + timeoutMs;
  let sawActiveState = false;
  while (Date.now() < deadline) {
    const syncText = await card
      .locator('text=/Sync:\\s*(QUEUED|IN_PROGRESS|SUCCESS|FAILED)/i')
      .first()
      .textContent()
      .catch(() => '');
    if (syncText && /(QUEUED|IN_PROGRESS)/i.test(syncText)) {
      sawActiveState = true;
    }
    if (syncText && /SUCCESS/i.test(syncText)) return 'SUCCESS';
    // Avoid mistaking a pre-click stale FAILED badge for the newly queued job's outcome
    if (syncText && /FAILED/i.test(syncText) && (sawActiveState || Date.now() - startedAt >= 3000)) {
      return 'FAILED';
    }
    await page.waitForTimeout(1500);
  }
  throw new Error(`Timed out waiting ${timeoutMs}ms for async AWS discovery completion`);
}

export async function selectFirstInventoryResource(page: Page): Promise<string> {
  const firstRow = page.locator('tbody tr').first();
  await expect(firstRow).toBeVisible();
  const label = (await firstRow.locator('td').first().textContent())?.trim() ?? '';
  await firstRow.click();
  return label;
}
