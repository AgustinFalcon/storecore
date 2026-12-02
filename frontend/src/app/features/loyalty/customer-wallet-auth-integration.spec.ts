import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { environment } from '../../../environments/environment';
import { AccessCoordinator, ActiveContextHint } from '../../core/auth/access-coordinator';
import { authInterceptor } from '../../core/auth/auth.interceptor';
import { CustomerSession } from '../../core/auth/customer-session';
import { AccessContext } from '../../domain/access/access-context';
import { CustomerLoyaltyHttpRepository } from '../../data/loyalty/customer-loyalty-http.repository';
import { ManageCustomerLoyaltyUseCase } from '../../domain/loyalty/customer-loyalty.repository';
import { wallet } from '../../domain/loyalty/customer-loyalty.fixtures';
import { CustomerWalletAuthority, CustomerWalletPhase } from '../../domain/loyalty/customer-wallet-state';
import { CustomerWalletComponent } from './customer-wallet.component';
import { CustomerWalletState, CustomerWalletStore } from './customer-wallet.store';

describe('CUSTOMER wallet with real auth interceptor', () => {
  let http: HttpTestingController;
  const url = (path: string) => `${environment.apiBaseUrl}/${path}`;
  beforeEach(() => {
    TestBed.configureTestingModule({ imports: [CustomerWalletComponent], providers: [
      provideRouter([]), provideHttpClient(withInterceptors([authInterceptor])), provideHttpClientTesting(),
      CustomerLoyaltyHttpRepository,
      { provide: ManageCustomerLoyaltyUseCase, useFactory: (repository: CustomerLoyaltyHttpRepository) => new ManageCustomerLoyaltyUseCase(repository), deps: [CustomerLoyaltyHttpRepository] },
      { provide: ActiveContextHint, useValue: { read: () => AccessContext.Customer, write: () => undefined } },
    ] });
    http = TestBed.inject(HttpTestingController);
    TestBed.inject(AccessCoordinator).rehydrate().subscribe();
    http.expectOne(url('customer/me')).flush({ id: '42', email: 'a@example.test', firstName: 'A', lastName: 'Test', phone: '' });
    http.expectOne(url('customer/auth/csrf')).flush({}, { headers: { 'X-CSRF-Token': 'csrf' } });
    http.expectOne(url('internal/me')).flush({}, { status: 401, statusText: 'Unauthorized' });
  });
  afterEach(() => http.verify());
  for (const fromWallet of [true, false]) it('clears private data and offers typed sign-in on real 401 from ' + (fromWallet ? 'wallet' : 'another CUSTOMER read'), () => {
    const fixture = TestBed.createComponent(CustomerWalletComponent);
    fixture.detectChanges();
    http.expectOne(url('customer/loyalty')).flush({ ...wallet(), availablePoints: '999713' });
    fixture.detectChanges(); expect(fixture.nativeElement.textContent).toContain('999713');
    const store = fixture.debugElement.injector.get(CustomerWalletStore);
    let state!: CustomerWalletState; store.vm$.subscribe(value => { state = value; });
    if (fromWallet) store.load();
    else TestBed.inject(HttpClient).get(url('customer/me')).subscribe({ error: () => undefined });
    http.expectOne(url(fromWallet ? 'customer/loyalty' : 'customer/me')).flush({ message: 'PRIVATE-401' }, { status: 401, statusText: 'Unauthorized' });
    expect(TestBed.inject(CustomerSession).actorIdentity()).toBeNull();
    expect(state.wallet).toBeNull(); expect(state.authority).toBe(CustomerWalletAuthority.SignIn);
    expect(state.phase).toBe(CustomerWalletPhase.Denied);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).not.toContain('999713'); expect(fixture.nativeElement.textContent).not.toContain('PRIVATE-401');
    const link = fixture.nativeElement.querySelector('a');
    expect(link.textContent).toContain('Iniciar sesión'); expect(link.getAttribute('href')).toBe('/login?returnTo=CUSTOMER_LOYALTY');
    store.load(); http.expectNone(url('customer/loyalty'));
  });
});
