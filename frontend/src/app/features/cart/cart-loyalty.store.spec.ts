import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { Router } from '@angular/router';
import { BehaviorSubject, of, Subject, throwError } from 'rxjs';
import { HttpErrorResponse } from '@angular/common/http';
import { AccessCoordinator } from '../../core/auth/access-coordinator';
import { CustomerSession } from '../../core/auth/customer-session';
import { AccessContext } from '../../domain/access/access-context';
import { AccessState, SessionProbe } from '../../domain/access/session-probe';
import { GetCartUseCase } from '../../domain/cart/use-cases/get-cart.usecase';
import { AddCartLineUseCase } from '../../domain/cart/use-cases/add-cart-line.usecase';
import { CheckoutCartUseCase } from '../../domain/cart/use-cases/checkout-cart.usecase';
import { ListCustomerAddressesUseCase } from '../../domain/customer/use-cases/list-customer-addresses.usecase';
import { LoyaltyCommand, LoyaltyOutcome, LoyaltyReceipt, LoyaltyRecoveryState, ReservationState, walletFromWire } from '../../domain/loyalty/customer-loyalty';
import { ManageCustomerLoyaltyUseCase } from '../../domain/loyalty/customer-loyalty.repository';
import { receipt, wallet } from '../../domain/loyalty/customer-loyalty.fixtures';
import { LoyaltyAttemptJournal } from './loyalty-attempt.journal';
import { CartStore } from './cart.store';

