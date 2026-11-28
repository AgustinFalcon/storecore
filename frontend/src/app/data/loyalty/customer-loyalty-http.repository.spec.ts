import { HttpClient, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { CustomerLoyaltyHttpRepository } from './customer-loyalty-http.repository';
import { LoyaltyCommand } from '../../domain/loyalty/customer-loyalty';
import { commandId, receipt } from '../../domain/loyalty/customer-loyalty.fixtures';
import { environment } from '../../../environments/environment';
describe('CUSTOMER loyalty HTTP repository', () => {
  let http: HttpTestingController, repository: CustomerLoyaltyHttpRepository;
  beforeEach(() => { TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] }); http = TestBed.inject(HttpTestingController); repository = new CustomerLoyaltyHttpRepository(TestBed.inject(HttpClient)); });
  afterEach(() => http.verify());
  const command = () => LoyaltyCommand.quote(commandId, '42', { cartFingerprint: 'a'.repeat(64), expectedWalletRevision: '7', points: '100' });
  it('sends exact quote body and key, maps durable 409 receipts without retry', () => {
    repository.execute(command()).subscribe(result => expect(result.known).toBe(true));
    const request = http.expectOne(`${environment.apiBaseUrl}/customer/loyalty/reservations`);
    expect(request.request.body).toEqual(command().body);
    expect(request.request.headers.get('Idempotency-Key')).toBe(commandId);
    const rejected = receipt();
    request.flush({ ...rejected, outcome: 'REVISION_CONFLICT', originalHttpStatus: '409', after: rejected.before }, { status: 409, statusText: 'Conflict' });
  });
  it('recovers privately via GET and propagates foreign/missing 404 without POST', () => {
    let status = 0;
    repository.recover(command()).subscribe({ error: error => status = error.status });
    const request = http.expectOne(`${environment.apiBaseUrl}/customer/loyalty/commands/${commandId}`);
    expect(request.request.method).toBe('GET');
    request.flush({}, { status: 404, statusText: 'Not Found' });
    expect(status).toBe(404);
  });
});
