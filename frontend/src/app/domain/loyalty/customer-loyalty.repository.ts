import { Observable } from 'rxjs';
import { LoyaltyCommand, LoyaltyReceipt, LoyaltyWallet } from './customer-loyalty';
export interface CustomerLoyaltyRepository {
  wallet(): Observable<LoyaltyWallet>;
  execute(command: LoyaltyCommand): Observable<LoyaltyReceipt>;
  recover(command: LoyaltyCommand): Observable<LoyaltyReceipt>;
}
export class ManageCustomerLoyaltyUseCase {
  constructor(private readonly repository: CustomerLoyaltyRepository) {}
  wallet(): Observable<LoyaltyWallet> { return this.repository.wallet(); }
  execute(command: LoyaltyCommand): Observable<LoyaltyReceipt> { return this.repository.execute(command); }
  recover(command: LoyaltyCommand): Observable<LoyaltyReceipt> { return this.repository.recover(command); }
}
