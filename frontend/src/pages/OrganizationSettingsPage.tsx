import { useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { motion } from 'framer-motion';
import {
  AlertCircle,
  Building2,
  Check,
  CheckCircle2,
  CloudCog,
  Copy,
  KeyRound,
  LogOut,
  Plus,
  RefreshCw,
  Shield,
  SlidersHorizontal,
  Trash2,
  UserPlus,
  Users,
} from 'lucide-react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import {
  Badge,
  Button,
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
  Input,
  Modal,
  Skeleton,
  type BadgeVariant,
} from '@/components/ui';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cn } from '@/lib/cn';
import { authService } from '@/services/authService';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import type { LifecycleStatus } from '@/services/inventoryService';
import {
  organizationService,
  type OrganizationRole,
} from '@/services/organizationService';
import { useAuthStore } from '@/stores/authStore';
import { usePreferencesStore } from '@/stores/preferencesStore';
import { useUiStore } from '@/stores/uiStore';

function roleBadgeVariant(role: OrganizationRole | string): BadgeVariant {
  switch (role.toUpperCase()) {
    case 'OWNER':
      return 'accent';
    case 'ADMIN':
      return 'success';
    default:
      return 'neutral';
  }
}

function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  return d.toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export function OrganizationSettingsPage() {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const location = useLocation();
  const setSelectedInspectorResourceId = useUiStore((s) => s.setSelectedInspectorResourceId);
  const setMobileInspectorOpen = useUiStore((s) => s.setMobileInspectorOpen);
  const {
    user,
    activeOrganizationId,
    rememberSession,
    setActiveOrganizationId,
    clearSession,
  } = useAuthStore();

  const {
    defaultPageSize,
    defaultLifecycleFilter,
    showTopologyMinimap,
    setDefaultPageSize,
    setDefaultLifecycleFilter,
    setShowTopologyMinimap,
    resetPreferences,
  } = usePreferencesStore();

  const [copiedOrgId, setCopiedOrgId] = useState(false);
  const [banner, setBanner] = useState<{ type: 'success' | 'error'; message: string } | null>(null);

  // Create Organization modal state
  const [createOrgOpen, setCreateOrgOpen] = useState(false);
  const [newOrgName, setNewOrgName] = useState('');
  const [orgFormError, setOrgFormError] = useState<string | null>(null);

  // Add Member modal state
  const [addMemberOpen, setAddMemberOpen] = useState(false);
  const [memberEmail, setMemberEmail] = useState('');
  const [memberRole, setMemberRole] = useState<OrganizationRole>('MEMBER');
  const [memberFormError, setMemberFormError] = useState<string | null>(null);

  // Change password state
  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmNewPassword, setConfirmNewPassword] = useState('');
  const [passwordError, setPasswordError] = useState<string | null>(null);

  const {
    data: organizations = [],
    isLoading: orgsLoading,
    isError: orgsError,
    refetch: refetchOrgs,
  } = useQuery({
    queryKey: ['organizations'],
    queryFn: organizationService.getOrganizations,
  });

  const activeOrg = organizations.find((o) => o.id === activeOrganizationId) ?? null;
  const orgId = activeOrg?.id ?? null;

  const {
    data: members = [],
    isLoading: membersLoading,
    isError: membersError,
    refetch: refetchMembers,
  } = useQuery({
    queryKey: ['organization-members', orgId],
    queryFn: () => organizationService.listMembers(orgId!),
    enabled: Boolean(orgId),
  });

  const { data: connections = [], isLoading: connsLoading } = useQuery({
    queryKey: ['cloud-connections', orgId],
    queryFn: () => cloudConnectionService.getConnections(orgId!),
    enabled: Boolean(orgId),
  });

  const currentMember = members.find((m) => m.userId === user?.id) ?? null;
  const canManageMembers =
    currentMember?.role === 'OWNER' || currentMember?.role === 'ADMIN';

  const switchOrgMutation = useMutation({
    mutationFn: (targetId: string) => organizationService.switchOrganization(targetId),
    onSuccess: (res) => {
      setSelectedInspectorResourceId(null);
      setMobileInspectorOpen(false);
      if (location.search) {
        navigate(location.pathname, { replace: true });
      }
      setActiveOrganizationId(res.organizationId);
      void queryClient.invalidateQueries({ queryKey: ['organizations'] });
      setBanner({
        type: 'success',
        message: `Switched workspace to ${res.name} (${res.role}).`,
      });
    },
    onError: (err: NormalizedApiError) => {
      setBanner({ type: 'error', message: err.message });
    },
  });

  const createOrgMutation = useMutation({
    mutationFn: (name: string) => organizationService.createOrganization(name),
    onSuccess: async (created) => {
      await queryClient.invalidateQueries({ queryKey: ['organizations'] });
      setActiveOrganizationId(created.id);
      setNewOrgName('');
      setOrgFormError(null);
      setCreateOrgOpen(false);
      setBanner({
        type: 'success',
        message: `Created organization "${created.name}".`,
      });
    },
    onError: (err: NormalizedApiError) => {
      setOrgFormError(err.validationErrors?.name ?? err.message);
    },
  });

  const addMemberMutation = useMutation({
    mutationFn: () =>
      organizationService.addMember(orgId!, {
        email: memberEmail.trim(),
        role: memberRole,
      }),
    onSuccess: (added) => {
      setMemberEmail('');
      setMemberRole('MEMBER');
      setMemberFormError(null);
      setAddMemberOpen(false);
      setBanner({
        type: 'success',
        message: `Added ${added.email} as ${added.role}.`,
      });
      void queryClient.invalidateQueries({ queryKey: ['organization-members', orgId] });
    },
    onError: (err: NormalizedApiError) => {
      setMemberFormError(err.validationErrors?.email ?? err.message);
    },
  });

  const updateRoleMutation = useMutation({
    mutationFn: ({ memberUserId, role }: { memberUserId: string; role: OrganizationRole }) =>
      organizationService.updateMemberRole(orgId!, memberUserId, role),
    onSuccess: (updated) => {
      setBanner({
        type: 'success',
        message: `Updated ${updated.email} role to ${updated.role}.`,
      });
      void queryClient.invalidateQueries({ queryKey: ['organization-members', orgId] });
    },
    onError: (err: NormalizedApiError) => {
      setBanner({ type: 'error', message: err.message });
    },
  });

  const removeMemberMutation = useMutation({
    mutationFn: (memberUserId: string) => organizationService.removeMember(orgId!, memberUserId),
    onSuccess: () => {
      setBanner({ type: 'success', message: 'Removed organization member.' });
      void queryClient.invalidateQueries({ queryKey: ['organization-members', orgId] });
    },
    onError: (err: NormalizedApiError) => {
      setBanner({ type: 'error', message: err.message });
    },
  });

  const logoutAllMutation = useMutation({
    mutationFn: authService.logoutAll,
    onSuccess: () => {
      clearSession();
      navigate('/login', { replace: true });
    },
    onError: (err: NormalizedApiError) => {
      setBanner({ type: 'error', message: err.message });
    },
  });

  const changePasswordMutation = useMutation({
    mutationFn: () =>
      authService.changePassword({
        currentPassword,
        newPassword,
      }),
    onSuccess: () => {
      setCurrentPassword('');
      setNewPassword('');
      setConfirmNewPassword('');
      setPasswordError(null);
      setBanner({
        type: 'success',
        message: 'Password updated. Existing refresh sessions have been revoked.',
      });
    },
    onError: (err: NormalizedApiError) => {
      setPasswordError(
        err.validationErrors?.newPassword ??
          err.validationErrors?.currentPassword ??
          err.message,
      );
    },
  });

  function handleCreateOrg(e: FormEvent) {
    e.preventDefault();
    const trimmed = newOrgName.trim();
    if (trimmed.length < 2 || trimmed.length > 150) {
      setOrgFormError('Organization name must be between 2 and 150 characters.');
      return;
    }
    setOrgFormError(null);
    createOrgMutation.mutate(trimmed);
  }

  function handleAddMember(e: FormEvent) {
    e.preventDefault();
    const trimmedEmail = memberEmail.trim();
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(trimmedEmail)) {
      setMemberFormError('Please provide a valid user email address.');
      return;
    }
    setMemberFormError(null);
    addMemberMutation.mutate();
  }

  function handleChangePassword(e: FormEvent) {
    e.preventDefault();
    if (!currentPassword) {
      setPasswordError('Current password is required.');
      return;
    }
    if (newPassword.length < 8 || newPassword.length > 72) {
      setPasswordError('New password must be between 8 and 72 characters.');
      return;
    }
    if (newPassword !== confirmNewPassword) {
      setPasswordError('New passwords do not match.');
      return;
    }
    setPasswordError(null);
    changePasswordMutation.mutate();
  }

  async function handleCopyOrgId() {
    if (!activeOrg?.id) return;
    try {
      await navigator.clipboard.writeText(activeOrg.id);
      setCopiedOrgId(true);
      setTimeout(() => setCopiedOrgId(false), 1800);
    } catch {
      // Clipboard unavailable
    }
  }

  return (
    <motion.div
      initial={{ opacity: 0, y: 8 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.25, ease: [0.22, 1, 0.36, 1] }}
      className="max-w-7xl mx-auto space-y-6"
    >
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="font-display text-2xl font-bold tracking-[-0.025em] text-ink">
            Organization &amp; Workspace Settings
          </h2>
          <p className="text-sm text-ink-secondary mt-0.5">
            Manage multi-tenant organization context, RBAC membership, security sessions, and UI
            defaults
          </p>
        </div>

        <Button
          onClick={() => setCreateOrgOpen(true)}
          leftIcon={<Plus className="w-4 h-4" />}
        >
          Create Organization
        </Button>
      </div>

      {banner && (
        <div
          role={banner.type === 'error' ? 'alert' : 'status'}
          className={cn(
            'rounded-xl border px-4 py-3 text-xs flex items-center justify-between gap-3',
            banner.type === 'success'
              ? 'bg-success-bg border-success-border text-success'
              : 'bg-danger-bg border-danger-border text-danger',
          )}
        >
          <div className="flex items-center gap-2">
            {banner.type === 'success' ? (
              <CheckCircle2 className="w-4 h-4 shrink-0" />
            ) : (
              <AlertCircle className="w-4 h-4 shrink-0" />
            )}
            <span>{banner.message}</span>
          </div>
          <button
            type="button"
            onClick={() => setBanner(null)}
            className="underline cursor-pointer shrink-0"
          >
            Dismiss
          </button>
        </div>
      )}

      {/* Row 1: Current Organization Overview & Switcher */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
        <Card className="lg:col-span-7">
          <CardHeader>
            <div>
              <CardTitle>Current Organization Overview</CardTitle>
              <CardDescription>
                Read-only organization metadata (rename/deletion endpoints are not yet available).
              </CardDescription>
            </div>
            {currentMember && (
              <Badge variant={roleBadgeVariant(currentMember.role)} dot>
                Role: {currentMember.role}
              </Badge>
            )}
          </CardHeader>
          <CardContent className="space-y-4">
            {orgsLoading ? (
              <div className="space-y-3">
                <Skeleton className="h-12 w-full" />
                <Skeleton className="h-16 w-full" />
              </div>
            ) : orgsError ? (
              <div className="rounded-lg bg-danger-bg border border-danger-border p-4 flex items-center justify-between gap-2">
                <span className="text-xs text-danger">Failed to load organizations.</span>
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={() => void refetchOrgs()}
                  leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
                >
                  Retry
                </Button>
              </div>
            ) : !activeOrg ? (
              <div className="rounded-xl bg-canvas border border-border p-6 text-center space-y-3">
                <Building2 className="w-6 h-6 text-ink-muted mx-auto" />
                <div className="text-sm font-medium text-ink">No organization created yet</div>
                <p className="text-xs text-ink-secondary">
                  Create your first organization to isolate cloud connections, inventory, and
                  topology.
                </p>
                <Button size="sm" onClick={() => setCreateOrgOpen(true)}>
                  Create Organization
                </Button>
              </div>
            ) : (
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                <div className="rounded-lg bg-canvas border border-border p-3">
                  <div className="text-[10.5px] text-ink-secondary">Organization Name</div>
                  <div className="text-sm font-semibold text-ink mt-0.5">{activeOrg.name}</div>
                </div>
                <div className="rounded-lg bg-canvas border border-border p-3">
                  <div className="text-[10.5px] text-ink-secondary">Slug</div>
                  <div className="font-mono text-xs text-ink mt-0.5">{activeOrg.slug}</div>
                </div>
                <div className="rounded-lg bg-canvas border border-border p-3 sm:col-span-2 flex items-center justify-between gap-3">
                  <div className="min-w-0">
                    <div className="text-[10.5px] text-ink-secondary">Organization ID</div>
                    <div className="font-mono text-xs text-ink truncate">{activeOrg.id}</div>
                  </div>
                  <Button
                    variant="secondary"
                    size="sm"
                    onClick={handleCopyOrgId}
                    leftIcon={
                      copiedOrgId ? (
                        <Check className="w-3.5 h-3.5 text-success" />
                      ) : (
                        <Copy className="w-3.5 h-3.5" />
                      )
                    }
                  >
                    {copiedOrgId ? 'Copied' : 'Copy'}
                  </Button>
                </div>
                <div className="rounded-lg bg-canvas border border-border p-3">
                  <div className="text-[10.5px] text-ink-secondary">Created At</div>
                  <div className="font-mono text-xs text-ink mt-0.5">
                    {formatDateTime(activeOrg.createdAt)}
                  </div>
                </div>
                <div className="rounded-lg bg-canvas border border-border p-3">
                  <div className="text-[10.5px] text-ink-secondary">Updated At</div>
                  <div className="font-mono text-xs text-ink mt-0.5">
                    {formatDateTime(activeOrg.updatedAt)}
                  </div>
                </div>
              </div>
            )}
          </CardContent>
        </Card>

        {/* Workspace Switcher & Cloud Connection Overview */}
        <div className="lg:col-span-5 space-y-5">
          <Card>
            <CardHeader>
              <div>
                <CardTitle>Available Organizations</CardTitle>
                <CardDescription>Switch active tenant workspace context.</CardDescription>
              </div>
              <Badge variant="neutral">{organizations.length}</Badge>
            </CardHeader>
            <CardContent className="space-y-2 max-h-52 overflow-y-auto custom-scroll">
              {organizations.length === 0 ? (
                <p className="text-xs text-ink-secondary">No organizations found.</p>
              ) : (
                organizations.map((org) => {
                  const isActive = org.id === orgId;
                  return (
                    <button
                      key={org.id}
                      type="button"
                      disabled={switchOrgMutation.isPending}
                      onClick={() => {
                        if (!isActive) switchOrgMutation.mutate(org.id);
                      }}
                      className={cn(
                        'w-full rounded-lg border px-3 py-2.5 text-left flex items-center justify-between gap-2 transition-colors cursor-pointer',
                        isActive
                          ? 'bg-accent-soft border-blue-200 text-accent'
                          : 'bg-canvas border-border hover:border-border-strong text-ink',
                      )}
                    >
                      <div className="min-w-0">
                        <div className="text-xs font-semibold truncate">{org.name}</div>
                        <div className="font-mono text-[10px] text-ink-secondary truncate">
                          /{org.slug}
                        </div>
                      </div>
                      {isActive && (
                        <Badge variant="accent" dot>
                          Active
                        </Badge>
                      )}
                    </button>
                  );
                })
              )}
            </CardContent>
          </Card>

          <Card>
            <CardHeader>
              <div>
                <CardTitle>Cloud Connection Summary</CardTitle>
                <CardDescription>Connected accounts in the active organization.</CardDescription>
              </div>
              <Link to="/app/connections">
                <Button variant="secondary" size="sm" leftIcon={<CloudCog className="w-3.5 h-3.5" />}>
                  Manage
                </Button>
              </Link>
            </CardHeader>
            <CardContent>
              {!orgId ? (
                <p className="text-xs text-ink-secondary">Select an organization to view summary.</p>
              ) : connsLoading ? (
                <Skeleton className="h-12 w-full" />
              ) : (
                <div className="grid grid-cols-3 gap-2.5 text-center">
                  <div className="rounded-lg bg-canvas border border-border p-2.5">
                    <div className="font-mono text-lg font-semibold text-ink tabular-nums">
                      {connections.length}
                    </div>
                    <div className="text-[10.5px] text-ink-secondary">Total</div>
                  </div>
                  <div className="rounded-lg bg-canvas border border-border p-2.5">
                    <div className="font-mono text-lg font-semibold text-success tabular-nums">
                      {connections.filter((c) => c.status === 'ACTIVE').length}
                    </div>
                    <div className="text-[10.5px] text-ink-secondary">Active</div>
                  </div>
                  <div className="rounded-lg bg-canvas border border-border p-2.5">
                    <div className="font-mono text-lg font-semibold text-warning tabular-nums">
                      {connections.filter((c) => c.status !== 'ACTIVE').length}
                    </div>
                    <div className="text-[10.5px] text-ink-secondary">Pending/Err</div>
                  </div>
                </div>
              )}
            </CardContent>
          </Card>
        </div>
      </div>

      {/* Row 2: Organization Members & RBAC */}
      <Card>
        <CardHeader>
          <div>
            <CardTitle className="flex items-center gap-2">
              <Users className="w-4 h-4 text-accent" />
              <span>Organization Members &amp; RBAC</span>
            </CardTitle>
            <CardDescription>
              View organization membership and roles. Adding, updating, or removing members requires
              OWNER or ADMIN role.
            </CardDescription>
          </div>
          {orgId && (
            <Button
              size="sm"
              disabled={!canManageMembers}
              onClick={() => setAddMemberOpen(true)}
              leftIcon={<UserPlus className="w-3.5 h-3.5" />}
            >
              Add Member
            </Button>
          )}
        </CardHeader>
        <CardContent>
          {!orgId ? (
            <p className="text-xs text-ink-secondary">Select an organization to inspect members.</p>
          ) : membersLoading ? (
            <div className="space-y-2.5">
              <Skeleton className="h-10 w-full" />
              <Skeleton className="h-10 w-full" />
            </div>
          ) : membersError ? (
            <div className="rounded-lg bg-danger-bg border border-danger-border p-4 flex items-center justify-between gap-2">
              <span className="text-xs text-danger">Unable to load organization members.</span>
              <Button variant="secondary" size="sm" onClick={() => void refetchMembers()}>
                Retry
              </Button>
            </div>
          ) : members.length === 0 ? (
            <p className="text-xs text-ink-secondary">No members found in this organization.</p>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-left border-collapse">
                <thead>
                  <tr className="border-b border-border font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                    <th className="py-2.5 px-3">Member</th>
                    <th className="py-2.5 px-3">Email</th>
                    <th className="py-2.5 px-3">Role</th>
                    <th className="py-2.5 px-3">Joined</th>
                    <th className="py-2.5 px-3 text-right">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-border text-xs">
                  {members.map((member) => {
                    const isSelf = member.userId === user?.id;
                    return (
                      <tr key={member.userId} className="hover:bg-canvas/50">
                        <td className="py-2.5 px-3 font-medium text-ink">
                          {member.name}{' '}
                          {isSelf && <span className="text-[10.5px] text-ink-muted">(You)</span>}
                        </td>
                        <td className="py-2.5 px-3 font-mono text-[11px] text-ink-secondary">
                          {member.email}
                        </td>
                        <td className="py-2.5 px-3">
                          {canManageMembers && !isSelf ? (
                            <select
                              aria-label={`Role for ${member.email}`}
                              value={member.role}
                              disabled={updateRoleMutation.isPending}
                              onChange={(e) =>
                                updateRoleMutation.mutate({
                                  memberUserId: member.userId,
                                  role: e.target.value as OrganizationRole,
                                })
                              }
                              className="h-7 rounded-md bg-surface border border-border px-2 font-mono text-[11px] text-ink outline-none"
                            >
                              <option value="OWNER">OWNER</option>
                              <option value="ADMIN">ADMIN</option>
                              <option value="MEMBER">MEMBER</option>
                            </select>
                          ) : (
                            <Badge variant={roleBadgeVariant(member.role)}>{member.role}</Badge>
                          )}
                        </td>
                        <td className="py-2.5 px-3 font-mono text-[11px] text-ink-secondary">
                          {formatDateTime(member.joinedAt)}
                        </td>
                        <td className="py-2.5 px-3 text-right">
                          {canManageMembers && !isSelf ? (
                            <Button
                              variant="ghost"
                              size="sm"
                              disabled={removeMemberMutation.isPending}
                              onClick={() => removeMemberMutation.mutate(member.userId)}
                              className="text-danger hover:bg-danger-bg"
                              leftIcon={<Trash2 className="w-3.5 h-3.5" />}
                            >
                              Remove
                            </Button>
                          ) : (
                            <span className="text-[11px] text-ink-muted">—</span>
                          )}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </CardContent>
      </Card>

      {/* Row 3: Profile & Session Security + Client-Side Workspace Preferences */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
        <Card className="lg:col-span-7">
          <CardHeader>
            <div>
              <CardTitle className="flex items-center gap-2">
                <Shield className="w-4 h-4 text-accent" />
                <span>Signed-In Profile &amp; Session Security</span>
              </CardTitle>
              <CardDescription>
                Authenticated identity, token persistence mode, and password rotation.
              </CardDescription>
            </div>
            <Badge variant="success" dot>
              Authenticated
            </Badge>
          </CardHeader>
          <CardContent className="space-y-5">
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <div className="rounded-lg bg-canvas border border-border p-3">
                <div className="text-[10.5px] text-ink-secondary">Signed-In Name</div>
                <div className="text-xs font-semibold text-ink mt-0.5">{user?.name ?? '—'}</div>
              </div>
              <div className="rounded-lg bg-canvas border border-border p-3">
                <div className="text-[10.5px] text-ink-secondary">Email Address</div>
                <div className="font-mono text-xs text-ink mt-0.5">{user?.email ?? '—'}</div>
              </div>
              <div className="rounded-lg bg-canvas border border-border p-3">
                <div className="text-[10.5px] text-ink-secondary">Session Persistence</div>
                <div className="font-mono text-xs text-ink mt-0.5">
                  {rememberSession ? 'Remembered (localStorage refresh)' : 'Tab Session (sessionStorage)'}
                </div>
              </div>
              <div className="rounded-lg bg-canvas border border-border p-3 flex items-center justify-between gap-2">
                <div>
                  <div className="text-[10.5px] text-ink-secondary">Global Session Control</div>
                  <div className="text-[11px] text-ink-muted mt-0.5">Revoke all refresh tokens</div>
                </div>
                <Button
                  variant="danger"
                  size="sm"
                  loading={logoutAllMutation.isPending}
                  onClick={() => logoutAllMutation.mutate()}
                  leftIcon={<LogOut className="w-3.5 h-3.5" />}
                >
                  Sign Out All
                </Button>
              </div>
            </div>

            <form
              onSubmit={handleChangePassword}
              noValidate
              className="pt-4 border-t border-border space-y-3"
            >
              <div className="text-xs font-semibold text-ink flex items-center gap-1.5">
                <KeyRound className="w-3.5 h-3.5 text-ink-secondary" />
                <span>Change Password</span>
              </div>
              {passwordError && (
                <div className="rounded-lg bg-danger-bg border border-danger-border px-3 py-2 text-xs text-danger">
                  {passwordError}
                </div>
              )}
              <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
                <Input
                  type="password"
                  label="Current Password"
                  value={currentPassword}
                  onChange={(e) => setCurrentPassword(e.target.value)}
                  placeholder="Current"
                />
                <Input
                  type="password"
                  label="New Password"
                  value={newPassword}
                  onChange={(e) => setNewPassword(e.target.value)}
                  placeholder="8–72 characters"
                />
                <Input
                  type="password"
                  label="Confirm Password"
                  value={confirmNewPassword}
                  onChange={(e) => setConfirmNewPassword(e.target.value)}
                  placeholder="Confirm new"
                />
              </div>
              <div className="flex justify-end">
                <Button
                  type="submit"
                  variant="secondary"
                  size="sm"
                  loading={changePasswordMutation.isPending}
                >
                  Update Password
                </Button>
              </div>
            </form>
          </CardContent>
        </Card>

        {/* Client-side Preferences */}
        <Card className="lg:col-span-5">
          <CardHeader>
            <div>
              <CardTitle className="flex items-center gap-2">
                <SlidersHorizontal className="w-4 h-4 text-accent" />
                <span>Workspace Preferences</span>
              </CardTitle>
              <CardDescription>
                Client-side defaults stored locally for this browser.
              </CardDescription>
            </div>
            <Button variant="ghost" size="sm" onClick={resetPreferences}>
              Reset
            </Button>
          </CardHeader>
          <CardContent className="space-y-4">
            <div className="space-y-1.5">
              <label
                htmlFor="pref-page-size"
                className="block text-xs font-medium text-ink"
              >
                Default Table Page Size (Inventory &amp; Sync History)
              </label>
              <select
                id="pref-page-size"
                value={defaultPageSize}
                onChange={(e) => setDefaultPageSize(Number(e.target.value) as 10 | 20 | 50)}
                className="w-full h-9 rounded-lg bg-surface border border-border px-3 font-mono text-xs text-ink outline-none focus:border-accent"
              >
                <option value={10}>10 rows per page</option>
                <option value={20}>20 rows per page</option>
                <option value={50}>50 rows per page</option>
              </select>
            </div>

            <div className="space-y-1.5">
              <label
                htmlFor="pref-lifecycle"
                className="block text-xs font-medium text-ink"
              >
                Default Graph &amp; Validation Lifecycle Scope
              </label>
              <select
                id="pref-lifecycle"
                value={defaultLifecycleFilter}
                onChange={(e) => setDefaultLifecycleFilter(e.target.value as LifecycleStatus)}
                className="w-full h-9 rounded-lg bg-surface border border-border px-3 font-mono text-xs text-ink outline-none focus:border-accent"
              >
                <option value="ACTIVE">ACTIVE</option>
                <option value="STALE">STALE</option>
                <option value="DELETED">DELETED</option>
              </select>
            </div>

            <label className="flex items-center justify-between gap-3 rounded-lg bg-canvas border border-border p-3 cursor-pointer">
              <div>
                <div className="text-xs font-medium text-ink">Show Topology Minimap by Default</div>
                <div className="text-[11px] text-ink-secondary">
                  Applies when opening Infrastructure Topology.
                </div>
              </div>
              <input
                type="checkbox"
                checked={showTopologyMinimap}
                onChange={(e) => setShowTopologyMinimap(e.target.checked)}
                className="w-4 h-4 rounded border-border text-accent"
              />
            </label>
          </CardContent>
        </Card>
      </div>

      {/* Create Organization Modal */}
      <Modal
        open={createOrgOpen}
        onClose={() => {
          setCreateOrgOpen(false);
          setOrgFormError(null);
        }}
        title="Create Organization"
        description="Create a new isolated multi-tenant workspace. You will be assigned OWNER."
        maxWidthClass="max-w-md"
        footer={
          <>
            <Button
              variant="secondary"
              onClick={() => {
                setCreateOrgOpen(false);
                setOrgFormError(null);
              }}
            >
              Cancel
            </Button>
            <Button
              type="submit"
              form="create-org-form"
              loading={createOrgMutation.isPending}
            >
              Create
            </Button>
          </>
        }
      >
        <form id="create-org-form" onSubmit={handleCreateOrg} className="space-y-3">
          {orgFormError && (
            <div className="rounded-lg bg-danger-bg border border-danger-border px-3 py-2 text-xs text-danger">
              {orgFormError}
            </div>
          )}
          <Input
            label="Organization Name"
            value={newOrgName}
            onChange={(e) => setNewOrgName(e.target.value)}
            placeholder="Acme Cloud Engineering"
            hint="2 to 150 characters."
          />
        </form>
      </Modal>

      {/* Add Member Modal */}
      <Modal
        open={addMemberOpen}
        onClose={() => {
          setAddMemberOpen(false);
          setMemberFormError(null);
        }}
        title="Add Organization Member"
        description="Assign an existing registered InfraXen user to this organization."
        maxWidthClass="max-w-md"
        footer={
          <>
            <Button
              variant="secondary"
              onClick={() => {
                setAddMemberOpen(false);
                setMemberFormError(null);
              }}
            >
              Cancel
            </Button>
            <Button
              type="submit"
              form="add-member-form"
              loading={addMemberMutation.isPending}
            >
              Add Member
            </Button>
          </>
        }
      >
        <form id="add-member-form" onSubmit={handleAddMember} className="space-y-4">
          {memberFormError && (
            <div className="rounded-lg bg-danger-bg border border-danger-border px-3 py-2 text-xs text-danger">
              {memberFormError}
            </div>
          )}
          <Input
            label="User Email"
            type="email"
            value={memberEmail}
            onChange={(e) => setMemberEmail(e.target.value)}
            placeholder="teammate@company.com"
          />
          <div className="space-y-1.5">
            <label htmlFor="add-member-role" className="block text-xs font-medium text-ink">
              Organization Role
            </label>
            <select
              id="add-member-role"
              value={memberRole}
              onChange={(e) => setMemberRole(e.target.value as OrganizationRole)}
              className="w-full h-9 rounded-lg bg-surface border border-border px-3 font-mono text-xs text-ink outline-none focus:border-accent"
            >
              <option value="MEMBER">MEMBER (Read-only)</option>
              <option value="ADMIN">ADMIN (Manage connections &amp; discovery)</option>
              <option value="OWNER">OWNER (Full governance)</option>
            </select>
          </div>
        </form>
      </Modal>
    </motion.div>
  );
}
