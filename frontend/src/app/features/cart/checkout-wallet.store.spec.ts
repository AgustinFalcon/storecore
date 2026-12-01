import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { BehaviorSubject, Subject, of, throwError } from 'rxjs';
import { CustomerSession } from '../../core/auth/customer-session';
import { AccessCoordinator } from '../../core/auth/access-coordinator';
import { AccessContext } from '../../domain/access/access-context';
import { AccessState, SessionProbe } from '../../domain/access/session-probe';
import { ManageCustomerLoyaltyUseCase } from '../../domain/loyalty/customer-loyalty.repository';
import { LoyaltyWallet, walletFromWire } from '../../domain/loyalty/customer-loyalty';
import { wallet } from '../../domain/loyalty/customer-loyalty.fixtures';
import { WalletReadState } from '../../domain/loyalty/wallet-read-state';
import { CheckoutWalletStore } from './checkout-wallet.store';

describe('checkout wallet read isolation', () => {
  const actor = {id:'9',email:'buyer@example.test',firstName:'Buyer',lastName:'Test',phone:''};
  let session: CustomerSession;
  let contexts: BehaviorSubject<AccessState>;
  const request = vi.fn();
  const ready = () => AccessState.resolve(SessionProbe.authenticated(actor,'csrf'),SessionProbe.Anonymous,AccessContext.Customer);
  const setup = () => {
    session = new CustomerSession(); session.commit(actor,'csrf');
    contexts = new BehaviorSubject(ready());
    const state = signal(contexts.value); contexts.subscribe(value => state.set(value));
    TestBed.configureTestingModule({providers:[CheckoutWalletStore,{provide:CustomerSession,useValue:session},
      {provide:AccessCoordinator,useValue:{state,stateChanges$:contexts}},
      {provide:ManageCustomerLoyaltyUseCase,useValue:{wallet:request}}]});
    return TestBed.inject(CheckoutWalletStore);
  };
  beforeEach(() => {sessionStorage.clear(); request.mockReset();});
  it('loads once and clears prior data during refresh or failure, without inventing zero', () => {
    request.mockReturnValue(of(walletFromWire(wallet())!)); const store=setup();
    expect(request).toHaveBeenCalledOnce(); expect(store.snapshot.wallet?.availablePoints).toBe('1000');
    const pending=new Subject<LoyaltyWallet>(); request.mockReturnValue(pending);store.refresh();store.refresh();
    expect(request).toHaveBeenCalledTimes(2);expect(store.snapshot.state).toBe(WalletReadState.Loading);expect(store.snapshot.wallet).toBeNull();
    pending.error(new Error('private server details'));expect(store.snapshot.state).toBe(WalletReadState.Unavailable);expect(store.snapshot.wallet).toBeNull();
    request.mockReturnValue(of(walletFromWire({...wallet(),availablePoints:'0'})!));store.refresh();expect(store.snapshot.wallet?.availablePoints).toBe('0');
  });
  it('cancels pending reads and clears completed balance across context, epoch and logout', () => {
    const old=new Subject<LoyaltyWallet>();request.mockReturnValue(old);const store=setup();
    contexts.next(AccessState.Indeterminate);
    old.next(walletFromWire(wallet())!);expect(store.snapshot.wallet).toBeNull();expect(store.snapshot.state).toBe(WalletReadState.Unknown);
    request.mockReturnValue(of(walletFromWire(wallet())!));contexts.next(ready());expect(store.snapshot.wallet).not.toBeNull();
    request.mockReturnValue(throwError(()=>new Error('unavailable')));session.beginAuthenticationEpoch();expect(store.snapshot.wallet).toBeNull();
    session.clear();store.refresh();expect(store.snapshot.state).toBe(WalletReadState.Unknown);expect(store.snapshot.wallet).toBeNull();
  });
  it('does not publish a previous principal response over a new authorized read', () => {
    const old=new Subject<LoyaltyWallet>();request.mockReturnValue(old);const store=setup();
    request.mockReturnValue(of(walletFromWire({...wallet(),availablePoints:'17'})!));
    session.commit({...actor,id:'10'},'csrf-new');
    contexts.next(AccessState.resolve(SessionProbe.authenticated({...actor,id:'10'},'csrf-new'),SessionProbe.Anonymous,AccessContext.Customer));
    old.next(walletFromWire(wallet())!);expect(store.snapshot.wallet?.availablePoints).toBe('17');
  });
  it('fails unknown read states closed',()=>expect(WalletReadState.fromWire('future')).toBe(WalletReadState.Unknown));
});
