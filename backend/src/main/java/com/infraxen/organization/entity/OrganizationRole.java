package com.infraxen.organization.entity;

public enum OrganizationRole {

    OWNER(3),
    ADMIN(2),
    MEMBER(1);

    private final int level;

    OrganizationRole(int level) {
        this.level = level;
    }

    public boolean hasAtLeast(OrganizationRole requiredRole) {
        return this.level >= requiredRole.level;
    }
}
