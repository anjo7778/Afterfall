package dev.afterfall;

import net.minecraft.gametest.framework.GameTestHelper;

/** Audit each bank debit independently of the two connectors' shared display. */
final class DisconnectedRoute {
    static final boolean ENABLED = "true".equals(System.getenv("AF_GRID_DISCONNECTED"));

    static void ledger(GameTestHelper h, AuditAccumulatorStorage audit, int pass) {
        h.assertTrue(audit.creditedFe == (pass == 1 ? 300 : 0)
                && audit.notifiedFe == (pass == 1 ? 140 : 160),
                "Unexpected bank credit/debit " + audit.creditedFe + "/" + audit.notifiedFe);
    }
}