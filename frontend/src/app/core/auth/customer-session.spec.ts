import { AccessMutationFence } from './access-mutation-fence';
import { AccessContext } from '../../domain/access/access-context';
import { CustomerSession } from './customer-session';

describe('CustomerSession', () => {
  it('invalidates same-principal reauthentication without treating a CSRF refresh as authentication', () => {
    const fence=new AccessMutationFence(), session=new CustomerSession(fence);
    const principal={id:'1',email:'a@example.test',firstName:'A',lastName:'B',phone:''};
    session.commit(principal,'old');
    const epoch=session.authenticationEpoch(), generation=fence.snapshot(AccessContext.Customer);
    let changes=0; session.authenticationChanges$.subscribe(()=>++changes);
    session.setCsrf('rotated'); expect(session.authenticationEpoch()).toBe(epoch);
    session.beginAuthenticationEpoch(); session.markAuthenticated(principal);
    expect(session.authenticationEpoch()).not.toBe(epoch);
    expect(fence.accepts(AccessContext.Customer,generation)).toBe(false);
    expect(changes).toBe(2);
  });
  it('retains the browser authentication epoch across reload and rotates on clear', () => {
    const session=new CustomerSession(), epoch=session.authenticationEpoch();
    expect(new CustomerSession().authenticationEpoch()).toBe(epoch);
    session.clear(); expect(session.authenticationEpoch()).not.toBe(epoch);
  });
  it('commits the principal with CSRF and clears both atomically', () => {
    const session = new CustomerSession();
    const principal = { id: '1', email: 'a@example.test', firstName: 'A', lastName: 'B', phone: '' };
    session.commit(principal, ' csrf ');
    expect(session.principal()).toEqual(principal);
    expect(session.authenticated()).toBe(true);
    expect(session.csrf()).toBe('csrf');
    session.clear();
    expect(session.principal()).toBeNull();
    expect(session.authenticated()).toBe(false);
    expect(session.csrf()).toBe('');
  });
  it('tracks cookie session and in-memory CSRF without a bearer', () => {
    const session = new CustomerSession();
    expect(session.authenticated()).toBe(false);
    expect(session.csrf()).toBe('');

    session.markAuthenticated();
    session.setCsrf(' csrf-1 ');
    expect(session.authenticated()).toBe(true);
    expect(session.csrf()).toBe('csrf-1');

    session.clear();
    expect(session.authenticated()).toBe(false);
    expect(session.csrf()).toBe('');
  });
});
