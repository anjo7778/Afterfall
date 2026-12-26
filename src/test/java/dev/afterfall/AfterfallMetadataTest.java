package dev.afterfall;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AfterfallMetadataTest {
    @Test
    void modIdAndSaveVersionStayStable() {
        assertEquals("afterfall", Afterfall.MOD_ID);
        assertEquals(1, SaveVersion.CURRENT);
    }

    @Test
    void packagedMetadataUsesTheModId() throws Exception {
        try (var resource = Afterfall.class.getClassLoader().getResourceAsStream("META-INF/neoforge.mods.toml")) {
            assertNotNull(resource, "neoforge.mods.toml was not packaged");
            var text = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(text.contains("modId=\"afterfall\""));
            assertFalse(text.contains("${"));
        }
    }

    @Test
    void unfinishedAlphasDefaultOff() {
        assertFalse(AfterfallConfig.ALPHA1_OUTBREAK.getDefault());
        assertFalse(AfterfallConfig.INFECTION.getDefault());
        assertFalse(AfterfallConfig.PERSONNEL.getDefault());
        assertFalse(AfterfallConfig.ALPHA2_UTILITIES.getDefault());
        assertFalse(AfterfallConfig.ALPHA3_WORLDGEN.getDefault());
        assertFalse(AfterfallConfig.ALPHA4_SETTLEMENTS.getDefault());
        assertFalse(AfterfallConfig.ALPHA5_LOGISTICS.getDefault());
    }
}
