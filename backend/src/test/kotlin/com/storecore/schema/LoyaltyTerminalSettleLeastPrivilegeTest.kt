package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.sql.SQLException

class LoyaltyTerminalSettleLeastPrivilegeTest {
    @Test fun `runtime and inherited roles have no execute or e30 dml`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        db.execute("CREATE ROLE settle_public_probe NOLOGIN")
        db.execute("CREATE ROLE settle_inherited_probe NOLOGIN INHERIT")
        db.execute("GRANT storecore_runtime TO settle_inherited_probe")
        try {
            for (role in listOf("storecore_runtime", "settle_public_probe", "settle_inherited_probe")) {
                assertFalse(db.queryForObject("SELECT has_function_privilege(?,'public.loyalty_terminal_settle_v1(jsonb)','EXECUTE')", Boolean::class.java, role)!!)
                assertFalse(db.queryForObject("SELECT has_function_privilege(?,'public.loyalty_terminal_settle(uuid,bigint)','EXECUTE')", Boolean::class.java, role)!!)
                assertFalse(db.queryForObject("SELECT has_table_privilege(?,'public.loyalty_terminal_settlement_receipts_e30','INSERT')", Boolean::class.java, role)!!)
            }
            db.dataSource!!.connection.use { c -> c.createStatement().use { s ->
                s.execute("SET ROLE storecore_runtime")
                assertEquals("42501", assertThrows(SQLException::class.java) { s.execute("SELECT public.loyalty_terminal_settle_v1('{}'::jsonb)") }.sqlState)
            } }
            assertEquals("{\"search_path=pg_catalog, pg_temp\"}", db.queryForObject("SELECT proconfig::text FROM pg_proc WHERE oid='public.loyalty_terminal_settle_v1(jsonb)'::regprocedure", String::class.java))
        } finally {
            db.execute("DROP ROLE settle_inherited_probe")
            db.execute("DROP ROLE settle_public_probe")
        }
    }
}
