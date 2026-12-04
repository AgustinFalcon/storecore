import { TestBed } from '@angular/core/testing';
import { mapAdminOrder, mapCustomerOrder } from '../../data/mappers/http-mappers';
import { DeliverySnapshotState } from '../../domain/cart/delivery';
import { OrderFactState, OrderTimelineKind } from '../../domain/order/order-projection';
import { OrderFactsComponent } from './order-facts.component';

describe('OrderFactsComponent delivery decision', () => {
  it('renders the invalid decision instead of advertising an available legacy postal snapshot', () => {
    TestBed.configureTestingModule({ imports: [OrderFactsComponent] });
    const fixture = TestBed.createComponent(OrderFactsComponent);
    const order = mapCustomerOrder({
      deliveryDecision: { state: DeliverySnapshotState.Invalid.wire, value: null },
      delivery: { state: OrderFactState.Known.wire, value: {
        recipient: 'Comprador', street: 'Dirección histórica', city: 'Ciudad',
        province: 'Provincia', postalCode: '1000', country: 'AR',
      } },
    });
    expect(order.delivery.state).toBe(OrderFactState.Known);
    expect(order.deliveryDecision?.state).toBe(DeliverySnapshotState.Invalid);
    fixture.componentRef.setInput('order', order); fixture.detectChanges();
    const deliveryText = fixture.nativeElement.querySelector('h3').nextElementSibling.textContent.trim();
    expect(deliveryText).toBe(DeliverySnapshotState.Invalid.label);
    expect(deliveryText).not.toContain(OrderFactState.Known.label);
    expect(fixture.nativeElement.textContent).not.toContain('Dirección histórica');
  });
});

describe('OrderFactsComponent historical dates shared by CUSTOMER and USER', () => {
  it('renders creation, update and timeline with the Argentina zone explanation', () => {
    TestBed.configureTestingModule({ imports: [OrderFactsComponent] });
    for (const map of [mapCustomerOrder, mapAdminOrder]) {
      const fixture = TestBed.createComponent(OrderFactsComponent);
      fixture.componentRef.setInput('order', map({
        createdAt: '2026-11-08T02:30:00Z', updatedAt: '2026-11-08T04:30:00+02:00',
        timeline: { state: OrderFactState.Known.wire, value: [{ id: 'recorded-event', kind: OrderTimelineKind.Unknown.wire, occurredAt: '2026-11-08T02:30:00Z' }] },
      }));
      fixture.detectChanges();
      const text = fixture.nativeElement.textContent.replace(/\s/g, ' ');
      expect(text).toContain('Hora de Argentina');
      expect(text.match(/7 (?:de )?nov (?:de )?2026, 23:30/g)?.length).toBe(3);
      expect(text).not.toContain('2026-11-08T');
      fixture.destroy();
    }
  });

  it('shows fixed unavailable dates and never invents invalid timeline events', () => {
    TestBed.configureTestingModule({ imports: [OrderFactsComponent] });
    const fixture = TestBed.createComponent(OrderFactsComponent);
    fixture.componentRef.setInput('order', mapCustomerOrder({ createdAt: '2026-11-08', updatedAt: null,
      timeline: { state: OrderFactState.Known.wire, value: [{ id: 'invalid', kind: OrderTimelineKind.Unknown.wire, occurredAt: '2026-11-08T02:30:00' }] },
    }));
    fixture.detectChanges();
    const text = fixture.nativeElement.textContent;
    expect(text.match(/Fecha no disponible/g)?.length).toBe(2);
    expect(fixture.nativeElement.querySelector('ol')).toBeNull();
    expect(text).toContain(OrderFactState.Unavailable.label);
  });
});

