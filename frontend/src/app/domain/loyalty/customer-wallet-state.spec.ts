import { CustomerWalletAuthority, CustomerWalletPhase } from './customer-wallet-state';
import { walletFromWire } from './customer-loyalty';
import { wallet } from './customer-loyalty.fixtures';
import { AccessContext } from '../access/access-context';
import { ReturnDestination } from '../access/return-destination';
describe('CUSTOMER wallet closed presentation state', () => {
  it('fails unknown wire closed, without printing arbitrary values', () => {
    for (const raw of ['future-private', null, {}, 0]) {
      expect(CustomerWalletPhase.fromWire(raw)).toBe(CustomerWalletPhase.Unknown);
      expect(CustomerWalletAuthority.fromWire(raw)).toBe(CustomerWalletAuthority.Unknown);
    }
    expect(CustomerWalletPhase.Unknown.showsBalance).toBe(false);
    expect(CustomerWalletAuthority.Unknown.canRead).toBe(false);
  });
  it('distinguishes legitimate zero from held balance and all non-response phases', () => {
    expect(CustomerWalletPhase.forBalance(walletFromWire({ ...wallet(), availablePoints: '0' })!)).toBe(CustomerWalletPhase.Empty);
    expect(CustomerWalletPhase.forBalance(walletFromWire({ ...wallet(), availablePoints: '0', heldPoints: '2' })!)).toBe(CustomerWalletPhase.Ready);
    for (const state of [CustomerWalletPhase.Denied, CustomerWalletPhase.Unavailable, CustomerWalletPhase.Unknown, CustomerWalletPhase.Loading]) expect(state.showsBalance).toBe(false);
  });
  it('retains wallet destination only for CUSTOMER and never exposes it to USER', () => {
    const destination = ReturnDestination.fromPath('/customer/loyalty');
    expect(destination).toBe(ReturnDestination.CustomerLoyalty);
    expect(ReturnDestination.fromWire(destination.wire)).toBe(destination);
    expect(destination.routeFor(AccessContext.Customer)).toBe('/customer/loyalty');
    expect(destination.routeFor(AccessContext.User)).toBeNull();
  });
});
