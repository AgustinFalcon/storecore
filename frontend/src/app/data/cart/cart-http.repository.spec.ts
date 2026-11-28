import { CheckoutLoyaltySelection } from '../../domain/cart/checkout-loyalty-selection';
import { DeliveryMode } from '../../domain/cart/delivery';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { CartCurrency } from '../../domain/cart/cart-currency';
import { CartHttpRepository } from './cart-http.repository';

describe('CartHttpRepository', () => {
  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), CartHttpRepository],
    });
  });
  it('sends required explicit null address fields for pickup and excludes a residual address', async () => {
    const repo=TestBed.inject(CartHttpRepository), http=TestBed.inject(HttpTestingController);
    const pending=firstValueFrom(repo.checkout({loyaltyReservation: CheckoutLoyaltySelection.None, cartRevision: 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', addressRevision: '2026-11-14T00:00:00Z', idempotencyKey:'pickup-key',deliveryMode:DeliveryMode.Pickup,deliveryConfigurationVersion:9,addressId:'residual-address',currency:CartCurrency.Ars}));
    const request=http.expectOne('/api/v1/customer/checkout');
    expect(request.request.body).toEqual({loyaltyReservation: null, addressId: null, addressRevision: null, cartRevision: 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', idempotencyKey:'pickup-key',deliveryMode:DeliveryMode.Pickup.wire,deliveryConfigurationVersion:9,currency:CartCurrency.Ars.wire});
    request.flush({orderId:'pickup-order',paymentStatus:'PENDING',orderStatus:'PENDING_PAYMENT'});await pending;
  });

  it('serializes the closed currency at the HTTP boundary without leaking the domain object', async () => {
    const repo = TestBed.inject(CartHttpRepository);
    const http = TestBed.inject(HttpTestingController);
    const pending = firstValueFrom(repo.checkout({loyaltyReservation: CheckoutLoyaltySelection.None,
      cartRevision: 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', addressRevision: '2026-11-14T00:00:00Z', deliveryMode: DeliveryMode.LocalDelivery, deliveryConfigurationVersion: 2, idempotencyKey: 'attempt-1',
      addressId: 'address-1',
      currency: CartCurrency.Ars,
    }));

    const request = http.expectOne('/api/v1/customer/checkout');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({loyaltyReservation: null,
      cartRevision: 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', addressRevision: '2026-11-14T00:00:00Z', deliveryMode: DeliveryMode.LocalDelivery.wire, deliveryConfigurationVersion: 2, idempotencyKey: 'attempt-1',
      addressId: 'address-1',
      currency: 'ARS',
    });
    request.flush({ orderId: 'order-1', paymentStatus: 'PENDING', orderStatus: 'PENDING_PAYMENT' });
    await pending;
  });
  it('sends an exact reservation selection without numeric conversion', async () => {
    const repo = TestBed.inject(CartHttpRepository), http = TestBed.inject(HttpTestingController);
    const wire = {reservationId: '11111111-1111-4111-8111-111111111111', expectedReservationRevision: '9223372036854775807'};
    const pending = firstValueFrom(repo.checkout({loyaltyReservation: CheckoutLoyaltySelection.fromWire(wire), cartRevision: 'a'.repeat(64), addressRevision:null, idempotencyKey:'k', deliveryMode:DeliveryMode.Pickup, deliveryConfigurationVersion:1, addressId:null, currency:CartCurrency.Ars}));
    const request = http.expectOne('/api/v1/customer/checkout');
    expect(request.request.body.loyaltyReservation).toEqual(wire);
    request.flush({orderId:'1', paymentStatus:'PENDING', orderStatus:'PENDING_PAYMENT'});
    await pending;
  });
  it('does not send an unknown selection', () => {
    const repo = TestBed.inject(CartHttpRepository), http = TestBed.inject(HttpTestingController);
    expect(() => repo.checkout({loyaltyReservation: CheckoutLoyaltySelection.Unknown, cartRevision:'a'.repeat(64), addressRevision:null, idempotencyKey:'k', deliveryMode:DeliveryMode.Pickup, deliveryConfigurationVersion:1, addressId:null, currency:CartCurrency.Ars})).toThrow();
    http.expectNone('/api/v1/customer/checkout');
  });
});
