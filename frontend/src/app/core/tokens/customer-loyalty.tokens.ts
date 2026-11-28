import { InjectionToken } from '@angular/core';
import { CustomerLoyaltyRepository } from '../../domain/loyalty/customer-loyalty.repository';
export const CUSTOMER_LOYALTY_REPOSITORY = new InjectionToken<CustomerLoyaltyRepository>('CUSTOMER_LOYALTY_REPOSITORY');
