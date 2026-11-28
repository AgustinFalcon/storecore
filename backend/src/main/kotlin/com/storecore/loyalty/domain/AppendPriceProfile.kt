package com.storecore.loyalty.domain

/** Validated merchant evidence. Transport enters once; every field is canonical. */
class AppendPriceProfile private constructor(
 val expectedRevision: LoyaltyEvidenceRevision, val currency: LoyaltyEvidenceCurrency,
 val gross: LoyaltyMinorUnits, val merchandise: LoyaltyMinorUnits, val excludedTax: LoyaltyMinorUnits,
 val classification: LoyaltyItemClassification, val evidenceKind: LoyaltyEvidenceKind, val sourceReference: String,
) {
 fun hash(variantId: Long): LoyaltyFingerprint {
  require(variantId > 0)
  return LoyaltyFingerprint.canonical(listOf("storecore-loyalty-command-append-price-profile-v1",LoyaltyRealm.USER.wire,
   LoyaltyCommandOperation.APPEND_PRICE_PROFILE.wire,LoyaltyAggregateType.CATALOG_VARIANT.wire,variantId.toString(),expectedRevision.value.toString(),currency.wire,
   gross.value.toString(),merchandise.value.toString(),excludedTax.value.toString(),classification.wire,evidenceKind.wire,sourceReference))
 }
 companion object {
  fun fromWire(revision:String?,currency:String?,gross:String?,merchandise:String?,tax:String?,classification:String?,kind:String?,source:String?): AppendPriceProfile? {
   val r=LoyaltyEvidenceRevision.fromWire(revision) ?: return null
   val c=LoyaltyEvidenceCurrency.fromWire(currency);if(c != LoyaltyEvidenceCurrency.ARS) return null
   val g=LoyaltyMinorUnits.fromWire(gross) ?: return null
   val m=LoyaltyMinorUnits.fromWire(merchandise) ?: return null
   val t=LoyaltyMinorUnits.fromWire(tax) ?: return null
   if(runCatching { Math.addExact(m.value,t.value) }.getOrNull() != g.value) return null
   val cl=LoyaltyItemClassification.fromWire(classification);if(cl == LoyaltyItemClassification.UNKNOWN) return null
   val k=LoyaltyEvidenceKind.fromWire(kind);if(k != LoyaltyEvidenceKind.MERCHANT_ACCOUNTANT_PROFILE) return null
   val s=source ?: return null
   if(s.startsWith(' ') || s.endsWith(' ')) return null
   if(s.isBlank() || s.any { it.isISOControl() } || runCatching { s.loyaltyCanonicalUtf8().size }.getOrNull() !in 1..128) return null
   return AppendPriceProfile(r,c,g,m,t,cl,k,s)
  }
 }
}
