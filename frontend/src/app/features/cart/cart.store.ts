import { LoyaltyCommand, LoyaltyOperation, LoyaltyOutcome, LoyaltyReceipt, LoyaltyRecoveryState, LoyaltyReservation, decimal } from '../../domain/loyalty/customer-loyalty';
import { ManageCustomerLoyaltyUseCase } from '../../domain/loyalty/customer-loyalty.repository';
import { LoyaltyAttemptJournal } from './loyalty-attempt.journal';
import { CheckoutAttemptJournal } from './checkout-attempt.journal';
import { CheckoutLoyaltySelection } from '../../domain/cart/checkout-loyalty-selection';
import { checkoutTotal, DeliveryMode, DeliveryQuote } from '../../domain/cart/delivery';
import { HttpErrorResponse } from '@angular/common/http';
import { computed, Injectable, Optional } from '@angular/core';
import { Router } from '@angular/router';
import { ComponentStore } from '@ngrx/component-store';
import { tapResponse } from '@ngrx/operators';
import { filter, map, merge, Subject, switchMap, takeUntil, tap } from 'rxjs';
import { AccessCoordinator } from '../../core/auth/access-coordinator';
import { CustomerSession } from '../../core/auth/customer-session';
import { AccessContext } from '../../domain/access/access-context';
import { CustomerCartAccess } from '../../domain/cart/customer-cart-access';
import { CartFailureKind } from '../../domain/cart/cart-failure-kind';
import { CheckoutAttemptState } from '../../domain/cart/checkout-attempt-state';
import { AddressReadState } from '../../domain/customer/address-read-state';
export { CartFailureKind } from '../../domain/cart/cart-failure-kind';
import { getApiErrorCode, getApiErrorMessage } from '../../core/api/http-error.util';
import { ApiErrorCode } from '../../core/api/api-error-code';
import { environment } from '../../../environments/environment';
import { Cart, CheckoutCommand, CheckoutReceipt } from '../../domain/cart/cart.entity';
import { CartLineMutationOutcome, SetCartLineCommand } from '../../domain/cart/cart-line-mutation-outcome';
import { CartCurrency } from '../../domain/cart/cart-currency';
import { AddCartLineUseCase } from '../../domain/cart/use-cases/add-cart-line.usecase';
import { CheckoutCartUseCase } from '../../domain/cart/use-cases/checkout-cart.usecase';
import { GetCartUseCase } from '../../domain/cart/use-cases/get-cart.usecase';
import { CustomerAddress } from '../../domain/customer/customer.entity';
import { ListCustomerAddressesUseCase } from '../../domain/customer/use-cases/list-customer-addresses.usecase';

export interface CartState {
  readonly loyaltyRecovery?: LoyaltyRecoveryState;
  readonly loyaltyReservation?: LoyaltyReservation | null;
  readonly loyaltyCommand?: LoyaltyCommand | null;
  readonly loyaltyMessage?: string;
  readonly loyaltySelection: CheckoutLoyaltySelection;
  readonly deliveryQuote: DeliveryQuote;
  readonly attemptCommand: CheckoutCommand | null;
  readonly attemptAddress: CustomerAddress | null;
  readonly attemptLines?: Cart['lines'] | null;
  readonly loading: boolean;
  readonly errorMessage: string;
  readonly cart: Cart;
  readonly addresses: readonly CustomerAddress[];
  readonly addressId: string;
  readonly idempotencyKey: string;
  readonly receipt: CheckoutReceipt | null;
  readonly failureKind: CartFailureKind;
  readonly addressReadState: AddressReadState;
  readonly addressErrorMessage: string;
  readonly checkoutAttemptState: CheckoutAttemptState;
  readonly checkoutErrorMessage: string;
}

const initialState = (): CartState => ({
  loyaltyRecovery: LoyaltyRecoveryState.Clear, loyaltyReservation: null, loyaltyCommand: null, loyaltyMessage: '',
  loyaltySelection: CheckoutLoyaltySelection.None,
  deliveryQuote: DeliveryQuote.Unknown, attemptCommand: null, attemptAddress: null, attemptLines: null,
  loading: false,
  errorMessage: '',
  cart: { revision: '', lines: [], currency: CartCurrency.Unknown },
  addresses: [],
  addressId: '',
  idempotencyKey: crypto.randomUUID(),
  receipt: null,
  failureKind: CartFailureKind.None,
  addressReadState: AddressReadState.Idle,
  addressErrorMessage: '',
  checkoutAttemptState: CheckoutAttemptState.Idle,
  checkoutErrorMessage: '',
});

