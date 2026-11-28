import { CheckoutCommand } from './cart.entity';
import { CartCurrency } from './cart-currency';
import { DeliveryMode } from './delivery';
import { CheckoutLoyaltySelection } from './checkout-loyalty-selection';

/** Single strict translator for durable checkout intent; no response or credentials belong here. */
export class CheckoutCommandIntent {
  static readonly Unknown = new CheckoutCommandIntent(null);
  private constructor(readonly command: CheckoutCommand | null) { Object.freeze(this); }
  static fromWire(raw: unknown): CheckoutCommandIntent {
    if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return this.Unknown;
    const row = raw as Record<string, unknown>;
    if (Object.keys(row).sort().join(',') !== 'addressId,addressRevision,cartRevision,currency,deliveryConfigurationVersion,deliveryMode,idempotencyKey,loyaltyReservation') return this.Unknown;
    const currency = CartCurrency.fromWire(row['currency']), deliveryMode = DeliveryMode.fromWire(row['deliveryMode']);
    const loyaltyReservation = CheckoutLoyaltySelection.fromWire(row['loyaltyReservation']);
    const version = row['deliveryConfigurationVersion'];
    if (!currency.canCheckout || !deliveryMode.known || !loyaltyReservation.known
      || typeof row['idempotencyKey'] !== 'string' || !/^(?!00000000-0000-0000-0000-000000000000)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(row['idempotencyKey'])
      || typeof row['cartRevision'] !== 'string' || !/^[0-9a-f]{64}$/.test(row['cartRevision'])
      || typeof version !== 'number' || !Number.isSafeInteger(version) || version <= 0 || version > 2_147_483_647) return this.Unknown;
    const addressId = row['addressId'], addressRevision = row['addressRevision'];
    if (deliveryMode.requiresAddress
      ? !positiveLong(addressId) || !canonicalInstant(addressRevision)
      : addressId !== null || addressRevision !== null) return this.Unknown;
    return new CheckoutCommandIntent(Object.freeze({ idempotencyKey: row['idempotencyKey'], cartRevision: row['cartRevision'],
      currency, deliveryMode, deliveryConfigurationVersion: version, addressId: addressId as string | null,
      addressRevision: addressRevision as string | null, loyaltyReservation }));
  }
  static wire(command: CheckoutCommand) {
    return { idempotencyKey: command.idempotencyKey, cartRevision: command.cartRevision, currency: command.currency.wire,
      deliveryMode: command.deliveryMode.wire, deliveryConfigurationVersion: command.deliveryConfigurationVersion,
      addressId: command.addressId, addressRevision: command.addressRevision, loyaltyReservation: command.loyaltyReservation.toWire() };
  }
}
const positiveLong = (raw: unknown): raw is string => typeof raw === 'string' && /^[1-9][0-9]*$/.test(raw) && BigInt(raw) <= 9223372036854775807n;
const canonicalInstant = (raw: unknown): raw is string => {
  if (typeof raw !== 'string') return false;
  const match = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.(\d{3}|\d{6}|\d{9}))?Z$/.exec(raw);
  if (!match) return false;
  const [, year, month, day, hour, minute, second, fraction = ''] = match;
  if (fraction === '000' || fraction.length >= 6 && fraction.slice(-3) === '000') return false;
  const date = new Date(Date.UTC(Number(year), Number(month) - 1, Number(day), Number(hour), Number(minute), Number(second), Number((fraction + '000').slice(0, 3))));
  return date.getUTCFullYear() === Number(year) && date.getUTCMonth() === Number(month) - 1 && date.getUTCDate() === Number(day)
    && date.getUTCHours() === Number(hour) && date.getUTCMinutes() === Number(minute) && date.getUTCSeconds() === Number(second);
};
