import { Injectable } from '@angular/core';
import { ComponentStore } from '@ngrx/component-store';
import { takeUntil } from 'rxjs';
import { getApiErrorMessage } from '../../core/api/http-error.util';
import { AccessCoordinator } from '../../core/auth/access-coordinator';
import { AccessMutationFence } from '../../core/auth/access-mutation-fence';
import { CustomerSession } from '../../core/auth/customer-session';
import { CustomerOrder } from '../../domain/order/order.entity';
import { CustomerOrderReadAuthority, CustomerOrderReadPhase } from '../../domain/order/customer-order-read-state';
import { GetMyOrderUseCase } from '../../domain/order/use-cases/get-my-order.usecase';
import { CustomerOrderReadCommand, CustomerOrderReadMode, CustomerOrderRefreshPhase } from './customer-order-refresh';
import { CustomerOrderSessionFence } from './customer-order-session-fence';

export interface CustomerOrderDetailState {
  readonly loading: boolean;
  readonly errorMessage: string;
  readonly order: CustomerOrder | null;
  readonly refreshPhase: CustomerOrderRefreshPhase;
  readonly authority: CustomerOrderReadAuthority;
  readonly phase: CustomerOrderReadPhase;
}

@Injectable()
export class CustomerOrderDetailStore extends ComponentStore<CustomerOrderDetailState> {
  private readonly fence: CustomerOrderSessionFence;
  constructor(private readonly getMine: GetMyOrderUseCase, customer: CustomerSession,
    access: AccessCoordinator, mutationFence: AccessMutationFence) {
    super(CustomerOrderDetailStore.emptyState(CustomerOrderReadAuthority.Unknown));
    this.fence = new CustomerOrderSessionFence(customer, access, mutationFence, this.destroy$,
      () => this.setState(CustomerOrderDetailStore.emptyState(this.fence?.authority ?? CustomerOrderReadAuthority.Unknown)));
    this.setState(CustomerOrderDetailStore.emptyState(this.fence.authority));
  }

  private static emptyState(authority: CustomerOrderReadAuthority): CustomerOrderDetailState {
    return { loading: false, errorMessage: '', order: null, refreshPhase: CustomerOrderRefreshPhase.Idle,
      authority, phase: CustomerOrderReadPhase.Idle };
  }

  readonly loading$ = this.select((s) => s.loading);
  readonly errorMessage$ = this.select((s) => s.errorMessage);
  readonly order$ = this.select((s) => s.order);
  readonly refreshPhase$ = this.select((s) => s.refreshPhase);
  readonly authority$ = this.select((s) => s.authority);
  readonly phase$ = this.select((s) => s.phase);

  get snapshot(): CustomerOrderDetailState {
    return this.get((state) => state);
  }

  private read(command: CustomerOrderReadCommand): void {
    const revision = this.fence.admit();
    if (revision === null) return;
    this.begin(command);
    if (!this.fence.accepts(revision)) return;
    this.getMine.execute(command.orderId).pipe(takeUntil(this.fence.cancellation$), takeUntil(this.destroy$)).subscribe({
      next: (order) => {
        if (this.fence.accepts(revision)) this.patchState({ order, loading: false,
          phase: CustomerOrderReadPhase.Loaded,
          refreshPhase: command.mode === CustomerOrderReadMode.Refresh
            ? CustomerOrderRefreshPhase.Succeeded : CustomerOrderRefreshPhase.Idle });
      },
      error: (err: unknown) => {
        if (this.fence.accepts(revision)) this.patchState({ loading: false, errorMessage: getApiErrorMessage(err),
          phase: CustomerOrderReadPhase.Failed,
          refreshPhase: command.mode === CustomerOrderReadMode.Refresh
            ? CustomerOrderRefreshPhase.Failed : CustomerOrderRefreshPhase.Idle });
      },
    });
  }

  load(orderId: string): void {
    this.read(CustomerOrderReadCommand.initial(orderId));
  }

  refresh(orderId: string): void {
    const state = this.snapshot;
    if (!this.fence.authority.canRead || state.refreshPhase.busy || state.order?.paymentStatus.permitsAuthoritativeRefresh !== true) return;
    this.read(CustomerOrderReadCommand.refresh(orderId));
  }

  private begin(command: CustomerOrderReadCommand): void {
    if (command.mode === CustomerOrderReadMode.Refresh) {
      this.patchState({ errorMessage: '', refreshPhase: CustomerOrderRefreshPhase.Refreshing,
        phase: CustomerOrderReadPhase.Loading });
      return;
    }
    this.patchState({ loading: true, errorMessage: '', order: null, refreshPhase: CustomerOrderRefreshPhase.Idle,
      phase: CustomerOrderReadPhase.Loading });
  }
}
