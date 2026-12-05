import '@angular/compiler';
import { ShipmentStatus } from '../../domain/order/commerce-states';
import { AdminOrder } from '../../domain/order/order.entity';
import { FulfillmentOperation } from './fulfillment-operation';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { mapAdminOrder } from '../../data/mappers/http-mappers';
import { CartCurrency } from '../../domain/cart/cart-currency';
import { FulfillmentViewComponent } from './fulfillment.view';

describe('FulfillmentViewComponent operation copy', () => {
  it('uses a neutral closed state for an order with no next action', () => {
    const view = new FulfillmentViewComponent();
    const inactive = { id: 'A', shipmentStatus: ShipmentStatus.Delivered, shipmentAction: null, rmaAction: null } as AdminOrder;
    expect(view.operationFor(inactive)).toBe(FulfillmentOperation.NoAction);
    view.operations = { A: FulfillmentOperation.Sending };
    expect(view.operationFor(inactive)).toBe(FulfillmentOperation.Sending);
  });
});

describe('Fulfillment order totals', () => {
  it('shows the available historical amount or the corresponding unavailable label', () => {
    TestBed.configureTestingModule({imports:[FulfillmentViewComponent], providers:[provideRouter([])]});
    const fixture = TestBed.createComponent(FulfillmentViewComponent);
    fixture.componentRef.setInput('orders', [
      mapAdminOrder({id:'1', currency:'future', total:150}),
      mapAdminOrder({id:'2', currency:CartCurrency.Ars.wire, total:150}),
      mapAdminOrder({id:'3', currency:CartCurrency.Ars.wire}),
      mapAdminOrder({id:'4', currency:CartCurrency.Ars.wire, total:0}),
    ]);
    fixture.detectChanges();
    const totals = fixture.nativeElement.querySelectorAll('tbody tr td:nth-child(3)') as NodeListOf<HTMLTableCellElement>;
    expect(Array.from(totals, cell => cell.textContent.trim())).toEqual([
      CartCurrency.Unknown.label, 'ARS 150,00', 'Importe no disponible', 'ARS 0,00',
    ]);
  });
});