describe('CartStore CUSTOMER quote and reload recovery', () => {
  const actor = { id: '9', email: 'a@example.test', firstName: 'A', lastName: 'A', phone: '' };
  let store: CartStore, session: CustomerSession;
  let loyalty: { wallet: ReturnType<typeof vi.fn>; execute: ReturnType<typeof vi.fn>; recover: ReturnType<typeof vi.fn> };
  const setup = (recover = of(LoyaltyReceipt.Unknown)) => {
    const contexts = new BehaviorSubject(AccessState.resolve(SessionProbe.authenticated(actor,'csrf'),SessionProbe.Anonymous,AccessContext.Customer));
    const accepted = signal(contexts.value); contexts.subscribe(value => accepted.set(value));
    loyalty = { wallet: vi.fn(() => of(walletFromWire(wallet())!)), execute: vi.fn(() => of(LoyaltyReceipt.Unknown)), recover: vi.fn(() => recover) };
    TestBed.configureTestingModule({ providers: [CartStore, { provide: CustomerSession, useValue: session },
      { provide: AccessCoordinator, useValue: { state: accepted, stateChanges$: contexts } },
      { provide: GetCartUseCase, useValue: { execute: () => of(null) } }, { provide: AddCartLineUseCase, useValue: { execute: vi.fn() } },
      { provide: CheckoutCartUseCase, useValue: { execute: vi.fn() } }, { provide: ListCustomerAddressesUseCase, useValue: { execute: () => of([]) } },
      { provide: Router, useValue: { navigate: vi.fn() } }, { provide: ManageCustomerLoyaltyUseCase, useValue: loyalty },
    ] });
    store = TestBed.inject(CartStore);
    store.patchState({ cart: { ...store.snapshot.cart, revision: 'a'.repeat(64) } });
  };
  beforeEach(() => { sessionStorage.clear(); session = new CustomerSession(); session.commit(actor, 'csrf'); });
  const begin = () => {
    const pending = new Subject<LoyaltyReceipt>(); loyalty.execute.mockReturnValue(pending);
    store.quoteLoyalty('100');
    return { pending, command: loyalty.execute.mock.calls.at(-1)![0] as LoyaltyCommand };
  };
  it('journals before POST, deduplicates, then explicitly selects the after reservation', () => {
    setup(); const {pending,command} = begin(); store.quoteLoyalty('100');
    expect(loyalty.execute).toHaveBeenCalledOnce();
    expect(new LoyaltyAttemptJournal().read('9',session.authenticationEpoch()).command?.toJournal()).toEqual(command.toJournal());
    pending.next(LoyaltyReceipt.fromWire({...receipt(), commandId: command.id}));
    expect(store.snapshot.loyaltyRecovery).toBe(LoyaltyRecoveryState.Clear);
    expect(store.snapshot.loyaltySelection.toWire()).toBeNull();
    store.selectLoyalty();
    expect(store.snapshot.loyaltySelection.toWire()?.reservationId).toBe(receipt().after.reservation.reservationId);
  });
  it('retains exact key after lost POST and 404; only manual replay repeats it', () => {
    setup(); const {pending,command} = begin(); pending.error(new HttpErrorResponse({status:0}));
    loyalty.recover.mockReturnValue(throwError(() => new HttpErrorResponse({status:404})));
    store.recoverLoyalty(); store.quoteLoyalty('200'); store.submitCheckout();
    expect(store.snapshot.loyaltyRecovery).toBe(LoyaltyRecoveryState.Missing);
    expect(loyalty.execute).toHaveBeenCalledOnce();
    loyalty.execute.mockReturnValue(of(LoyaltyReceipt.fromWire({...receipt(),commandId:command.id})));
    store.replayLoyalty();
    expect(loyalty.execute.mock.calls[1][0]).toBe(command);
    expect(store.snapshot.loyaltyRecovery).toBe(LoyaltyRecoveryState.Clear);
  });
  it('reload performs only private GET; foreign/corrupt receipts retain the journal', () => {
    const command = LoyaltyCommand.quote(receipt().commandId,'42',{cartFingerprint:'a'.repeat(64),expectedWalletRevision:'7',points:'100'});
    new LoyaltyAttemptJournal().begin('9',session.authenticationEpoch(),command);
    setup(of(LoyaltyReceipt.fromWire({...receipt(),actorId:'10'})));
    expect(loyalty.recover).toHaveBeenCalledOnce(); expect(loyalty.execute).not.toHaveBeenCalled();
    expect(store.snapshot.loyaltyRecovery).toBe(LoyaltyRecoveryState.Corrupt);
    expect(new LoyaltyAttemptJournal().read('9',session.authenticationEpoch()).command?.id).toBe(command.id);
  });
  it('cancels the selected held quote through an exact durable command and clears selection only after receipt', () => {
    setup(); const {pending,command} = begin();
    const created = {...receipt(),commandId:command.id};
    pending.next(LoyaltyReceipt.fromWire(created)); store.selectLoyalty();
    const cancelFlight = new Subject<LoyaltyReceipt>(); loyalty.execute.mockReturnValue(cancelFlight);
    store.cancelLoyalty(); store.cancelLoyalty();
    const cancel = loyalty.execute.mock.calls[1][0] as LoyaltyCommand;
    expect(loyalty.execute).toHaveBeenCalledTimes(2);
    expect(cancel.body).toEqual({operation:'CANCEL',expectedReservationRevision:'0'});
    expect(store.snapshot.loyaltySelection.toWire()).not.toBeNull();
    cancelFlight.next(LoyaltyReceipt.fromWire({...created,commandId:cancel.id,operation:'CANCEL_RESERVATION',aggregateType:'RESERVATION',aggregateId:created.after.reservation.reservationId,before:created.after,after:{...created.after,wallet:{...created.after.wallet,revision:'9',availablePoints:'1000',heldPoints:'0'},reservation:{...created.after.reservation,state:'RELEASED',revision:'1'}}}));
    expect(store.snapshot.loyaltySelection.toWire()).toBeNull();
    expect(store.snapshot.loyaltyRecovery).toBe(LoyaltyRecoveryState.Clear);
  });
  it('adopts the authoritative terminal snapshot and clears a stale selection when cancel is rejected', () => {
    setup(); const {pending,command} = begin();
    const created = {...receipt(),commandId:command.id};
    pending.next(LoyaltyReceipt.fromWire(created)); store.selectLoyalty();
    const cancelFlight = new Subject<LoyaltyReceipt>(); loyalty.execute.mockReturnValue(cancelFlight);
    store.cancelLoyalty();
    const cancel = loyalty.execute.mock.calls[1][0] as LoyaltyCommand;
    const released = {...created.after,reservation:{...created.after.reservation,state:'RELEASED',revision:'1'}};
    cancelFlight.next(LoyaltyReceipt.fromWire({...created,commandId:cancel.id,operation:'CANCEL_RESERVATION',aggregateType:'RESERVATION',aggregateId:created.after.reservation.reservationId,outcome:LoyaltyOutcome.InvalidState.wire,originalHttpStatus:'409',before:released,after:released}));
    expect(store.snapshot.loyaltyReservation?.state).toBe(ReservationState.Released);
    expect(store.snapshot.loyaltySelection.toWire()).toBeNull();
    expect(store.snapshot.loyaltyRecovery).toBe(LoyaltyRecoveryState.Clear);
  });
  it('recovers a committed quote after reload without posting and keeps selection explicit', () => {
    const command = LoyaltyCommand.quote(receipt().commandId,'42',{cartFingerprint:'a'.repeat(64),expectedWalletRevision:'7',points:'100'});
    new LoyaltyAttemptJournal().begin('9',session.authenticationEpoch(),command);
    setup(of(LoyaltyReceipt.fromWire(receipt())));
    expect(loyalty.recover).toHaveBeenCalledOnce(); expect(loyalty.execute).not.toHaveBeenCalled();
    expect(store.snapshot.loyaltyRecovery).toBe(LoyaltyRecoveryState.Clear);
    expect(store.snapshot.loyaltySelection.toWire()).toBeNull();
    store.selectLoyalty(); expect(store.snapshot.loyaltySelection.toWire()).not.toBeNull();
  });
  it('clears an older explicit selection when a newer quote replaces the visible reservation', () => {
    setup(); const first = begin();
    first.pending.next(LoyaltyReceipt.fromWire({ ...receipt(), commandId: first.command.id }));
    store.selectLoyalty();
    expect(store.snapshot.loyaltySelection.toWire()).not.toBeNull();
    const second = begin();
    const replacementId = '33333333-3333-4333-8333-333333333333';
    const replacement = LoyaltyReceipt.fromWire({ ...receipt(), commandId: second.command.id, after: { ...receipt().after, reservation: { ...receipt().after.reservation, reservationId: replacementId } } });
    expect(replacement.known).toBe(true);
    second.pending.next(replacement);
    expect(store.snapshot.loyaltyReservation?.id).toBe(replacementId);
    expect(store.snapshot.loyaltySelection.toWire()).toBeNull();
  });
  it.each(['logout','same actor','other actor'])('discards late quote after %s and invalidates durable intent', change => {
    setup(); const {pending,command} = begin();
    if (change === 'logout') session.clear();
    else if (change === 'same actor') session.beginAuthenticationEpoch();
    else session.commit({...actor,id:'10'},'csrf-b');
    pending.next(LoyaltyReceipt.fromWire({...receipt(),commandId:command.id}));
    expect(store.snapshot.loyaltyReservation).toBeNull();
    expect(store.snapshot.loyaltyCommand).toBeNull();
    expect(sessionStorage.getItem('sc:customer-loyalty-attempt:v1')).toBeNull();
  });
});
