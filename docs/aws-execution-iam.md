# InfraXen AWS Execution IAM Role & Safety Configuration

## Current Execution Status: Disabled by Default

Real AWS execution is **disabled by default** in `backend/src/main/resources/application.yml`:

```yaml
infraxen:
  actions:
    execution:
      enabled: ${INFRAXEN_ACTIONS_EXECUTION_ENABLED:false}
      recovery:
        outbox-scheduler-enabled: ${INFRAXEN_ACTIONS_OUTBOX_SCHEDULER_ENABLED:false}
        lease-scheduler-enabled: ${INFRAXEN_ACTIONS_LEASE_SCHEDULER_ENABLED:false}
```

In addition:
- `infraxen.actions.execution.allowed-action-types` defaults to an empty set (`Set.of()`), so even if `enabled=true` is set, no action types are permitted unless explicitly allowlisted.
- `OrganizationActionExecutionController` (`/api/v1/organizations/{organizationId}`) exposes the tenant-scoped execution orchestration endpoints (`POST /action-requests/{requestId}/execute`, `GET /executions/{executionId}`, `GET /action-requests/{requestId}/executions`, and `POST /executions/{executionId}/reconcile`), but execution requests fail closed (`403`/`409`) whenever `infraxen.actions.execution.enabled=false` or the action type is not in `allowed-action-types`.
- Only `START_EC2_INSTANCE` has a registered `InfrastructureActionExecutor` (`AwsEc2StartActionExecutor`). `STOP_EC2_INSTANCE`, `DELETE_EBS_VOLUME`, and `MODIFY_SECURITY_GROUP_INGRESS` remain unregistered and fail closed.

## Explicit Bootstrap Identity (No DefaultCredentialsProvider)

`ExecutionBootstrapStsClientFactory` and `AwsExecutionCredentialProvider` **never** use `DefaultCredentialsProvider`, local AWS CLI profiles (`AWS_PROFILE`), ambient EC2 instance metadata, or `CloudConnection.roleArn` (`InfraXenReadOnlyRole`).

Execution requires explicit bootstrap credentials configured via environment variables:
- `INFRAXEN_ACTIONS_AWS_BOOTSTRAP_ACCESS_KEY_ID`
- `INFRAXEN_ACTIONS_AWS_BOOTSTRAP_SECRET_ACCESS_KEY`
- `INFRAXEN_ACTIONS_AWS_BOOTSTRAP_SESSION_TOKEN` (optional, for temporary STS-backed bootstrap credentials)
- `INFRAXEN_ACTIONS_AWS_BOOTSTRAP_REGION` (optional; defaults to target connection region)

If bootstrap credentials are missing or blank, `AwsExecutionCredentialProvider` fails closed (`BOOTSTRAP_CREDENTIALS_MISSING`) before any AWS API call.

### Required Bootstrap Identity Permissions
The bootstrap IAM identity should only have permission to assume dedicated execution roles (never direct `ec2:*` permissions):

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Sid": "AssumeDedicatedInfraXenExecutionRolesOnly",
      "Effect": "Allow",
      "Action": "sts:AssumeRole",
      "Resource": "arn:aws:iam::*:role/InfraXenExecutionRole*"
    }
  ]
}
```

### Local Development vs. Production Deployment
- **Local Development**: Leave `INFRAXEN_ACTIONS_EXECUTION_ENABLED=false` and bootstrap credentials unset. Only supply short-lived sandbox bootstrap credentials via local environment variables if testing against an explicit non-production sandbox account. Never store keys in `application.yml` or the database.
- **Production Deployment**: Inject bootstrap credentials exclusively through a secrets manager / runtime environment injection (e.g., Kubernetes Secrets / AWS Secrets Manager / Vault) with short-lived or rotated credentials, keeping `ExternalId` per `CloudConnection` enforced on every `AssumeRole` call.
- **Read-Only Discovery Independence**: `AwsRoleVerificationServiceImpl` and `ResourceDiscoveryServiceImpl` remain independent and continue using their existing read-only discovery configuration without touching execution bootstrap credentials.

## Dedicated Execution IAM Role (Never Reuse Read-Only Role)

`AwsExecutionCredentialProvider` enforces strict separation between discovery and execution:
- It **never** falls back to `CloudConnection.roleArn` (`InfraXenReadOnlyRole`) or local developer AWS profiles.
- It requires an explicit execution role ARN configured via:
  - `infraxen.actions.execution.aws.connection-execution-role-arns.<cloudConnectionId>` (recommended per-connection mapping), or
  - `infraxen.actions.execution.aws.default-execution-role-arn`
- It rejects any ARN matching `CloudConnection.roleArn` or containing `readonly`, verifies the 12-digit account segment matches the connection/command account, assumes the role with `ExternalId` for a short-lived STS session (`900s` default), and verifies `sts:GetCallerIdentity` against the expected AWS account ID.

## Example Trust Policy

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Principal": {
        "AWS": "arn:aws:iam::<INFRAXEN_CONTROL_PLANE_ACCOUNT_ID>:root"
      },
      "Action": "sts:AssumeRole",
      "Condition": {
        "StringEquals": {
          "sts:ExternalId": "<CLOUD_CONNECTION_EXTERNAL_ID>"
        }
      }
    }
  ]
}
```

## Minimal Permissions Policy (Chunk 6.1: `START_EC2_INSTANCE` Only)

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Sid": "InfraXenEc2DescribeForPreAndPostChecks",
      "Effect": "Allow",
      "Action": [
        "ec2:DescribeInstances"
      ],
      "Resource": "*"
    },
    {
      "Sid": "InfraXenEc2StartInstance",
      "Effect": "Allow",
      "Action": [
        "ec2:StartInstances"
      ],
      "Resource": "arn:aws:ec2:<REGION>:<TARGET_ACCOUNT_ID>:instance/*"
    }
  ]
}
```

Do **not** grant `ec2:StopInstances`, `ec2:TerminateInstances`, `ec2:DeleteVolume`, `ec2:AuthorizeSecurityGroupIngress`, or wildcard `ec2:*` permissions to this role in Chunk 6.1.
