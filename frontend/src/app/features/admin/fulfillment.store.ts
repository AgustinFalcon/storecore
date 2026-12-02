import { Injectable } from '@angular/core';
import { ComponentStore } from '@ngrx/component-store';
import { Subscription, take, takeUntil, timeout } from 'rxjs';
import { getApiErrorMessage } from '../../core/api/http-error.util';
import { AccessMutationFence } from '../../core/auth/access-mutation-fence';
import { UserCsrfRecovery } from '../../core/auth/user-csrf-recovery';
import { UserSession } from '../../core/auth/user-session';
import { AccessContext } from '../../domain/access/access-context';
import { firstOrderPage, OrderQuery } from '../../domain/order/order-projection';
import { AdminOrder, RmaTransition, ShipmentTransition } from '../../domain/order/order.entity';
import { AdvanceFulfillmentUseCase } from '../../domain/order/use-cases/advance-fulfillment.usecase';
import { GetAdminOrderUseCase } from '../../domain/order/use-cases/get-admin-order.usecase';
import { ListAdminOrdersUseCase } from '../../domain/order/use-cases/list-admin-orders.usecase';
import { FulfillmentCommand, FulfillmentOperation, FulfillmentOperationSlots, FulfillmentTransportState } from './fulfillment-operation';

export interface FulfillmentState {
  readonly query: OrderQuery;
  readonly total: number;
  readonly truncated: boolean;
  readonly loading: boolean;
  readonly errorMessage: string;
  readonly transportState: FulfillmentTransportState;
  readonly orders: readonly AdminOrder[];
  readonly operations: Readonly<Record<string, FulfillmentOperation>>;
  readonly operationErrors: Readonly<Record<string, string>>;
  readonly drafts: Readonly<Record<string, string>>;
}

interface Pending { readonly command: FulfillmentCommand; readonly order: AdminOrder; readonly token: number; readonly generation: number; }

@Injectable()
export class FulfillmentStore extends ComponentStore<FulfillmentState> {
  private readonly pending = new Map<string, Pending>();
  private readonly slots = new FulfillmentOperationSlots();
  private readonly queue: Pending[] = [];
  private readonly subscriptions = new Subscription();
  private listSubscription: Subscription | null = null;
  private sending = false;
  private paused = false;
  private destroyed = false;
  private queryGeneration = 0;
  private mutationRevision = 0;
  private nextToken = 0;

  constructor(
    private readonly listAdmin: ListAdminOrdersUseCase,
    private readonly getAdmin: GetAdminOrderUseCase,
    private readonly advance: AdvanceFulfillmentUseCase,
    private readonly recovery: UserCsrfRecovery,
    private readonly fence: AccessMutationFence,
    private readonly user: UserSession,
  ) {
    super({ loading: false, errorMessage: '', transportState: FulfillmentTransportState.Ready, orders: [], query: firstOrderPage, total: 0, truncated: false, operations: {}, operationErrors: {}, drafts: {} });
    this.subscriptions.add(this.fence.cancellation(AccessContext.User).subscribe(() => this.purge()));
  }

  readonly loading$ = this.select((s) => s.loading);
  readonly errorMessage$ = this.select((s) => s.errorMessage);
  readonly transportState$ = this.select((s) => s.transportState);
  readonly orders$ = this.select((s) => s.orders);
  readonly query$ = this.select((s) => s.query);
  readonly total$ = this.select((s) => s.total);
  readonly truncated$ = this.select((s) => s.truncated);
  readonly operations$ = this.select((s) => s.operations);
  readonly operationErrors$ = this.select((s) => s.operationErrors);
  readonly drafts$ = this.select((s) => s.drafts);
  readonly empty$ = this.select((s) => !s.loading && s.orders.length === 0);

  changeQuery(query: OrderQuery): void {
    // A user-selected query has no authority to display or act on the old page.
    // Pending mutations remain in their independent slots until reconciliation.
    this.patchState({ query, orders: [], total: 0, truncated: false });
    this.load();
  }

  load(): void {
    const generation = ++this.queryGeneration;
    const revision = this.mutationRevision;
    this.listSubscription?.unsubscribe();
    this.patchState({ loading: true, errorMessage: '' });
    this.listSubscription = this.listAdmin.execute(this.get().query).pipe(take(1), takeUntil(this.fence.cancellation(AccessContext.User))).subscribe({
      next: (page) => {
        if (this.destroyed || generation !== this.queryGeneration) return;
        if (revision !== this.mutationRevision) { this.load(); return; }
        // A list GET can observe a committed mutation before its POST/detail read settles.
        // Preserve the admitted action/input for still-pending IDs on this page only.
        const orders = page.items.map((order) => this.pending.get(order.id)?.order ?? order);
        this.patchState({ orders, total: page.total, truncated: page.truncated, loading: false });
      },
      error: (error: unknown) => {
        if (this.destroyed || generation !== this.queryGeneration) return;
        this.patchState({ loading: false, errorMessage: getApiErrorMessage(error) });
      },
    });
  }

  ship(command: { orderId: string; status: ShipmentTransition; tracking: string | null }): void {
    this.admit(FulfillmentCommand.ship(command.orderId, command.status, command.tracking));
  }

  rma(command: { orderId: string; status: RmaTransition }): void {
    this.admit(FulfillmentCommand.rma(command.orderId, command.status));
  }

