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
import { mapCustomerOrder } from '../../data/mappers/http-mappers';
import { CustomerOrder } from '../../domain/order/order.entity';
import { firstOrderPage, OrderPage } from '../../domain/order/order-projection';
import { GetMyOrderUseCase } from '../../domain/order/use-cases/get-my-order.usecase';
import { ListMyOrdersUseCase } from '../../domain/order/use-cases/list-my-orders.usecase';
import { PaymentStatus } from '../../domain/order/commerce-states';
import { UserRole } from '../../domain/user/user-role';
import { CustomerOrderDetailStore } from './customer-order-detail.store';
import { CustomerOrdersStore } from './customer-orders.store';
import { CustomerOrderRefreshPhase } from './customer-order-refresh';

const actorA = { id: '101', email: 'a@example.test', firstName: 'A', lastName: 'Test', phone: '' };
const actorB = { ...actorA, id: '202', email: 'b@example.test' };
const privateOrder = (id: string): CustomerOrder => ({ ...mapCustomerOrder({}), id, paymentStatus: PaymentStatus.Pending });

interface Reads {
  load(): void;
  reloadCurrent(): void;
  refresh?(): void;
  emit(index: number, id: string): void;
  fail(index: number): void;
  onCancel(index: number, callback: () => void): void;
  readonly execute: ReturnType<typeof vi.fn>;
  readonly ids: BehaviorSubject<readonly string[]>;
  readonly loading: BehaviorSubject<boolean>;
  readonly error: BehaviorSubject<string>;
  assertReset(): void;
}

function listReads(): Reads {
  const requests: Subject<OrderPage<CustomerOrder>>[] = [];
  const cancellationCallbacks: (() => void)[] = [];
  const execute = vi.fn(() => {
    const request = new Subject<OrderPage<CustomerOrder>>(), index = requests.length;
    requests.push(request); return request.pipe(finalize(() => cancellationCallbacks[index]?.()));
  });
  TestBed.configureTestingModule({ providers: [CustomerOrdersStore, { provide: ListMyOrdersUseCase, useValue: { execute } }] });
  const store = TestBed.inject(CustomerOrdersStore);
  const ids = new BehaviorSubject<readonly string[]>([]), loading = new BehaviorSubject(false), error = new BehaviorSubject('');
  const query = new BehaviorSubject(firstOrderPage), total = new BehaviorSubject(0), truncated = new BehaviorSubject(false);
  store.orders$.subscribe(orders => ids.next(orders.map(order => order.id)));
  store.loading$.subscribe(loading); store.errorMessage$.subscribe(error);
  store.query$.subscribe(query); store.total$.subscribe(total); store.truncated$.subscribe(truncated);
  return {
    execute, ids, loading, error,
    load: () => store.changeQuery({ page: 1, size: 25 }),
    reloadCurrent: () => store.load(),
    emit: (index, id) => requests[index].next({ items: [privateOrder(id)], page: 1, size: 25, total: 77, truncated: true }),
    fail: index => requests[index].error(new Error('private A error')),
    onCancel: (index, callback) => { cancellationCallbacks[index] = callback; },
    assertReset: () => {
      expect(ids.value).toEqual([]); expect(loading.value).toBe(false); expect(error.value).toBe('');
      expect(total.value).toBe(0); expect(truncated.value).toBe(false); expect(query.value).toEqual(firstOrderPage);
    },
  };
}

function detailReads(): Reads {
  const requests: Subject<CustomerOrder>[] = [];
  const cancellationCallbacks: (() => void)[] = [];
  const execute = vi.fn(() => {
    const request = new Subject<CustomerOrder>(), index = requests.length;
    requests.push(request); return request.pipe(finalize(() => cancellationCallbacks[index]?.()));
  });
  TestBed.configureTestingModule({ providers: [CustomerOrderDetailStore, { provide: GetMyOrderUseCase, useValue: { execute } }] });
  const store = TestBed.inject(CustomerOrderDetailStore);
  const ids = new BehaviorSubject<readonly string[]>([]), loading = new BehaviorSubject(false), error = new BehaviorSubject('');
  store.order$.subscribe(order => ids.next(order ? [order.id] : []));
  store.loading$.subscribe(loading); store.errorMessage$.subscribe(error);
  return {
    execute, ids, loading, error, load: () => store.load('same-route'), reloadCurrent: () => store.load('same-route'),
    refresh: () => store.refresh('same-route'),
    emit: (index, id) => requests[index].next(privateOrder(id)),
    fail: index => requests[index].error(new Error('private A error')),
    onCancel: (index, callback) => { cancellationCallbacks[index] = callback; },
    assertReset: () => {
      expect(ids.value).toEqual([]); expect(loading.value).toBe(false); expect(error.value).toBe('');
      expect(store.snapshot.refreshPhase).toBe(CustomerOrderRefreshPhase.Idle);
    },
  };
}

