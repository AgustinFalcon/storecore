import { HttpErrorResponse } from '@angular/common/http';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { BehaviorSubject, finalize, Subject } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AccessCoordinator, ActiveContextHint } from '../../core/auth/access-coordinator';
import { AccessMutationFence } from '../../core/auth/access-mutation-fence';
import { CustomerSession } from '../../core/auth/customer-session';
import { CSRF_HEADER } from '../../core/auth/csrf';
import { UserSession } from '../../core/auth/user-session';
import { AccessContext } from '../../domain/access/access-context';
import { UserRole } from '../../domain/user/user-role';
import { LoyaltyWallet, walletFromWire } from '../../domain/loyalty/customer-loyalty';
import { wallet } from '../../domain/loyalty/customer-loyalty.fixtures';
import { ManageCustomerLoyaltyUseCase } from '../../domain/loyalty/customer-loyalty.repository';
import { CustomerWalletPhase, InvalidLoyaltyWalletError } from '../../domain/loyalty/customer-wallet-state';
import { CustomerWalletStore } from './customer-wallet.store';

const actorA = { id: '101', email: 'a@example.test', firstName: 'A', lastName: 'Test', phone: '' };
const actorB = { ...actorA, id: '202', email: 'b@example.test' };

interface Reads {
  load(): void;
  reloadCurrent(): void;
  emit(index: number, id: string): void;
  fail(index: number, error?: unknown): void;
  readonly phase: BehaviorSubject<CustomerWalletPhase>;
  onCancel(index: number, callback: () => void): void;
  readonly execute: ReturnType<typeof vi.fn>;
  readonly ids: BehaviorSubject<readonly string[]>;
  readonly loading: BehaviorSubject<boolean>;
  readonly error: BehaviorSubject<string>;
  assertReset(): void;
}

