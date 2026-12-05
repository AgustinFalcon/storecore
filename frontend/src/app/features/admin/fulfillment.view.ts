import { CommercialAmountPipe } from '../../shared/commercial-amount';
import { ChangeDetectionStrategy, Component, EventEmitter, Input, OnChanges, Output, SimpleChanges } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { allowedRma, allowedShipment, rmaLabel, shipmentLabel } from '../../domain/order/fulfillment-transition';
import { AdminOrder, RmaTransition, ShipmentTransition } from '../../domain/order/order.entity';
import { FeatureStatusComponent } from '../../shared/feature-status.component';
import { firstOrderPage, OrderQuery } from '../../domain/order/order-projection';
import { OrderListControlsComponent } from '../orders/order-list-controls.component';
import { FulfillmentOperation, FulfillmentTransportState } from './fulfillment-operation';

@Component({
  selector: 'sc-fulfillment-view',
  imports: [CommercialAmountPipe, FormsModule, RouterLink, FeatureStatusComponent, OrderListControlsComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './fulfillment.view.html',
})
export class FulfillmentViewComponent implements OnChanges {
  @Input() orders: readonly AdminOrder[] = [];
  @Input() loading = false;
  @Input() query: OrderQuery = firstOrderPage;
  @Input() total = 0;
  @Input() truncated = false;
  @Output() readonly queryChange = new EventEmitter<OrderQuery>();
  @Input() error = '';
  @Input() transportState = FulfillmentTransportState.Ready;
  @Input() operations: Readonly<Record<string, FulfillmentOperation>> = {};
  @Input() operationErrors: Readonly<Record<string, string>> = {};
  @Input() drafts: Readonly<Record<string, string>> = {};

  @Output() readonly ship = new EventEmitter<{ orderId: string; status: ShipmentTransition; tracking: string | null }>();
  @Output() readonly rma = new EventEmitter<{ orderId: string; status: RmaTransition }>();
  @Output() readonly retry = new EventEmitter<void>();
  @Output() readonly retryRead = new EventEmitter<string>();
  @Output() readonly resumeTransport = new EventEmitter<void>();
  @Output() readonly trackingChange = new EventEmitter<{ orderId: string; value: string }>();

  ngOnChanges(changes: SimpleChanges): void {
    if (!changes['orders'] || typeof document === 'undefined') return;
    const row = document.activeElement?.closest('tr[data-order-id]');
    const id = row?.getAttribute('data-order-id');
    if (id && !this.orders.some((order) => order.id === id)) document.getElementById('fulfillment-results-title')?.focus();
  }

  trackingOf(orderId: string): string {
    return this.drafts[orderId] || '';
  }

  nextShip(order: AdminOrder) {
    return allowedShipment(order);
  }

  nextReturn(order: AdminOrder) {
    return allowedRma(order);
  }

  operation(orderId: string): FulfillmentOperation {
    return this.operations[orderId] ?? FulfillmentOperation.Available;
  }

  operationFor(order: AdminOrder): FulfillmentOperation {
    const state = this.operation(order.id);
    return state === FulfillmentOperation.Available && !this.nextShip(order) && !this.nextReturn(order)
      ? FulfillmentOperation.NoAction : state;
  }

  emitResume(): void {
    document.getElementById('fulfillment-transport-status')?.focus();
    this.resumeTransport.emit();
  }

  trackingId(orderId: string): string { return 'fulfillment-tracking-' + orderId; }
  statusId(orderId: string): string { return 'fulfillment-status-' + orderId; }
  errorId(orderId: string): string { return 'fulfillment-error-' + orderId; }

  emitShip(event: Event, orderId: string, status: ShipmentTransition): void {
    this.focusStatusIfActive(event, orderId);
    this.ship.emit({ orderId, status, tracking: status.requiresTracking ? this.drafts[orderId] || null : null });
  }

  emitRma(event: Event, orderId: string, status: RmaTransition): void {
    this.focusStatusIfActive(event, orderId);
    this.rma.emit({ orderId, status });
  }

  emitRetry(event: Event, orderId: string): void {
    this.focusStatusIfActive(event, orderId);
    this.retryRead.emit(orderId);
  }

  private focusStatusIfActive(event: Event, orderId: string): void {
    if (event.currentTarget === document.activeElement) document.getElementById(this.statusId(orderId))?.focus();
  }

  shipLabel(status: ShipmentTransition) {
    return shipmentLabel(status);
  }

  returnLabel(status: RmaTransition) {
    return rmaLabel(status);
  }
}