@Injectable({ providedIn: 'root' })
export class CartStore extends ComponentStore<CartState> {
  readonly authority = computed(() => CustomerCartAccess.resolve(this.access.state(), this.customer.actorIdentity()));
  private loyaltySequence = 0;
  private actor: string | null = null;
  private customerPrincipal: string | null = null;
  private authenticationEpoch: string | null = null;
  private checkoutRequestSequence = 0;
  private cartRequestGeneration = 0;
  private addressRequestGeneration = 0;
  private currencyRevoked = false;
  private readonly cancelActorWork = new Subject<void>();
  constructor(
    private readonly getCart: GetCartUseCase,
    private readonly addLine: AddCartLineUseCase,
    private readonly checkout: CheckoutCartUseCase,
    private readonly listAddresses: ListCustomerAddressesUseCase,
    private readonly router: Router,
    private readonly customer: CustomerSession,
    private readonly access: AccessCoordinator,
    @Optional() private readonly loyalty: ManageCustomerLoyaltyUseCase | null = null,
    private readonly loyaltyJournal: LoyaltyAttemptJournal = new LoyaltyAttemptJournal(),
    private readonly checkoutJournal: CheckoutAttemptJournal = new CheckoutAttemptJournal(),
  ) {
    super(initialState());
    merge(this.customer.actorChanges$, this.customer.authenticationChanges$, this.access.stateChanges$).pipe(takeUntil(this.destroy$)).subscribe(() => {
      const actor = this.authority().canMutate ? this.customer.actorIdentity() : null;
      const epoch = this.customer.authenticationEpoch();
      if (actor === this.actor && epoch === this.authenticationEpoch) return;
      const principal = this.customer.actorIdentity();
      const changedIdentity = this.customerPrincipal !== null && this.customerPrincipal !== principal
        || this.authenticationEpoch !== null && this.authenticationEpoch !== epoch;
      if (changedIdentity) { this.loyaltyJournal.invalidate(); this.checkoutJournal.invalidate(); }
      this.customerPrincipal = principal;
      this.actor = actor;
      this.authenticationEpoch = epoch;
      this.checkoutRequestSequence++;
      this.cartRequestGeneration += 1;
      this.addressRequestGeneration += 1;
      this.currencyRevoked = false;
      this.cancelActorWork.next();
      this.setState(initialState());
      if (actor !== null) {
        const recovered = this.checkoutJournal.read(actor, epoch);
        this.patchState({ checkoutAttemptState: recovered.state, attemptCommand: recovered.command,
          ...(recovered.command ? { idempotencyKey: recovered.command.idempotencyKey, loyaltySelection: recovered.command.loyaltyReservation,
            addressId: recovered.command.addressId ?? '', cart: { ...this.snapshot.cart, currency: recovered.command.currency } } : {}),
          checkoutErrorMessage: recovered.state === CheckoutAttemptState.Unknown ? 'No se pudo verificar el intento de pago guardado.'
            : recovered.command ? 'Hay un pago sin respuesta confirmada. Podés reintentar exactamente el mismo pago.' : '',
        });
      }
      if (actor !== null && this.loyalty && decimal(actor, true)) {
        const recovered = this.loyaltyJournal.read(actor, epoch);
        this.patchState({ loyaltyRecovery: recovered.state, loyaltyCommand: recovered.command });
        if (recovered.command) this.recoverLoyalty();
      }
    });
  }

  get snapshot(): CartState {
    return this.get((s) => s);
  }

  readonly loading$ = this.select((s) => s.loading);
  readonly errorMessage$ = this.select((s) => s.errorMessage);
  readonly cart$ = this.select((s) => s.cart);
  readonly addresses$ = this.select((s) => s.addresses);
  readonly receipt$ = this.select((s) => s.receipt);
  readonly empty$ = this.select((s) => !s.loading && s.cart.lines.length === 0);
  readonly canPay$ = this.select((s) => !s.loyaltyRecovery?.blocksNewCommand && s.loyaltySelection.known && s.checkoutAttemptState === CheckoutAttemptState.Idle && s.failureKind === CartFailureKind.None && !s.loading && s.cart.lines.length > 0 && deliverySelectionReady(s) && s.cart.currency.canCheckout);
  readonly viewState$ = this.select((s) => s);

