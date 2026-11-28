import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { Router } from '@angular/router';
import { BehaviorSubject, of, Subject } from 'rxjs';
import { CustomerSession } from '../../core/auth/customer-session';
import { AccessCoordinator } from '../../core/auth/access-coordinator';
import { AccessState, SessionProbe } from '../../domain/access/session-probe';
import { AccessContext } from '../../domain/access/access-context';
import { Cart, CheckoutReceipt } from '../../domain/cart/cart.entity';
import { CartCurrency } from '../../domain/cart/cart-currency';
import { DeliveryMode, DeliveryQuote } from '../../domain/cart/delivery';
import { CheckoutLoyaltySelection } from '../../domain/cart/checkout-loyalty-selection';
import { CheckoutAttemptState } from '../../domain/cart/checkout-attempt-state';
import { GetCartUseCase } from '../../domain/cart/use-cases/get-cart.usecase';
import { AddCartLineUseCase } from '../../domain/cart/use-cases/add-cart-line.usecase';
import { CheckoutCartUseCase } from '../../domain/cart/use-cases/checkout-cart.usecase';
import { ListCustomerAddressesUseCase } from '../../domain/customer/use-cases/list-customer-addresses.usecase';
import { OrderStatus, PaymentStatus } from '../../domain/order/commerce-states';
import { UserRole } from '../../domain/user/user-role';
import { CartStore } from './cart.store';
import { CheckoutAttemptJournal } from './checkout-attempt.journal';
import { AddressReadState } from '../../domain/customer/address-read-state';

