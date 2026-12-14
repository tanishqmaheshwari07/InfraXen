import type { RiskLevel } from '@/types/risk';

export interface CloudHealthOverviewResponse {
  organizationId: string;
  cloudConnectionId: string | null;
  riskScore: number;
  riskLevel: RiskLevel;
  evaluatedAt: string;
  activeResourcesCount: number;
  staleResourcesCount: number;
  deletedResourcesCount: number;
  activeFindingsCount: number;
  openFindingsCount: number;
  acknowledgedFindingsCount: number;
  resolvedFindingsCount: number;
  criticalFindingsCount: number;
  highFindingsCount: number;
  connectionCount: number;
  staleConnectionCount: number;
  syncStatus: string;
  lastSuccessfulSyncAt: string | null;
  lastSyncAttemptAt: string | null;
  inventoryStale: boolean;
}

export type HealthTrendRange = '7d' | '30d' | '90d' | 'all';

export interface CloudHealthTrendPoint {
  recordedAt: string;
  syncRunId: string | null;
  cloudConnectionId: string | null;
  riskScore: number | null;
  riskLevel: RiskLevel | null;
  activeResourcesCount: number;
  staleResourcesCount: number;
  activeFindingsCount: number;
  openFindingsCount: number;
  acknowledgedFindingsCount: number;
  resolvedFindingsCount: number;
  criticalFindingsCount: number;
  highFindingsCount: number;
  mediumFindingsCount: number;
  lowFindingsCount: number;
  infoFindingsCount: number;
}

export interface CloudHealthTrendsResponse {
  organizationId: string;
  cloudConnectionId: string | null;
  range: HealthTrendRange;
  from: string | null;
  to: string;
  checkpointCount: number;
  dataSource: string;
  riskScoreAvailable: boolean;
  scopeNote: string | null;
  points: CloudHealthTrendPoint[];
}
