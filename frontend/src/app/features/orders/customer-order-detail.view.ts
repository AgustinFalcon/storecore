import { CommercialAmountPipe } from '../../shared/commercial-amount';
import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CustomerOrder } from '../../domain/order/order.entity';
import { CustomerOrderReadAuthority, CustomerOrderReadPhase } from '../../domain/order/customer-order-read-state';
import { FeatureStatusComponent } from '../../shared/feature-status.component';
import { OrderFactsComponent } from './order-facts.component';
import { CustomerOrderIdentity } from './customer-order-identity';

@Component({
  selector: 'sc-customer-order-detail-view',
  imports: [CommercialAmountPipe, RouterLink, FeatureStatusComponent, OrderFactsComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './customer-order-detail.view.html',
  styles: ['.sc-pdp__crumb a { color: var(--sc-color-muted-ink); }'],
})
export class CustomerOrderDetailViewComponent {
  @Input() authority = CustomerOrderReadAuthority.Unknown;
  @Input() phase = CustomerOrderReadPhase.Idle;
  readonly Authority = CustomerOrderReadAuthority;
  readonly Phase = CustomerOrderReadPhase;
  readonly identity = CustomerOrderIdentity;
  @Input() order: CustomerOrder | null = null;
  @Input() loading = false;
  @Input() error = '';
  @Output() readonly retry = new EventEmitter<void>();
}