for (const createReads of [listReads, detailReads]) {
  describe(`${createReads.name} CUSTOMER session privacy`, () => {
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

    it('rejects initial loading without authority, then admits an explicit authorized load', () => {
      const reads = createReads(); sessions();
      reads.load(); expect(reads.execute).not.toHaveBeenCalled(); reads.assertReset();
      authorize(); reads.load(); reads.emit(0, 'A'); expect(reads.ids.value).toEqual(['A']);
    });

    it('does not dispatch a GET if a loading observer clears the actor synchronously', () => {
      const reads = createReads(); sessions(); authorize();
      const observer = reads.loading.subscribe(loading => { if (loading) customer.clear(); });
      reads.load();
      expect(reads.execute).not.toHaveBeenCalled(); reads.assertReset(); observer.unsubscribe();
    });

    it('does not dispatch a GET if a loading observer starts subscribed logout synchronously', () => {
      const reads = createReads(); sessions(); authorize();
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
      const reads = createReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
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
      const reads = createReads(); sessions(); authorize(); reads.load();
      reads.onCancel(0, () => reads.load());
      reads.load();
      expect(reads.execute).toHaveBeenCalledTimes(2);
      reads.emit(1, 'reentrant-current'); reads.emit(0, 'obsolete');
      expect(reads.ids.value).toEqual(['reentrant-current']); expect(reads.loading.value).toBe(false);
    });

    it('does not admit the outer replacement when cancellation teardown clears the actor', () => {
      const reads = createReads(); sessions(); authorize(); reads.load();
      reads.onCancel(0, () => customer.clear()); reads.load();
      expect(reads.execute).toHaveBeenCalledTimes(1); reads.assertReset();
    });

    it('preserves the new read loading state when epoch invalidation teardown starts it', () => {
      const reads = createReads(); sessions(); authorize(); reads.load();
      reads.onCancel(0, () => reads.load()); customer.beginAuthenticationEpoch();
      expect(reads.execute).toHaveBeenCalledTimes(2);
      expect(reads.loading.value).toBe(true); expect(reads.error.value).toBe('');
      reads.emit(1, 'current-epoch'); expect(reads.ids.value).toEqual(['current-epoch']);
    });

    if (createReads === listReads) {
      it('resets the previous page before cancellation teardown reloads the current query', () => {
        const reads = createReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
        expect(reads.execute).toHaveBeenLastCalledWith({ page: 1, size: 25 });
        reads.onCancel(0, () => reads.reloadCurrent()); customer.beginAuthenticationEpoch();
        expect(reads.execute).toHaveBeenCalledTimes(2);
        expect(reads.execute).toHaveBeenLastCalledWith(firstOrderPage);
        expect(reads.ids.value).toEqual([]); expect(reads.loading.value).toBe(true);
        reads.emit(1, 'current-page'); expect(reads.ids.value).toEqual(['current-page']);
      });
    }

    it('clears a loaded snapshot synchronously on subscribed logout before POST settles, including failed revoke', () => {
      const reads = createReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
      const command = access.logout(AccessContext.Customer);
      expect(reads.ids.value).toEqual(['A']); // A cold command has not started revocation.
      command.subscribe({ error: () => undefined });
      const revoke = http.expectOne(url('customer/auth/logout'));
      revoke.flush({}, { status: 503, statusText: 'Unavailable' });
      reads.assertReset(); reads.load(); expect(reads.execute).toHaveBeenCalledTimes(1);
      expect(user.principal()?.id).toBe('operator'); expect(user.csrf()).toBe('user-csrf');
    });

    it('clears before a retained logout response and rejects new reads while it is pending', () => {
      const reads = createReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
      access.logout(AccessContext.Customer).subscribe();
      const revoke = http.expectOne(url('customer/auth/logout'));
      const idsDuringRevoke = reads.ids.value;
      reads.load(); const callsDuringRevoke = reads.execute.mock.calls.length;
      revoke.flush({});
      expect(idsDuringRevoke).toEqual([]); expect(callsDuringRevoke).toBe(1); reads.assertReset();
    });

    it('ignores success arriving after pending logout invalidates an in-flight GET', () => {
      const reads = createReads(); sessions(); authorize(); reads.load();
      access.logout(AccessContext.Customer).subscribe();
      const revoke = http.expectOne(url('customer/auth/logout'));
      reads.emit(0, 'late-A'); const idsBeforeResponse = reads.ids.value;
      revoke.flush({}); expect(idsBeforeResponse).toEqual([]); reads.assertReset();
    });

    it('ignores error arriving after logout invalidates an in-flight GET', () => {
      const reads = createReads(); sessions(); authorize(); reads.load();
      access.logout(AccessContext.Customer).subscribe();
      const revoke = http.expectOne(url('customer/auth/logout'));
      reads.fail(0); const errorBeforeResponse = reads.error.value;
      revoke.flush({}); expect(errorBeforeResponse).toBe(''); reads.assertReset();
    });

    it('clears authority and rejects reads after losing the customer actor', () => {
      const reads = createReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
      customer.clear(); reads.assertReset(); reads.load(); expect(reads.execute).toHaveBeenCalledTimes(1);
    });

    if (createReads === detailReads) {
      for (const transition of [
        { name: 'new epoch', apply: () => customer.beginAuthenticationEpoch() },
        { name: 'replacement actor', apply: () => customer.commit(actorB, 'b-csrf') },
      ]) {
        it('never preserves A through teardown refresh on ' + transition.name + ', even on error', () => {
          const reads = createReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
          reads.onCancel(0, () => reads.refresh?.());
          transition.apply();
          expect.soft(reads.ids.value).toEqual([]);
          for (let index = 0; index < reads.execute.mock.calls.length; index++) reads.fail(index);
          expect(reads.ids.value).toEqual([]);
          reads.load(); reads.emit(reads.execute.mock.calls.length - 1, 'current');
          expect(reads.ids.value).toEqual(['current']);
        });
      }

      it('discards a snapshot preserved by refresh and ignores its late error during logout', () => {
        const reads = createReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A'); reads.refresh?.();
        expect(reads.ids.value).toEqual(['A']); expect(reads.execute).toHaveBeenCalledTimes(2);
        access.logout(AccessContext.Customer).subscribe();
        const revoke = http.expectOne(url('customer/auth/logout'));
        const idsBeforeResponse = reads.ids.value;
        reads.fail(1); const errorBeforeResponse = reads.error.value;
        revoke.flush({}); expect(idsBeforeResponse).toEqual([]); expect(errorBeforeResponse).toBe(''); reads.assertReset();
      });
    }

    it('ignores an old error while a replacement actor has a current read in flight', () => {
      const reads = createReads(); sessions(); authorize(); reads.load(); customer.commit(actorB, 'b-csrf');
      reads.load(); reads.fail(0);
      expect(reads.loading.value).toBe(true); expect(reads.error.value).toBe('');
      reads.emit(1, 'B'); expect(reads.ids.value).toEqual(['B']);
    });

    it('discards a loaded snapshot on actor replacement before the next read', () => {
      const reads = createReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
      customer.commit(actorB, 'b-csrf'); reads.assertReset();
      reads.load(); reads.emit(1, 'B'); expect(reads.ids.value).toEqual(['B']);
    });

    it('does not revive the old read after a new epoch returns to the same actor and route', () => {
      const reads = createReads(); sessions(); authorize(); reads.load();
      customer.beginAuthenticationEpoch(); customer.markAuthenticated(actorA);
      reads.emit(0, 'old-epoch-A'); reads.assertReset();
      reads.load(); reads.emit(1, 'new-epoch-A'); expect(reads.ids.value).toEqual(['new-epoch-A']);
    });

    it('discards CUSTOMER data when USER is selected and permits later explicit CUSTOMER load', () => {
      const reads = createReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
      access.selectContext(AccessContext.User); reads.assertReset();
      reads.load(); expect(reads.execute).toHaveBeenCalledTimes(1);
      access.selectContext(AccessContext.Customer); reads.load(); reads.emit(1, 'A-current');
      expect(reads.ids.value).toEqual(['A-current']);
    });

    it('preserves the accepted snapshot and in-flight read across CSRF and USER-only events', () => {
      const reads = createReads(); sessions(); authorize(); reads.load(); reads.emit(0, 'A');
      customer.setCsrf('rotated'); customer.markAuthenticated(actorA);
      access.selectContext(AccessContext.Customer); access.supersedeProbes(AccessContext.User);
      expect(reads.ids.value).toEqual(['A']);
      reads.load(); customer.setCsrf('rotated-again'); access.selectContext(AccessContext.Customer);
      reads.emit(1, 'A-new'); expect(reads.ids.value).toEqual(['A-new']);
      expect(reads.execute).toHaveBeenCalledTimes(2);
    });
  });
}
