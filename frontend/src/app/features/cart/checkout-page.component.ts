import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit } from '@angular/core';
import { CheckoutPageViewComponent } from './checkout-page.view';
import { CartStore } from './cart.store';

@Component({
  selector: 'sc-checkout-page',
  imports: [AsyncPipe, CheckoutPageViewComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (store.state$ | async; as state) {
      <sc-checkout-page-view
        [state]="state"
        [access]="store.authority()"
        (quoteLoyalty)="store.quoteLoyalty($event)"
        (selectLoyalty)="store.selectLoyalty()"
        (cancelLoyalty)="store.cancelLoyalty()"
        (recoverLoyalty)="store.recoverLoyalty()"
        (replayLoyalty)="store.replayLoyalty()"
        (selectCustomer)="store.selectCustomer()"
        (addressChange)="store.setAddressId($event)"
        (deliveryChange)="store.setDeliveryMode($event)"
        (pay)="store.submitCheckout()"
        (readRetry)="reload()"
        (paymentRetry)="store.submitCheckout()"
      />
    }
  `,
})
export class CheckoutPageComponent implements OnInit {
  constructor(readonly store: CartStore) {}

  ngOnInit(): void {
    this.store.ensureLoaded();
    this.store.loadAddresses();
  }

  reload(): void {
    this.store.load();
    this.store.loadAddresses();
  }

}
