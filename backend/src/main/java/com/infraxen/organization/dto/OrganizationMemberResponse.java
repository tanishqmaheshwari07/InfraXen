package com.infraxen.organization.dto;

import com.infraxen.organization.entity.OrganizationRole;
import lombok.Builder;
import lombok.Getter;

import java.time.OffsetDateTime;
import java.util.UUID;

@Getter
@Builder
public class OrganizationMemberResponse {

    private UUID userId;
    private String name;
    private String email;
    private OrganizationRole role;
    private OffsetDateTime joinedAt;
}
