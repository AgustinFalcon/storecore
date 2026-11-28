package com.storecore.loyalty.application

import com.storecore.loyalty.domain.LoyaltyAction
import com.storecore.loyalty.domain.LoyaltyActionActor
import com.storecore.loyalty.domain.LoyaltyAdmission

interface LoyaltyActionAdmissionPort {
    fun decide(action: LoyaltyAction, actor: LoyaltyActionActor): LoyaltyAdmission
}
