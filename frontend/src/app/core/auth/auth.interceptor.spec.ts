import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { authInterceptor } from './auth.interceptor';
import { CSRF_HEADER } from './csrf';
import { CustomerSession } from './customer-session';
import { UserSession } from './user-session';
import { AccessMutationFence } from './access-mutation-fence';
import { AccessContext } from '../../domain/access/access-context';

describe('authInterceptor', () => {
  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([authInterceptor])), provideHttpClientTesting()],
    });
  });
  it.each([
    ['/api/v1/customer/loyalty/reservations', AccessContext.Customer],
    ['/api/v1/customer/loyalty/reservations/11111111-1111-4111-8111-111111111111/commands', AccessContext.Customer],
    ['/api/v1/user/catalog/variants/9223372036854775807/loyalty-price-profiles', AccessContext.User],
  ])('adopts only its realm committed loyalty rejection: %s', async (path, realm) => {
    const customer=TestBed.inject(CustomerSession), user=TestBed.inject(UserSession), ctrl=TestBed.inject(HttpTestingController);
    customer.setCsrf('customer'); user.setCsrf('user');
    const result=firstValueFrom(TestBed.inject(HttpClient).post(path, {})).catch(error=>error);
    ctrl.expectOne(path).flush({}, {status:409,statusText:'Conflict',headers:{[CSRF_HEADER]:'next'}}); await result;
    expect(customer.csrf()).toBe(realm===AccessContext.Customer?'next':'customer');
    expect(user.csrf()).toBe(realm===AccessContext.User?'next':'user');
  });
  it.each([
    '/api/v1/customer/loyalty/reservations/00000000-0000-0000-0000-000000000000/commands',
    '/api/v1/customer/loyalty/reservations/11111111-1111-4111-8111-111111111111/commands/extra',
    '/api/v1/user/catalog/variants/01/loyalty-price-profiles',
    '/api/v1/user/catalog/variants/9223372036854775808/loyalty-price-profiles',
    '/api/v1/customer/catalog/variants/1/loyalty-price-profiles',
  ])('ignores similar loyalty rejection routes %s', async path => {
    const customer=TestBed.inject(CustomerSession), user=TestBed.inject(UserSession), ctrl=TestBed.inject(HttpTestingController);
    customer.setCsrf('customer'); user.setCsrf('user');
    const result=firstValueFrom(TestBed.inject(HttpClient).post(path, {})).catch(error=>error);
    ctrl.expectOne(path).flush({}, {status:409,statusText:'Conflict',headers:{[CSRF_HEADER]:'untrusted'}}); await result;
    expect(customer.csrf()).toBe('customer'); expect(user.csrf()).toBe('user');
  });
  it.each([AccessContext.Customer, AccessContext.User])('rejects stale loyalty 409 and GET tokens in %s', async realm => {
    const path=realm===AccessContext.Customer?'/api/v1/customer/loyalty/reservations':'/api/v1/user/catalog/variants/1/loyalty-price-profiles';
    const session=realm===AccessContext.Customer?TestBed.inject(CustomerSession):TestBed.inject(UserSession);
    session.setCsrf('old'); const ctrl=TestBed.inject(HttpTestingController), http=TestBed.inject(HttpClient);
    const stale=firstValueFrom(http.post(path, {})).catch(error=>error);
    TestBed.inject(AccessMutationFence).advance(realm);
    ctrl.expectOne(path).flush({}, {status:409,statusText:'Conflict',headers:{[CSRF_HEADER]:'stale'}}); await stale;
    expect(session.csrf()).toBe('old');
    const get=firstValueFrom(http.get(path)).catch(error=>error);
    ctrl.expectOne(path).flush({}, {status:409,statusText:'Conflict',headers:{[CSRF_HEADER]:'get'}}); await get;
    expect(session.csrf()).toBe('old');
  });
  it.each(['/api/v1/user/notifications/11111111-1111-1111-1111-111111111111/commands', '/api/v1/user/notifications/email-preferences/commands'])('accepts notification business 409 rotation on %s', async path => {
    const session = TestBed.inject(UserSession); session.setCsrf('old');
    const ctrl = TestBed.inject(HttpTestingController);
    const result = firstValueFrom(TestBed.inject(HttpClient).post(path, {})).catch(error => error);
    ctrl.expectOne(path).flush({}, { status: 409, statusText: 'Conflict', headers: { [CSRF_HEADER]: 'next' } });
    await result; expect(session.csrf()).toBe('next'); ctrl.verify();
  });
  it.each(['/api/v1/user/notifications/unknown/commands', '/api/v1/user/notifications/email-preferences/commands/foreign', '/api/v1/user/notifications'])('does not trust a 409 token outside notification commands: %s', async path => {
    const session = TestBed.inject(UserSession); session.setCsrf('old'); const ctrl = TestBed.inject(HttpTestingController);
    const result = firstValueFrom(TestBed.inject(HttpClient).post(path, {})).catch(error => error);
    ctrl.expectOne(path).flush({}, { status: 409, statusText: 'Conflict', headers: { [CSRF_HEADER]: 'foreign' } }); await result;
    expect(session.csrf()).toBe('old'); ctrl.verify();
  });
  it.each([
    '/api/v1/user/commercial-calendar/events',
    '/api/v1/user/commercial-calendar/events/11111111-1111-4111-8111-111111111111/commands',
    '/api/v1/user/commercial-calendar/events/11111111-1111-4111-8111-111111111111/preflights',
  ])('accepts calendar business 409 rotation on %s', async path => {
    const session = TestBed.inject(UserSession); session.setCsrf('old');
    const ctrl = TestBed.inject(HttpTestingController);
    const result = firstValueFrom(TestBed.inject(HttpClient).post(path, {})).catch(error => error);
    ctrl.expectOne(path).flush({}, { status: 409, statusText: 'Conflict', headers: { [CSRF_HEADER]: 'next' } });
    await result; expect(session.csrf()).toBe('next'); ctrl.verify();
  });
  it.each([
    '/api/v1/user/commercial-calendar/events/not-a-uuid/commands',
    '/api/v1/user/commercial-calendar/events/00000000-0000-0000-0000-000000000000/commands',
    '/api/v1/user/commercial-calendar/events/11111111-1111-4111-8111-111111111111/audit',
    '/api/v1/user/commercial-calendar/reminder-switch/commands',
  ])('does not trust a 409 token outside exact calendar commands: %s', async path => {
    const session = TestBed.inject(UserSession); session.setCsrf('old');
    const ctrl = TestBed.inject(HttpTestingController);
    const result = firstValueFrom(TestBed.inject(HttpClient).post(path, {})).catch(error => error);
    ctrl.expectOne(path).flush({}, { status: 409, statusText: 'Conflict', headers: { [CSRF_HEADER]: 'foreign' } });
    await result; expect(session.csrf()).toBe('old'); ctrl.verify();
  });
  it('ignores notification 409 rotation after the USER mutation fence changes', async () => {
    const session = TestBed.inject(UserSession); session.setCsrf('old'); const ctrl = TestBed.inject(HttpTestingController);
    const path = '/api/v1/user/notifications/email-preferences/commands';
    const result = firstValueFrom(TestBed.inject(HttpClient).post(path, {})).catch(error => error);
    TestBed.inject(AccessMutationFence).advance(AccessContext.User);
    ctrl.expectOne(path).flush({}, { status: 409, statusText: 'Conflict', headers: { [CSRF_HEADER]: 'stale' } }); await result;
    expect(session.csrf()).toBe('old'); ctrl.verify();
  });
  it.each([409, 422])('accepts committed inventory rejection CSRF rotation on %s', async status => {
    const session = TestBed.inject(UserSession); session.setCsrf('old'); const epoch = session.authenticationEpoch();
    const http = TestBed.inject(HttpClient); const ctrl = TestBed.inject(HttpTestingController);
    const result = firstValueFrom(http.post('/api/v1/user/inventory/42/adjustments', {})).catch(error => error);
    ctrl.expectOne('/api/v1/user/inventory/42/adjustments').flush({ code: status, data: {} }, { status, statusText: 'Rejected', headers: { [CSRF_HEADER]: 'next' } }); await result;
    expect(session.csrf()).toBe('next'); expect(session.authenticationEpoch()).toBe(epoch); ctrl.verify();
  });
  it('blocks legacy same-realm login and registration before sending a request during revoke', async () => {
    const fence = TestBed.inject(AccessMutationFence);
    fence.beginRevocation(AccessContext.Customer);
    const http = TestBed.inject(HttpClient);
    const ctrl = TestBed.inject(HttpTestingController);
    for (const path of ['/api/v1/customer/auth/login', '/api/v1/customer/auth/register']) {
      const error = await firstValueFrom(http.post(path, {})).catch((err: { status: number }) => err);
      expect((error as { status: number }).status).toBe(409);
      ctrl.expectNone(path);
    }
    const other = firstValueFrom(http.post('/api/v1/internal/auth/login', {}));
    ctrl.expectOne('/api/v1/internal/auth/login').flush({});
    await other;
    ctrl.verify();
  });

  it('sends credentials and CSRF on customer writes', async () => {
    TestBed.inject(CustomerSession).setCsrf('csrf-c');
    const http = TestBed.inject(HttpClient);
    const ctrl = TestBed.inject(HttpTestingController);

    const pending = firstValueFrom(http.put('/api/v1/customer/me', { email: 'a@b.c' }));
    const req = ctrl.expectOne('/api/v1/customer/me');
    expect(req.request.withCredentials).toBe(true);
    expect(req.request.headers.get(CSRF_HEADER)).toBe('csrf-c');
    expect(req.request.headers.has('Authorization')).toBe(false);
    req.flush({ email: 'a@b.c', firstName: 'A', lastName: 'B', phone: '' }, { headers: { [CSRF_HEADER]: 'csrf-next' } });
    await pending;
    expect(TestBed.inject(CustomerSession).csrf()).toBe('csrf-next');
  });

  it('does not attach CSRF on login', async () => {
    TestBed.inject(CustomerSession).setCsrf('csrf-c');
    const http = TestBed.inject(HttpClient);
    const ctrl = TestBed.inject(HttpTestingController);
    const pending = firstValueFrom(http.post('/api/v1/customer/auth/login', {}));
    const req = ctrl.expectOne('/api/v1/customer/auth/login');
    expect(req.request.headers.has(CSRF_HEADER)).toBe(false);
    expect(req.request.withCredentials).toBe(true);
    req.flush({ id: '1', email: 'a@b.c', firstName: 'A', lastName: 'B' });
    await pending;
  });

  it('attaches operator CSRF on /user writes', async () => {
    TestBed.inject(UserSession).setCsrf('csrf-u');
    const http = TestBed.inject(HttpClient);
    const ctrl = TestBed.inject(HttpTestingController);
    const pending = firstValueFrom(http.post('/api/v1/user/promos', {}));
    const req = ctrl.expectOne('/api/v1/user/promos');
    expect(req.request.headers.get(CSRF_HEADER)).toBe('csrf-u');
    expect(req.request.headers.has('Authorization')).toBe(false);
    req.flush([]);
    await pending;
  });

  it('clears the customer session on 401', async () => {
    const session = TestBed.inject(CustomerSession);
    session.markAuthenticated();
    const http = TestBed.inject(HttpClient);
    const ctrl = TestBed.inject(HttpTestingController);
    const pending = firstValueFrom(http.get('/api/v1/customer/me')).catch((err) => err);
    const req = ctrl.expectOne('/api/v1/customer/me');
    req.flush({ message: 'expired' }, { status: 401, statusText: 'Unauthorized' });
    await pending;
    expect(session.authenticated()).toBe(false);
  });

  it('refreshes CSRF once on CSRF_INVALID without retrying the write', async () => {
    const session = TestBed.inject(CustomerSession);
    session.setCsrf('stale');
    const http = TestBed.inject(HttpClient);
    const ctrl = TestBed.inject(HttpTestingController);
    const pending = firstValueFrom(http.put('/api/v1/customer/me', {})).catch((err) => err);
    const write = ctrl.expectOne('/api/v1/customer/me');
    write.flush({ errorCode: 'CSRF_INVALID', message: 'bad' }, { status: 403, statusText: 'Forbidden' });
    await pending;
    const csrf = ctrl.expectOne('/api/v1/customer/auth/csrf');
    expect(csrf.request.method).toBe('GET');
    csrf.flush({ code: 200, data: {}, message: null, errorCode: null, retryable: null, traceId: null }, { headers: { [CSRF_HEADER]: 'fresh' } });
    expect(session.csrf()).toBe('fresh');
    ctrl.verify();
  });

  it('cancels a legacy CSRF refresh superseded by a newer realm session', async () => {
    const session = TestBed.inject(CustomerSession);
    session.setCsrf('stale');
    const http = TestBed.inject(HttpClient);
    const ctrl = TestBed.inject(HttpTestingController);
    const pending = firstValueFrom(http.put('/api/v1/customer/me', {})).catch((err) => err);
    ctrl.expectOne('/api/v1/customer/me').flush(
      { errorCode: 'CSRF_INVALID' }, { status: 403, statusText: 'Forbidden' },
    );
    await pending;
    const refresh = ctrl.expectOne('/api/v1/customer/auth/csrf');
    TestBed.inject(AccessMutationFence).advance(AccessContext.Customer);
    expect(refresh.cancelled).toBe(true);
    expect(session.csrf()).toBe('');
    ctrl.verify();
  });

  it('does not apply a stale response token or 401 to a newer realm generation', async () => {
    const session = TestBed.inject(CustomerSession);
    session.commit({ email: 'new@example.test', firstName: 'N', lastName: 'U', phone: '' }, 'new-csrf');
    const http = TestBed.inject(HttpClient);
    const ctrl = TestBed.inject(HttpTestingController);
    const pending = firstValueFrom(http.get('/api/v1/customer/me')).catch((err) => err);
    const request = ctrl.expectOne('/api/v1/customer/me');
    TestBed.inject(AccessMutationFence).advance(AccessContext.Customer);
    request.flush({ message: 'old session' }, { status: 401, statusText: 'Unauthorized', headers: { [CSRF_HEADER]: 'old-csrf' } });
    await pending;
    expect(session.authenticated()).toBe(true);
    expect(session.csrf()).toBe('new-csrf');
  });
});
