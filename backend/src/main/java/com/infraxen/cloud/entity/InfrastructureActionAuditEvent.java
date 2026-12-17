package com.infraxen.cloud.entity;

import com.infraxen.cloud.actions.InfrastructureActionAuditEventType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

@Entity
@Immutable
@Table(name = "infrastructure_action_audit_events")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class InfrastructureActionAuditEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "action_request_id", nullable = false, updatable = false)
    private UUID actionRequestId;

    @Column(name = "execution_id", updatable = false)
    private UUID executionId;

    @Column(name = "dedup_key", updatable = false, length = 160)
    private String dedupKey;

    @Column(name = "actor_user_id", updatable = false)
    private UUID actorUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, updatable = false, length = 60)
    private InfrastructureActionAuditEventType eventType;

    @Column(name = "previous_state", updatable = false, length = 40)
    private String previousState;

    @Column(name = "new_state", nullable = false, updatable = false, length = 40)
    private String newState;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "event_details", nullable = false, updatable = false, columnDefinition = "jsonb")
    private Map<String, Object> eventDetails = Map.of();

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    public void onCreate() {
        if (eventDetails == null) {
            eventDetails = Map.of();
        }
        if (createdAt == null) {
            createdAt = OffsetDateTime.now();
        }
    }
}