  readonly setLoyaltySelection = this.updater((state, selection: CheckoutLoyaltySelection) => {
    if (state.loyaltyRecovery?.blocksNewCommand || state.attemptCommand || state.checkoutAttemptState !== CheckoutAttemptState.Idle) return state;
    return { ...state, loyaltySelection: selection };
  });

  private readonly selectDelivery = this.updater((s, mode: DeliveryMode) => {
    if (s.loyaltyRecovery?.blocksNewCommand || this.checkoutIntentLocked(s)) return s;
    const quote = s.cart.deliveryOptions?.find(option => option.mode === mode) ?? DeliveryQuote.Unknown;
    if (quote.same(s.deliveryQuote)) return s;
    return { ...s, ...this.newCheckoutAttempt(), deliveryQuote: quote };
  });

  setDeliveryMode(mode: DeliveryMode): void {
    if (this.snapshot.checkoutAttemptState.inFlight) return;
    this.selectDelivery(mode);
    if (mode.requiresAddress && this.snapshot.addressReadState !== AddressReadState.Ready) this.loadAddresses();
  }
  readonly setAddressId = this.updater((s, addressId: string) => {
    if (s.loyaltyRecovery?.blocksNewCommand || this.checkoutIntentLocked(s)) return s;
    const valid = s.addressReadState === AddressReadState.Ready && s.addresses.some((address) => address.id === addressId);
    const opensAttempt = valid && addressId !== s.addressId
      && (s.checkoutAttemptState === CheckoutAttemptState.Retryable
        || s.checkoutAttemptState === CheckoutAttemptState.ProductUnavailable
        || s.checkoutAttemptState === CheckoutAttemptState.Succeeded);
    return { ...s, ...(opensAttempt ? this.newCheckoutAttempt() : {}), addressId: valid ? addressId : '' };
  });
  readonly load = this.effect<void>((trigger$) =>
    trigger$.pipe(
      filter(() => this.actor !== null),
      map(() => this.beginCartRequest(true)),
      tap(() => this.patchState({
        loading: true,
        errorMessage: '',
        failureKind: this.snapshot.failureKind === CartFailureKind.CurrencyUnavailable
          ? CartFailureKind.CurrencyUnavailable
          : CartFailureKind.None,
      })),
      switchMap((request) =>
        this.getCart.execute().pipe(
          takeUntil(this.cancelActorWork),
          tapResponse({
            next: (cart) => this.acceptCartResponse(request, cart),
            error: (err: unknown) => this.acceptCartError(request.generation, err),
          }),
        ),
      ),
    ),
  );

  ensureLoaded(): void {
    if (!this.snapshot.loading) this.load();
  }

  readonly loadAddresses = this.effect<void>((trigger$) =>
    trigger$.pipe(
      filter(() => this.actor !== null),
      map(() => ++this.addressRequestGeneration),
      tap(() => this.patchState({ addressReadState: AddressReadState.Loading, addressErrorMessage: '' })),
      switchMap((generation) =>
        this.listAddresses.execute().pipe(
          takeUntil(this.cancelActorWork),
          tapResponse({
            next: (addresses) => {
              if (generation !== this.addressRequestGeneration) return;
              this.patchState({
                addresses,
                addressReadState: addresses.length > 0 ? AddressReadState.Ready : AddressReadState.Empty,
                addressId: this.snapshot.attemptCommand ? this.snapshot.addressId : addresses.some((address) => address.id === this.snapshot.addressId) ? this.snapshot.addressId : addresses[0]?.id ?? '',
              });
            },
            error: (err: unknown) => {
              if (generation !== this.addressRequestGeneration) return;
              this.patchState({ addressReadState: AddressReadState.Error, addressErrorMessage: getApiErrorMessage(err) });
            },
          }),
        ),
      ),
    ),
  );

