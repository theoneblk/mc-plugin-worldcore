package dev.example.worldcore.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiVersionTest {

    @Test
    void equalVersionsAreCompatible() {
        assertTrue(ApiVersion.isCompatible("0.1.0", "0.1.0"));
    }

    @Test
    void newerInstalledVersionIsCompatible() {
        assertTrue(ApiVersion.isCompatible("1.2.0", "1.1.0"));
        assertTrue(ApiVersion.isCompatible("0.1.3", "0.1.0"));
    }

    @Test
    void anotherMinorBeforeOneZeroIsNotCompatible() {
        assertFalse(ApiVersion.isCompatible("0.4.0", "0.3.0"));
        assertFalse(ApiVersion.isCompatible("0.3.0", "0.4.0"));
    }

    @Test
    void olderInstalledVersionIsNotCompatible() {
        assertFalse(ApiVersion.isCompatible("0.1.0", "0.2.0"));
        assertFalse(ApiVersion.isCompatible("0.1.0", "0.1.1"));
    }

    @Test
    void differentMajorIsNotCompatible() {
        assertFalse(ApiVersion.isCompatible("1.0.0", "0.1.0"));
        assertFalse(ApiVersion.isCompatible("0.9.0", "1.0.0"));
    }

    @Test
    void minorComparesAsNumbers() {
        assertTrue(ApiVersion.isCompatible("1.10.0", "1.9.0"));
        assertFalse(ApiVersion.isCompatible("1.9.0", "1.10.0"));
    }

    @Test
    void suffixIsIgnored() {
        assertTrue(ApiVersion.isCompatible("0.1.0-SNAPSHOT", "0.1.0"));
        assertTrue(ApiVersion.isCompatible("0.1.1", "0.1.0-SNAPSHOT"));
    }

    @Test
    void malformedInputIsNotCompatible() {
        assertFalse(ApiVersion.isCompatible("0.1", "0.1.0"));
        assertFalse(ApiVersion.isCompatible("0.1.0", "x.y.z"));
        assertFalse(ApiVersion.isCompatible("", "0.1.0"));
        assertFalse(ApiVersion.isCompatible("0.1.0.4", "0.1.0"));
        assertFalse(ApiVersion.isCompatible(null, "0.1.0"));
        assertFalse(ApiVersion.isCompatible("0.1.0", null));
    }

    @Test
    void currentIsOneZeroZero() {
        assertEquals("1.0.0-SNAPSHOT", ApiVersion.CURRENT);
    }
}
