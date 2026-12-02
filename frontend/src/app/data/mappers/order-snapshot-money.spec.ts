import { mapCustomerOrder } from './http-mappers';

describe('order snapshot amounts', () => {
  it('preserves zero and rejects missing, malformed or unrepresentable totals', () => {
    expect(mapCustomerOrder({ currency: 'ARS', total: 0 }).total).toBe(0);
    for (const total of [undefined, null, '', '0', -1, 1.001, Number.MAX_SAFE_INTEGER]) {
      expect(mapCustomerOrder({ currency: 'ARS', total }).total).toBeNull();
    }
  });
});
