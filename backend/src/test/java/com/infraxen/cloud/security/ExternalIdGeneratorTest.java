package com.infraxen.cloud.security;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ExternalIdGeneratorTest {

    @Test
    void generate_producesUniqueUrlSafeHighEntropyIds() {
        ExternalIdGenerator generator = new ExternalIdGenerator();
        Set<String> generated = new HashSet<>();

        for (int i = 0; i < 50; i++) {
            String externalId = generator.generate();
            assertNotNull(externalId);
            assertTrue(externalId.length() >= 43);
            assertTrue(externalId.matches("^[A-Za-z0-9_-]+$"));
            assertTrue(generated.add(externalId));
        }
    }
}
