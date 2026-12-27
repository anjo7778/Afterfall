package dev.afterfall;

import dev.afterfall.SettlementRoster.Needs;

/** A personal food reserve, independent of entity inventories. One interval at most per observation. */
record Ration(int bread, long lastTick, boolean unloaded) {
    static final int LIMIT = 16;
    static final int MEAL = 20;
    static final int INTERVAL = 200;

    Ration {
        if (bread < 0 || bread > LIMIT || lastTick < 0) throw new IllegalArgumentException("Invalid ration");
    }

    Ration supply() {
        return bread == LIMIT ? this : new Ration(bread + 1, lastTick, unloaded);
    }

    Ration presence(boolean away) {
        return unloaded == away ? this : new Ration(bread, lastTick, away);
    }

    record Step(Ration stock, Needs needs) {}

    Step step(Needs before, long now, boolean canEat) {
        if (now < lastTick || now - lastTick < INTERVAL) return new Step(this, before);
        int hunger = Math.min(100, before.hunger() + 4);
        boolean meal = canEat && hunger >= MEAL && bread > 0;
        var next = new Needs(meal ? hunger - MEAL : hunger, before.thirst(), before.fatigue());
        return new Step(new Ration(meal ? bread - 1 : bread, now, unloaded), next);
    }
}