  readonly add = this.effect<SetCartLineCommand>((line$) =>
    line$.pipe(
      filter(() => this.actor !== null && !this.checkoutIntentLocked(this.snapshot)),
      map((line) => ({ line, actor: this.actor, request: this.beginCartRequest(false) })),
      tap(() => this.patchState({
        loading: true,
        errorMessage: '',
        failureKind: this.snapshot.failureKind === CartFailureKind.CurrencyUnavailable
          ? CartFailureKind.CurrencyUnavailable
          : CartFailureKind.None,
      })),
      switchMap(({ line, actor, request }) =>
        this.addLine.execute(line.sku, line.quantity).pipe(
          takeUntil(this.cancelActorWork),
          tapResponse({
            next: (cart) => {
              const accepted = this.acceptCartResponse(request, cart);
              if (actor === this.actor) {
                line.report?.(CartLineMutationOutcome.Accepted);
                if (accepted && !this.snapshot.checkoutAttemptState.inFlight) this.patchState(this.newCheckoutAttempt());
              }
            },
            error: (err: unknown) => {
              this.acceptCartError(request.generation, err);
              if (actor === this.actor) line.report?.(err instanceof HttpErrorResponse && err.status >= 400 && err.status < 500
                ? CartLineMutationOutcome.Rejected : CartLineMutationOutcome.OutcomeUnknown);
            },
          }),
        ),
      ),
    ),
  );

  readonly submitCheckout = this.effect<void>((trigger$) =>
    trigger$.pipe(
      filter(() => this.actor !== null),
      filter(() => !this.snapshot.loyaltyRecovery?.blocksNewCommand && this.snapshot.loyaltySelection.known && this.snapshot.cart.currency.canCheckout
        && (this.snapshot.checkoutAttemptState.paymentRetry && !!this.snapshot.attemptCommand?.loyaltyReservation.known
          || this.snapshot.checkoutAttemptState === CheckoutAttemptState.Idle && deliverySelectionReady(this.snapshot)
            && this.snapshot.cart.lines.length > 0 && !this.snapshot.loading && this.snapshot.failureKind === CartFailureKind.None)),
      tap(() => {
        this.cartRequestGeneration++;
        this.addressRequestGeneration++;
        const state = this.snapshot;
        const command: CheckoutCommand = state.attemptCommand ?? {
          loyaltyReservation: state.loyaltySelection,
          idempotencyKey: state.idempotencyKey, currency: state.cart.currency, cartRevision: state.cart.revision,
          deliveryMode: state.deliveryQuote.mode, deliveryConfigurationVersion: state.deliveryQuote.configurationVersion,
          addressId: state.deliveryQuote.requiresAddress ? state.addressId : null,
          addressRevision: state.deliveryQuote.requiresAddress ? state.addresses.find(address => address.id === state.addressId)?.revision ?? null : null,
        };
        const durable = state.attemptCommand
          ? this.checkoutJournal.matches(this.actor!, this.authenticationEpoch!, command)
          : this.checkoutJournal.begin(this.actor!, this.authenticationEpoch!, command);
        if (!durable) {
          this.patchState({ checkoutAttemptState: CheckoutAttemptState.Unknown, checkoutErrorMessage: 'No se pudo verificar y guardar el intento de pago.' });
          return;
        }
        this.patchState({ loading: false, addressReadState: state.addressReadState === AddressReadState.Loading ? AddressReadState.Idle : state.addressReadState, checkoutAttemptState: CheckoutAttemptState.Pending, checkoutErrorMessage: '', attemptCommand: command,
          attemptLines: state.attemptCommand ? state.attemptLines : state.cart.lines.map(line => ({...line})),
          attemptAddress: state.attemptCommand ? state.attemptAddress : state.addresses.find(address => address.id === command.addressId) ?? null });
      }),
      filter(() => this.snapshot.checkoutAttemptState === CheckoutAttemptState.Pending),
      map(() => ({ sequence: ++this.checkoutRequestSequence, epoch: this.authenticationEpoch, actor: this.actor })),
      switchMap((request) =>
        this.checkout
          .execute(this.snapshot.attemptCommand!)
          .pipe(
            takeUntil(this.cancelActorWork),
            tapResponse({
              next: (receipt) => {
                if (!this.acceptsCheckout(request)) return;
                if (!this.checkoutJournal.release(request.actor!, request.epoch!, this.snapshot.attemptCommand!)) {
                  this.patchState({ checkoutAttemptState: CheckoutAttemptState.Unknown, checkoutErrorMessage: 'No se pudo cerrar el intento de pago guardado.' });
                  return;
                }
                this.patchState({ receipt, idempotencyKey: crypto.randomUUID(), checkoutAttemptState: CheckoutAttemptState.Succeeded, checkoutErrorMessage: '' });
                const checkoutUrl = receipt.checkoutUrl ?? null;
                if (this.isAllowlistedCheckoutUrl(checkoutUrl)) {
                  window.location.assign(checkoutUrl);
                  return;
                }
                void this.router.navigate(['/checkout/result', receipt.orderId]);
              },
              error: (err: unknown) => {
                if (!this.acceptsCheckout(request)) return;
                const code = getApiErrorCode(err);
                if (code.requiresDeliveryCorrection) {
                  if (!this.checkoutJournal.release(request.actor!, request.epoch!, this.snapshot.attemptCommand!)) {
                    this.patchState({ checkoutAttemptState: CheckoutAttemptState.Unknown }); return;
                  }
                  this.cartRequestGeneration++;
                  this.patchState({ ...this.newCheckoutAttempt(), deliveryQuote: DeliveryQuote.Unknown, checkoutErrorMessage: code.label });
                  this.load();
                  this.loadAddresses();
                  return;
                }
                if (code === ApiErrorCode.UnsupportedCurrency) {
                  if (!this.checkoutJournal.release(request.actor!, request.epoch!, this.snapshot.attemptCommand!)) {
                    this.patchState({ checkoutAttemptState: CheckoutAttemptState.Unknown }); return;
                  }
                  this.cartRequestGeneration += 1;
                  this.currencyRevoked = true;
                }
                if (code === ApiErrorCode.ProductNotSellable && !this.checkoutJournal.release(request.actor!, request.epoch!, this.snapshot.attemptCommand!)) {
                  this.patchState({ checkoutAttemptState: CheckoutAttemptState.Unknown }); return;
                }
                this.patchState({
                  checkoutErrorMessage: getApiErrorMessage(err),
                  cart: code === ApiErrorCode.UnsupportedCurrency
                    ? { ...this.snapshot.cart, currency: CartCurrency.Unknown }
                    : this.snapshot.cart,
                  failureKind: code === ApiErrorCode.UnsupportedCurrency
                    ? CartFailureKind.CurrencyUnavailable
                    : this.snapshot.failureKind,
                  checkoutAttemptState: code === ApiErrorCode.UnsupportedCurrency
                    ? CheckoutAttemptState.Idle
                    : code === ApiErrorCode.ProductNotSellable
                      ? CheckoutAttemptState.ProductUnavailable
                      : CheckoutAttemptState.Retryable,
                });
              },
            }),
          ),
      ),
    ),
  );

