import { Injectable } from '@angular/core';
import { ComponentStore } from '@ngrx/component-store';
import { merge, Subject, takeUntil } from 'rxjs';
import { AccessCoordinator } from '../../core/auth/access-coordinator';
import { CustomerSession } from '../../core/auth/customer-session';
import { CustomerCartAccess } from '../../domain/cart/customer-cart-access';
import { decimal } from '../../domain/loyalty/customer-loyalty';
import { ManageCustomerLoyaltyUseCase } from '../../domain/loyalty/customer-loyalty.repository';
import { emptyWalletSnapshot, WalletReadSnapshot, WalletReadState } from '../../domain/loyalty/wallet-read-state';

/** Informational read only; reservation/payment authority remains in CartStore. */
@Injectable()
export class CheckoutWalletStore extends ComponentStore<WalletReadSnapshot> {
  private identity: string | null = null;
  private generation = 0;
  private readonly cancelRead = new Subject<void>();
  constructor(private readonly loyalty: ManageCustomerLoyaltyUseCase, private readonly customer: CustomerSession,
    private readonly access: AccessCoordinator) {
    super(emptyWalletSnapshot());
    merge(customer.actorChanges$, customer.authenticationChanges$, access.stateChanges$).pipe(takeUntil(this.destroy$)).subscribe(() => {
      const actor = customer.actorIdentity();
      const identity = actor && decimal(actor, true) && CustomerCartAccess.resolve(access.state(), actor).canMutate
        ? `${actor}:${customer.authenticationEpoch()}` : null;
      if (identity === this.identity) return;
      this.identity = identity;
      this.generation++;
      this.cancelRead.next();
      this.setState(emptyWalletSnapshot());
      if (identity) this.refresh();
    });
  }
  get snapshot(): WalletReadSnapshot { return this.get(); }
  refresh(): void {
    if (!this.identity || this.snapshot.state === WalletReadState.Loading) return;
    const generation = ++this.generation;
    this.setState({state:WalletReadState.Loading,wallet:null});
    this.loyalty.wallet().pipe(takeUntil(this.cancelRead), takeUntil(this.destroy$)).subscribe({
      next: wallet => { if (generation === this.generation) this.setState({state:WalletReadState.Ready,wallet}); },
      error: () => { if (generation === this.generation) this.setState({state:WalletReadState.Unavailable,wallet:null}); },
    });
  }
}
