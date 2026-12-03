import { RouterLink } from '@angular/router';
import { ReturnDestination } from '../../domain/access/return-destination';
import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { LoyaltyWallet } from '../../domain/loyalty/customer-loyalty';
import { CustomerWalletAuthority, CustomerWalletPhase } from '../../domain/loyalty/customer-wallet-state';

@Component({
  selector: 'sc-customer-wallet-view',
  imports: [DatePipe, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './customer-wallet.view.html',
  styleUrl: './customer-wallet.view.css',
})
export class CustomerWalletViewComponent {
  readonly signInQuery = { returnTo: ReturnDestination.CustomerLoyalty.wire };
  @Input() authority = CustomerWalletAuthority.Unknown;
  @Input() phase = CustomerWalletPhase.Unknown;
  @Input() wallet: LoyaltyWallet | null = null;
  @Output() readonly refresh = new EventEmitter<void>();
  requestRefresh(): void { if (this.authority.canRead && !this.phase.loading) this.refresh.emit(); }
}
