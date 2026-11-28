package com.storecore.loyalty.domain
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID
class PriceProfileCommandIdentityTest {
 @Test fun `profile identity admits only USER and canonical variant`() {
  val hash=LoyaltyFingerprint.canonical(listOf("profile"))
  assertNotNull(LoyaltyCommandBinding.create(UUID.randomUUID(),LoyaltyRealm.USER,1,LoyaltyCommandOperation.APPEND_PRICE_PROFILE,LoyaltyAggregateType.CATALOG_VARIANT,"99",hash))
  for(realm in LoyaltyRealm.entries.filter { it!=LoyaltyRealm.USER }) assertNull(LoyaltyCommandBinding.create(UUID.randomUUID(),realm,1,LoyaltyCommandOperation.APPEND_PRICE_PROFILE,LoyaltyAggregateType.CATALOG_VARIANT,"99",hash))
  for(id in listOf("0","01","-1","9223372036854775808")) assertFalse(LoyaltyAggregateType.CATALOG_VARIANT.accepts(id))
 }
}
