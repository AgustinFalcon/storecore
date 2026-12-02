import { AccessContext } from '../access/access-context';
import { AccessState, SessionProbe } from '../access/session-probe';
import { CustomerOrderReadAuthority, CustomerOrderReadPhase } from './customer-order-read-state';

const principal = { id: 'customer-test', email: 'buyer@example.test', firstName: 'Buyer', lastName: 'Test', phone: '' };
const accepted = SessionProbe.authenticated(principal, 'csrf');

describe('CUSTOMER order read types', () => {
  it('admits only the selected, verified CUSTOMER actor without a pending revocation', () => {
    const customer = AccessState.resolve(accepted, SessionProbe.Anonymous, AccessContext.Customer);
    expect(CustomerOrderReadAuthority.resolve(customer, principal.id, true)).toBe(CustomerOrderReadAuthority.Ready);
    expect(CustomerOrderReadAuthority.resolve(customer, null, true)).toBe(CustomerOrderReadAuthority.Unknown);
    expect(CustomerOrderReadAuthority.resolve(customer, principal.id, false)).toBe(CustomerOrderReadAuthority.Unknown);
    const both = AccessState.resolve(accepted, SessionProbe.authenticated({ id: 'user-test', roles: [] }, 'csrf'), AccessContext.User);
    expect(CustomerOrderReadAuthority.resolve(both, principal.id, true)).toBe(CustomerOrderReadAuthority.SelectCustomer);
    expect(CustomerOrderReadAuthority.resolve(AccessState.Anonymous, null, true)).toBe(CustomerOrderReadAuthority.SignIn);
  });

  it('translates only closed authority and read phases; unknown wire stays unknown', () => {
    expect(CustomerOrderReadAuthority.fromWire('READY')).toBe(CustomerOrderReadAuthority.Ready);
    expect(CustomerOrderReadAuthority.fromWire('OTHER')).toBe(CustomerOrderReadAuthority.Unknown);
    expect(CustomerOrderReadAuthority.fromWire(null)).toBe(CustomerOrderReadAuthority.Unknown);
    expect(CustomerOrderReadPhase.fromWire('LOADED')).toBe(CustomerOrderReadPhase.Loaded);
    expect(CustomerOrderReadPhase.fromWire('BROKEN')).toBe(CustomerOrderReadPhase.Unknown);
    expect(CustomerOrderReadPhase.fromWire(null)).toBe(CustomerOrderReadPhase.Unknown);
    expect(CustomerOrderReadPhase.Loaded.hasResponse).toBe(true);
    expect(CustomerOrderReadPhase.Idle.hasResponse).toBe(false);
  });
});
