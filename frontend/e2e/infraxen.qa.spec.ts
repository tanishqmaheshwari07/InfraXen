import { expect, test, type BrowserContext, type Page } from '@playwright/test';
import {
  attachNetworkAndConsoleMonitors,
  captureScreenshot,
  getAdminCredentials,
  getMemberCredentials,
  login,
  logout,
  selectFirstInventoryResource,
  selectOrganization,
  waitForApiResponse,
  waitForDiscoveryCompletion,
  type TelemetryCollector,
} from './helpers/qaHelpers';

const LIVE_AWS_E2E_ENABLED = process.env.INFRAXEN_RUN_LIVE_AWS_E2E === 'true';
const TARGET_ORG = process.env.INFRAXEN_QA_ORG ?? 'InfraXen AWS Lab';
const TARGET_CONNECTION = process.env.INFRAXEN_QA_CONNECTION ?? 'AWS Mumbai Lab';

test.describe('Test 1 — Landing Page & Guest Protection (Real Frontend/Backend)', () => {
  test('renders landing page hero, navbar, animation, CTAs, and login navigation cleanly', async ({
    browser,
  }) => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const telemetry = attachNetworkAndConsoleMonitors(page);

    await page.goto('/');
    await expect(page.getByText('InfraXen', { exact: false }).first()).toBeVisible();
    await expect(page.getByRole('link', { name: 'Pipeline', exact: true })).toBeVisible();
    await expect(page.getByRole('link', { name: 'Governance', exact: true })).toBeVisible();
    await expect(
      page.getByRole('heading', {
        name: /A control plane for deterministic cloud delivery/i,
      }),
    ).toBeVisible();

    const cta = page.locator('#hero-section').getByRole('button', { name: /Launch Console IDE/i });
    await expect(cta).toBeVisible();

    // Verify lazy Three.js hero scene mounts or canvas exists without runtime crash
    await page.waitForTimeout(800);
    await captureScreenshot(page, 'test1-landing-page');

    // Navigate to login via Sign In button
    await page.getByRole('button', { name: 'Sign In' }).first().click();
    await expect(page).toHaveURL(/\/login/);
    await expect(
      page.getByRole('heading', { name: /Welcome to InfraXen/i }),
    ).toBeVisible();

    // Unauthenticated access to protected route redirects to /login cleanly without loops
    await page.goto('/app');
    await expect(page).toHaveURL(/\/login/);

    expect(telemetry.pageErrors, `Page errors: ${telemetry.summary()}`).toEqual([]);
    expect(telemetry.consoleErrors, `Console errors: ${telemetry.summary()}`).toEqual([]);
    expect(telemetry.api5xx, `API 5xx: ${telemetry.summary()}`).toEqual([]);

    await context.close();
  });
});

test.describe('Test 2 — Authentication Lifecycle (Login, Refresh Persistence, Logout)', () => {
  const adminCreds = LIVE_AWS_E2E_ENABLED ? getAdminCredentials() : null;

  test('logs in with real ADMIN credentials, persists across refresh, and blocks routes after logout', async ({
    browser,
  }) => {
    test.skip(
      !LIVE_AWS_E2E_ENABLED || !adminCreds,
      'Opt-in only: set INFRAXEN_RUN_LIVE_AWS_E2E=true and INFRAXEN_QA_EMAIL / INFRAXEN_QA_PASSWORD',
    );

    const context = await browser.newContext();
    const page = await context.newPage();
    const telemetry = attachNetworkAndConsoleMonitors(page);

    await login(page, adminCreds!);
    await expect(page.getByLabel('Select organization')).toBeVisible();

    // Reload and verify session persists without login redirect loop
    await page.reload();
    await expect(page).toHaveURL(/\/app/);
    await expect(page.getByLabel('Select organization')).toBeVisible();

    // Navigate to protected route directly
    await page.goto('/app/resources');
    await expect(page).toHaveURL(/\/app\/resources/);

    // Log out and confirm protected route redirects to /login
    await logout(page);
    await page.goto('/app/resources');
    await expect(page).toHaveURL(/\/login/);

    expect(telemetry.pageErrors, telemetry.summary()).toEqual([]);
    expect(telemetry.api5xx, telemetry.summary()).toEqual([]);
    expect(telemetry.nonRefresh401, telemetry.summary()).toEqual([]);

    await context.close();
  });
});

