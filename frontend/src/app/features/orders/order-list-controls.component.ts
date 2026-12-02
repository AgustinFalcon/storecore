import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { OrderStatus, PaymentStatus, ShipmentStatus } from '../../domain/order/commerce-states';
import { firstOrderPage, OrderQuery } from '../../domain/order/order-projection';
import { CustomerOrderReadPhase } from '../../domain/order/customer-order-read-state';

@Component({
  selector: 'sc-order-list-controls',
  imports: [FormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="sc-panel">
      <label>Estado de orden <select [ngModel]="query.orderStatus ?? null" (ngModelChange)="change({orderStatus: $event})">
        <option [ngValue]="null">Todos</option>
        @for (state of orderStates; track state.wire) { <option [ngValue]="state">{{ state.label }}</option> }
      </select></label>
      <label>Estado de pago <select [ngModel]="query.paymentStatus ?? null" (ngModelChange)="change({paymentStatus: $event})">
        <option [ngValue]="null">Todos</option>
        @for (state of paymentStates; track state.wire) { <option [ngValue]="state">{{ state.label }}</option> }
      </select></label>
      <label>Estado de entrega <select [ngModel]="query.shipmentStatus ?? null" (ngModelChange)="change({shipmentStatus: $event})">
        <option [ngValue]="null">Todos</option>
        @for (state of shipmentStates; track state.wire) { <option [ngValue]="state">{{ state.label }}</option> }
      </select></label>
      <nav aria-label="Páginas de órdenes">
        <button type="button" class="sc-btn" [attr.aria-disabled]="!canPrevious" (click)="navigate(query.page - 1)">Anterior</button>
        @if (countVisible) { <span>Página {{ query.page + 1 }} · {{ total }} órdenes</span> }
        @else if (!phase.hasResponse) { <span>{{ phase.label }}</span> }
        <button type="button" class="sc-btn" [attr.aria-disabled]="!canNext" (click)="navigate(query.page + 1)">Siguiente</button>
      </nav>
      @if (countVisible && truncated) { <p>Se muestran los resultados de esta página. Hay más órdenes.</p> }
    </div>
  `,
})
export class OrderListControlsComponent {
  @Input() query: OrderQuery = firstOrderPage;
  @Input() total = 0;
  @Input() truncated = false;
  @Input() loading = false;
  // Fulfillment USER shares these controls and retains its existing loaded-count contract.
  // CUSTOMER always supplies its explicit read phase.
  @Input() phase = CustomerOrderReadPhase.Loaded;
  @Input() showResultCount = true;
  @Output() readonly queryChange = new EventEmitter<OrderQuery>();
  readonly orderStates = [OrderStatus.Created, OrderStatus.PendingPayment, OrderStatus.Paid, OrderStatus.PaidStockReview, OrderStatus.Cancelled, OrderStatus.Expired, OrderStatus.Refunded];
  readonly paymentStates = [PaymentStatus.Pending, PaymentStatus.Approved, PaymentStatus.Rejected, PaymentStatus.Cancelled, PaymentStatus.Refunded, PaymentStatus.ChargedBack];
  readonly shipmentStates = [ShipmentStatus.NotCreated, ShipmentStatus.Pending, ShipmentStatus.Preparing, ShipmentStatus.Shipped, ShipmentStatus.Delivered, ShipmentStatus.ReadyForPickup, ShipmentStatus.PickedUp, ShipmentStatus.Cancelled];
  get countVisible(): boolean { return this.phase.hasResponse && this.showResultCount; }
  get canPrevious(): boolean { return !this.loading && this.countVisible && this.query.page > 0; }
  get canNext(): boolean { return !this.loading && this.countVisible && (this.query.page + 1) * this.query.size < this.total; }
  change(filter: Partial<OrderQuery>): void { this.queryChange.emit({ ...this.query, ...filter, page: 0 }); }
  navigate(page: number): void {
    if ((page === this.query.page - 1 && this.canPrevious) || (page === this.query.page + 1 && this.canNext)) {
      this.queryChange.emit({ ...this.query, page });
    }
  }
}
