export type CloudFindingSeverity = 'INFO' | 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL';

export type CloudFindingStatus = 'OPEN' | 'ACKNOWLEDGED' | 'RESOLVED';

export type CloudFindingType =
  | 'NETWORK_EXPOSURE'
  | 'DATA_PROTECTION'
  | 'COST_OBSERVATION'
  | 'TOPOLOGY_GAP'
  | 'STALE_INVENTORY'
  | 'UNUSED_NETWORK_RESOURCE'
  | (string & {});

export const CLOUD_FINDING_TYPES = [
  'NETWORK_EXPOSURE',
  'DATA_PROTECTION',
  'COST_OBSERVATION',
  'TOPOLOGY_GAP',
  'STALE_INVENTORY',
  'UNUSED_NETWORK_RESOURCE',
] as const;

export const CLOUD_FINDING_TYPE_LABELS: Record<(typeof CLOUD_FINDING_TYPES)[number], string> = {
  NETWORK_EXPOSURE: 'Network Exposure',
  DATA_PROTECTION: 'Data Protection',
  COST_OBSERVATION: 'Cost Observation',
  TOPOLOGY_GAP: 'Topology Gap',
  STALE_INVENTORY: 'Stale Inventory',
  UNUSED_NETWORK_RESOURCE: 'Unused Network Resource',
};

export const CLOUD_FINDING_RULE_IDS = [
  'EC2_PUBLIC_EXPOSURE_PATH',
  'EC2_PUBLIC_IP_WITHOUT_IGW_PATH',
  'SECURITY_GROUP_UNRESTRICTED_INGRESS_IN_USE',
  'NAT_GATEWAY_POTENTIALLY_UNUSED',
  'EC2_UNENCRYPTED_ATTACHED_EBS',
  'EBS_POTENTIALLY_UNATTACHED',
  'RESOURCE_MISSING_VPC_RELATIONSHIP',
  'RESOURCE_MISSING_SUBNET_RELATIONSHIP',
  'ENI_POTENTIALLY_UNUSED',
  'INVENTORY_POTENTIALLY_STALE',
  'RESOURCE_POTENTIALLY_STALE',
] as const;

export type CloudFindingRuleId = (typeof CLOUD_FINDING_RULE_IDS)[number] | (string & {});

export type CloudFindingSortField =
  | 'lastDetectedAt'
  | 'firstDetectedAt'
  | 'lastEvaluatedAt'
  | 'severity'
  | 'status'
  | 'createdAt'
  | 'updatedAt';

export interface PagedResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  first: boolean;
  last: boolean;
  hasNext: boolean;
  hasPrevious: boolean;
}

export interface CloudFindingResponse {
  id: string;
  organizationId: string;
  cloudConnectionId: string;
  resourceId: string | null;
  ruleId: string;
  findingType: CloudFindingType;
  severity: CloudFindingSeverity;
  title: string;
  description: string;
  status: CloudFindingStatus;
  evidence: Record<string, unknown>;
  firstDetectedAt: string;
  lastDetectedAt: string;
  lastEvaluatedAt: string;
  resolvedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface CloudFindingSummaryResponse {
  organizationId: string;
  cloudConnectionId: string | null;
  totalFindings: number;
  countsByStatus: Record<CloudFindingStatus | string, number>;
  countsBySeverity: Record<CloudFindingSeverity | string, number>;
}

export interface UpdateCloudFindingStatusRequest {
  status: CloudFindingStatus;
}

export interface FindingsQueryParams {
  cloudConnectionId?: string;
  resourceId?: string;
  severity?: CloudFindingSeverity;
  status?: CloudFindingStatus;
  findingType?: string;
  ruleId?: string;
  page?: number;
  size?: number;
  sortBy?: CloudFindingSortField;
  direction?: 'asc' | 'desc';
}
