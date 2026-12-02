import { HttpClient, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { CustomerLoyaltyHttpRepository } from './customer-loyalty-http.repository';
import { InvalidLoyaltyWalletError } from '../../domain/loyalty/customer-wallet-state';
import { wallet } from '../../domain/loyalty/customer-loyalty.fixtures';
import { environment } from '../../../environments/environment';
describe('CUSTOMER wallet read contract', () => {
  let http: HttpTestingController, repository: CustomerLoyaltyHttpRepository;
  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    http = TestBed.inject(HttpTestingController); repository = new CustomerLoyaltyHttpRepository(TestBed.inject(HttpClient));
  });
  afterEach(() => http.verify());
  it('reads once using the existing endpoint with exact decimal precision and legitimate zero', () => {
    repository.wallet().subscribe(value => expect(value.availablePoints).toBe('9223372036854775807'));
    const request = http.expectOne(`${environment.apiBaseUrl}/customer/loyalty`);
    expect(request.request.method).toBe('GET'); request.flush({ ...wallet(), availablePoints: '9223372036854775807' });
  });
  for (const invalid of [{ recoveryPendingPoints: '1' }, { policyVersion: 'private-future' }, { nextExpiryPoints: '1001', nextExpiryAt: '2027-01-01T00:00:00Z' }, { availablePoints: -1 }, { walletId: '0' }]) {
    it('rejects invalid/unsupported wallet ' + JSON.stringify(invalid), () => {
      let failure: unknown;
      repository.wallet().subscribe({ error: error => { failure = error; } });
      http.expectOne(`${environment.apiBaseUrl}/customer/loyalty`).flush({ ...wallet(), ...invalid });
      expect(failure).toBeInstanceOf(InvalidLoyaltyWalletError);
    });
  }
});
