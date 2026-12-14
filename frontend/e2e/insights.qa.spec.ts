import { execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { expect, test, type BrowserContext, type Page } from '@playwright/test';
import {
  attachNetworkAndConsoleMonitors,
  login,
  selectOrganization,
  waitForApiResponse,
  type TelemetryCollector,
} from './helpers/qaHelpers';

const API_BASE = 'http://localhost:5173/api/v1';

interface InsightsFixture {
  ownerEmail: string;
  ownerPassword: string;
  ownerToken: string;
  ownerUserId: string;
  memberEmail: string;
  memberPassword: string;
  memberToken: string;
  memberUserId: string;
  orgAId: string;
  orgAName: string;
  orgBId: string;
  orgBName: string;
  connA1Id: string;
  connA2Id: string;
  connB1Id: string;
  resourceA1Id: string;
  targetFindingId: string;
  orgBFindingId: string;
}

function runPsql(sql: string): void {
  execFileSync(
    'docker',
    ['exec', '-i', 'infraxen-postgres', 'psql', '-U', 'infraxen_user', '-d', 'infraxen', '-v', 'ON_ERROR_STOP=1'],
    { input: sql, stdio: ['pipe', 'pipe', 'pipe'] },
  );
}

async function apiJson<T>(
  url: string,
  method: 'POST' | 'GET',
  body?: unknown,
  token?: string,
): Promise<T> {
  const res = await fetch(url, {
    method,
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    ...(body ? { body: JSON.stringify(body) } : {}),
  });
  if (!res.ok) {
    const text = await res.text();
    throw new Error(`Fixture API ${method} ${url} failed (${res.status}): ${text}`);
  }
  return (await res.json()) as T;
}

async function createInsightsFixture(): Promise<InsightsFixture> {
  const suffix = randomUUID().replace(/-/g, '').slice(0, 8);
  const password = `QaInsights!${suffix}`;
  const ownerEmail = `qa-insights-owner-${suffix}@infraxen.test`;
  const memberEmail = `qa-insights-member-${suffix}@infraxen.test`;

  const ownerUser = await apiJson<{ id: string }>(`${API_BASE}/auth/register`, 'POST', {
    name: 'Insights QA Owner',
    email: ownerEmail,
    password,
  });
  const memberUser = await apiJson<{ id: string }>(`${API_BASE}/auth/register`, 'POST', {
    name: 'Insights QA Member',
    email: memberEmail,
    password,
  });

  const ownerLogin = await apiJson<{ accessToken: string }>(`${API_BASE}/auth/login`, 'POST', {
    email: ownerEmail,
    password,
  });
  const memberLogin = await apiJson<{ accessToken: string }>(`${API_BASE}/auth/login`, 'POST', {
    email: memberEmail,
    password,
  });

  const orgAName = `QA Insights Alpha ${suffix}`;
  const orgBName = `QA Insights Beta ${suffix}`;
  const orgA = await apiJson<{ id: string }>(
    `${API_BASE}/organizations`,
    'POST',
    { name: orgAName },
    ownerLogin.accessToken,
  );
  const orgB = await apiJson<{ id: string }>(
    `${API_BASE}/organizations`,
    'POST',
    { name: orgBName },
    ownerLogin.accessToken,
  );

  await apiJson(
    `${API_BASE}/organizations/${orgA.id}/members`,
    'POST',
    { email: memberEmail, role: 'MEMBER' },
    ownerLogin.accessToken,
  );

  const connA1 = await apiJson<{ id: string }>(
    `${API_BASE}/organizations/${orgA.id}/cloud-connections`,
    'POST',
    {
      connectionName: `QA Conn A1 ${suffix}`,
      roleArn: 'arn:aws:iam::111122223333:role/QaInsightsReadOnly',
      region: 'ap-south-1',
    },
    ownerLogin.accessToken,
  );
  const connA2 = await apiJson<{ id: string }>(
    `${API_BASE}/organizations/${orgA.id}/cloud-connections`,
    'POST',
    {
      connectionName: `QA Conn A2 ${suffix}`,
      roleArn: 'arn:aws:iam::111122224444:role/QaInsightsReadOnly',
      region: 'us-east-1',
    },
    ownerLogin.accessToken,
  );
  const connB1 = await apiJson<{ id: string }>(
    `${API_BASE}/organizations/${orgB.id}/cloud-connections`,
    'POST',
    {
      connectionName: `QA Conn B1 ${suffix}`,
      roleArn: 'arn:aws:iam::555566667777:role/QaInsightsReadOnly',
      region: 'eu-west-1',
    },
    ownerLogin.accessToken,
  );

  const resourceA1Id = randomUUID();
  const targetFindingId = randomUUID();
  const orgBFindingId = randomUUID();

  const extraFindings: string[] = [];
  for (let i = 1; i <= 8; i++) {
    const id = randomUUID();
    const minsAgo = 15 + i * 5;
    extraFindings.push(
      `('${id}', '${orgA.id}', '${connA2.id}', NULL, 'EBS_EXTRA_RULE_${i}', 'COST_OBSERVATION', 'LOW', 'Extra QA pagination finding #${i}', 'Synthetic deterministic pagination record #${i}.', 'OPEN', '{"index":${i}}'::jsonb, NOW() - interval '${minsAgo} minutes', NOW() - interval '${minsAgo} minutes', NOW() - interval '${minsAgo} minutes', NULL)`,
    );
  }

  const sql = `
INSERT INTO cloud_resources (id, cloud_connection_id, provider, resource_type, external_resource_id, resource_name, region, status, lifecycle_status, details)
VALUES ('${resourceA1Id}', '${connA1.id}', 'AWS', 'EBS_VOLUME', 'vol-qa-e2e-001', 'qa-e2e-unattached-vol', 'ap-south-1', 'available', 'ACTIVE', '{"volumeType":"gp3","sizeGiB":64,"encrypted":true}'::jsonb);

INSERT INTO cloud_findings (id, organization_id, cloud_connection_id, resource_id, rule_id, finding_type, severity, title, description, status, evidence, first_detected_at, last_detected_at, last_evaluated_at, resolved_at)
VALUES
  ('${targetFindingId}', '${orgA.id}', '${connA1.id}', '${resourceA1Id}', 'EBS_POTENTIALLY_UNATTACHED', 'COST_OBSERVATION', 'MEDIUM', 'QA Unattached EBS Volume: qa-e2e-unattached-vol', 'Volume vol-qa-e2e-001 has status available and zero EC2 attachments.', 'OPEN', '{"volumeId":"vol-qa-e2e-001","sizeGiB":64,"encrypted":true,"metadata":{"availabilityZone":"ap-south-1a","note":null}}'::jsonb, NOW() - interval '3 hours', NOW() - interval '1 minutes', NOW() - interval '1 minutes', NULL),
  ('${randomUUID()}', '${orgA.id}', '${connA1.id}', NULL, 'INVENTORY_POTENTIALLY_STALE', 'STALE_INVENTORY', 'INFO', 'QA Stale Inventory Observation', 'Sync telemetry older than 24 hours.', 'ACKNOWLEDGED', '{"hoursSinceLastSuccess":28}'::jsonb, NOW() - interval '2 hours', NOW() - interval '5 minutes', NOW() - interval '5 minutes', NULL),
  ('${randomUUID()}', '${orgA.id}', '${connA2.id}', NULL, 'RESOURCE_MISSING_VPC_RELATIONSHIP', 'TOPOLOGY_GAP', 'HIGH', 'QA Missing VPC Relationship', 'Resource references missing VPC vpc-missing-e2e.', 'OPEN', '{"missingVpcId":"vpc-missing-e2e"}'::jsonb, NOW() - interval '4 hours', NOW() - interval '8 minutes', NOW() - interval '8 minutes', NULL),
  ('${randomUUID()}', '${orgA.id}', '${connA2.id}', NULL, 'ENI_POTENTIALLY_UNUSED', 'UNUSED_NETWORK_RESOURCE', 'CRITICAL', 'QA Resolved Network Interface Finding', 'Historical resolved ENI observation.', 'RESOLVED', '{"networkInterfaceId":"eni-qa-old"}'::jsonb, NOW() - interval '5 hours', NOW() - interval '10 minutes', NOW() - interval '10 minutes', NOW() - interval '9 minutes'),
  ${extraFindings.join(',\n  ')},
  ('${orgBFindingId}', '${orgB.id}', '${connB1.id}', NULL, 'INVENTORY_POTENTIALLY_STALE', 'STALE_INVENTORY', 'HIGH', 'OrgB Isolated Insights Finding', 'Visible strictly inside Org B.', 'OPEN', '{"tenant":"beta"}'::jsonb, NOW(), NOW(), NOW(), NULL),
  ('${randomUUID()}', '${orgB.id}', '${connB1.id}', NULL, 'RESOURCE_MISSING_SUBNET_RELATIONSHIP', 'TOPOLOGY_GAP', 'LOW', 'OrgB Isolated Subnet Gap', 'Visible strictly inside Org B.', 'OPEN', '{"missingSubnetId":"subnet-beta"}'::jsonb, NOW() - interval '10 minutes', NOW() - interval '10 minutes', NOW() - interval '10 minutes', NULL);
`;

  runPsql(sql);

  return {
    ownerEmail,
    ownerPassword: password,
    ownerToken: ownerLogin.accessToken,
    ownerUserId: ownerUser.id,
    memberEmail,
    memberPassword: password,
    memberToken: memberLogin.accessToken,
    memberUserId: memberUser.id,
    orgAId: orgA.id,
    orgAName,
    orgBId: orgB.id,
    orgBName,
    connA1Id: connA1.id,
    connA2Id: connA2.id,
    connB1Id: connB1.id,
    resourceA1Id,
    targetFindingId,
    orgBFindingId,
  };
}

function cleanupInsightsFixture(fx: InsightsFixture | undefined): void {
  if (!fx) return;
  const sql = `
DELETE FROM organizations WHERE id IN ('${fx.orgAId}', '${fx.orgBId}');
DELETE FROM users WHERE id IN ('${fx.ownerUserId}', '${fx.memberUserId}');
`;
  try {
    runPsql(sql);
  } catch {
    // Best-effort cleanup
  }
}

test.describe.serial('Phase 2.6 — Infrastructure Insights Live E2E QA', () => {
  let fx: InsightsFixture;
  let context: BrowserContext;
  let page: Page;
  let telemetry: TelemetryCollector;

  test.beforeAll(async ({ browser }) => {
    fx = await createInsightsFixture();
    context = await browser.newContext();
    page = await context.newPage();
    telemetry = attachNetworkAndConsoleMonitors(page);
    await login(page, { email: fx.ownerEmail, password: fx.ownerPassword });
  });

  test.afterAll(async () => {
    await context?.close().catch(() => {});
    cleanupInsightsFixture(fx);
  });

  test('1. Navigates to /app/insights and loads real summary cards and findings table', async () => {
    await selectOrganization(page, fx.orgAName);

    const insightsLink = page.getByRole('link', { name: 'Insights' });
    await expect(insightsLink).toBeVisible();

    const riskPromise = waitForApiResponse(page, '/risk-score', 'GET');
    const summaryPromise = waitForApiResponse(page, '/findings/summary', 'GET');
    const listPromise = waitForApiResponse(page, '/findings?', 'GET');
    await insightsLink.click();

    await expect(page).toHaveURL(/\/app\/insights/);
    const riskRes = await riskPromise;
    const summaryRes = await summaryPromise;
    const listRes = await listPromise;
    expect(riskRes.status()).toBe(200);
    expect(summaryRes.status()).toBe(200);
    expect(listRes.status()).toBe(200);

    await expect(page.getByRole('heading', { name: 'Infrastructure Insights' })).toBeVisible();
    await expect(page.getByLabel('Infrastructure Risk Overview')).toBeVisible();
    await expect(page.getByTestId('risk-score-value')).toBeVisible();
    await expect(page.getByTestId('risk-level-badge')).toBeVisible();
    await expect(page.getByText('Total Findings', { exact: true })).toBeVisible();
    await expect(page.getByText('Page 1 of 1 · 12 total findings')).toBeVisible();
    await expect(
      page.getByRole('table').getByText('QA Unattached EBS Volume: qa-e2e-unattached-vol'),
    ).toBeVisible();
  });

  test('2. Supports server-side pagination, sorting, filtering, and URL persistence on reload', async () => {
    await page.goto('/app/insights');
    await expect(page.getByText('Page 1 of 1 · 12 total findings')).toBeVisible();

    // Change page size to 10 -> 2 pages
    const sizePromise = waitForApiResponse(page, 'size=10', 'GET');
    await page.getByLabel('Page size').selectOption('10');
    expect((await sizePromise).status()).toBe(200);
    await expect(page.getByText('Page 1 of 2 · 12 total findings')).toBeVisible();

    // Go to page 2 and verify reload preserves URL state
    const page2Promise = waitForApiResponse(page, 'page=1', 'GET');
    await page.getByRole('button', { name: 'Next page' }).click();
    expect((await page2Promise).status()).toBe(200);
    await expect(page.getByText('Page 2 of 2 · 12 total findings')).toBeVisible();
    await expect(page).toHaveURL(/page=1/);
    await expect(page).toHaveURL(/size=10/);

    await page.reload();
    await expect(page.getByText('Page 2 of 2 · 12 total findings')).toBeVisible();

    // Sort by severity -> resets to page 0 and toggles direction
    const sortPromise = waitForApiResponse(page, 'sortBy=severity', 'GET');
    await page.getByRole('button', { name: 'Sort by severity' }).click();
    expect((await sortPromise).status()).toBe(200);
    await expect(page).toHaveURL(/sortBy=severity/);
    await expect(page).not.toHaveURL(/page=1/);

    // Apply multiple filters simultaneously
    await page.getByLabel('Filter by severity').selectOption('MEDIUM');
    await page.getByLabel('Filter by status').selectOption('OPEN');
    await page.getByLabel('Filter by finding type').selectOption('COST_OBSERVATION');
    await page.getByLabel('Filter by cloud connection').selectOption(fx.connA1Id);
    await page.getByLabel('Filter by rule ID').fill('EBS_POTENTIALLY_UNATTACHED');

    await expect(page.getByText('Page 1 of 1 · 1 total findings')).toBeVisible();
    await expect(
      page.getByRole('table').getByText('QA Unattached EBS Volume: qa-e2e-unattached-vol'),
    ).toBeVisible();

    // Reload preserves active filters
    await page.reload();
    await expect(page.getByText('Page 1 of 1 · 1 total findings')).toBeVisible();
    await expect(page).toHaveURL(/severity=MEDIUM/);
    await expect(page).toHaveURL(/status=OPEN/);
    await expect(page).toHaveURL(/findingType=COST_OBSERVATION/);

    // Clear all filters restores full 12 findings
    await page.getByRole('button', { name: 'Clear Filters' }).click();
    await expect(page.getByText(/12 total findings/)).toBeVisible();
  });

  test('3. Inspects finding details, nested evidence, mutates status (Ack -> Resolve -> Reopen), and navigates to resource', async () => {
    await page.goto('/app/insights');

    const row = page.getByRole('row', {
      name: /Inspect finding QA Unattached EBS Volume: qa-e2e-unattached-vol/i,
    });
    const detailPromise = waitForApiResponse(page, `/findings/${fx.targetFindingId}`, 'GET');
    await row.click();
    expect((await detailPromise).status()).toBe(200);

    const dialog = page.getByRole('dialog', { name: 'Infrastructure finding details' });
    await expect(dialog).toBeVisible();
    await expect(dialog.getByText('EBS_POTENTIALLY_UNATTACHED')).toBeVisible();
    await expect(dialog.getByText(/QA Conn A1/)).toBeVisible();

    // Nested evidence + Raw JSON toggle
    const evidenceRegion = dialog.getByRole('region', { name: 'Structured finding evidence' });
    await expect(evidenceRegion.getByText('vol-qa-e2e-001')).toBeVisible();
    await expect(evidenceRegion.getByText('ap-south-1a')).toBeVisible();
    await dialog.getByRole('button', { name: /Raw Evidence \(JSON\)/i }).click();
    await expect(dialog.getByRole('region', { name: 'Raw evidence JSON' })).toBeVisible();

    // Acknowledge -> persists across reload
    const ackPromise = waitForApiResponse(page, `/findings/${fx.targetFindingId}/status`, 'PATCH');
    await dialog.getByRole('button', { name: 'Acknowledge' }).click();
    expect((await ackPromise).status()).toBe(200);
    await expect(dialog.getByText('Finding acknowledged.')).toBeVisible();
    await expect(dialog.getByText('ACKNOWLEDGED', { exact: true })).toBeVisible();

    await page.reload();
    await page
      .getByRole('row', {
        name: /Inspect finding QA Unattached EBS Volume: qa-e2e-unattached-vol/i,
      })
      .click();
    const reloadedDialog = page.getByRole('dialog', { name: 'Infrastructure finding details' });
    await expect(reloadedDialog.getByText('ACKNOWLEDGED', { exact: true })).toBeVisible();

    // Resolve via confirmation Modal -> sets Resolved timestamp & updates summary
    await reloadedDialog.getByRole('button', { name: 'Resolve' }).click();
    const modal = page.getByRole('dialog', { name: 'Resolve infrastructure finding' });
    await expect(modal).toBeVisible();

    const resolvePromise = waitForApiResponse(
      page,
      `/findings/${fx.targetFindingId}/status`,
      'PATCH',
    );
    await modal.getByRole('button', { name: 'Confirm Resolve' }).click();
    const resolveRes = await resolvePromise;
    expect(resolveRes.status()).toBe(200);
    const resolvedBody = (await resolveRes.json()) as { status: string; resolvedAt: string | null };
    expect(resolvedBody.status).toBe('RESOLVED');
    expect(resolvedBody.resolvedAt).toBeTruthy();
    await expect(reloadedDialog.getByText('Finding marked as resolved.')).toBeVisible();
    await expect(reloadedDialog.getByText('Resolved', { exact: true })).toBeVisible();

    // Reopen -> transitions back to OPEN
    const reopenPromise = waitForApiResponse(
      page,
      `/findings/${fx.targetFindingId}/status`,
      'PATCH',
    );
    await reloadedDialog.getByRole('button', { name: 'Reopen' }).click();
    const reopenRes = await reopenPromise;
    expect(reopenRes.status()).toBe(200);
    const reopenedBody = (await reopenRes.json()) as { status: string; resolvedAt: string | null };
    expect(reopenedBody.status).toBe('OPEN');
    expect(reopenedBody.resolvedAt).toBeNull();
    await expect(reloadedDialog.getByText('Finding reopened.')).toBeVisible();

    // View Resource -> navigates to Resource Inventory with Resource Inspector opened
    await reloadedDialog.getByRole('button', { name: 'View Resource' }).click();
    await expect(page).toHaveURL(new RegExp(`/app/resources\\?cloudConnectionId=${fx.connA1Id}`));
    const inspector = page.locator('aside').filter({ hasText: 'Resource Inspector' }).first();
    await expect(inspector).toBeVisible();
    await expect(inspector.getByText('vol-qa-e2e-001').first()).toBeVisible();
  });

  test('4. Displays inline error feedback on mutation failure and recovers on retry', async () => {
    await page.goto('/app/insights');
    await page
      .getByRole('row', {
        name: /Inspect finding QA Unattached EBS Volume: qa-e2e-unattached-vol/i,
      })
      .click();

    const dialog = page.getByRole('dialog', { name: 'Infrastructure finding details' });
    await expect(dialog).toBeVisible();

    // Simulate a single transient 500 error on PATCH, then allow retry to hit real backend
    let failOnce = true;
    const patchPattern = `**/api/v1/organizations/${fx.orgAId}/findings/${fx.targetFindingId}/status`;
    await page.route(patchPattern, async (route) => {
      if (failOnce && route.request().method() === 'PATCH') {
        failOnce = false;
        await route.fulfill({
          status: 500,
          contentType: 'application/json',
          body: JSON.stringify({ message: 'Transient findings status failure' }),
        });
        return;
      }
      await route.continue();
    });

    await dialog.getByRole('button', { name: 'Acknowledge' }).click();
    await expect(dialog.getByRole('alert')).toContainText('Transient findings status failure');

    // Retry succeeds against real backend
    const retryPromise = waitForApiResponse(page, `/findings/${fx.targetFindingId}/status`, 'PATCH');
    await dialog.getByRole('button', { name: 'Acknowledge' }).click();
    expect((await retryPromise).status()).toBe(200);
    await expect(dialog.getByText('Finding acknowledged.')).toBeVisible();
    await page.unroute(patchPattern);

    // Restore back to OPEN for clean state
    await dialog.getByRole('button', { name: 'Reopen' }).click();
    await expect(dialog.getByText('Finding reopened.')).toBeVisible();
  });

  test('5. Clears drawer & filters on organization switch and enforces tenant isolation', async () => {
    await page.goto(`/app/insights?cloudConnectionId=${fx.connA1Id}&severity=MEDIUM`);
    await page
      .getByRole('row', {
        name: /Inspect finding QA Unattached EBS Volume: qa-e2e-unattached-vol/i,
      })
      .click();
    await expect(
      page.getByRole('dialog', { name: 'Infrastructure finding details' }),
    ).toBeVisible();

    // Switch to Org B -> drawer closes, stale filters reset, only Org B findings show
    await selectOrganization(page, fx.orgBName);
    await expect(
      page.getByRole('dialog', { name: 'Infrastructure finding details' }),
    ).not.toBeVisible();
    await expect(page).not.toHaveURL(/cloudConnectionId=/);
    await expect(page).not.toHaveURL(/severity=/);

    await expect(page.getByText('Page 1 of 1 · 2 total findings')).toBeVisible();
    await expect(page.getByRole('table').getByText('OrgB Isolated Insights Finding')).toBeVisible();
    await expect(
      page.getByRole('table').getByText('QA Unattached EBS Volume: qa-e2e-unattached-vol'),
    ).toHaveCount(0);

    // Cross-organization API access returns 404
    const crossStatus = await page.evaluate(
      async ({ apiBase, orgBId, foreignFindingId, token }) => {
        const res = await fetch(`${apiBase}/organizations/${orgBId}/findings/${foreignFindingId}`, {
          headers: { Authorization: `Bearer ${token}` },
        });
        return res.status;
      },
      {
        apiBase: API_BASE,
        orgBId: fx.orgBId,
        foreignFindingId: fx.targetFindingId,
        token: fx.ownerToken,
      },
    );
    expect(crossStatus).toBe(404);
    expect(telemetry.pageErrors, telemetry.summary()).toEqual([]);
    expect(telemetry.unexpected403, telemetry.summary()).toEqual([]);
  });

  test('6. Enforces MEMBER read-only UI and backend 403 authorization', async ({ browser }) => {
    const memberCtx = await browser.newContext();
    const memberPage = await memberCtx.newPage();
    const memberTelemetry = attachNetworkAndConsoleMonitors(memberPage);

    await login(memberPage, { email: fx.memberEmail, password: fx.memberPassword });
    await memberPage.goto('/app/insights');

    await expect(memberPage.getByText(/read-only access/i)).toBeVisible();
    await expect(memberPage.getByText('Page 1 of 1 · 12 total findings')).toBeVisible();

    await memberPage
      .getByRole('row', {
        name: /Inspect finding QA Unattached EBS Volume: qa-e2e-unattached-vol/i,
      })
      .click();

    const dialog = memberPage.getByRole('dialog', { name: 'Infrastructure finding details' });
    await expect(dialog).toBeVisible();
    await expect(dialog.getByRole('button', { name: 'Acknowledge' })).toBeDisabled();
    await expect(dialog.getByRole('button', { name: 'Resolve' })).toBeDisabled();
    await expect(dialog.getByText(/ADMIN or OWNER role is required/i)).toBeVisible();

    expect(memberTelemetry.api5xx).toEqual([]);
    expect(memberTelemetry.unexpected403).toEqual([]);

    // Backend rejects direct PATCH from MEMBER with 403 (execute in Node so page telemetry stays clean)
    const memberPatchRes = await fetch(
      `${API_BASE}/organizations/${fx.orgAId}/findings/${fx.targetFindingId}/status`,
      {
        method: 'PATCH',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${fx.memberToken}`,
        },
        body: JSON.stringify({ status: 'ACKNOWLEDGED' }),
      },
    );
    expect(memberPatchRes.status).toBe(403);

    await memberCtx.close();
  });
});
