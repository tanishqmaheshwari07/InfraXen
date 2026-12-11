package com.infraxen.cloud.entity;

import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CloudFindingTest {

    @Test
    void onCreate_initializesDefaultStatusEvidenceAndTimestamps() {
        CloudFinding finding = new CloudFinding();
        finding.setOrganizationId(UUID.randomUUID());
        finding.setCloudConnectionId(UUID.randomUUID());
        finding.setRuleId("EC2_PUBLIC_SSH_OPEN");
        finding.setFindingType("SECURITY_GROUP_EXPOSURE");
        finding.setSeverity(CloudFindingSeverity.HIGH);
        finding.setTitle("Security group allows SSH from 0.0.0.0/0");
        finding.setDescription("Inbound TCP port 22 is open to the internet.");
        finding.setStatus(null);
        finding.setEvidence(null);

        finding.onCreate();

        assertEquals(CloudFindingStatus.OPEN, finding.getStatus());
        assertNotNull(finding.getEvidence());
        assertTrue(finding.getEvidence().isEmpty());
        assertNotNull(finding.getFirstDetectedAt());
        assertEquals(finding.getFirstDetectedAt(), finding.getLastDetectedAt());
        assertNotNull(finding.getLastEvaluatedAt());
        assertNotNull(finding.getCreatedAt());
        assertNotNull(finding.getUpdatedAt());
        assertNull(finding.getResolvedAt());
    }

    @Test
    void onUpdate_refreshesUpdatedAtWithoutMutatingFirstDetected() {
        CloudFinding finding = new CloudFinding();
        OffsetDateTime earlier = OffsetDateTime.now().minusHours(2);
        finding.setFirstDetectedAt(earlier);
        finding.setCreatedAt(earlier);
        finding.setUpdatedAt(earlier);
        finding.setEvidence(Map.of("port", 22));

        finding.onUpdate();

        assertEquals(earlier, finding.getFirstDetectedAt());
        assertEquals(earlier, finding.getCreatedAt());
        assertTrue(finding.getUpdatedAt().isAfter(earlier));
    }
}
