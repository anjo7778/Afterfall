package dev.afterfall;

import com.electronwill.nightconfig.core.CommentedConfig;
import dev.afterfall.client.OutbreakDetails;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** This test is added to the opt-in checkout only. No game, save or user configuration is opened. */
final class DaylightWiringTest {
    private static void subscriber(Class<?> type, String name, Class<?> event, boolean modBus)
            throws ReflectiveOperationException {
        var registration = type.getDeclaredAnnotation(EventBusSubscriber.class);
        assertNotNull(registration);
        assertEquals("afterfall", registration.modid());
        assertTrue(Arrays.asList(registration.value()).contains(Dist.CLIENT));
        if (modBus) assertArrayEquals(new Dist[] {Dist.CLIENT}, registration.value());
        // Modern FML routes by event type. A bus hint alone cannot establish registration.
        assertEquals(modBus, IModBusEvent.class.isAssignableFrom(event));
        var method = type.getDeclaredMethod(name, event);
        assertTrue(Modifier.isPublic(method.getModifiers()) && Modifier.isStatic(method.getModifiers()));
        assertEquals(void.class, method.getReturnType());
        assertTrue(method.isAnnotationPresent(SubscribeEvent.class));
        assertEquals(1L, Arrays.stream(type.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(SubscribeEvent.class)).count());
    }

    @Test
    void schedulerDeclaresOneGameBusCallback() throws ReflectiveOperationException {
        subscriber(DaylightCycle.class, "tick", ServerTickEvent.Post.class, false);
    }

    @Test
    void clientLayerDeclaresOneModBusCallback() throws ReflectiveOperationException {
        subscriber(OutbreakDetails.class, "attach", EntityRenderersEvent.AddLayers.class, true);
    }

    private static void read(CommentedConfig data, ModConfigSpec.BooleanValue setting, String key, boolean expected) {
        assertEquals(List.of(key), setting.getPath());
        assertFalse(setting.getDefault());
        Object saved = data.get(key);
        assertEquals(Boolean.valueOf(expected), saved);
        assertEquals(Boolean.valueOf(expected), setting.getRaw(data, setting.getPath(), setting::getDefault));
    }

    private static void profile(Boolean outbreak, Boolean preference, boolean expectedOutbreak, boolean expectedPreference) {
        var data = CommentedConfig.inMemory();
        if (outbreak != null) data.set("alpha1Outbreak", outbreak);
        if (preference != null) data.set("preferReachableDaylight", preference);
        assertEquals(outbreak != null, data.contains("alpha1Outbreak"));
        assertEquals(preference != null, data.contains("preferReachableDaylight"));
        AfterfallConfig.SPEC.correct(data);
        assertTrue(AfterfallConfig.SPEC.isCorrect(data));
        read(data, AfterfallConfig.ALPHA1_OUTBREAK, "alpha1Outbreak", expectedOutbreak);
        read(data, AfterfallConfig.PREFER_REACHABLE_DAYLIGHT, "preferReachableDaylight", expectedPreference);
    }

    @Test void absentKeysDefaultOff() { profile(null, null, false, false); }
    @Test void olderOutbreakProfileKeepsFirstChoice() { profile(true, null, true, false); }
    @Test void preferenceCannotSetMissingOutbreak() { profile(null, true, false, true); }
    @Test void disabledOutbreakStaysDisabled() { profile(false, true, false, true); }
    @Test void explicitFalseStaysFalse() { profile(true, false, true, false); }
    @Test void explicitOptInSurvivesCorrection() { profile(true, true, true, true); }
}
