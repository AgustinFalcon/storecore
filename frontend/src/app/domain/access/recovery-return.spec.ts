import { RecoveryRealm } from './recovery';
import { ReturnDestination } from './return-destination';
import { ReturnFromRecoveryStep } from './recovery-return';

describe('return from recovery request', () => {
  const step = new ReturnFromRecoveryStep();
  it('returns only an already validated CUSTOMER intent to a compatible destination', () => {
    expect(step.execute(ReturnDestination.Home, RecoveryRealm.Customer, 'opaque-flow')).toEqual({ returnTo: 'HOME', resume: 'opaque-flow' });
    expect(step.execute(ReturnDestination.Catalog, RecoveryRealm.Customer, 'opaque-flow')).toEqual({ returnTo: 'CATALOG', resume: 'opaque-flow' });
    expect(step.execute(ReturnDestination.Home, RecoveryRealm.User, 'opaque-flow')).toEqual({ returnTo: 'HOME' });
    expect(step.execute(ReturnDestination.Cart, RecoveryRealm.Customer, 'opaque-flow')).toEqual({ returnTo: 'CART' });
    expect(step.execute(ReturnDestination.Checkout, RecoveryRealm.Customer, 'opaque-flow')).toEqual({ returnTo: 'CHECKOUT' });
    expect(step.execute(ReturnDestination.Home, RecoveryRealm.Unknown, 'opaque-flow')).toEqual({ returnTo: 'HOME' });
    expect(step.execute(ReturnDestination.Home, RecoveryRealm.Customer, null)).toEqual({ returnTo: 'HOME' });
  });
});
