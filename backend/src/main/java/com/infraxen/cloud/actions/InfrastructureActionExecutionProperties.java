package com.infraxen.cloud.actions;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

/**
 * Server-side feature flag controlling whether infrastructure action execution
 * is permitted. Defaults to disabled ({@code false}) and fails closed.
 */
@Configuration
@ConfigurationProperties(prefix = "infraxen.actions.execution")
@Getter
@Setter
public class InfrastructureActionExecutionProperties {

    private boolean enabled = false;
    private Set<InfrastructureActionType> allowedActionTypes = Set.of();

    public boolean isExecutionEnabled() {
        return enabled;
    }

    public boolean isActionExecutionEnabled(InfrastructureActionType actionType) {
        if (!enabled || actionType == null || allowedActionTypes == null) {
            return false;
        }
        return allowedActionTypes.contains(actionType);
    }
}
