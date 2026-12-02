import { AsyncPipe } from '@angular/common';
import { Component, DestroyRef, OnInit, inject } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ReturnDestination } from '../../domain/access/return-destination';
import { RecoveryRealm } from '../../domain/access/recovery';
import { ReturnFromRecoveryStep } from '../../domain/access/recovery-return';
import { ContinueCustomerPurchaseIntentPolicy } from '../../core/auth/continue-customer-purchase-intent.policy';
import { RecoveryStore } from './recovery.store';
import { RecoveryViewComponent } from './recovery.view';

@Component({ selector: 'sc-recovery', imports: [AsyncPipe, RecoveryViewComponent], providers: [RecoveryStore], template: `@if (store.state$ | async; as state) { <sc-recovery-view [state]="state" [destination]="destination" (realmChange)="store.setRealm($event)" (emailChange)="store.setEmail($event)" (submitForm)="store.submit()" (retryRequest)="store.retry()" (returnToLogin)="returnToLogin()" /> }` })
export class RecoveryComponent implements OnInit {
  readonly store = inject(RecoveryStore);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly continuation = inject(ContinueCustomerPurchaseIntentPolicy);
  private readonly returnStep = new ReturnFromRecoveryStep();
  private readonly destroy = inject(DestroyRef);
  destination = ReturnDestination.Home;
  private resume: string | null = null;
  ngOnInit(): void { this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroy)).subscribe(params => {
    const destination = ReturnDestination.fromWire(params.get('returnTo'));
    this.destination = destination === ReturnDestination.Unknown ? ReturnDestination.Home : destination;
    this.resume = this.continuation.reference(params.get('resume'));
    this.store.initializeRequest();
    if (this.resume && (this.destination === ReturnDestination.Home || this.destination === ReturnDestination.Catalog)) this.store.setRealm(RecoveryRealm.Customer.wire);
  }); }
  returnToLogin(): void {
    const reference = this.continuation.reference(this.resume);
    const queryParams = this.returnStep.execute(this.destination, this.store.snapshot.realm, reference);
    void this.router.navigate(['/login'], { queryParams });
  }
}
