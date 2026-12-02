import '@angular/compiler';
import { ShipmentStatus } from '../../domain/order/commerce-states';
import { AdminOrder } from '../../domain/order/order.entity';
import { FulfillmentOperation } from './fulfillment-operation';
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
