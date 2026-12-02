import { HttpErrorResponse } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { ComponentStore } from '@ngrx/component-store';
import { takeUntil } from 'rxjs';
import { AccessCoordinator } from '../../core/auth/access-coordinator';
import { AccessMutationFence } from '../../core/auth/access-mutation-fence';
import { CustomerSession } from '../../core/auth/customer-session';
import { LoyaltyWallet } from '../../domain/loyalty/customer-loyalty';
import { ManageCustomerLoyaltyUseCase } from '../../domain/loyalty/customer-loyalty.repository';
import { CustomerWalletAuthority, CustomerWalletPhase, InvalidLoyaltyWalletError } from '../../domain/loyalty/customer-wallet-state';
import { CustomerWalletSessionFence } from './customer-wallet-session-fence';

export interface CustomerWalletState {
  readonly authority: CustomerWalletAuthority;
  readonly phase: CustomerWalletPhase;
  readonly wallet: LoyaltyWallet | null;
}
@Injectable()
export class CustomerWalletStore extends ComponentStore<CustomerWalletState> {
  private readonly fence: CustomerWalletSessionFence;
  constructor(private readonly loyalty: ManageCustomerLoyaltyUseCase, customer: CustomerSession,
    access: AccessCoordinator, mutation: AccessMutationFence) {
    super(CustomerWalletStore.empty(CustomerWalletAuthority.Unknown));
    this.fence = new CustomerWalletSessionFence(customer, access, mutation, this.destroy$,
      () => this.setState(CustomerWalletStore.empty(this.fence?.authority ?? CustomerWalletAuthority.Unknown)));
    this.setState(CustomerWalletStore.empty(this.fence.authority));
  }
  private static empty(authority: CustomerWalletAuthority): CustomerWalletState {
    return { authority, phase: authority.offersSignIn ? CustomerWalletPhase.Denied : CustomerWalletPhase.Idle, wallet: null };
  }
  readonly vm$ = this.select(state => state);
  load(): void {
    const revision = this.fence.admit();
    if (revision === null) return;
    this.patchState({ wallet: null, phase: CustomerWalletPhase.Loading });
    if (!this.fence.accepts(revision)) return;
    this.loyalty.wallet().pipe(takeUntil(this.fence.cancellation$), takeUntil(this.destroy$)).subscribe({
      next: wallet => {
        if (this.fence.accepts(revision)) this.patchState({ wallet, phase: CustomerWalletPhase.forBalance(wallet) });
      },
      error: (error: unknown) => {
        if (!this.fence.accepts(revision)) return;
        const phase = error instanceof InvalidLoyaltyWalletError ? CustomerWalletPhase.Unknown
          : error instanceof HttpErrorResponse && (error.status === 401 || error.status === 403)
            ? CustomerWalletPhase.Denied : CustomerWalletPhase.Unavailable;
        this.patchState({ wallet: null, phase });
      },
    });
  }
}
