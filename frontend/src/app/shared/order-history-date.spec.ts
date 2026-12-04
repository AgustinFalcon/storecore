import { formatOrderHistoryDate, OrderHistoryDatePipe } from './order-history-date';

describe('historical order date presenter', () => {
  it('formats equivalent Z and explicit-offset instants on the previous Argentina day', () => {
    const pipe = new OrderHistoryDatePipe();
    for (const instant of ['2026-11-08T02:30:00Z', '2026-11-08T04:30:00+02:00', '2026-11-07T23:30:00-03:00']) {
      expect(formatOrderHistoryDate(instant).replace(/\s/g, ' ')).toMatch(/^7 (?:de )?nov (?:de )?2026, 23:30$/);
      expect(pipe.transform(instant)).toBe(formatOrderHistoryDate(instant));
    }
  });

  it('uses a fixed unavailable label for absent or invalid mapped values', () => {
    for (const value of [null, '', 'invalid']) {
      expect(formatOrderHistoryDate(value)).toBe('Fecha no disponible');
    }
  });
});