  setTracking(command: { orderId: string; value: string }): void {
    const order = this.get().orders.find((item) => item.id === command.orderId);
    if (!order || !this.operation(command.orderId).maySend || !order.shipmentAction?.requiresTracking) return;
    this.patchState({ drafts: { ...this.get().drafts, [command.orderId]: command.value } });
  }

  retryRead(orderId: string): void {
    const item = this.pending.get(orderId);
    if (item && this.operation(orderId) === FulfillmentOperation.ReadFailed) this.read(item);
  }

  resume(): void {
    if (this.paused && this.get().transportState.canResume) { this.paused = false; this.refreshCsrf(); }
  }

  private admit(command: FulfillmentCommand): void {
    if (this.destroyed || this.pending.has(command.orderId)) return;
    const order = this.get().orders.find((item) => item.id === command.orderId);
    if (!order || !command.allowed(order)) return;
    const item = { command, order, token: ++this.nextToken, generation: this.fence.snapshot(AccessContext.User) };
    if (!this.slots.acquire(command.orderId, item.token)) return;
    this.pending.set(command.orderId, item);
    this.queue.push(item);
    this.setOperation(command.orderId, FulfillmentOperation.Queued);
    this.drain();
  }

  private drain(): void {
    if (this.destroyed || this.sending || this.paused) return;
    const item = this.queue.shift();
    if (!item) return;
    if (!this.current(item)) { this.drain(); return; }
    this.sending = true;
    this.setOperation(item.command.orderId, FulfillmentOperation.Sending);
    const csrfBefore = this.user.csrf();
    const command = item.command;
    const request = command.send(this.advance);
    const subscription = request.pipe(timeout({ first: 30_000 }), take(1), takeUntil(this.fence.cancellation(AccessContext.User))).subscribe({
      next: (order) => {
        if (!this.current(item)) return;
        this.sending = false;
        if (order.id === command.orderId) this.confirm(item, order);
        else this.read(item);
        if (!this.user.csrf() || this.user.csrf() === csrfBefore) this.refreshCsrf();
        else this.drain();
      },
      error: () => {
        if (!this.current(item)) return;
        this.sending = false;
        this.read(item);
        this.refreshCsrf();
      },
    });
    this.subscriptions.add(subscription);
  }

  private read(item: Pending): void {
    if (!this.current(item)) return;
    this.setOperation(item.command.orderId, FulfillmentOperation.Reading);
    const subscription = this.getAdmin.execute(item.command.orderId).pipe(timeout({ first: 15_000 }), take(1), takeUntil(this.fence.cancellation(AccessContext.User))).subscribe({
      next: (order) => {
        if (!this.current(item)) return;
        if (order.id !== item.command.orderId) { this.readFailed(item, 'La respuesta no corresponde a esta orden.'); return; }
        this.confirm(item, order, true);
      },
      error: (error: unknown) => this.readFailed(item, getApiErrorMessage(error)),
    });
    this.subscriptions.add(subscription);
  }

  private readFailed(item: Pending, message: string): void {
    if (!this.current(item)) return;
    this.setOperation(item.command.orderId, FulfillmentOperation.ReadFailed, message);
  }

  private confirm(item: Pending, order: AdminOrder, reconciled = false): void {
    if (!this.current(item)) return;
    this.pending.delete(item.command.orderId);
    this.slots.release(item.command.orderId, item.token);
    ++this.mutationRevision;
    const orders = this.get().orders.map((visible) => visible.id === order.id ? order : visible);
    const drafts = { ...this.get().drafts };
    if (!item.command.allowed(order)) delete drafts[order.id];
    this.patchState({ orders, drafts });
    const operation = reconciled
      ? item.command.applied(order) ? FulfillmentOperation.Applied
        : item.command.allowed(order) ? FulfillmentOperation.NotApplied : FulfillmentOperation.Unconfirmed
      : FulfillmentOperation.Available;
    this.setOperation(order.id, operation);
    this.load();
  }

  private refreshCsrf(): void {
    if (this.paused || this.destroyed) return;
    this.paused = true;
    this.patchState({ transportState: FulfillmentTransportState.Renewing });
    const subscription = this.recovery.recover().pipe(take(1), takeUntil(this.fence.cancellation(AccessContext.User))).subscribe({
      next: () => { this.paused = false; this.patchState({ transportState: FulfillmentTransportState.Ready }); this.drain(); },
      error: () => this.patchState({ transportState: FulfillmentTransportState.Failed }),
    });
    this.subscriptions.add(subscription);
  }

  private operation(orderId: string): FulfillmentOperation { return this.get().operations[orderId] ?? FulfillmentOperation.Available; }
  private setOperation(orderId: string, operation: FulfillmentOperation, error = ''): void {
    this.patchState({ operations: { ...this.get().operations, [orderId]: operation }, operationErrors: { ...this.get().operationErrors, [orderId]: error } });
  }
  private current(item: Pending): boolean {
    return !this.destroyed && this.slots.owns(item.command.orderId, item.token) && this.pending.get(item.command.orderId)?.token === item.token && this.fence.accepts(AccessContext.User, item.generation);
  }
  private purge(): void {
    this.pending.clear(); this.slots.clear(); this.queue.length = 0; this.sending = false; this.paused = false;
    this.listSubscription?.unsubscribe();
    this.patchState({ orders: [], operations: {}, operationErrors: {}, drafts: {}, transportState: FulfillmentTransportState.Ready, loading: false });
  }
  override ngOnDestroy(): void { this.destroyed = true; this.subscriptions.unsubscribe(); this.listSubscription?.unsubscribe(); super.ngOnDestroy(); }
}