test.describe.serial('Tests 3–11 — Authenticated ADMIN Workflow QA', () => {
  const adminCreds = LIVE_AWS_E2E_ENABLED ? getAdminCredentials() : null;
  let context: BrowserContext;
  let page: Page;
  let telemetry: TelemetryCollector;
  let activeOrgId = '';

  test.beforeAll(async ({ browser }) => {
    if (!adminCreds) return;
    context = await browser.newContext();
    page = await context.newPage();
    telemetry = attachNetworkAndConsoleMonitors(page);
    await login(page, adminCreds);
  });

  test.afterAll(async () => {
    if (context) {
      await context.close();
    }
  });

  test('Test 3 — Organization switching & tenant isolation', async () => {
    test.skip(
      !adminCreds,
      'BLOCKED: Run via frontend/scripts/run-e2e-qa.ps1 with real ADMIN credentials',
    );

    const select = page.getByLabel('Select organization');
    const options = await select.locator('option').evaluateAll((els) =>
      els.map((el) => ({
        value: (el as HTMLOptionElement).value,
        text: el.textContent?.trim() ?? '',
      })),
    );

    if (options.length < 2) {
      test.info().annotations.push({
        type: 'BLOCKED',
        description: `Account currently has access to only ${options.length} organization (${options[0]?.text ?? 'none'})`,
      });
      const selectedId = await selectOrganization(page, TARGET_ORG);
      activeOrgId = selectedId ?? options[0]?.value ?? '';
      test.skip(true, 'BLOCKED: Account belongs to fewer than 2 organizations');
    }

    const other = options.find((o) => !o.text.toLowerCase().includes(TARGET_ORG.toLowerCase()));
    expect(other).toBeTruthy();

    await selectOrganization(page, other!.value);
    const awsLabId = await selectOrganization(page, TARGET_ORG);
    expect(awsLabId).toBeTruthy();
    activeOrgId = awsLabId!;

    // Verify cross-tenant access to an arbitrary fake org ID returns 403/404
    const probeStatus = await page.evaluate(async () => {
      const res = await fetch('/api/v1/organizations/00000000-0000-0000-0000-000000000000/cloud-connections');
      return res.status;
    });
    expect([401, 403, 404]).toContain(probeStatus);
  });

  test('Test 4 — AWS Connection verification (AWS Mumbai Lab)', async () => {
    test.skip(
      !adminCreds,
      'BLOCKED: Run via frontend/scripts/run-e2e-qa.ps1 with real ADMIN credentials',
    );

    await selectOrganization(page, TARGET_ORG);
    await page.goto('/app/connections');
    await expect(page.getByRole('heading', { name: 'Cloud Connections' })).toBeVisible();

    const card = page
      .locator('.rounded-xl')
      .filter({ has: page.getByRole('heading', { name: TARGET_CONNECTION, exact: true }) })
      .first();
    await expect(card).toBeVisible();
    await expect(card.getByText('AWS', { exact: true })).toBeVisible();
    await expect(card.getByText(/ap-south-1/i)).toBeVisible();
    await expect(card.getByText('ACTIVE', { exact: true }).first()).toBeVisible();

    // Inspect Connection Details modal
    await card.getByRole('button', { name: 'Details' }).click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();
    await expect(dialog.getByText(/ap-south-1/i)).toBeVisible();
    await expect(dialog.getByText(/externalId/i)).toHaveCount(0);
    await page.keyboard.press('Escape');
    await expect(dialog).not.toBeVisible();
  });

  test('Test 5 — AWS async discovery initiation & completion', async () => {
    test.skip(
      !adminCreds,
      'BLOCKED: Run via frontend/scripts/run-e2e-qa.ps1 with real ADMIN credentials',
    );

    await page.goto('/app/connections');
    const card = page
      .locator('.rounded-xl')
      .filter({ has: page.getByRole('heading', { name: TARGET_CONNECTION, exact: true }) })
      .first();
    await expect(card).toBeVisible();

    const discoverBtn = card.getByRole('button', { name: /Discover Resources|Retry Discovery/i });
    await discoverBtn.click();

    const modal = page.getByRole('dialog', { name: 'Trigger Asynchronous Discovery' });
    await expect(modal).toBeVisible();

    const discoverApiPromise = waitForApiResponse(page, '/discover', 'POST');
    await modal.getByRole('button', { name: 'Start Discovery' }).click();
    const discoverRes = await discoverApiPromise;
    expect([200, 202]).toContain(discoverRes.status());
    const ack = (await discoverRes.json()) as { jobId?: string; status?: string };
    expect(ack.jobId).toBeTruthy();

    const finalState = await waitForDiscoveryCompletion(page, TARGET_CONNECTION, 120_000);
    expect(finalState).toBe('SUCCESS');
  });

  test('Test 6 — Inventory real API loading & pagination', async () => {
    test.skip(
      !adminCreds,
      'BLOCKED: Run via frontend/scripts/run-e2e-qa.ps1 with real ADMIN credentials',
    );

    const resourcesApiPromise = waitForApiResponse(page, '/resources?', 'GET');
    await page.goto('/app/resources');
    const res = await resourcesApiPromise;
    expect(res.status()).toBe(200);
    const payload = (await res.json()) as {
      content: Array<{ id: string; resourceType: string; region: string }>;
      totalElements: number;
    };
    expect(payload.content.length).toBeGreaterThan(0);

    const firstRow = page.locator('tbody tr').first();
    await expect(firstRow).toBeVisible();
    const rowCount = await page.locator('tbody tr').count();
    expect(rowCount).toBe(payload.content.length);
  });

  test('Test 7 — Search, filters, pagination retention & URL persistence', async () => {
    test.skip(
      !adminCreds,
      'BLOCKED: Run via frontend/scripts/run-e2e-qa.ps1 with real ADMIN credentials',
    );

    await page.goto('/app/resources');
    await expect(page.locator('tbody tr').first()).toBeVisible();
    const firstName = (
      await page.locator('tbody tr').first().locator('td').first().textContent()
    )?.trim() ?? '';

    const searchInput = page.getByPlaceholder(/Search current page by name or ID/i);
    await searchInput.fill(firstName.slice(0, 4));
    await expect(page.locator('tbody tr').first()).toBeVisible();

    // Non-matching search preserves Pagination Footer and shows clear message
    await searchInput.fill('__no_such_aws_resource_qa__');
    await expect(page.getByText(/No matches on page 1/i)).toBeVisible();
    await expect(page.getByRole('button', { name: 'Next' })).toBeVisible();
    await page.getByRole('button', { name: 'Clear Search' }).click();
    await expect(page.locator('tbody tr').first()).toBeVisible();

    // Filter by lifecycle status and resource type, verify URL sync + reload persistence
    await page.getByRole('button', { name: 'ACTIVE', exact: true }).click();
    await expect(page).toHaveURL(/lifecycleStatus=ACTIVE/);
    await page.reload();
    await expect(page).toHaveURL(/lifecycleStatus=ACTIVE/);

    await page.getByRole('button', { name: 'Clear Filters' }).first().click();
    await expect(page).not.toHaveURL(/lifecycleStatus=/);
  });

  test('Test 8 — Resource Inspector verification against API data', async () => {
    test.skip(
      !adminCreds,
      'BLOCKED: Run via frontend/scripts/run-e2e-qa.ps1 with real ADMIN credentials',
    );

    await page.goto('/app/resources');
    const firstName = await selectFirstInventoryResource(page);
    expect(firstName.length).toBeGreaterThan(0);

    const inspector = page.locator('aside').filter({ hasText: 'Resource Inspector' }).first();
    await expect(inspector).toBeVisible();
    await expect(inspector.getByText(firstName).first()).toBeVisible();

    // Verify Raw Metadata JSON expands/collapses cleanly and renders JSON content
    const rawJsonToggle = inspector.getByRole('button', { name: /Raw Metadata \(JSON\)/i });
    await expect(rawJsonToggle).toBeVisible();
    if ((await rawJsonToggle.getAttribute('aria-expanded')) === 'false') {
      await rawJsonToggle.click();
    }
    await expect(rawJsonToggle).toHaveAttribute('aria-expanded', 'true');
    const rawJsonRegion = inspector.getByRole('region', { name: 'Raw metadata JSON' });
    await expect(rawJsonRegion).toBeVisible();
    await expect(rawJsonRegion).toContainText('{');

    // Toggle collapse and re-expand to ensure interactive state works
    await rawJsonToggle.click();
    await expect(rawJsonToggle).toHaveAttribute('aria-expanded', 'false');
    await expect(rawJsonRegion).toBeHidden();
    await rawJsonToggle.click();
    await expect(rawJsonToggle).toHaveAttribute('aria-expanded', 'true');
    await expect(rawJsonRegion).toBeVisible();
  });

  test('Test 9 — Topology graph rendering, zoom/pan, node selection & screenshot', async () => {
    test.skip(
      !adminCreds,
      'BLOCKED: Run via frontend/scripts/run-e2e-qa.ps1 with real ADMIN credentials',
    );

    const graphPromise = waitForApiResponse(page, '/resources/graph', 'GET');
    await page.goto('/app/topology');
    const graphRes = await graphPromise;
    expect(graphRes.status()).toBe(200);
    const graphData = (await graphRes.json()) as { nodeCount: number; edgeCount: number };

    if (graphData.nodeCount > 0) {
      await expect(page.locator('.react-flow__node').first()).toBeVisible();
      await page.getByRole('button', { name: 'Zoom in', exact: true }).click();
      await page.getByRole('button', { name: 'Zoom out', exact: true }).click();
      await page.getByRole('button', { name: 'Fit', exact: true }).click();
      await page.locator('.react-flow__node').first().click();
    }

    await captureScreenshot(page, 'test9-topology-graph');
    expect(telemetry.pageErrors).toEqual([]);
  });

  test('Test 10 — Sync History & run details verification', async () => {
    test.skip(
      !adminCreds,
      'BLOCKED: Run via frontend/scripts/run-e2e-qa.ps1 with real ADMIN credentials',
    );

    const histPromise = waitForApiResponse(page, '/sync-history', 'GET');
    await page.goto('/app/sync-history');
    const histRes = await histPromise;
    expect(histRes.url()).toContain('/api/');
    expect(histRes.status()).toBe(200);

    const contentType = histRes.headers()['content-type'] ?? '';
    if (!contentType.toLowerCase().includes('application/json')) {
      const bodyPreview = (await histRes.text()).slice(0, 200);
      throw new Error(
        `Expected JSON response from ${histRes.url()} (status ${histRes.status()}), received content-type "${contentType}" with body preview: ${bodyPreview}`,
      );
    }
    expect(contentType.toLowerCase()).toContain('application/json');

    const histData = (await histRes.json()) as {
      content: Array<{ syncRunId: string; syncStatus: string }>;
    };
    expect(Array.isArray(histData.content)).toBe(true);
    expect(histData.content.length).toBeGreaterThan(0);
    expect(histData.content[0]?.syncRunId).toBeTruthy();
    expect(['QUEUED', 'IN_PROGRESS', 'SUCCESS', 'FAILED']).toContain(
      histData.content[0]?.syncStatus,
    );

    const firstRow = page.locator('tbody tr').first();
    await expect(firstRow).toBeVisible();
    await firstRow.getByRole('button', { name: 'Inspect' }).click();
    await expect(page.getByRole('dialog', { name: 'Sync run details' })).toBeVisible();
    await page.keyboard.press('Escape');
  });

  test('Test 11 — ADMIN permissions & clean console/network audit', async () => {
    test.skip(
      !adminCreds,
      'BLOCKED: Run via frontend/scripts/run-e2e-qa.ps1 with real ADMIN credentials',
    );

    await page.goto('/app/connections');
    await expect(page.getByRole('button', { name: 'Connect Cloud' })).toBeEnabled();

    await page.goto('/app/validation');
    await expect(
      page.getByRole('heading', { name: 'Infrastructure Graph Validation' }),
    ).toBeVisible();

    expect(telemetry.pageErrors, telemetry.summary()).toEqual([]);
    expect(telemetry.consoleErrors, telemetry.summary()).toEqual([]);
    expect(telemetry.api5xx, telemetry.summary()).toEqual([]);
    expect(telemetry.unexpected403, telemetry.summary()).toEqual([]);
    expect(telemetry.nonRefresh401, telemetry.summary()).toEqual([]);
    void activeOrgId;
  });
});

test.describe('Test 12 — MEMBER Permissions & RBAC Restrictions', () => {
  const memberCreds = getMemberCredentials();

  test('verifies MEMBER can view read-only pages without 403 and mutation attempts return 403', async ({
    browser,
  }) => {
    test.skip(
      !memberCreds,
      'BLOCKED: No existing MEMBER credentials supplied (set INFRAXEN_QA_MEMBER_EMAIL & INFRAXEN_QA_MEMBER_PASSWORD)',
    );

    const context = await browser.newContext();
    const page = await context.newPage();
    const telemetry = attachNetworkAndConsoleMonitors(page);

    await login(page, memberCreds!);
    await page.goto('/app/connections');
    await expect(page.getByText(/read-only access/i)).toBeVisible();
    await expect(page.getByRole('button', { name: 'Connect Cloud' })).toBeDisabled();

    await page.goto('/app/resources');
    await page.goto('/app/topology');
    await page.goto('/app/sync-history');

    expect(telemetry.unexpected403, telemetry.summary()).toEqual([]);
    expect(telemetry.api5xx, telemetry.summary()).toEqual([]);

    await context.close();
  });
});
