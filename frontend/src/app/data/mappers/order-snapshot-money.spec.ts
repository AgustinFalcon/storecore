import { CartCurrency } from '../../domain/cart/cart-currency';
import { mapCustomerOrder } from './http-mappers';

describe('order snapshot amounts', () => {
  it('translates the historical currency without a default', () => {
    expect(mapCustomerOrder({currency:CartCurrency.Ars.wire}).currency).toBe(CartCurrency.Ars);
    for (const currency of [undefined,null,'future']) expect(mapCustomerOrder({currency}).currency).toBe(CartCurrency.Unknown);
  });
  it('preserves zero and rejects missing, malformed or unrepresentable totals', () => {
    expect(mapCustomerOrder({ currency: CartCurrency.Ars.wire, total: 0 }).total).toBe(0);
    for (const total of [undefined, null, '', '0', -1, 1.001, Number.MAX_SAFE_INTEGER]) {
      expect(mapCustomerOrder({ currency: CartCurrency.Ars.wire, total }).total).toBeNull();
    }
  });
});
