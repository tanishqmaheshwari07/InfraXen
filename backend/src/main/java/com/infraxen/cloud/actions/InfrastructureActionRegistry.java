package com.infraxen.cloud.actions;

import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
public class InfrastructureActionRegistry {

    private final Map<InfrastructureActionType, InfrastructureActionDescriptor> descriptors;

    public InfrastructureActionRegistry() {
        EnumMap<InfrastructureActionType, InfrastructureActionDescriptor> map =
                new EnumMap<>(InfrastructureActionType.class);

        map.put(
                InfrastructureActionType.STOP_EC2_INSTANCE,
                new InfrastructureActionDescriptor(
                        InfrastructureActionType.STOP_EC2_INSTANCE,
                        "EC2_INSTANCE",
                        false,
                        true,
                        false,
                        true,
                        "ADMIN or OWNER",
                        "Dry-run plan to stop EC2 instance",
                        List.of(),
                        Set.of()
                )
        );

        map.put(
                InfrastructureActionType.START_EC2_INSTANCE,
                new InfrastructureActionDescriptor(
                        InfrastructureActionType.START_EC2_INSTANCE,
                        "EC2_INSTANCE",
                        false,
                        false,
                        true,
                        true,
                        "ADMIN or OWNER",
                        "Dry-run plan to start EC2 instance",
                        List.of(),
                        Set.of()
                )
        );

        map.put(
                InfrastructureActionType.DELETE_EBS_VOLUME,
                new InfrastructureActionDescriptor(
                        InfrastructureActionType.DELETE_EBS_VOLUME,
                        "EBS_VOLUME",
                        true,
                        true,
                        false,
                        true,
                        "OWNER",
                        "Dry-run plan to permanently delete EBS volume",
                        List.of(),
                        Set.of()
                )
        );

        map.put(
                InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS,
                new InfrastructureActionDescriptor(
                        InfrastructureActionType.MODIFY_SECURITY_GROUP_INGRESS,
                        "SECURITY_GROUP",
                        false,
                        true,
                        true,
                        true,
                        "ADMIN or OWNER",
                        "Dry-run plan to modify Security Group ingress rules",
                        List.of("ruleAction", "cidr", "protocol", "portRange"),
                        Set.of("ruleAction", "cidr", "protocol", "portRange")
                )
        );

        this.descriptors = Map.copyOf(map);
    }

    public Optional<InfrastructureActionDescriptor> findDescriptor(String rawActionType) {
        if (rawActionType == null || rawActionType.isBlank()) {
            return Optional.empty();
        }
        String normalized = rawActionType.trim().toUpperCase(Locale.ROOT);
        try {
            InfrastructureActionType type = InfrastructureActionType.valueOf(normalized);
            return Optional.ofNullable(descriptors.get(type));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    public InfrastructureActionDescriptor getDescriptor(InfrastructureActionType actionType) {
        if (actionType == null || !descriptors.containsKey(actionType)) {
            throw new IllegalArgumentException("Unsupported infrastructure action type: " + actionType);
        }
        return descriptors.get(actionType);
    }

    public List<InfrastructureActionType> supportedActionTypes() {
        return List.copyOf(descriptors.keySet());
    }
}
