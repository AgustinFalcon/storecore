import { CommercialAmountPipe } from '../../shared/commercial-amount';
import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CustomerOrder } from '../../domain/order/order.entity';
import { CustomerOrderReadAuthority, CustomerOrderReadPhase } from '../../domain/order/customer-order-read-state';
import { FeatureStatusComponent } from '../../shared/feature-status.component';
import { firstOrderPage, OrderQuery } from '../../domain/order/order-projection';
import { OrderListControlsComponent } from './order-list-controls.component';
import { CustomerOrderIdentity } from './customer-order-identity';
import { CustomerOrderEmptyState } from './customer-order-empty-state';
import { OrderHistoryDatePipe } from '../../shared/order-history-date';

@Component({
  selector: 'sc-customer-orders-view',
  imports: [CommercialAmountPipe, OrderHistoryDatePipe, RouterLink, FeatureStatusComponent, OrderListControlsComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './customer-orders.view.html',
})
export class CustomerOrdersViewComponent {
  @Input() authority = CustomerOrderReadAuthority.Unknown;
  @Input() phase = CustomerOrderReadPhase.Idle;
  readonly Authority = CustomerOrderReadAuthority;
  readonly Phase = CustomerOrderReadPhase;
  readonly identity = CustomerOrderIdentity;
  get emptyState(): CustomerOrderEmptyState {
    return CustomerOrderEmptyState.fromQuery(this.query, this.total, this.loading, this.error, this.orders.length);
  }
  @Input() orders: readonly CustomerOrder[] = [];
  @Input() loading = false;
  @Input() query: OrderQuery = firstOrderPage;
  @Input() total = 0;
  @Input() truncated = false;
  @Output() readonly queryChange = new EventEmitter<OrderQuery>();
  @Input() error = '';
  @Output() readonly retry = new EventEmitter<void>();
}
