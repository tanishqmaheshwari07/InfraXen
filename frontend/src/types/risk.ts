import type { CloudFindingSeverity, CloudFindingStatus } from '@/types/findings';

export type RiskLevel = 'LOW' | 'MODERATE' | 'HIGH' | 'CRITICAL';

export interface RiskSeverityBreakdown {
  openCount: number;
  acknowledgedCount: number;
  rawPoints: number;
  effectivePoints: number;
}

export interface RiskCategoryBreakdown {
  count: number;
  effectivePoints: number;
}

export interface RiskDriverItem {
  findingId: string;
  cloudConnectionId: string;
  resourceId: string | null;
  ruleId: string;
  findingType: string;
  severity: CloudFindingSeverity;
  status: CloudFindingStatus;
  title: string;
  effectivePoints: number;
}

export interface ConnectionRiskSummary {
  cloudConnectionId: string;
  connectionName: string;
  score: number;
  riskLevel: RiskLevel;
  activeFindingCount: number;
}

export interface CloudRiskScoreResponse {
  organizationId: string;
  cloudConnectionId: string | null;
  score: number;
  riskLevel: RiskLevel;
  evaluatedAt: string;
  rawWeightedPoints: number;
  totalWeightedPoints: number;
  activeFindingCount: number;
  openFindingCount: number;
  acknowledgedFindingCount: number;
  resolvedFindingCount: number;
  breakdownBySeverity: Record<CloudFindingSeverity | string, RiskSeverityBreakdown>;
  breakdownByFindingType: Record<string, RiskCategoryBreakdown>;
  topRiskDrivers: RiskDriverItem[];
  connectionBreakdown: ConnectionRiskSummary[];
}