const actor = { id: '9', email: 'a@example.test', firstName: 'A', lastName: 'B', phone: '' };
const pickup = DeliveryQuote.fromWire({mode:'PICKUP',label:'Retiro',cost:0,currency:'ARS',minDays:1,maxDays:2,requiresAddress:false,configurationVersion:7,destination:'Local',instructions:'Retirar'});
const cart: Cart = {revision:'a'.repeat(64),currency:CartCurrency.Ars,deliveryOptions:[pickup],lines:[{sku:'sku',name:'Item',quantity:1,originalUnitPrice:10,effectiveUnitPrice:10,discountAmount:0,offerRef:null,campaignRef:null}]};
const receipt: CheckoutReceipt = {orderId:'42',paymentStatus:PaymentStatus.Pending,orderStatus:OrderStatus.PendingPayment};
describe('CartStore durable checkout recovery', () => {
  let session: CustomerSession, store: CartStore, execute: ReturnType<typeof vi.fn>, navigate: ReturnType<typeof vi.fn>, contexts: BehaviorSubject<AccessState>;
  const setup = () => {
    contexts = new BehaviorSubject(AccessState.resolve(SessionProbe.authenticated(actor,'csrf'),SessionProbe.Anonymous,AccessContext.Customer));
    const accepted=signal(contexts.value); contexts.subscribe(value=>accepted.set(value));
    execute=vi.fn(()=>new Subject<CheckoutReceipt>()); navigate=vi.fn();
    TestBed.configureTestingModule({providers:[CartStore,{provide:CustomerSession,useValue:session},{provide:AccessCoordinator,useValue:{state:accepted,stateChanges$:contexts}},
      {provide:GetCartUseCase,useValue:{execute:()=>of(cart)}},{provide:AddCartLineUseCase,useValue:{execute:vi.fn()}},
      {provide:CheckoutCartUseCase,useValue:{execute}},{provide:ListCustomerAddressesUseCase,useValue:{execute:()=>of([])}},{provide:Router,useValue:{navigate}}]});
    store=TestBed.inject(CartStore);
  };
  beforeEach(()=>{sessionStorage.clear();session=new CustomerSession();session.commit(actor,'csrf');});
  it.each([CheckoutLoyaltySelection.None,CheckoutLoyaltySelection.fromWire({reservationId:'11111111-1111-4111-8111-111111111111',expectedReservationRevision:'9223372036854775807'})])('reload waits for manual exact retry, even with an empty cart', selection=>{
    setup();store.load();store.setDeliveryMode(DeliveryMode.Pickup);store.setLoyaltySelection(selection);store.submitCheckout();store.submitCheckout();
    expect(execute).toHaveBeenCalledOnce(); const original=execute.mock.calls[0][0];
    expect(new CheckoutAttemptJournal().read(actor.id,session.authenticationEpoch()).command).toEqual(original);
    TestBed.resetTestingModule();setup();
    expect(execute).not.toHaveBeenCalled();expect(store.snapshot.checkoutAttemptState).toBe(CheckoutAttemptState.Retryable);
    store.setLoyaltySelection(CheckoutLoyaltySelection.None);store.setDeliveryMode(DeliveryMode.LocalDelivery);store.setAddressId('new');
    execute.mockReturnValue(of(receipt));store.submitCheckout();
    expect(execute).toHaveBeenCalledOnce();expect(execute.mock.calls[0][0]).toEqual(original);
    expect(navigate).toHaveBeenCalledOnce();expect(new CheckoutAttemptJournal().read(actor.id,session.authenticationEpoch()).state).toBe(CheckoutAttemptState.Idle);
  });
  it('corrupt journal blocks checkout and loyalty commands without generating replacement intent',()=>{
    sessionStorage.setItem('sc:customer-checkout-attempt:v1','{');setup();store.load();store.setDeliveryMode(DeliveryMode.Pickup);store.submitCheckout();
    expect(store.snapshot.checkoutAttemptState).toBe(CheckoutAttemptState.Unknown);expect(execute).not.toHaveBeenCalled();
    expect(sessionStorage.getItem('sc:customer-checkout-attempt:v1')).toBe('{');
  });
  it('keeps a lost response command through read refreshes and blocks edits before manual retry',()=>{
    setup();const pending=new Subject<CheckoutReceipt>();execute.mockReturnValue(pending);store.load();store.setDeliveryMode(DeliveryMode.Pickup);store.submitCheckout();
    const command=execute.mock.calls[0][0];pending.error(new Error('response lost'));
    store.load();store.setDeliveryMode(DeliveryMode.LocalDelivery);store.setAddressId('changed');store.add({sku:'different',quantity:2});store.setLoyaltySelection(CheckoutLoyaltySelection.Unknown);
    expect(store.snapshot.attemptCommand).toBe(command);expect(store.snapshot.idempotencyKey).toBe(command.idempotencyKey);
    expect(store.snapshot.loyaltySelection).toBe(command.loyaltyReservation);
    execute.mockReturnValue(of(receipt));store.submitCheckout();expect(execute.mock.calls[1][0]).toBe(command);
  });
  it('reload preserves exact delivery, address revision and configuration for a local delivery retry',()=>{
    setup();store.load();
    const delivery=DeliveryQuote.fromWire({mode:'LOCAL_DELIVERY',label:'Entrega',cost:20,currency:'ARS',minDays:1,maxDays:2,requiresAddress:true,configurationVersion:19,destination:null,instructions:null});
    store.patchState({deliveryQuote:delivery,addressId:'42',addressReadState:AddressReadState.Ready,
      addresses:[{id:'42',revision:'2026-11-28T15:00:00.123456Z',street:'Street',number:'1',city:'City',province:'Province',postalCode:'1000',isDefault:true}]});
    store.submitCheckout();const command=execute.mock.calls[0][0];
    TestBed.resetTestingModule();setup();store.submitCheckout();
    expect(execute).toHaveBeenCalledOnce();expect(execute.mock.calls[0][0]).toEqual(command);
    expect(execute.mock.calls[0][0]).toMatchObject({addressId:'42',addressRevision:'2026-11-28T15:00:00.123456Z',deliveryConfigurationVersion:19,deliveryMode:DeliveryMode.LocalDelivery});
  });
  it('retains the durable command after an unknown or missing checkout response',()=>{
    setup();const pending=new Subject<CheckoutReceipt>();execute.mockReturnValue(pending);store.load();store.setDeliveryMode(DeliveryMode.Pickup);store.submitCheckout();
    const command=execute.mock.calls[0][0];pending.error({status:404});
    expect(new CheckoutAttemptJournal().read(actor.id,session.authenticationEpoch()).command).toEqual(command);
    expect(store.snapshot.checkoutAttemptState).toBe(CheckoutAttemptState.Retryable);
  });
  it('does not publish a URL or navigate if the persisted command becomes corrupt during the request',()=>{
    setup();const pending=new Subject<CheckoutReceipt>();execute.mockReturnValue(pending);store.load();store.setDeliveryMode(DeliveryMode.Pickup);store.submitCheckout();
    sessionStorage.setItem('sc:customer-checkout-attempt:v1','{');pending.next(receipt);
    expect(store.snapshot.checkoutAttemptState).toBe(CheckoutAttemptState.Unknown);expect(navigate).not.toHaveBeenCalled();expect(store.snapshot.receipt).toBeNull();
  });
  it('does not send a command when durable storage cannot be written',()=>{
    setup();store.load();store.setDeliveryMode(DeliveryMode.Pickup);
    const spy=vi.spyOn(Storage.prototype,'setItem').mockImplementation(()=>{throw new Error('denied');});store.submitCheckout();spy.mockRestore();
    expect(execute).not.toHaveBeenCalled();expect(store.snapshot.checkoutAttemptState).toBe(CheckoutAttemptState.Unknown);
  });
  it('retains CUSTOMER intent when access context is temporarily unavailable',()=>{
    setup();store.load();store.setDeliveryMode(DeliveryMode.Pickup);store.submitCheckout();const command=execute.mock.calls[0][0];
    const user = SessionProbe.authenticated({id:'99',roles:[UserRole.Operator]},'user-csrf');
    contexts.next(AccessState.resolve(SessionProbe.authenticated(actor,'csrf'),user,AccessContext.User));
    expect(store.authority().canMutate).toBe(false);store.submitCheckout();
    expect(execute).toHaveBeenCalledOnce();
    expect(new CheckoutAttemptJournal().read(actor.id,session.authenticationEpoch()).command).toEqual(command);
    contexts.next(AccessState.resolve(SessionProbe.authenticated(actor,'csrf'),user,AccessContext.Customer));
    expect(store.authority().canMutate).toBe(true);
    expect(store.snapshot.attemptCommand).toEqual(command);
  });
  it.each(['logout','same actor','other actor'])('invalidates the journal and late checkout after %s',change=>{
    setup();const pending=new Subject<CheckoutReceipt>();execute.mockReturnValue(pending);store.load();store.setDeliveryMode(DeliveryMode.Pickup);store.submitCheckout();
    if(change==='logout')session.clear();else if(change==='same actor')session.beginAuthenticationEpoch();else session.commit({...actor,id:'10'},'new-csrf');
    pending.next(receipt);expect(navigate).not.toHaveBeenCalled();expect(store.snapshot.receipt).toBeNull();
    expect(sessionStorage.getItem('sc:customer-checkout-attempt:v1')).toBeNull();
  });
});
