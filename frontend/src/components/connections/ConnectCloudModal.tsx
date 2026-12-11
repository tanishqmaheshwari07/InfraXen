import { useState, type FormEvent } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { AlertCircle, Check, CheckCircle2, Copy, ShieldCheck } from 'lucide-react';
import { Badge, Button, Input, Modal } from '@/components/ui';
import type { NormalizedApiError } from '@/lib/apiClient';
import {
  cloudConnectionService,
  type CloudConnectionSetupResult,
} from '@/services/cloudConnectionService';

interface ConnectCloudModalProps {
  open: boolean;
  organizationId: string;
  onClose: () => void;
}

interface FormErrors {
  connectionName?: string;
  roleArn?: string;
  region?: string;
}

const ROLE_ARN_PATTERN = /^arn:aws[a-z-]*:iam::\d{12}:role\/.+$/;
const REGION_PATTERN = /^[a-z]{2}(-[a-z]+)+-\d+$/;

export function ConnectCloudModal({ open, organizationId, onClose }: ConnectCloudModalProps) {
  const queryClient = useQueryClient();

  const [connectionName, setConnectionName] = useState('');
  const [roleArn, setRoleArn] = useState('');
  const [region, setRegion] = useState('ap-south-1');
  const [fieldErrors, setFieldErrors] = useState<FormErrors>({});
  const [apiError, setApiError] = useState<string | null>(null);
  const [createdSetup, setCreatedSetup] = useState<CloudConnectionSetupResult | null>(null);
  const [verifiedStatus, setVerifiedStatus] = useState<string | null>(null);
  const [copiedExternalId, setCopiedExternalId] = useState(false);

  function resetAndClose() {
    setConnectionName('');
    setRoleArn('');
    setRegion('ap-south-1');
    setFieldErrors({});
    setApiError(null);
    setCreatedSetup(null);
    setVerifiedStatus(null);
    setCopiedExternalId(false);
    onClose();
  }

  const createMutation = useMutation({
    mutationFn: () =>
      cloudConnectionService.createConnection(organizationId, {
        connectionName: connectionName.trim(),
        roleArn: roleArn.trim(),
        region: region.trim().toLowerCase(),
      }),
    onSuccess: (data) => {
      setCreatedSetup(data);
      setApiError(null);
      void queryClient.invalidateQueries({ queryKey: ['cloud-connections', organizationId] });
    },
    onError: (error: NormalizedApiError) => {
      if (error.validationErrors) {
        setFieldErrors({
          connectionName: error.validationErrors.connectionName,
          roleArn: error.validationErrors.roleArn,
          region: error.validationErrors.region,
        });
      }
      setApiError(error.message);
    },
  });

  const verifyMutation = useMutation({
    mutationFn: (connectionId: string) =>
      cloudConnectionService.verifyConnection(organizationId, connectionId),
    onSuccess: (verified) => {
      setVerifiedStatus(verified.status);
      setApiError(null);
      void queryClient.invalidateQueries({ queryKey: ['cloud-connections', organizationId] });
    },
    onError: (error: NormalizedApiError) => {
      setApiError(error.message);
    },
  });

  function validateForm(): boolean {
    const errors: FormErrors = {};
    const trimmedName = connectionName.trim();
    const trimmedArn = roleArn.trim();
    const trimmedRegion = region.trim().toLowerCase();

    if (!trimmedName) {
      errors.connectionName = 'Connection name is required';
    } else if (trimmedName.length > 100) {
      errors.connectionName = 'Connection name cannot exceed 100 characters';
    }

    if (!trimmedArn) {
      errors.roleArn = 'AWS Role ARN is required';
    } else if (!ROLE_ARN_PATTERN.test(trimmedArn)) {
      errors.roleArn = 'Must match arn:aws:iam::<12-digit-account>:role/<role-name>';
    }

    if (!trimmedRegion) {
      errors.region = 'AWS region is required';
    } else if (!REGION_PATTERN.test(trimmedRegion)) {
      errors.region = 'Invalid AWS region format (e.g. ap-south-1, us-east-1)';
    }

    setFieldErrors(errors);
    return Object.keys(errors).length === 0;
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    setApiError(null);
    if (!validateForm()) return;
    createMutation.mutate();
  }

  async function handleCopyExternalId() {
    if (!createdSetup?.externalId) return;
    try {
      await navigator.clipboard.writeText(createdSetup.externalId);
      setCopiedExternalId(true);
      setTimeout(() => setCopiedExternalId(false), 2000);
    } catch {
      // Clipboard unavailable
    }
  }

  return (
    <Modal
      open={open}
      onClose={resetAndClose}
      title={createdSetup ? 'Configure IAM Trust Policy & Verify' : 'Connect AWS Account'}
      description={
        createdSetup
          ? 'Add this one-time External ID to your AWS IAM role trust policy, then verify the connection.'
          : 'InfraXen uses read-only AWS STS AssumeRole with a unique External ID. Never enter access keys.'
      }
      maxWidthClass="max-w-xl"
      footer={
        createdSetup ? (
          <>
            <Button variant="secondary" onClick={resetAndClose}>
              Done
            </Button>
            {verifiedStatus !== 'ACTIVE' && (
              <Button
                loading={verifyMutation.isPending}
                onClick={() => verifyMutation.mutate(createdSetup.id)}
                leftIcon={<ShieldCheck className="w-4 h-4" />}
              >
                Verify Connection
              </Button>
            )}
          </>
        ) : (
          <>
            <Button variant="secondary" onClick={resetAndClose}>
              Cancel
            </Button>
            <Button
              type="submit"
              form="connect-aws-form"
              loading={createMutation.isPending}
            >
              Create Connection
            </Button>
          </>
        )
      }
    >
      <div className="space-y-4">
        {apiError && (
          <div
            role="alert"
            className="rounded-lg bg-danger-bg border border-danger-border px-3.5 py-2.5 text-xs text-danger flex items-start gap-2"
          >
            <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
            <span>{apiError}</span>
          </div>
        )}

        {createdSetup ? (
          <div className="space-y-4">
            <div className="rounded-xl bg-canvas border border-border p-4 space-y-3">
              <div className="flex items-center justify-between gap-2">
                <span className="text-xs font-semibold text-ink">
                  {createdSetup.connectionName}
                </span>
                <Badge variant={verifiedStatus === 'ACTIVE' ? 'success' : 'warning'} dot>
                  {verifiedStatus ?? createdSetup.status}
                </Badge>
              </div>
              <div className="font-mono text-[11px] text-ink-secondary break-all">
                Role ARN: {createdSetup.roleArn}
              </div>
              <div className="font-mono text-[11px] text-ink-secondary">
                Region: {createdSetup.region}
              </div>
            </div>

            {verifiedStatus === 'ACTIVE' ? (
              <div className="rounded-xl bg-success-bg border border-success-border p-4 flex items-start gap-3">
                <CheckCircle2 className="w-5 h-5 text-success shrink-0 mt-0.5" />
                <div className="space-y-1">
                  <div className="text-xs font-semibold text-ink">
                    Connection verified via AWS STS
                  </div>
                  <p className="text-xs text-ink-secondary">
                    Your connection is ACTIVE and ready for asynchronous resource discovery.
                  </p>
                </div>
              </div>
            ) : (
              <div className="rounded-xl bg-accent-soft border border-blue-200 p-4 space-y-2.5">
                <div className="flex items-center justify-between gap-2">
                  <span className="text-xs font-semibold text-ink">
                    One-Time Generated External ID
                  </span>
                  <Button
                    variant="secondary"
                    size="sm"
                    onClick={handleCopyExternalId}
                    leftIcon={
                      copiedExternalId ? (
                        <Check className="w-3.5 h-3.5 text-success" />
                      ) : (
                        <Copy className="w-3.5 h-3.5" />
                      )
                    }
                  >
                    {copiedExternalId ? 'Copied' : 'Copy'}
                  </Button>
                </div>
                <div className="rounded-lg bg-surface border border-border px-3 py-2 font-mono text-xs text-ink break-all select-all">
                  {createdSetup.externalId}
                </div>
                <p className="text-[11px] text-ink-secondary leading-relaxed">
                  Save this External ID in your IAM role&apos;s trust policy under{' '}
                  <span className="font-mono text-ink">sts:ExternalId</span>. For security, it is
                  never stored in browser storage and is only shown once upon creation.
                </p>
              </div>
            )}
          </div>
        ) : (
          <form id="connect-aws-form" onSubmit={handleSubmit} noValidate className="space-y-4">
            <Input
              label="Connection Name"
              value={connectionName}
              onChange={(e) => {
                setConnectionName(e.target.value);
                if (fieldErrors.connectionName) {
                  setFieldErrors((prev) => ({ ...prev, connectionName: undefined }));
                }
              }}
              placeholder="Production AWS (ap-south-1)"
              error={fieldErrors.connectionName}
            />

            <Input
              label="AWS IAM Role ARN"
              value={roleArn}
              onChange={(e) => {
                setRoleArn(e.target.value);
                if (fieldErrors.roleArn) {
                  setFieldErrors((prev) => ({ ...prev, roleArn: undefined }));
                }
              }}
              placeholder="arn:aws:iam::123456789012:role/InfraXenReadOnlyRole"
              mono
              hint="Read-only IAM role to assume via AWS STS."
              error={fieldErrors.roleArn}
            />

            <Input
              label="AWS Region"
              value={region}
              onChange={(e) => {
                setRegion(e.target.value);
                if (fieldErrors.region) {
                  setFieldErrors((prev) => ({ ...prev, region: undefined }));
                }
              }}
              placeholder="ap-south-1"
              mono
              error={fieldErrors.region}
            />
          </form>
        )}
      </div>
    </Modal>
  );
}
