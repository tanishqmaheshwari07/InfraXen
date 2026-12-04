package com.infraxen.organization.dto;

import com.infraxen.organization.entity.OrganizationRole;
import lombok.Builder;
import lombok.Getter;

import java.util.UUID;

@Getter
@Builder
public class OrganizationSwitchResponse {

    private UUID organizationId;
    private String name;
    private String slug;
    private OrganizationRole role;
}