  quoteLoyalty(points: string): void {
    if (!this.loyalty || !this.canStartLoyalty()) return;
    const request = this.loyaltyRequest();
    const fingerprint = this.snapshot.cart.revision;
    this.patchState({ loyaltyRecovery: LoyaltyRecoveryState.Pending, loyaltyMessage: '' });
    this.loyalty.wallet().pipe(takeUntil(this.cancelActorWork), tapResponse({
      next: wallet => {
        if (!this.acceptsLoyalty(request)) return;
        this.beginLoyalty(LoyaltyCommand.quote(crypto.randomUUID(), wallet.walletId, { cartFingerprint: fingerprint, expectedWalletRevision: wallet.revision, points }), request);
      },
      error: () => { if (this.acceptsLoyalty(request)) this.patchState({ loyaltyRecovery: LoyaltyRecoveryState.Clear, loyaltyMessage: 'No se pudo consultar la disponibilidad de puntos.' }); },
    })).subscribe();
  }
  cancelLoyalty(): void {
    const reservation = this.snapshot.loyaltyReservation;
    if (!this.loyalty || !this.canStartLoyalty() || !reservation?.state.cancellable) return;
    this.beginLoyalty(LoyaltyCommand.cancel(crypto.randomUUID(), reservation.id, reservation.revision), this.loyaltyRequest());
  }
  selectLoyalty(): void {
    const reservation = this.snapshot.loyaltyReservation;
    if (reservation?.fingerprint === this.snapshot.cart.revision) this.setLoyaltySelection(reservation.selection);
  }
  recoverLoyalty(): void { this.resolveLoyalty(false); }
  replayLoyalty(): void {
    if (this.snapshot.loyaltyRecovery === LoyaltyRecoveryState.Missing) this.resolveLoyalty(true);
  }
  private loyaltyRequest() { return { sequence: ++this.loyaltySequence, actor: this.actor, epoch: this.customer.authenticationEpoch() }; }
  private acceptsLoyalty(request: { sequence: number; actor: string | null; epoch: string }): boolean {
    return request.sequence === this.loyaltySequence && request.actor !== null && request.actor === this.actor && request.epoch === this.customer.authenticationEpoch() && this.authority().canMutate;
  }
  private canStartLoyalty(): boolean {
    return this.actor !== null && decimal(this.actor, true) && this.authority().canMutate && !this.snapshot.loyaltyRecovery?.blocksNewCommand
      && !this.snapshot.attemptCommand && this.snapshot.checkoutAttemptState === CheckoutAttemptState.Idle;
  }
  private beginLoyalty(command: LoyaltyCommand, request: { sequence: number; actor: string | null; epoch: string }): void {
    if (!this.acceptsLoyalty(request)) return;
    if (!command.known) { this.patchState({ loyaltyRecovery: LoyaltyRecoveryState.Clear, loyaltyMessage: 'Revisá los puntos solicitados.' }); return; }
    if (!this.loyaltyJournal.begin(request.actor!, request.epoch, command)) { this.patchState({ loyaltyRecovery: LoyaltyRecoveryState.Corrupt }); return; }
    this.patchState({ loyaltyCommand: command, loyaltyRecovery: LoyaltyRecoveryState.Pending, loyaltyMessage: '' });
    this.sendLoyalty(command, request, true);
  }
  private resolveLoyalty(replay: boolean): void {
    const command = this.snapshot.loyaltyCommand;
    if (!this.loyalty || !command || this.snapshot.loyaltyRecovery === LoyaltyRecoveryState.Pending) return;
    const request = this.loyaltyRequest();
    if (!request.actor || !decimal(request.actor, true)) return;
    this.patchState({ loyaltyRecovery: LoyaltyRecoveryState.Pending });
    this.sendLoyalty(command, request, replay);
  }
  private sendLoyalty(command: LoyaltyCommand, request: { sequence: number; actor: string | null; epoch: string }, post: boolean): void {
    const operation = post ? this.loyalty!.execute(command) : this.loyalty!.recover(command);
    operation.pipe(takeUntil(this.cancelActorWork), tapResponse({
      next: receipt => this.acceptLoyaltyReceipt(command, request, receipt),
      error: (error: unknown) => {
        if (!this.acceptsLoyalty(request)) return;
        this.patchState({ loyaltyRecovery: !post && error instanceof HttpErrorResponse && error.status === 404 ? LoyaltyRecoveryState.Missing : LoyaltyRecoveryState.Uncertain });
      },
    })).subscribe();
  }
  private acceptLoyaltyReceipt(command: LoyaltyCommand, request: { sequence: number; actor: string | null; epoch: string }, receipt: LoyaltyReceipt): void {
    if (!this.acceptsLoyalty(request)) return;
    if (!receipt.matches(command, request.actor!) || !this.loyaltyJournal.release(request.actor!, request.epoch, command)) {
      this.patchState({ loyaltyRecovery: LoyaltyRecoveryState.Corrupt }); return;
    }
    const applied = receipt.outcome === LoyaltyOutcome.Applied;
    const cancelling = command.operation === LoyaltyOperation.Cancel;
    const reservation = cancelling
      ? receipt.reservation
      : applied && command.operation === LoyaltyOperation.Create ? receipt.reservation : this.snapshot.loyaltyReservation;
    this.patchState({ loyaltyRecovery: LoyaltyRecoveryState.Clear, loyaltyCommand: null,
      loyaltyReservation: reservation,
      ...(applied || cancelling ? { loyaltySelection: CheckoutLoyaltySelection.None } : {}),
      loyaltyMessage: applied ? (receipt.reservation ? receipt.reservation.state.label : 'Comprobante histórico recuperado; no es una cotización seleccionable.') : 'La solicitud fue rechazada. El comprobante quedó recuperado.',
    });
  }

