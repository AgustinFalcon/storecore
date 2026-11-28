import { CheckoutAttemptJournal } from './checkout-attempt.journal';
import { CheckoutAttemptState } from '../../domain/cart/checkout-attempt-state';
import { CheckoutCommand } from '../../domain/cart/cart.entity';
import { CartCurrency } from '../../domain/cart/cart-currency';
import { DeliveryMode } from '../../domain/cart/delivery';
import { CheckoutLoyaltySelection } from '../../domain/cart/checkout-loyalty-selection';

const actor = '9', epoch = '11111111-1111-4111-8111-111111111111';
const command = (selection = CheckoutLoyaltySelection.None): CheckoutCommand => ({
  idempotencyKey: '22222222-2222-4222-8222-222222222222', cartRevision: 'a'.repeat(64), currency: CartCurrency.Ars,
  deliveryMode: DeliveryMode.LocalDelivery, deliveryConfigurationVersion: 7, addressId: '42', addressRevision: '2026-11-14T00:00:00Z', loyaltyReservation: selection,
});
describe('CheckoutAttemptJournal durable exact intent', () => {
  beforeEach(() => sessionStorage.clear());
  it.each([CheckoutLoyaltySelection.None, CheckoutLoyaltySelection.fromWire({reservationId: epoch, expectedReservationRevision: '9223372036854775807'})])('round trips explicit selection without tokens or provider state', selection => {
    const original = command(selection), journal = new CheckoutAttemptJournal();
    expect(journal.begin(actor, epoch, original)).toBe(true);
    const restored = new CheckoutAttemptJournal().read(actor, epoch);
    expect(restored.state).toBe(CheckoutAttemptState.Retryable);
    expect(restored.command).toEqual(original);
    expect(restored.command?.loyaltyReservation.toWire()).toEqual(selection.toWire());
    const raw = sessionStorage.getItem('sc:customer-checkout-attempt:v1')!;
    expect(Object.keys(JSON.parse(raw))).toEqual(['version','realm','actor','epoch','command']);
    expect(raw).not.toMatch(/csrf|cookie|checkoutUrl|provider/i);
    expect(journal.begin(actor, epoch, {...original, idempotencyKey: crypto.randomUUID()})).toBe(false);
  });
  it('invalidates foreign principal and authentication epoch without replay', () => {
    const journal = new CheckoutAttemptJournal(); journal.begin(actor, epoch, command());
    expect(journal.read('10', epoch).state).toBe(CheckoutAttemptState.Idle);
    journal.begin(actor, epoch, command());
    expect(journal.read(actor, crypto.randomUUID()).state).toBe(CheckoutAttemptState.Idle);
  });
  it.each(['', 'a@example.test', '01', '0', '9223372036854775808'])('rejects a noncanonical CUSTOMER principal %s', principal => {
    const journal = new CheckoutAttemptJournal();
    expect(journal.read(principal,epoch).state).toBe(CheckoutAttemptState.Unknown);
    expect(journal.begin(principal,epoch,command())).toBe(false);
  });
  it.each([
    { addressId: 'address-a' },
    { addressId: '9223372036854775808' },
    { addressRevision: '2026-02-30T00:00:00Z' },
    { addressRevision: '2026-11-14T00:00:00.1Z' },
    { addressRevision: '2026-11-14T00:00:00.000Z' },
    { addressRevision: '2026-11-14T00:00:00.123000Z' },
    { addressRevision: '2026-11-14T00:00:00.123456000Z' },
    { deliveryConfigurationVersion: 2_147_483_648 },
  ])('rejects an address identity the Kotlin checkout boundary cannot replay %j', patch => {
    const journal = new CheckoutAttemptJournal();
    expect(journal.begin(actor, epoch, { ...command(), ...patch })).toBe(false);
    expect(journal.read(actor, epoch).state).toBe(CheckoutAttemptState.Idle);
  });
  it.each(['{', '{}', '{"version":2}', 'null'])('fails closed for corrupt/future storage %s', raw => {
    sessionStorage.setItem('sc:customer-checkout-attempt:v1', raw);
    const journal = new CheckoutAttemptJournal();
    expect(journal.read(actor, epoch).state).toBe(CheckoutAttemptState.Unknown);
    expect(journal.begin(actor, epoch, command())).toBe(false);
  });
  it('rejects unknown selection, missing null, extra payload and changed frozen identity', () => {
    const journal = new CheckoutAttemptJournal(); journal.begin(actor, epoch, command());
    const persisted = JSON.parse(sessionStorage.getItem('sc:customer-checkout-attempt:v1')!);
    for (const mutate of [(row: typeof persisted) => {delete row.command.loyaltyReservation;}, (row: typeof persisted) => {row.command.currency='USD';}, (row: typeof persisted) => {row.command.provider={};}]) {
      const changed=structuredClone(persisted); mutate(changed); sessionStorage.setItem('sc:customer-checkout-attempt:v1',JSON.stringify(changed));
      expect(journal.read(actor,epoch).state).toBe(CheckoutAttemptState.Unknown);
    }
  });
  it('fails closed when storage is unavailable and verifies release against the entire command', () => {
    const journal = new CheckoutAttemptJournal(); journal.begin(actor,epoch,command());
    expect(journal.release(actor,epoch,{...command(),cartRevision:'b'.repeat(64)})).toBe(false);
    expect(journal.release(actor,epoch,command())).toBe(true);
    const spy=vi.spyOn(Storage.prototype,'setItem').mockImplementation(() => {throw new Error('denied');});
    expect(journal.begin(actor,epoch,command())).toBe(false); spy.mockRestore();
  });
});
