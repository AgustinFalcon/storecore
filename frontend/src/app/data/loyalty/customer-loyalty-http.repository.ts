import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { catchError, map, Observable, of, throwError } from 'rxjs';
import { environment } from '../../../environments/environment';
import { readApiBody } from '../../core/api/base-response';
import { LoyaltyCommand, LoyaltyOperation, LoyaltyReceipt, LoyaltyWallet, walletFromWire } from '../../domain/loyalty/customer-loyalty';
import { InvalidLoyaltyWalletError } from '../../domain/loyalty/customer-wallet-state';
import { CustomerLoyaltyRepository } from '../../domain/loyalty/customer-loyalty.repository';
@Injectable()
export class CustomerLoyaltyHttpRepository implements CustomerLoyaltyRepository {
  private readonly base = `${environment.apiBaseUrl}/customer/loyalty`;
  constructor(private readonly http: HttpClient) {}
  wallet(): Observable<LoyaltyWallet> { return this.http.get<unknown>(this.base).pipe(map(body => {
    const wallet = walletFromWire(readApiBody<unknown>(body));
    if (!wallet) throw new InvalidLoyaltyWalletError('Wallet no disponible');
    return wallet;
  })); }
  execute(command: LoyaltyCommand): Observable<LoyaltyReceipt> {
    if (!command.known) return throwError(() => new Error('Comando no disponible'));
    const path = command.operation === LoyaltyOperation.Create ? '/reservations' : `/reservations/${command.aggregateId}/commands`;
    return this.http.post<unknown>(this.base + path, command.body, { headers: { 'Idempotency-Key': command.id } }).pipe(
      map(body => LoyaltyReceipt.fromWire(readApiBody<unknown>(body))),
      catchError((error: unknown) => error instanceof HttpErrorResponse && error.status === 409
        ? of(LoyaltyReceipt.fromWire(readApiBody<unknown>(error.error))) : throwError(() => error)),
    );
  }
  recover(command: LoyaltyCommand): Observable<LoyaltyReceipt> {
    if (!command.known) return throwError(() => new Error('Comando no disponible'));
    return this.http.get<unknown>(`${this.base}/commands/${command.id}`).pipe(map(body => LoyaltyReceipt.fromWire(readApiBody<unknown>(body))));
  }
}
