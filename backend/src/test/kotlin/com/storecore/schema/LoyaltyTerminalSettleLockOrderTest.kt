package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class LoyaltyTerminalSettleLockOrderTest {
    @Test fun `settle waits behind order lock held by concurrent session`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        val req = LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "NO_APPLICATION", null, obs)
        val ready = CountDownLatch(1)
        val done = CountDownLatch(1)
        val state = AtomicReference<String>()
        Thread {
            db.dataSource!!.connection.use { holder ->
                holder.autoCommit = false
                holder.createStatement().use { it.execute("SELECT id FROM orders WHERE id=${bound.order} FOR UPDATE") }
                ready.countDown()
                assertTrue(done.await(5, TimeUnit.SECONDS))
                holder.rollback()
            }
        }.also { it.isDaemon = true; it.start() }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        db.dataSource!!.connection.use { waiter ->
            waiter.autoCommit = false
            waiter.createStatement().use { it.execute("SET LOCAL lock_timeout='300ms'") }
            waiter.createStatement().use { it.execute("SET ROLE storecore_migrator") }
            waiter.prepareStatement("SELECT public.loyalty_terminal_settle_v1(?::jsonb)").use { ps ->
                ps.setString(1, req)
                state.set(assertThrows(java.sql.SQLException::class.java) { ps.executeQuery() }.sqlState)
            }
            waiter.rollback()
        }
        done.countDown()
        assertEquals("55P03", state.get())
    }

    @Test fun `settle waits behind wallet lock matching V45 V46 prefix`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        val req = LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "NO_APPLICATION", null, obs)
        val ready = CountDownLatch(1)
        val done = CountDownLatch(1)
        val state = AtomicReference<String>()
        Thread {
            db.dataSource!!.connection.use { holder ->
                holder.autoCommit = false
                holder.createStatement().use { it.execute("SELECT id FROM loyalty_wallets WHERE id=${bound.wallet} FOR UPDATE") }
                ready.countDown()
                assertTrue(done.await(5, TimeUnit.SECONDS))
                holder.rollback()
            }
        }.also { it.isDaemon = true; it.start() }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        db.dataSource!!.connection.use { waiter ->
            waiter.autoCommit = false
            waiter.createStatement().use { it.execute("SET LOCAL lock_timeout='300ms'") }
            waiter.createStatement().use { it.execute("SET ROLE storecore_migrator") }
            waiter.prepareStatement("SELECT public.loyalty_terminal_settle_v1(?::jsonb)").use { ps ->
                ps.setString(1, req)
                state.set(assertThrows(java.sql.SQLException::class.java) { ps.executeQuery() }.sqlState)
            }
            waiter.rollback()
        }
        done.countDown()
        assertEquals("55P03", state.get())
    }
}