  private acceptsCheckout(request: { sequence: number; epoch: string | null; actor: string | null }): boolean {
    return request.sequence === this.checkoutRequestSequence && request.epoch === this.customer.authenticationEpoch()
      && request.actor === this.actor && request.actor !== null;
  }

  private newCheckoutAttempt(): Partial<CartState> {
    return { checkoutAttemptState: CheckoutAttemptState.Idle, checkoutErrorMessage: '', idempotencyKey: crypto.randomUUID(), receipt: null, attemptCommand: null, attemptAddress: null, attemptLines: null };
  }

  private checkoutIntentLocked(state: CartState): boolean {
    return state.checkoutAttemptState.inFlight || state.checkoutAttemptState === CheckoutAttemptState.Unknown
      || state.checkoutAttemptState.paymentRetry && state.attemptCommand !== null;
  }

  private beginCartRequest(canRestoreCurrency: boolean): CartRequest {
    return { generation: ++this.cartRequestGeneration, canRestoreCurrency };
  }

  private acceptCartResponse(request: CartRequest, cart: Cart): boolean {
    if (request.generation !== this.cartRequestGeneration) return false;
    const state = this.snapshot;
    const retainAttempt = state.checkoutAttemptState.inFlight || state.checkoutAttemptState.paymentRetry && state.attemptCommand !== null;
    const quote = retainAttempt || cart.deliveryOptions?.some(option => option.same(state.deliveryQuote)) ? state.deliveryQuote : DeliveryQuote.Unknown;
    const releaseStaleSelection = !state.attemptCommand
      && state.loyaltySelection !== CheckoutLoyaltySelection.None
      && !!state.loyaltyReservation
      && state.loyaltyReservation.fingerprint !== cart.revision;
    this.patchState({ ...this.cartLoadedState(cart, request.canRestoreCurrency), deliveryQuote: quote,
      ...(releaseStaleSelection ? { loyaltySelection: CheckoutLoyaltySelection.None } : {}),
    });
    return true;
  }

