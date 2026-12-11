import { useQuery } from '@tanstack/react-query';
import { organizationService, type OrganizationRole } from '@/services/organizationService';
import { useAuthStore } from '@/stores/authStore';

export interface ActiveOrgRoleState {
  role: OrganizationRole | null;
  canManageCloud: boolean;
  canManageMembers: boolean;
  isMemberOnly: boolean;
  isLoading: boolean;
  isError: boolean;
}

/**
 * Resolves the signed-in user's real DB-backed role in the selected organization.
 */
export function useOrganizationRole(organizationId: string | null): ActiveOrgRoleState {
  const userId = useAuthStore((s) => s.user?.id ?? null);

  const { data: members = [], isLoading, isError } = useQuery({
    queryKey: ['organization-members', organizationId],
    queryFn: () => organizationService.listMembers(organizationId!),
    enabled: Boolean(organizationId),
  });

  const currentMember = userId ? members.find((m) => m.userId === userId) ?? null : null;
  const role = currentMember?.role ?? null;
  const canManageCloud = role === 'OWNER' || role === 'ADMIN';
  const canManageMembers = role === 'OWNER' || role === 'ADMIN';

  return {
    role,
    canManageCloud,
    canManageMembers,
    isMemberOnly: role === 'MEMBER',
    isLoading,
    isError,
  };
}
