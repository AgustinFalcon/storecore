import { Injectable } from '@angular/core';
import { ComponentStore } from '@ngrx/component-store';
import { takeUntil } from 'rxjs';
import { getApiErrorMessage } from '../../core/api/http-error.util';
import { AccessCoordinator } from '../../core/auth/access-coordinator';
import { AccessMutationFence } from '../../core/auth/access-mutation-fence';
import { CustomerSession } from '../../core/auth/customer-session';
import { firstOrderPage, OrderQuery } from '../../domain/order/order-projection';
import { CustomerOrder } from '../../domain/order/order.entity';
import { CustomerOrderReadAuthority, CustomerOrderReadPhase } from '../../domain/order/customer-order-read-state';
import { ListMyOrdersUseCase } from '../../domain/order/use-cases/list-my-orders.usecase';
import { CustomerOrderSessionFence } from './customer-order-session-fence';

export interface CustomerOrdersState {
  readonly query: OrderQuery;
  readonly total: number;
  readonly truncated: boolean;
  readonly loading: boolean;
  readonly errorMessage: string;
  readonly orders: readonly CustomerOrder[];
  readonly authority: CustomerOrderReadAuthority;
  readonly phase: CustomerOrderReadPhase;
}

@Injectable()
export class CustomerOrdersStore extends ComponentStore<CustomerOrdersState> {
  private readonly fence: CustomerOrderSessionFence;
  constructor(private readonly listMine: ListMyOrdersUseCase, customer: CustomerSession,
    access: AccessCoordinator, mutationFence: AccessMutationFence) {
    super(CustomerOrdersStore.emptyState(CustomerOrderReadAuthority.Unknown));
    this.fence = new CustomerOrderSessionFence(customer, access, mutationFence, this.destroy$,
      () => this.setState(CustomerOrdersStore.emptyState(this.fence?.authority ?? CustomerOrderReadAuthority.Unknown)));
    this.setState(CustomerOrdersStore.emptyState(this.fence.authority));
  }

  private static emptyState(authority: CustomerOrderReadAuthority): CustomerOrdersState {
    return { loading: false, errorMessage: '', orders: [], query: firstOrderPage, total: 0, truncated: false,
      authority, phase: CustomerOrderReadPhase.Idle };
  }

  readonly loading$ = this.select((s) => s.loading);
  readonly errorMessage$ = this.select((s) => s.errorMessage);
  readonly orders$ = this.select((s) => s.orders);
  readonly query$ = this.select((s) => s.query);
  readonly total$ = this.select((s) => s.total);
  readonly truncated$ = this.select((s) => s.truncated);
  readonly authority$ = this.select((s) => s.authority);
  readonly phase$ = this.select((s) => s.phase);
  changeQuery(query: OrderQuery): void {
    if (!this.fence.authority.canRead) return;
    this.patchState({ query });
    this.load();
  }
  readonly empty$ = this.select((s) => s.authority.canRead && s.phase === CustomerOrderReadPhase.Loaded && s.orders.length === 0);

  load(): void {
    const revision = this.fence.admit();
    if (revision === null) return;
    this.patchState({ loading: true, phase: CustomerOrderReadPhase.Loading, errorMessage: '', orders: [],
      total: 0, truncated: false });
    if (!this.fence.accepts(revision)) return;
    this.listMine.execute(this.get().query).pipe(takeUntil(this.fence.cancellation$), takeUntil(this.destroy$)).subscribe({
      next: (page) => {
        if (this.fence.accepts(revision)) this.patchState({ orders: page.items, total: page.total,
          truncated: page.truncated, loading: false, phase: CustomerOrderReadPhase.Loaded });
      },
      error: (err: unknown) => {
        if (this.fence.accepts(revision)) this.patchState({ loading: false, phase: CustomerOrderReadPhase.Failed,
          errorMessage: getApiErrorMessage(err) });
      },
    });
  }
}
