import { CartCurrency } from '../domain/cart/cart-currency';
import { productsTotal } from '../domain/cart/delivery';
import { formatCommercialAmount } from './commercial-amount';

describe('commercial amounts', () => {
  const format = (value: unknown) => formatCommercialAmount(value, CartCurrency.Ars).replace(/\s/g, ' ');
  it('prints the currency and two Argentine decimal places at the supported limits', () => {
    expect(format(0)).toBe('ARS 0,00');
    expect(format(12345.60)).toBe('ARS 12.345,60');
    expect(format(999999999999.99)).toBe('ARS 999.999.999.999,99');
    expect(formatCommercialAmount(0, CartCurrency.Unknown)).toBe(CartCurrency.Unknown.label);
    for (const invalid of [undefined, null, '0', -1, 1.001, Infinity, 9223372036854775807n]) {
      expect(format(invalid)).toBe('Importe no disponible');
    }
  });
  it('extends and adds safe minor units without rounding a malformed quote', () => {
    const line = (effectiveUnitPrice: number, quantity: number) => ({ effectiveUnitPrice, quantity });
    expect(productsTotal([line(.1, 3), line(.2, 1)])).toBe(.5);
    expect(productsTotal([line(999999999999.99, 1), line(.01, 1)])).toBeNull();
    for (const invalid of [line(1, 1.1), line(.001, 1), line(999999999999.99, 2)]) {
      expect(productsTotal([invalid])).toBeNull();
    }
  });
});
