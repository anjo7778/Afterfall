package dev.afterfall;

import com.alrex.parcool.common.Parkourability;
import com.alrex.parcool.common.action.ParCoolActions;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentSkipListSet;
import net.minecraft.world.entity.player.Player;

/** What ParCool is doing with this player right now. Only reads, and starts or stops nothing. */
final class ProneRival {
    static final boolean PRESENT = true;
    private static final Set<String> UNREADABLE = new ConcurrentSkipListSet<>();

    private ProneRival() {}

    /** Constants that answered nothing. Not every one has to be an action, so this is for the log. */
    static Set<String> unreadable() {
        return UNREADABLE;
    }

    static Set<String> doing(Player player) {
        var ability = Parkourability.get(player);
        if (ability == null) return Set.of();
        var active = new TreeSet<String>();
        // The crawl directly. The others are looked up by their constants, because their exact types are not known here.
        if (ability.get(ParCoolActions.CRAWL).isDoing()) active.add("CRAWL");
        for (var field : ParCoolActions.class.getFields())
            if (Modifier.isStatic(field.getModifiers()) && !field.getName().equals("CRAWL") && doing(ability, field)) active.add(field.getName());
        return active;
    }

    private static boolean doing(Object ability, Field field) {
        try {
            var constant = field.get(null);
            for (var get : ability.getClass().getMethods()) {
                if (!get.getName().equals("get") || Modifier.isStatic(get.getModifiers()) || get.getParameterCount() != 1
                        || !get.getParameterTypes()[0].isInstance(constant)) continue;
                var action = get.invoke(ability, constant);
                if (action != null) return Boolean.TRUE.equals(action.getClass().getMethod("isDoing").invoke(action));
            }
        } catch (ReflectiveOperationException e) {
            // Noted below.
        }
        UNREADABLE.add(field.getName());
        return false;
    }
}