function walletReads(): Reads {
  const requests: Subject<LoyaltyWallet>[] = [], cancellationCallbacks: (() => void)[] = [];
  const execute = vi.fn(() => {
    const request = new Subject<LoyaltyWallet>(), index = requests.length;
    requests.push(request); return request.pipe(finalize(() => cancellationCallbacks[index]?.()));
  });
  TestBed.configureTestingModule({ providers: [CustomerWalletStore, { provide: ManageCustomerLoyaltyUseCase, useValue: { wallet: execute } }] });
  const store = TestBed.inject(CustomerWalletStore);
  const ids = new BehaviorSubject<readonly string[]>([]), loading = new BehaviorSubject(false), error = new BehaviorSubject('');
  const phase = new BehaviorSubject(CustomerWalletPhase.Idle);
  store.vm$.subscribe(state => { phase.next(state.phase); ids.next(state.wallet ? [state.wallet.availablePoints] : []); loading.next(state.phase.loading); error.next(state.phase === CustomerWalletPhase.Unavailable ? 'unavailable' : ''); });
  return {
    execute, ids, loading, error, phase, load: () => store.load(), reloadCurrent: () => store.load(),
    emit: (index, id) => requests[index].next({ ...walletFromWire(wallet())!, availablePoints: id }),
    fail: (index, error) => requests[index].error(error ?? new Error('private A error')),
    onCancel: (index, callback) => { cancellationCallbacks[index] = callback; },
    assertReset: () => { expect(ids.value).toEqual([]); expect(loading.value).toBe(false); expect(error.value).toBe(''); },
  };
}
describe('CUSTOMER wallet session privacy', () => {
  let access: AccessCoordinator, customer: CustomerSession, user: UserSession, http: HttpTestingController;
  let hint: AccessContext;
  const url = (path: string): string => `${environment.apiBaseUrl}/${path}`;
  beforeEach(() => {
    hint = AccessContext.Customer;
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(),
      { provide: ActiveContextHint, useValue: { read: () => hint, write: (next: AccessContext) => { hint = next; } } },
    ] });
  });
  function sessions(): void {
    access = TestBed.inject(AccessCoordinator); customer = TestBed.inject(CustomerSession);
    user = TestBed.inject(UserSession); http = TestBed.inject(HttpTestingController);
  }
  function authorize(): void {
    access.rehydrate().subscribe();
    http.expectOne(url('customer/me')).flush(actorA);
    http.expectOne(url('customer/auth/csrf')).flush({}, { headers: { [CSRF_HEADER]: 'customer-csrf' } });
    http.expectOne(url('internal/me')).flush({ id: 'operator', roles: [UserRole.Operator.wire] });
    http.expectOne(url('internal/auth/csrf')).flush({}, { headers: { [CSRF_HEADER]: 'user-csrf' } });
  }
  afterEach(() => http?.verify());

  for (const scenario of [
    { error: new HttpErrorResponse({ status: 401 }), phase: CustomerWalletPhase.Denied },
    { error: new HttpErrorResponse({ status: 403 }), phase: CustomerWalletPhase.Denied },
    { error: new InvalidLoyaltyWalletError('private'), phase: CustomerWalletPhase.Unknown },
    { error: new Error('private'), phase: CustomerWalletPhase.Unavailable },
  ]) it('classifies failure ' + scenario.phase.wire + ' without a false empty balance', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load(); reads.fail(0, scenario.error);
    expect(reads.phase.value).toBe(scenario.phase); expect(reads.ids.value).toEqual([]);
  });
  it('renders legitimate zero as Empty and clears old balance during refresh', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load(); reads.emit(0, '0');
    expect(reads.phase.value).toBe(CustomerWalletPhase.Empty); expect(reads.ids.value).toEqual(['0']);
    reads.load(); expect(reads.ids.value).toEqual([]); expect(reads.phase.value).toBe(CustomerWalletPhase.Loading);
  });
  it('rejects initial loading without authority, then admits an explicit authorized load', () => {
    const reads = walletReads(); sessions();
    reads.load(); expect(reads.execute).not.toHaveBeenCalled(); reads.assertReset();
    authorize(); reads.load(); reads.emit(0, 'A'); expect(reads.ids.value).toEqual(['A']);
  });

  it('does not dispatch a GET if a loading observer clears the actor synchronously', () => {
    const reads = walletReads(); sessions(); authorize();
    const observer = reads.loading.subscribe(loading => { if (loading) customer.clear(); });
    reads.load();
    expect(reads.execute).not.toHaveBeenCalled(); reads.assertReset(); observer.unsubscribe();
  });

  it('does not dispatch a GET if a loading observer starts subscribed logout synchronously', () => {
    const reads = walletReads(); sessions(); authorize();
    const observer = reads.loading.subscribe(loading => {
      if (loading) access.logout(AccessContext.Customer).subscribe();
    });
    reads.load();
    const revoke = http.expectOne(url('customer/auth/logout'));
    const callsBeforeResponse = reads.execute.mock.calls.length;
    revoke.flush({});
    expect(callsBeforeResponse).toBe(0); reads.assertReset(); observer.unsubscribe();
  });

  it('rejects reentrant loads in the revocation window before auth notifications publish', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
    const mutationFence = TestBed.inject(AccessMutationFence);
    let reentrantLoads = 0;
    const observer = mutationFence.cancellation(AccessContext.Customer).subscribe(() => {
      if (!mutationFence.permitsAuthentication(AccessContext.Customer)) {
        ++reentrantLoads;
        reads.reloadCurrent();
      }
    });
    access.logout(AccessContext.Customer).subscribe();
    const revoke = http.expectOne(url('customer/auth/logout'));
    const callsBeforeResponse = reads.execute.mock.calls.length;
    const idsBeforeResponse = reads.ids.value;
    revoke.flush({}); observer.unsubscribe();
    expect(reentrantLoads).toBeGreaterThan(0);
    expect(callsBeforeResponse).toBe(1); expect(idsBeforeResponse).toEqual([]); reads.assertReset();
  });

  it('keeps the most recent reentrant load when cancellation teardown starts it', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load();
    reads.onCancel(0, () => reads.load());
    reads.load();
    expect(reads.execute).toHaveBeenCalledTimes(2);
    reads.emit(1, 'reentrant-current'); reads.emit(0, 'obsolete');
    expect(reads.ids.value).toEqual(['reentrant-current']); expect(reads.loading.value).toBe(false);
  });

  it('does not admit the outer replacement when cancellation teardown clears the actor', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load();
    reads.onCancel(0, () => customer.clear()); reads.load();
    expect(reads.execute).toHaveBeenCalledTimes(1); reads.assertReset();
  });

  it('preserves the new read loading state when epoch invalidation teardown starts it', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load();
    reads.onCancel(0, () => reads.load()); customer.beginAuthenticationEpoch();
    expect(reads.execute).toHaveBeenCalledTimes(2);
    expect(reads.loading.value).toBe(true); expect(reads.error.value).toBe('');
    reads.emit(1, 'current-epoch'); expect(reads.ids.value).toEqual(['current-epoch']);
  });



  it('clears a loaded snapshot synchronously on subscribed logout before POST settles, including failed revoke', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
    const command = access.logout(AccessContext.Customer);
    expect(reads.ids.value).toEqual(['A']); // A cold command has not started revocation.
    command.subscribe({ error: () => undefined });
    const revoke = http.expectOne(url('customer/auth/logout'));
    revoke.flush({}, { status: 503, statusText: 'Unavailable' });
    reads.assertReset(); reads.load(); expect(reads.execute).toHaveBeenCalledTimes(1);
    expect(user.principal()?.id).toBe('operator'); expect(user.csrf()).toBe('user-csrf');
  });

  it('clears before a retained logout response and rejects new reads while it is pending', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
    access.logout(AccessContext.Customer).subscribe();
    const revoke = http.expectOne(url('customer/auth/logout'));
    const idsDuringRevoke = reads.ids.value;
    reads.load(); const callsDuringRevoke = reads.execute.mock.calls.length;
    revoke.flush({});
    expect(idsDuringRevoke).toEqual([]); expect(callsDuringRevoke).toBe(1); reads.assertReset();
  });

  it('ignores success arriving after pending logout invalidates an in-flight GET', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load();
    access.logout(AccessContext.Customer).subscribe();
    const revoke = http.expectOne(url('customer/auth/logout'));
    reads.emit(0, 'late-A'); const idsBeforeResponse = reads.ids.value;
    revoke.flush({}); expect(idsBeforeResponse).toEqual([]); reads.assertReset();
  });

  it('ignores error arriving after logout invalidates an in-flight GET', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load();
    access.logout(AccessContext.Customer).subscribe();
    const revoke = http.expectOne(url('customer/auth/logout'));
    reads.fail(0); const errorBeforeResponse = reads.error.value;
    revoke.flush({}); expect(errorBeforeResponse).toBe(''); reads.assertReset();
  });

  it('clears authority and rejects reads after losing the customer actor', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
    customer.clear(); reads.assertReset(); reads.load(); expect(reads.execute).toHaveBeenCalledTimes(1);
  });



  it('ignores an old error while a replacement actor has a current read in flight', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load(); customer.commit(actorB, 'b-csrf');
    reads.load(); reads.fail(0);
    expect(reads.loading.value).toBe(true); expect(reads.error.value).toBe('');
    reads.emit(1, 'B'); expect(reads.ids.value).toEqual(['B']);
  });

  it('discards a loaded snapshot on actor replacement before the next read', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
    customer.commit(actorB, 'b-csrf'); reads.assertReset();
    reads.load(); reads.emit(1, 'B'); expect(reads.ids.value).toEqual(['B']);
  });

  it('does not revive the old read after a new epoch returns to the same actor and route', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load();
    customer.beginAuthenticationEpoch(); customer.markAuthenticated(actorA);
    reads.emit(0, 'old-epoch-A'); reads.assertReset();
    reads.load(); reads.emit(1, 'new-epoch-A'); expect(reads.ids.value).toEqual(['new-epoch-A']);
  });

  it('discards CUSTOMER data when USER is selected and permits later explicit CUSTOMER load', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
    access.selectContext(AccessContext.User); reads.assertReset();
    reads.load(); expect(reads.execute).toHaveBeenCalledTimes(1);
    access.selectContext(AccessContext.Customer); reads.load(); reads.emit(1, 'A-current');
    expect(reads.ids.value).toEqual(['A-current']);
  });

  it('preserves the accepted snapshot and in-flight read across CSRF and USER-only events', () => {
    const reads = walletReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
    customer.setCsrf('rotated'); customer.markAuthenticated(actorA);
    access.selectContext(AccessContext.Customer); access.supersedeProbes(AccessContext.User);
    expect(reads.ids.value).toEqual(['A']);
    reads.load(); customer.setCsrf('rotated-again'); access.selectContext(AccessContext.Customer);
    reads.emit(1, 'A-new'); expect(reads.ids.value).toEqual(['A-new']);
    expect(reads.execute).toHaveBeenCalledTimes(2);
  });
});