  private acceptCartError(generation: number, error: unknown): void {
    if (generation !== this.cartRequestGeneration) return;
    this.patchState({ loading: false, errorMessage: getApiErrorMessage(error), failureKind: CartFailureKind.Load });
  }

  private cartLoadedState(cart: Cart, canRestoreCurrency: boolean): Partial<CartState> {
    if (!cart.currency.canCheckout) this.currencyRevoked = true;
    if (canRestoreCurrency && cart.currency.canCheckout) this.currencyRevoked = false;
    if (this.currencyRevoked) {
      return {
        cart: { ...cart, currency: CartCurrency.Unknown },
        loading: false,
        errorMessage: CartCurrency.Unknown.label,
        failureKind: CartFailureKind.CurrencyUnavailable,
      };
    }
    const currencyAvailable = cart.currency.canCheckout;
    return {
      cart,
      loading: false,
      errorMessage: currencyAvailable ? '' : CartCurrency.Unknown.label,
      failureKind: currencyAvailable ? CartFailureKind.None : CartFailureKind.CurrencyUnavailable,
    };
  }

  selectCustomer(): void {
    if (!this.authority().requiresSelection) return;
    this.access.selectContext(AccessContext.Customer);
    this.load();
    this.loadAddresses();
  }

  private isAllowlistedCheckoutUrl(value: string | null): value is string {
    if (!value) {
      return false;
    }
    try {
      const url = new URL(value);
      return url.protocol === 'https:' && environment.checkoutAllowedOrigins.includes(url.origin);
    } catch {
      return false;
    }
  }
}

interface CartRequest {
  readonly generation: number;
  readonly canRestoreCurrency: boolean;
}

/** Shared checkout readiness: a pickup never depends on the address reader. */
export function deliverySelectionReady(state: CartState): boolean {
  const quote = state.deliveryQuote;
  return !!quote?.known && /^[0-9a-f]{64}$/.test(state.cart.revision) && checkoutTotal(state.cart.lines, quote) !== null
    && (!quote.requiresAddress || state.addressReadState === AddressReadState.Ready && state.addresses.some(address => address.id === state.addressId && !!address.revision));
}
