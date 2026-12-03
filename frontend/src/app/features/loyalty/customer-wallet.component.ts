import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit } from '@angular/core';
import { CustomerWalletStore } from './customer-wallet.store';
import { CustomerWalletViewComponent } from './customer-wallet.view';
@Component({
  selector: 'sc-customer-wallet',
  imports: [AsyncPipe, CustomerWalletViewComponent],
  providers: [CustomerWalletStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (store.vm$ | async; as vm) {
    <sc-customer-wallet-view [authority]="vm.authority" [phase]="vm.phase" [wallet]="vm.wallet" (refresh)="store.load()" />
  }`,
})
export class CustomerWalletComponent implements OnInit {
  constructor(readonly store: CustomerWalletStore) {}
  ngOnInit(): void { this.store.load(); }
}
