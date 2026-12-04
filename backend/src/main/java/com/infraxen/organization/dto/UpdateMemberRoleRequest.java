package com.infraxen.organization.dto;

import com.infraxen.organization.entity.OrganizationRole;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class UpdateMemberRoleRequest {

    @NotNull(message = "Role is required")
    private OrganizationRole role;
}
