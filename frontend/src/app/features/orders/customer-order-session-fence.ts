import { merge, Observable, Subject, takeUntil } from 'rxjs';
import { AccessCoordinator } from '../../core/auth/access-coordinator';
import { AccessMutationFence } from '../../core/auth/access-mutation-fence';
import { CustomerSession } from '../../core/auth/customer-session';
import { AccessContext } from '../../domain/access/access-context';
import { CustomerOrderReadAuthority } from '../../domain/order/customer-order-read-state';

/** A read is valid only for the exact active actor, auth epoch and local request. */
export class CustomerOrderSessionFence {
  private identity: string | null = null;
  private revision = 0;
  private cancellation = new Subject<void>();
  get cancellation$(): Observable<void> { return this.cancellation.asObservable(); }
  authority = CustomerOrderReadAuthority.Unknown;

  constructor(private readonly customer: CustomerSession, private readonly access: AccessCoordinator,
    private readonly mutationFence: AccessMutationFence, destroy$: Observable<void>, onChange: () => void) {
    merge(customer.actorChanges$, customer.authenticationChanges$, access.stateChanges$)
      .pipe(takeUntil(destroy$)).subscribe(() => {
        const actor = customer.actorIdentity();
        const authority = CustomerOrderReadAuthority.resolve(access.state(), actor,
          mutationFence.permitsAuthentication(AccessContext.Customer));
        const identity = authority.canRead && actor ? `${actor}:${customer.authenticationEpoch()}` : null;
        if (identity === this.identity && authority === this.authority) return;
        this.identity = identity;
        this.authority = authority;
        ++this.revision;
        const previous = this.rotateCancellation();
        // Remove the old actor's snapshot before a teardown can start a new read.
        // The new read subscribes to the new subject, so cancelling the old one
        // cannot erase its loading or response.
        onChange();
        previous.next();
      });
  }

  admit(): number | null {
    if (!this.identity || !this.authority.canRead || this.liveIdentity() !== this.identity) return null;
    const revision = ++this.revision;
    this.rotateCancellation().next();
    return this.accepts(revision) ? revision : null;
  }

  private rotateCancellation(): Subject<void> {
    const previous = this.cancellation;
    this.cancellation = new Subject<void>();
    return previous;
  }

  accepts(revision: number): boolean {
    return revision === this.revision && this.identity !== null && this.authority.canRead
      && this.liveIdentity() === this.identity;
  }

  private liveIdentity(): string | null {
    const actor = this.customer.actorIdentity();
    const authority = CustomerOrderReadAuthority.resolve(this.access.state(), actor,
      this.mutationFence.permitsAuthentication(AccessContext.Customer));
    return authority.canRead && actor ? `${actor}:${this.customer.authenticationEpoch()}` : null;
  }
}
