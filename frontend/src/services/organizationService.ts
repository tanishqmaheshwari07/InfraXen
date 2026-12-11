import { apiClient } from '@/lib/apiClient';
import type { OrganizationSummary } from '@/services/dashboardService';

export type OrganizationRole = 'OWNER' | 'ADMIN' | 'MEMBER';

export interface OrganizationMember {
  userId: string;
  name: string;
  email: string;
  role: OrganizationRole;
  joinedAt: string;
}

export interface OrganizationSwitchResult {
  organizationId: string;
  name: string;
  slug: string;
  role: OrganizationRole;
}

export const organizationService = {
  async getOrganizations(): Promise<OrganizationSummary[]> {
    const { data } = await apiClient.get<OrganizationSummary[]>('/organizations');
    return data;
  },

  async createOrganization(name: string): Promise<OrganizationSummary> {
    const { data } = await apiClient.post<OrganizationSummary>('/organizations', { name });
    return data;
  },

  async switchOrganization(organizationId: string): Promise<OrganizationSwitchResult> {
    const { data } = await apiClient.post<OrganizationSwitchResult>(
      `/organizations/${organizationId}/switch`,
    );
    return data;
  },

  async listMembers(organizationId: string): Promise<OrganizationMember[]> {
    const { data } = await apiClient.get<OrganizationMember[]>(
      `/organizations/${organizationId}/members`,
    );
    return data;
  },

  async addMember(
    organizationId: string,
    payload: { email: string; role: OrganizationRole },
  ): Promise<OrganizationMember> {
    const { data } = await apiClient.post<OrganizationMember>(
      `/organizations/${organizationId}/members`,
      payload,
    );
    return data;
  },

  async updateMemberRole(
    organizationId: string,
    memberUserId: string,
    role: OrganizationRole,
  ): Promise<OrganizationMember> {
    const { data } = await apiClient.patch<OrganizationMember>(
      `/organizations/${organizationId}/members/${memberUserId}`,
      { role },
    );
    return data;
  },

  async removeMember(organizationId: string, memberUserId: string): Promise<void> {
    await apiClient.delete(`/organizations/${organizationId}/members/${memberUserId}`);
  },
};
