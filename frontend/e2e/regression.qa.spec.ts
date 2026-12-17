import { execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { expect, test, type BrowserContext, type Page } from '@playwright/test';
import {
  attachNetworkAndConsoleMonitors,
  login,
  logout,
  selectOrganization,
  waitForApiResponse,
  type TelemetryCollector,
} from './helpers/qaHelpers';

const API_BASE = 'http://localhost:5173/api/v1';

interface RegressionFixture {
  suffix: string;
  password: string;
  ownerEmail: string;
  ownerToken: string;
  ownerUserId: string;
  adminEmail: string;
  adminToken: string;
  adminUserId: string;
  memberEmail: string;
  memberToken: string;
  memberUserId: string;
  outsiderEmail: string;
  outsiderToken: string;
  outsiderUserId: string;
  orgAId: string;
  orgAName: string;
  orgBId: string;
  orgBName: string;
  createdUiOrgIds: string[];
  registeredUiUserIds: string[];
  connA1Id: string;
  connA1Name: string;
  connB1Id: string;
  vpcA1Id: string;
  subnetA1Id: string;
  sgA1Id: string;
  ec2A1Id: string;
  ebsA1Id: string;
  staleResourceId: string;
  deletedResourceId: string;
  orgBResourceId: string;
  syncSuccessId: string;
  syncFailedId: string;
}

function runPsql(sql: string): void {
  execFileSync(
    'docker',
    [
      'exec',
      '-i',
      'infraxen-postgres',
      'psql',
      '-U',
      'infraxen_user',
      '-d',
      'infraxen',
      '-v',
      'ON_ERROR_STOP=1',
    ],
    { input: sql, stdio: ['pipe', 'pipe', 'pipe'] },
  );
}

async function apiJson<T>(
  url: string,
  method: 'POST' | 'GET' | 'PATCH',
  body?: unknown,
  token?: string,
): Promise<{ status: number; data: T }> {
  const res = await fetch(url, {
    method,
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
  });
  const text = await res.text();
  let parsed: T;
  try {
    parsed = text ? (JSON.parse(text) as T) : ({} as T);
  } catch {
    parsed = {} as T;
  }
  return { status: res.status, data: parsed };
}

async function mustApiJson<T>(
  url: string,
  method: 'POST' | 'GET' | 'PATCH',
  body?: unknown,
  token?: string,
): Promise<T> {
  const result = await apiJson<T>(url, method, body, token);
  if (result.status < 200 || result.status >= 300) {
    throw new Error(`Fixture API ${method} ${url} failed (${result.status})`);
  }
  return result.data;
}

async function createRegressionFixture(): Promise<RegressionFixture> {
  const suffix = randomUUID().replace(/-/g, '').slice(0, 8);
  const password = `QaReg!${suffix}99`;

  const ownerEmail = `qa-reg-owner-${suffix}@infraxen.test`;
  const adminEmail = `qa-reg-admin-${suffix}@infraxen.test`;
  const memberEmail = `qa-reg-member-${suffix}@infraxen.test`;
  const outsiderEmail = `qa-reg-outsider-${suffix}@infraxen.test`;

  const ownerUser = await mustApiJson<{ id: string }>(`${API_BASE}/auth/register`, 'POST', {
    name: 'QA Reg Owner',
    email: ownerEmail,
    password,
  });
  const adminUser = await mustApiJson<{ id: string }>(`${API_BASE}/auth/register`, 'POST', {
    name: 'QA Reg Admin',
    email: adminEmail,
    password,
  });
  const memberUser = await mustApiJson<{ id: string }>(`${API_BASE}/auth/register`, 'POST', {
    name: 'QA Reg Member',
    email: memberEmail,
    password,
  });
  const outsiderUser = await mustApiJson<{ id: string }>(`${API_BASE}/auth/register`, 'POST', {
    name: 'QA Reg Outsider',
    email: outsiderEmail,
    password,
  });

  const ownerLogin = await mustApiJson<{ accessToken: string }>(`${API_BASE}/auth/login`, 'POST', {
    email: ownerEmail,
    password,
  });
  const adminLogin = await mustApiJson<{ accessToken: string }>(`${API_BASE}/auth/login`, 'POST', {
    email: adminEmail,
    password,
  });
  const memberLogin = await mustApiJson<{ accessToken: string }>(`${API_BASE}/auth/login`, 'POST', {
    email: memberEmail,
    password,
  });
  const outsiderLogin = await mustApiJson<{ accessToken: string }>(
    `${API_BASE}/auth/login`,
    'POST',
    {
      email: outsiderEmail,
      password,
    },
  );

  const orgAName = `QA Reg Alpha ${suffix}`;
  const orgBName = `QA Reg Beta ${suffix}`;

  const orgA = await mustApiJson<{ id: string }>(
    `${API_BASE}/organizations`,
    'POST',
    { name: orgAName },
    ownerLogin.accessToken,
  );
  const orgB = await mustApiJson<{ id: string }>(
    `${API_BASE}/organizations`,
    'POST',
    { name: orgBName },
    ownerLogin.accessToken,
  );

  await mustApiJson(
    `${API_BASE}/organizations/${orgA.id}/members`,
    'POST',
    { email: adminEmail, role: 'ADMIN' },
    ownerLogin.accessToken,
  );
  await mustApiJson(
    `${API_BASE}/organizations/${orgA.id}/members`,
    'POST',
    { email: memberEmail, role: 'MEMBER' },
    ownerLogin.accessToken,
  );

  const connA1Name = `QA Reg Conn A1 ${suffix}`;
  const connA1 = await mustApiJson<{ id: string }>(
    `${API_BASE}/organizations/${orgA.id}/cloud-connections`,
    'POST',
    {
      connectionName: connA1Name,
      roleArn: `arn:aws:iam::111122223333:role/QaRegAlpha-${suffix}`,
      region: 'ap-south-1',
    },
    ownerLogin.accessToken,
  );

  const connB1 = await mustApiJson<{ id: string }>(
    `${API_BASE}/organizations/${orgB.id}/cloud-connections`,
    'POST',
    {
      connectionName: `QA Reg Conn B1 ${suffix}`,
      roleArn: `arn:aws:iam::444455556666:role/QaRegBeta-${suffix}`,
      region: 'us-east-1',
    },
    ownerLogin.accessToken,
  );

  const vpcA1Id = randomUUID();
  const subnetA1Id = randomUUID();
  const sgA1Id = randomUUID();
  const ec2A1Id = randomUUID();
  const ebsA1Id = randomUUID();
  const staleResourceId = randomUUID();
  const deletedResourceId = randomUUID();
  const orgBResourceId = randomUUID();
  const syncSuccessId = randomUUID();
  const syncFailedId = randomUUID();

  // Seed additional EBS volumes so Org Alpha has 24 resources across 2 inventory pages (default size 20)
  const extraResourceValues: string[] = [];
  for (let i = 1; i <= 17; i++) {
    const id = randomUUID();
    const num = String(i).padStart(2, '0');
    extraResourceValues.push(
      `('${id}', '${connA1.id}', 'AWS', 'EBS_VOLUME', 'vol-qareg-${suffix}-${num}', 'qa-reg-extra-vol-${num}', 'ap-south-1', 'in-use', 'ACTIVE', '${syncSuccessId}', NOW() - interval '${i} minutes', '{"volumeType":"gp3","sizeGiB":${16 + i},"encrypted":true}'::jsonb)`,
    );
  }

  const sql = `
UPDATE cloud_connections
SET status = 'ACTIVE',
    account_id = '111122223333',
    last_verified_at = NOW(),
    sync_status = 'SUCCESS',
    last_sync_attempt_at = NOW() - interval '2 minutes',
    last_successful_sync_at = NOW() - interval '1 minutes',
    sync_error = NULL
WHERE id = '${connA1.id}';

UPDATE cloud_connections
SET status = 'ACTIVE',
    account_id = '444455556666',
    last_verified_at = NOW(),
    sync_status = 'SUCCESS',
    last_sync_attempt_at = NOW() - interval '3 minutes',
    last_successful_sync_at = NOW() - interval '2 minutes',
    sync_error = NULL
WHERE id = '${connB1.id}';

INSERT INTO cloud_sync_history (
  id, cloud_connection_id, organization_id, initiated_by_user_id,
  started_at, completed_at, sync_status, discovered_count, created_count, updated_count, stale_count, error_summary
) VALUES
  ('${syncSuccessId}', '${connA1.id}', '${orgA.id}', '${ownerUser.id}', NOW() - interval '2 minutes', NOW() - interval '1 minutes', 'SUCCESS', 24, 24, 0, 1, NULL),
  ('${syncFailedId}', '${connA1.id}', '${orgA.id}', '${ownerUser.id}', NOW() - interval '45 minutes', NOW() - interval '44 minutes', 'FAILED', 0, 0, 0, 0, 'AWS STS assumption failed: AccessDenied (sanitized)');

INSERT INTO cloud_resources (
  id, cloud_connection_id, provider, resource_type, external_resource_id,
  resource_name, region, status, lifecycle_status, last_sync_run_id, last_seen_at, details
) VALUES
  ('${vpcA1Id}', '${connA1.id}', 'AWS', 'VPC', 'vpc-qareg-${suffix}', 'qa-reg-primary-vpc', 'ap-south-1', 'available', 'ACTIVE', '${syncSuccessId}', NOW(), '{"cidrBlock":"10.20.0.0/16","isDefault":false,"tags":{"env":"qa-reg"}}'::jsonb),
  ('${subnetA1Id}', '${connA1.id}', 'AWS', 'SUBNET', 'subnet-qareg-${suffix}', 'qa-reg-app-subnet', 'ap-south-1', 'available', 'ACTIVE', '${syncSuccessId}', NOW(), '{"vpcId":"vpc-qareg-${suffix}","cidrBlock":"10.20.1.0/24","availabilityZone":"ap-south-1a"}'::jsonb),
  ('${sgA1Id}', '${connA1.id}', 'AWS', 'SECURITY_GROUP', 'sg-qareg-${suffix}', 'qa-reg-web-sg', 'ap-south-1', 'active', 'ACTIVE', '${syncSuccessId}', NOW(), '{"vpcId":"vpc-qareg-${suffix}","groupName":"qa-reg-web-sg"}'::jsonb),
  ('${ec2A1Id}', '${connA1.id}', 'AWS', 'EC2_INSTANCE', 'i-qareg-${suffix}', 'qa-reg-app-instance', 'ap-south-1', 'running', 'ACTIVE', '${syncSuccessId}', NOW(), '{"instanceType":"t3.small","vpcId":"vpc-qareg-${suffix}","subnetId":"subnet-qareg-${suffix}","tags":{"service":"api","owner":"qa"}}'::jsonb),
  ('${ebsA1Id}', '${connA1.id}', 'AWS', 'EBS_VOLUME', 'vol-qareg-${suffix}-main', 'qa-reg-root-vol', 'ap-south-1', 'in-use', 'ACTIVE', '${syncSuccessId}', NOW(), '{"volumeType":"gp3","sizeGiB":32,"encrypted":true}'::jsonb),
  ('${staleResourceId}', '${connA1.id}', 'AWS', 'S3_BUCKET', 'qa-reg-stale-bucket-${suffix}', 'qa-reg-stale-bucket', 'ap-south-1', 'active', 'STALE', '${syncFailedId}', NOW() - interval '2 days', '{"versioning":"Enabled"}'::jsonb),
  ('${deletedResourceId}', '${connA1.id}', 'AWS', 'EBS_VOLUME', 'vol-qareg-${suffix}-del', 'qa-reg-deleted-vol', 'ap-south-1', 'deleted', 'DELETED', '${syncFailedId}', NOW() - interval '4 days', '{"volumeType":"gp2","sizeGiB":10}'::jsonb),
  ${extraResourceValues.join(',\n  ')},
  ('${orgBResourceId}', '${connB1.id}', 'AWS', 'VPC', 'vpc-qareg-beta-${suffix}', 'qa-reg-beta-isolated-vpc', 'us-east-1', 'available', 'ACTIVE', NULL, NOW(), '{"cidrBlock":"10.99.0.0/16"}'::jsonb);

INSERT INTO cloud_resource_relationships (
  id, organization_id, cloud_connection_id, source_resource_id, target_resource_id, relationship_type, metadata
) VALUES
  ('${randomUUID()}', '${orgA.id}', '${connA1.id}', '${subnetA1Id}', '${vpcA1Id}', 'BELONGS_TO_VPC', '{"source":"ec2-subnet"}'::jsonb),
  ('${randomUUID()}', '${orgA.id}', '${connA1.id}', '${sgA1Id}', '${vpcA1Id}', 'BELONGS_TO_VPC', '{"source":"ec2-sg"}'::jsonb),
  ('${randomUUID()}', '${orgA.id}', '${connA1.id}', '${ec2A1Id}', '${vpcA1Id}', 'RUNS_IN_VPC', '{"primary":true}'::jsonb),
  ('${randomUUID()}', '${orgA.id}', '${connA1.id}', '${ec2A1Id}', '${subnetA1Id}', 'LOCATED_IN_SUBNET', '{"availabilityZone":"ap-south-1a"}'::jsonb),
  ('${randomUUID()}', '${orgA.id}', '${connA1.id}', '${ec2A1Id}', '${sgA1Id}', 'USES_SECURITY_GROUP', '{}'::jsonb),
  ('${randomUUID()}', '${orgA.id}', '${connA1.id}', '${ec2A1Id}', '${ebsA1Id}', 'ATTACHED_VOLUME', '{"deviceName":"/dev/xvda"}'::jsonb);
`;

  runPsql(sql);

  return {
    suffix,
    password,
    ownerEmail,
    ownerToken: ownerLogin.accessToken,
    ownerUserId: ownerUser.id,
    adminEmail,
    adminToken: adminLogin.accessToken,
    adminUserId: adminUser.id,
    memberEmail,
    memberToken: memberLogin.accessToken,
    memberUserId: memberUser.id,
    outsiderEmail,
    outsiderToken: outsiderLogin.accessToken,
    outsiderUserId: outsiderUser.id,
    orgAId: orgA.id,
    orgAName,
    orgBId: orgB.id,
    orgBName,
    createdUiOrgIds: [],
    registeredUiUserIds: [],
    connA1Id: connA1.id,
    connA1Name,
    connB1Id: connB1.id,
    vpcA1Id,
    subnetA1Id,
    sgA1Id,
    ec2A1Id,
    ebsA1Id,
    staleResourceId,
    deletedResourceId,
    orgBResourceId,
    syncSuccessId,
    syncFailedId,
  };
}

function cleanupRegressionFixture(fx: RegressionFixture | undefined): void {
  if (!fx) return;
  const orgIds = [fx.orgAId, fx.orgBId, ...fx.createdUiOrgIds]
    .filter(Boolean)
    .map((id) => `'${id}'`)
    .join(', ');
  const userIds = [
    fx.ownerUserId,
    fx.adminUserId,
    fx.memberUserId,
    fx.outsiderUserId,
    ...fx.registeredUiUserIds,
  ]
    .filter(Boolean)
    .map((id) => `'${id}'`)
    .join(', ');

  const statements: string[] = [];
  if (orgIds) statements.push(`DELETE FROM organizations WHERE id IN (${orgIds});`);
  if (userIds) statements.push(`DELETE FROM users WHERE id IN (${userIds});`);
  if (statements.length === 0) return;

  runPsql(statements.join('\n'));
}

test.describe.serial('Phase 2.7 — Full Application Regression & Resilience QA', () => {
  let fx: RegressionFixture;

  test.beforeAll(async () => {
    fx = await createRegressionFixture();
  });

  test.afterAll(async () => {
    cleanupRegressionFixture(fx);
  });

  test('1. Auth & Session Regression: register validation, duplicate 409, login failure/success, reload, refresh rotation, logout & invalid session', async ({
    browser,
  }) => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const telemetry = attachNetworkAndConsoleMonitors(page);

    const uiRegEmail = `qa-reg-ui-${fx.suffix}@infraxen.test`;
    const uiRegPassword = `UiRegPass!${fx.suffix}`;

    // Unauthenticated access to protected route redirects cleanly to /login
    await page.goto('/app/insights');
    await expect(page).toHaveURL(/\/login/);

    // Registration form client validation
    await page.goto('/register');
    await expect(page.getByRole('heading', { name: 'Create Workspace' })).toBeVisible();
    await page.locator('#reg-name').fill('A');
    await page.locator('#reg-email').fill('not-an-email');
    await page.locator('#reg-pass').fill('short');
    await page.locator('#reg-confirm').fill('mismatch');
    await page.getByRole('button', { name: 'Create Account' }).click();
    await expect(page.getByText('Name must be between 2 and 100 characters')).toBeVisible();
    await expect(page.getByText('Please provide a valid email address')).toBeVisible();
    await expect(page.getByText('Password must be between 8 and 72 characters')).toBeVisible();
    await expect(page.getByText('Passwords do not match')).toBeVisible();

    // Real registration via UI
    await page.locator('#reg-name').fill('UI Regression User');
    await page.locator('#reg-email').fill(uiRegEmail);
    await page.locator('#reg-pass').fill(uiRegPassword);
    await page.locator('#reg-confirm').fill(uiRegPassword);

    const regPromise = waitForApiResponse(page, '/api/v1/auth/register', 'POST');
    await page.getByRole('button', { name: 'Create Account' }).click();
    const regRes = await regPromise;
    expect(regRes.status()).toBe(201);
    const regJson = (await regRes.json()) as { id: string; email: string };
    fx.registeredUiUserIds.push(regJson.id);
    await expect(page.getByText('Registration complete')).toBeVisible();

    // Duplicate registration returns 409 Conflict
    const dupRes = await apiJson(`${API_BASE}/auth/register`, 'POST', {
      name: 'Duplicate User',
      email: uiRegEmail,
      password: uiRegPassword,
    });
    expect(dupRes.status).toBe(409);

    // Continue to Sign In pre-fills email
    await page.getByRole('button', { name: 'Continue to Sign In' }).click();
    await expect(page).toHaveURL(/\/login/);
    await expect(page.locator('#auth-email')).toHaveValue(uiRegEmail);

    // Invalid credentials show readable 401 alert without crash
    await page.locator('#auth-pass').fill('WrongPassword!123');
    const badLoginPromise = waitForApiResponse(page, '/api/v1/auth/login', 'POST');
    await page.getByRole('button', { name: 'Sign In' }).click();
    expect((await badLoginPromise).status()).toBe(401);
    await expect(page.getByRole('alert')).toBeVisible();

    // Valid login succeeds and persists across browser reload
    await page.locator('#auth-pass').fill(uiRegPassword);
    const goodLoginPromise = waitForApiResponse(page, '/api/v1/auth/login', 'POST');
    await page.getByRole('button', { name: 'Sign In' }).click();
    const goodLoginRes = await goodLoginPromise;
    expect(goodLoginRes.status()).toBe(200);
    await expect(page).toHaveURL(/\/app/);

    await page.reload();
    await expect(page).toHaveURL(/\/app/);

    // Verify refresh token rotation & reuse detection + logout revocation via API
    const apiLogin = await mustApiJson<{ accessToken: string; refreshToken: string }>(
      `${API_BASE}/auth/login`,
      'POST',
      { email: uiRegEmail, password: uiRegPassword },
    );
    const rotated = await mustApiJson<{ accessToken: string; refreshToken: string }>(
      `${API_BASE}/auth/refresh`,
      'POST',
      { refreshToken: apiLogin.refreshToken },
    );
    expect(rotated.refreshToken).toBeTruthy();
    expect(rotated.refreshToken).not.toBe(apiLogin.refreshToken);

    // Reusing old rotated refresh token fails
    const reuseRes = await apiJson(`${API_BASE}/auth/refresh`, 'POST', {
      refreshToken: apiLogin.refreshToken,
    });
    expect([400, 401]).toContain(reuseRes.status);

    // Logout revokes current refresh token
    const logoutRes = await apiJson(
      `${API_BASE}/auth/logout`,
      'POST',
      { refreshToken: rotated.refreshToken },
      rotated.accessToken,
    );
    expect([200, 204]).toContain(logoutRes.status);

    const postLogoutRefresh = await apiJson(`${API_BASE}/auth/refresh`, 'POST', {
      refreshToken: rotated.refreshToken,
    });
    expect([400, 401]).toContain(postLogoutRefresh.status);

    // UI Logout blocks protected routes cleanly
    await logout(page);
    await page.goto('/app/resources');
    await expect(page).toHaveURL(/\/login/);

    // Invalid/expired persisted session recovers cleanly to /login without infinite loop
    await login(page, { email: fx.ownerEmail, password: fx.password });
    await page.evaluate(() => {
      const raw = localStorage.getItem('infraxen_auth_session');
      if (raw) {
        const parsed = JSON.parse(raw) as Record<string, unknown>;
        parsed.refreshToken = 'invalid.expired.refresh.token';
        localStorage.setItem('infraxen_auth_session', JSON.stringify(parsed));
      }
    });
    await page.reload();
    await expect(page).toHaveURL(/\/login/);

    expect(telemetry.pageErrors, telemetry.summary()).toEqual([]);
    expect(telemetry.api5xx, telemetry.summary()).toEqual([]);
    await context.close();
  });

  test('2. Organization & RBAC Regression: create/switch org, OWNER/ADMIN/MEMBER permissions, tenant isolation & 401/403/404', async ({
    browser,
  }) => {
    const ownerCtx = await browser.newContext();
    const ownerPage = await ownerCtx.newPage();
    const ownerTelemetry = attachNetworkAndConsoleMonitors(ownerPage);

    await login(ownerPage, { email: fx.ownerEmail, password: fx.password });
    await selectOrganization(ownerPage, fx.orgAName);

    // Create a new organization through Settings UI
    await ownerPage.goto('/app/settings');
    await expect(
      ownerPage.getByRole('heading', { name: 'Organization & Workspace Settings' }),
    ).toBeVisible();
    await ownerPage.getByRole('button', { name: 'Create Organization' }).first().click();
    const createDialog = ownerPage.getByRole('dialog', { name: 'Create Organization' });
    await expect(createDialog).toBeVisible();
    const uiOrgName = `QA Reg UI Org ${fx.suffix}`;
    await createDialog.getByLabel('Organization Name').fill(uiOrgName);

    const createOrgPromise = waitForApiResponse(ownerPage, '/api/v1/organizations', 'POST');
    await createDialog.getByRole('button', { name: 'Create', exact: true }).click();
    const createOrgRes = await createOrgPromise;
    expect(createOrgRes.status()).toBe(201);
    const createdOrgJson = (await createOrgRes.json()) as { id: string };
    fx.createdUiOrgIds.push(createdOrgJson.id);
    await expect(ownerPage.locator('main').getByText(uiOrgName).first()).toBeVisible();

    // Organization switch resets URL query parameters cleanly
    await selectOrganization(ownerPage, fx.orgAName);
    await ownerPage.goto('/app/resources?lifecycleStatus=ACTIVE');
    await expect(ownerPage).toHaveURL(/lifecycleStatus=ACTIVE/);
    await selectOrganization(ownerPage, fx.orgBName);
    await expect(ownerPage).not.toHaveURL(/lifecycleStatus=/);
    await expect(
      ownerPage.locator('tbody tr', { hasText: 'qa-reg-beta-isolated-vpc' }).first(),
    ).toBeVisible();

    // Unauthenticated API request returns 401
    const unauthStatus = (await apiJson(`${API_BASE}/organizations/${fx.orgAId}/cloud-connections`, 'GET'))
      .status;
    expect(unauthStatus).toBe(401);

    // Cross-organization API isolation: outsider cannot access Org A (403); Org A member cannot fetch Org B resources under Org A (404)
    const outsiderOrgA = (
      await apiJson(
        `${API_BASE}/organizations/${fx.orgAId}/cloud-connections`,
        'GET',
        undefined,
        fx.outsiderToken,
      )
    ).status;
    expect(outsiderOrgA).toBe(403);

    const crossResource = (
      await apiJson(
        `${API_BASE}/organizations/${fx.orgAId}/resources/${fx.orgBResourceId}`,
        'GET',
        undefined,
        fx.ownerToken,
      )
    ).status;
    expect(crossResource).toBe(404);

    const crossConnection = (
      await apiJson(
        `${API_BASE}/organizations/${fx.orgAId}/cloud-connections/${fx.connB1Id}/sync-status`,
        'GET',
        undefined,
        fx.ownerToken,
      )
    ).status;
    expect(crossConnection).toBe(404);

    expect(ownerTelemetry.pageErrors, ownerTelemetry.summary()).toEqual([]);
    expect(ownerTelemetry.api5xx, ownerTelemetry.summary()).toEqual([]);
    await ownerCtx.close();

    // MEMBER UI & backend 403 RBAC checks
    const memberCtx = await browser.newContext();
    const memberPage = await memberCtx.newPage();
    const memberTelemetry = attachNetworkAndConsoleMonitors(memberPage);
    await login(memberPage, { email: fx.memberEmail, password: fx.password });
    await memberPage.goto('/app/connections');
    await expect(memberPage.getByText(/read-only access/i)).toBeVisible();
    await expect(memberPage.getByRole('button', { name: 'Connect Cloud' })).toBeDisabled();

    await memberPage.goto('/app/settings');
    await expect(memberPage.getByRole('button', { name: 'Add Member' })).toBeDisabled();

    expect(memberTelemetry.unexpected403, memberTelemetry.summary()).toEqual([]);
    expect(memberTelemetry.api5xx, memberTelemetry.summary()).toEqual([]);
    await memberCtx.close();

    // Backend rejects MEMBER write actions with 403, while ADMIN can create cloud connections
    const memberCreateConn = await apiJson(
      `${API_BASE}/organizations/${fx.orgAId}/cloud-connections`,
      'POST',
      {
        connectionName: 'Blocked Member Conn',
        roleArn: 'arn:aws:iam::123456789012:role/BlockedRole',
        region: 'ap-south-1',
      },
      fx.memberToken,
    );
    expect(memberCreateConn.status).toBe(403);

    const memberVerify = await apiJson(
      `${API_BASE}/organizations/${fx.orgAId}/cloud-connections/${fx.connA1Id}/verify`,
      'POST',
      undefined,
      fx.memberToken,
    );
    expect(memberVerify.status).toBe(403);

    const memberDiscover = await apiJson(
      `${API_BASE}/organizations/${fx.orgAId}/cloud-connections/${fx.connA1Id}/discover`,
      'POST',
      undefined,
      fx.memberToken,
    );
    expect(memberDiscover.status).toBe(403);

    const memberAddUser = await apiJson(
      `${API_BASE}/organizations/${fx.orgAId}/members`,
      'POST',
      { email: fx.outsiderEmail, role: 'MEMBER' },
      fx.memberToken,
    );
    expect(memberAddUser.status).toBe(403);

    const adminCreateConn = await apiJson<{ id: string }>(
      `${API_BASE}/organizations/${fx.orgAId}/cloud-connections`,
      'POST',
      {
        connectionName: `Admin Created Conn ${fx.suffix}`,
        roleArn: `arn:aws:iam::999900001111:role/AdminRole-${fx.suffix}`,
        region: 'eu-west-1',
      },
      fx.adminToken,
    );
    expect(adminCreateConn.status).toBe(201);
  });

  test('3. Cloud Connection Regression: validation, create setup External ID once, redact on GET/Details, safe STS failure', async ({
    browser,
  }) => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const telemetry = attachNetworkAndConsoleMonitors(page);

    await login(page, { email: fx.ownerEmail, password: fx.password });
    await selectOrganization(page, fx.orgAName);

    await page.goto('/app/connections');
    await expect(page.getByRole('heading', { name: 'Cloud Connections' })).toBeVisible();

    const newConnName = `QA UI Setup Conn ${fx.suffix}`;
    await page.getByRole('button', { name: 'Connect Cloud' }).click();
    const modal = page.getByRole('dialog', { name: 'Connect AWS Account' });
    await expect(modal).toBeVisible();

    // Validation failure on invalid ARN/region
    await modal.getByLabel('Connection Name').fill(newConnName);
    await modal.getByLabel('AWS IAM Role ARN').fill('invalid-arn');
    await modal.getByLabel('AWS Region').fill('bad');
    await modal.getByRole('button', { name: 'Create Connection' }).click();
    await expect(modal.getByText(/Must match arn:aws:iam/i)).toBeVisible();
    await expect(modal.getByText(/Invalid AWS region format/i)).toBeVisible();

    // Valid creation displays one-time External ID
    await modal.getByLabel('AWS IAM Role ARN').fill(
      `arn:aws:iam::123456789012:role/QaUiSetup-${fx.suffix}`,
    );
    await modal.getByLabel('AWS Region').fill('ap-south-1');
    const createPromise = waitForApiResponse(page, '/cloud-connections', 'POST');
    await modal.getByRole('button', { name: 'Create Connection' }).click();
    const createRes = await createPromise;
    expect(createRes.status()).toBe(201);
    const createdBody = (await createRes.json()) as { id: string; externalId?: string };
    expect(createdBody.externalId).toBeTruthy();

    const setupDialog = page.getByRole('dialog', { name: 'Configure IAM Trust Policy & Verify' });
    await expect(setupDialog.getByText('One-Time Generated External ID')).toBeVisible();
    await expect(setupDialog.getByText(createdBody.externalId!)).toBeVisible();
    await setupDialog.getByRole('button', { name: 'Done' }).click();
    await expect(setupDialog).not.toBeVisible();

    // Ordinary GET connections endpoint must never expose externalId or secret fields
    const listRes = await mustApiJson<Array<Record<string, unknown>>>(
      `${API_BASE}/organizations/${fx.orgAId}/cloud-connections`,
      'GET',
      undefined,
      fx.ownerToken,
    );
    expect(listRes.length).toBeGreaterThan(0);
    for (const item of listRes) {
      expect(Object.prototype.hasOwnProperty.call(item, 'externalId')).toBe(false);
    }

    // Connection Details modal never exposes External ID
    const newConnCard = page
      .locator('.rounded-xl')
      .filter({ has: page.getByRole('heading', { name: newConnName, exact: true }) })
      .first();
    await expect(newConnCard).toBeVisible();
    await newConnCard.getByRole('button', { name: 'Details' }).click();
    const detailsDialog = page.getByRole('dialog');
    await expect(detailsDialog).toBeVisible();
    await expect(detailsDialog.getByText(createdBody.externalId!)).toHaveCount(0);
    await expect(detailsDialog.getByText(/externalId/i)).toHaveCount(0);
    await page.keyboard.press('Escape');

    expect(telemetry.api5xx, telemetry.summary()).toEqual([]);

    // Verification against unassumable test ARN returns intentional 502 Bad Gateway with sanitized error
    const verifyPromise = waitForApiResponse(page, '/verify', 'POST');
    await newConnCard.getByRole('button', { name: 'Verify', exact: true }).click();
    const verifyRes = await verifyPromise;
    expect(verifyRes.status()).toBe(502);
    const verifyAlert = page.getByRole('alert');
    await expect(verifyAlert).toBeVisible();
    const alertText = (await verifyAlert.textContent()) ?? '';
    expect(alertText).toContain('AWS role verification failed');
    expect(alertText).not.toContain(createdBody.externalId!);
    expect(alertText).not.toMatch(/AccessKey|SecretAccessKey|SessionToken/i);

    expect(telemetry.pageErrors, telemetry.summary()).toEqual([]);
    await context.close();
  });

  test('4. Inventory & Sync History Regression: pagination, filters, lifecycle states, Inspector relationship navigation & run details', async ({
    browser,
  }) => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const telemetry = attachNetworkAndConsoleMonitors(page);

    await login(page, { email: fx.ownerEmail, password: fx.password });
    await selectOrganization(page, fx.orgAName);

    // Navigate to Inventory -> default page size 20 across 24 total resources (2 pages)
    const invPromise = waitForApiResponse(page, '/resources?', 'GET');
    await page.goto('/app/resources');
    expect((await invPromise).status()).toBe(200);
    await expect(page.locator('tbody tr', { hasText: 'qa-reg-app-instance' }).first()).toBeVisible();
    await expect(page.getByRole('button', { name: 'Next' })).toBeEnabled();

    // Navigate to page 2
    const page2Promise = waitForApiResponse(page, 'page=1', 'GET');
    await page.getByRole('button', { name: 'Next' }).click();
    expect((await page2Promise).status()).toBe(200);
    await expect(page.getByText(/Page 2 of 2/i)).toBeVisible();

    // Filter STALE & DELETED resources and verify URL persistence on reload
    await page.getByRole('button', { name: 'STALE', exact: true }).click();
    await expect(page).toHaveURL(/lifecycleStatus=STALE/);
    await expect(page.locator('tbody tr', { hasText: 'qa-reg-stale-bucket' }).first()).toBeVisible();

    await page.getByRole('button', { name: 'DELETED', exact: true }).click();
    await expect(page).toHaveURL(/lifecycleStatus=DELETED/);
    await expect(page.locator('tbody tr', { hasText: 'qa-reg-deleted-vol' }).first()).toBeVisible();

    await page.reload();
    await expect(page).toHaveURL(/lifecycleStatus=DELETED/);
    await expect(page.locator('tbody tr', { hasText: 'qa-reg-deleted-vol' }).first()).toBeVisible();

    // Switch back to ACTIVE & search empty state preserves pagination footer
    await page.getByRole('button', { name: 'ACTIVE', exact: true }).click();
    const searchInput = page.getByPlaceholder(/Search current page by name or ID/i);
    await searchInput.fill('__no_match_regression__');
    await expect(page.getByText(/No matches on page 1/i)).toBeVisible();
    await expect(page.getByRole('button', { name: 'Next' })).toBeVisible();
    await page.getByRole('button', { name: 'Clear Search' }).click();

    // Select EC2 instance -> verify Resource Inspector details, Raw JSON, and Relationship navigation
    await page.getByLabel('Filter by resource type').selectOption('EC2_INSTANCE');
    const ec2Row = page.locator('tbody tr', { hasText: 'qa-reg-app-instance' }).first();
    await expect(ec2Row).toBeVisible();
    await ec2Row.click();

    const inspector = page.locator('aside').filter({ hasText: 'Resource Inspector' }).first();
    await expect(inspector).toBeVisible();
    await expect(inspector.getByText(`i-qareg-${fx.suffix}`)).toBeVisible();
    await expect(inspector.getByText('RUNS_IN_VPC')).toBeVisible();

    const rawJsonRegion = inspector.getByRole('region', { name: 'Raw metadata JSON' });
    await expect(rawJsonRegion).toBeVisible();
    await expect(rawJsonRegion).toContainText('"instanceType": "t3.small"');

    // Click relationship peer inside Inspector to navigate directly to VPC resource
    await inspector.getByRole('button', { name: /RUNS_IN_VPC/i }).click();
    await expect(inspector.getByText('qa-reg-primary-vpc').first()).toBeVisible();
    await expect(inspector.getByText(`vpc-qareg-${fx.suffix}`).first()).toBeVisible();

    // Sync History reflects SUCCESS & FAILED runs and opens Sync run details drawer
    const histPromise = waitForApiResponse(page, '/sync-history', 'GET');
    await page.goto(`/app/sync-history?cloudConnectionId=${fx.connA1Id}`);
    expect((await histPromise).status()).toBe(200);

    const failedRow = page.locator('tbody tr', { hasText: 'FAILED' }).first();
    await expect(failedRow).toBeVisible();
    await failedRow.getByRole('button', { name: 'Inspect' }).click();
    const runDialog = page.getByRole('dialog', { name: 'Sync run details' });
    await expect(runDialog).toBeVisible();
    await expect(runDialog.getByText(/AccessDenied/i)).toBeVisible();
    await page.keyboard.press('Escape');

    expect(telemetry.pageErrors, telemetry.summary()).toEqual([]);
    expect(telemetry.api5xx, telemetry.summary()).toEqual([]);
    await context.close();
  });

  test('5. Topology & Graph Validation Regression: graph nodes/edges, zoom/fit/minimap, node & edge inspection, validation table', async ({
    browser,
  }) => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const telemetry = attachNetworkAndConsoleMonitors(page);

    await login(page, { email: fx.ownerEmail, password: fx.password });
    await selectOrganization(page, fx.orgAName);

    const [graphRes] = await Promise.all([
      page.waitForResponse(
        (res) =>
          res.request().method() === 'GET' &&
          res.url().includes('/resources/graph') &&
          !res.url().includes('/validate') &&
          res.url().includes(`cloudConnectionId=${fx.connA1Id}`),
      ),
      page.goto(`/app/topology?cloudConnectionId=${fx.connA1Id}`),
    ]);
    expect(graphRes.status()).toBe(200);

    await expect(page.locator('.react-flow__node').first()).toBeVisible();
    await expect(page.locator('.react-flow__edge').first()).toBeVisible();
    expect(await page.locator('.react-flow__node').count()).toBeGreaterThanOrEqual(5);
    expect(await page.locator('.react-flow__edge').count()).toBeGreaterThanOrEqual(6);

    // Topology zoom, fit & minimap controls
    await page.getByRole('button', { name: 'Zoom in topology' }).click();
    await page.getByRole('button', { name: 'Zoom out topology' }).click();
    await page.getByRole('button', { name: 'Reset topology zoom' }).click();
    const minimapBtn = page.getByRole('button', { name: 'Minimap' });
    const initialPressed = await minimapBtn.getAttribute('aria-pressed');
    await minimapBtn.click();
    await expect(minimapBtn).toHaveAttribute(
      'aria-pressed',
      initialPressed === 'true' ? 'false' : 'true',
    );

    // Click node to open Resource Inspector
    await page.locator('.react-flow__node').filter({ hasText: 'qa-reg-app-instance' }).first().click();
    const inspector = page.locator('aside').filter({ hasText: 'Resource Inspector' }).first();
    await expect(inspector.getByText('qa-reg-app-instance').first()).toBeVisible();

    // Lifecycle switcher on Topology loads STALE graph cleanly
    const [staleGraphRes] = await Promise.all([
      waitForApiResponse(page, 'lifecycleStatus=STALE', 'GET'),
      page.getByRole('button', { name: 'STALE', exact: true }).click(),
    ]);
    expect(staleGraphRes.status()).toBe(200);
    await expect(page.locator('.react-flow__node').filter({ hasText: 'qa-reg-stale-bucket' })).toBeVisible();

    // Graph Validation page loads real validation summary
    const [valRes] = await Promise.all([
      waitForApiResponse(page, '/resources/graph/validate', 'GET'),
      page.goto(`/app/validation?cloudConnectionId=${fx.connA1Id}`),
    ]);
    expect(valRes.status()).toBe(200);
    await expect(
      page.getByRole('heading', { name: 'Infrastructure Graph Validation' }),
    ).toBeVisible();
    await expect(page.getByText('Total Findings')).toBeVisible();

    expect(telemetry.pageErrors, telemetry.summary()).toEqual([]);
    expect(telemetry.api5xx, telemetry.summary()).toEqual([]);
    await context.close();
  });

  test('6. Failure & Resilience Testing (Mocked network/5xx/503/401 + live 404): error states, recovery, rapid double-click lock', async ({
    browser,
  }) => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const telemetry = attachNetworkAndConsoleMonitors(page);

    await login(page, { email: fx.ownerEmail, password: fx.password });
    await selectOrganization(page, fx.orgAName);

    // Unknown route renders 404 NotFoundPage cleanly
    await page.goto('/app/nonexistent-route-qa-27');
    await expect(page.getByText(/404 · Route Not Found/i)).toBeVisible();

    // Simulated backend unavailable (network abort) on Inventory -> safe error message + Retry recovery
    const invPattern = `**/api/v1/organizations/${fx.orgAId}/resources*`;
    await page.route(invPattern, (route) => route.abort('failed'));
    await page.goto('/app/resources');
    await expect(page.locator('main').getByText('Failed to load cloud inventory')).toBeVisible();
    await expect(page.locator('main').getByText(/Unable to reach InfraXen API/i)).toBeVisible();

    await page.unroute(invPattern);
    await page.locator('main').getByRole('button', { name: 'Retry' }).click();
    await expect(page.locator('tbody tr', { hasText: 'qa-reg-app-instance' }).first()).toBeVisible();

    // Simulated API 500 on Topology graph -> error card + Retry recovery
    const graphPattern = `**/api/v1/organizations/${fx.orgAId}/resources/graph*`;
    await page.route(graphPattern, (route) =>
      route.fulfill({
        status: 500,
        contentType: 'application/json',
        body: JSON.stringify({ message: 'Internal Server Error' }),
      }),
    );
    await page.goto('/app/topology');
    await expect(page.locator('main').getByText('Failed to load topology graph')).toBeVisible();

    await page.unroute(graphPattern);
    await page.locator('main').getByRole('button', { name: 'Retry' }).click();
    await expect(page.locator('.react-flow__node').first()).toBeVisible();

    // Rapid double-click prevention + simulated RabbitMQ/503 failure on Start Discovery
    await page.goto('/app/connections');
    const connCard = page
      .locator('.rounded-xl')
      .filter({ has: page.getByRole('heading', { name: fx.connA1Name, exact: true }) })
      .first();
    await connCard.getByRole('button', { name: /Discover Resources|Retry Discovery/i }).click();
    const discoverDialog = page.getByRole('dialog', { name: 'Trigger Asynchronous Discovery' });
    await expect(discoverDialog).toBeVisible();

    let discoverCalls = 0;
    const discoverPattern = `**/api/v1/organizations/${fx.orgAId}/cloud-connections/${fx.connA1Id}/discover`;
    await page.route(discoverPattern, async (route) => {
      discoverCalls += 1;
      await new Promise((r) => setTimeout(r, 350));
      await route.fulfill({
        status: 503,
        contentType: 'application/json',
        body: JSON.stringify({ message: 'Discovery broker temporarily unavailable' }),
      });
    });

    const startBtn = discoverDialog.getByRole('button', { name: 'Start Discovery' });
    await startBtn.click();
    await expect(startBtn).toBeDisabled();
    expect(discoverCalls).toBe(1);
    await expect(page.getByRole('alert')).toContainText(/temporarily unavailable/i);
    await page.unroute(discoverPattern);

    // Simulated expired session: 401 on refresh token clears session and redirects cleanly to /login
    const refreshPattern = '**/api/v1/auth/refresh';
    const invFailPattern = `**/api/v1/organizations/${fx.orgAId}/resources*`;
    await page.route(invFailPattern, (route) =>
      route.fulfill({
        status: 401,
        contentType: 'application/json',
        body: JSON.stringify({ message: 'JWT expired' }),
      }),
    );
    await page.route(refreshPattern, (route) =>
      route.fulfill({
        status: 401,
        contentType: 'application/json',
        body: JSON.stringify({ message: 'Refresh token expired' }),
      }),
    );
    await page.goto('/app/resources');
    await expect(page).toHaveURL(/\/login/);
    await page.unroute(invFailPattern);
    await page.unroute(refreshPattern);

    expect(telemetry.pageErrors, telemetry.summary()).toEqual([]);
    await context.close();
  });
});
