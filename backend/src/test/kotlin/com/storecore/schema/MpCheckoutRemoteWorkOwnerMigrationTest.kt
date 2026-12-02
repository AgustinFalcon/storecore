package com.storecore.schema

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class MpCheckoutRemoteWorkOwnerMigrationTest {
    @Test
    fun `V57 adds exclusive remote work owner columns without loyalty grants`() =
        LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
            LoyaltyTerminalSettleSupport.migration(pg, "56").migrate()
            assertFalse(columnExists(db, "remote_work_kind"))
            assertEquals("57", LoyaltyTerminalSettleSupport.migration(pg).migrate().targetSchemaVersion.toString())
            assertTrue(columnExists(db, "remote_work_kind"))
            assertTrue(columnExists(db, "remote_work_id"))
            assertEquals(
                0,
                db.queryForObject(
                    """SELECT count(*) FROM information_schema.role_table_grants
                       WHERE table_name='mp_checkout_attempts' AND grantee='storecore_runtime'
                         AND privilege_type IN ('INSERT','UPDATE','DELETE')""",
                    Int::class.java,
                ),
            )
            assertFalse(
                db.queryForObject(
                    "SELECT has_function_privilege('storecore_runtime','public.loyalty_terminal_settle_v1(jsonb)','EXECUTE')",
                    Boolean::class.java,
                )!!,
            )
        }

    private fun columnExists(db: JdbcTemplate, column: String): Boolean =
        db.queryForObject(
            """SELECT EXISTS (
                 SELECT 1 FROM information_schema.columns
                 WHERE table_schema='public' AND table_name='mp_checkout_attempts' AND column_name=?
               )""",
            Boolean::class.java,
            column,
        ) == true
}
