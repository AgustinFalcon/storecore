import { HttpBackend, HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, signal } from '@angular/core';
import { BehaviorSubject, catchError, defaultIfEmpty, defer, finalize, forkJoin, map, Observable, of, ReplaySubject, share, shareReplay, Subject, switchMap, takeUntil, tap, timeout } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AccessContext } from '../../domain/access/access-context';
import { AccessState, AccessStateKind, ContextAuthorityInspection, ProbeOutcome, SessionProbe } from '../../domain/access/session-probe';
import { CustomerProfile } from '../../domain/customer/customer.entity';
import { UserRole } from '../../domain/user/user-role';
import { UserSessionResult } from '../../domain/user/user.entity';
import { readApiBody } from '../api/base-response';
import { CSRF_HEADER } from './csrf';
import { CustomerSession } from './customer-session';
import { UserSession } from './user-session';
import { AccessMutationFence } from './access-mutation-fence';
import { AccessSessionStaging } from './access-session-staging';

/** A browser hint is navigation preference only. No identity or secrets are persisted. */
@Injectable({ providedIn: 'root' })
export class ActiveContextHint {
  private readonly key = 'storecore.active-context';
  read(): AccessContext {
    try { return AccessContext.fromWire(globalThis.localStorage?.getItem(this.key)); } catch { return AccessContext.Unknown; }
  }
  write(context: AccessContext): void {
    try {
      if (context.isKnown) globalThis.localStorage?.setItem(this.key, context.wire);
      else globalThis.localStorage?.removeItem(this.key);
    } catch { /* Storage is optional; it never authorizes. */ }
  }
}

@Injectable({ providedIn: 'root' })
export class AccessCoordinator {
  private readonly http: HttpClient;
  private readonly cancelProbes = new Subject<void>();
  private generation = 0;
  private flight: Observable<AccessState> | null = null;
  private readonly revocations = new Map<AccessContext, Observable<void>>();
  private readonly pendingRevocations = new Set<AccessContext>();
  private readonly realmRevisions = new Map<AccessContext, number>();
  private customerProbe = SessionProbe.Unknown;
  private userProbe = SessionProbe.Unknown;
  private readonly accepted = signal(AccessState.Indeterminate);
  readonly state = this.accepted.asReadonly();
  private readonly stateChanges = new BehaviorSubject(AccessState.Indeterminate);
  readonly stateChanges$ = this.stateChanges.asObservable();

  constructor(
    backend: HttpBackend,
    private readonly customer: CustomerSession,
    private readonly user: UserSession,
    private readonly hint: ActiveContextHint,
    private readonly mutationFence: AccessMutationFence,
    private readonly staging: AccessSessionStaging,
  ) {
    // Staging must bypass the legacy interceptor's eager CSRF/401 session effects.
    this.http = new HttpClient(backend);
  }

  rehydrate(): Observable<AccessState> {
    if (this.flight) return this.flight;
    const generation = ++this.generation;
    for (const realm of [AccessContext.Customer, AccessContext.User]) {
      if (!this.pendingRevocations.has(realm)) this.mutationFence.advance(realm);
    }
    const flight: Observable<AccessState> = defer(() => {
      if (generation !== this.generation) return of(AccessState.Indeterminate);
      const customerRevision = this.revision(AccessContext.Customer);
      const userRevision = this.revision(AccessContext.User);
      const customerPending = this.pendingRevocations.has(AccessContext.Customer);
      const userPending = this.pendingRevocations.has(AccessContext.User);
      return forkJoin({
        customer: customerPending ? of(SessionProbe.Unknown) : this.probe(AccessContext.Customer),
        user: userPending ? of(SessionProbe.Unknown) : this.probe(AccessContext.User),
      }).pipe(map((results) => {
        if (generation !== this.generation) return AccessState.Indeterminate;
        if (!customerPending && customerRevision === this.revision(AccessContext.Customer)) {
          this.apply(AccessContext.Customer, results.customer);
          this.customerProbe = results.customer;
        }
        if (!userPending && userRevision === this.revision(AccessContext.User)) {
          this.apply(AccessContext.User, results.user);
          this.userProbe = results.user;
        }
        return this.publish();
      }));
    }).pipe(
      finalize(() => { if (this.flight === flight) this.flight = null; }),
      shareReplay({ bufferSize: 1, refCount: false }),
    );
    this.flight = flight;
    return flight;
  }

  /**
   * Route guards reuse an already accepted in-memory decision. A fresh browser
   * boot remains indeterminate and therefore performs the authoritative probe.
   * This also prevents navigation from rotating CSRF a second time while the
   * first accepted token is about to authorize a user action such as logout.
   */
  navigationState(): Observable<AccessState> {
    const current = this.state();
    return current.kind === AccessStateKind.Indeterminate ? this.rehydrate() : of(current);
  }

  /** Call when a login starts, before its response may supersede a reload flight. */
  supersedeProbes(context: AccessContext = AccessContext.Unknown): void {
    if (context === AccessContext.Customer || context === AccessContext.Unknown) this.customer.beginAuthenticationEpoch();
    this.cancelProbes.next();
    ++this.generation;
    this.mutationFence.advance(context);
    this.flight = null;
  }

  /** Unified login has no principal: complete it with a fresh atomic realm probe. */
  acceptAuthenticated(context: AccessContext): Observable<AccessState> {
    if (!context.isKnown) return of(AccessState.Indeterminate);
    if (!this.mutationFence.permitsAuthentication(context)) {
      this.staging.clear(context);
      return of(AccessState.Indeterminate);
    }
    const stagedCsrf = this.staging.take(context);
    this.supersedeProbes(context);
    this.apply(context, SessionProbe.Anonymous);
    if (context === AccessContext.Customer) this.customerProbe = SessionProbe.Unknown;
    else this.userProbe = SessionProbe.Unknown;
    this.publish();
    if (!stagedCsrf) return of(AccessState.Indeterminate);
    const generation = this.generation;
    return defer(() => generation === this.generation ? this.probeWithStagedCsrf(context, stagedCsrf) : of(SessionProbe.Unknown)).pipe(map((result) => {
      if (generation !== this.generation) return AccessState.Indeterminate;
      this.apply(context, result);
      if (context === AccessContext.Customer) this.customerProbe = result;
      else this.userProbe = result;
      if (result.outcome === ProbeOutcome.Authenticated) this.hint.write(context);
      return this.publish();
    }));
  }

  /** A legacy CUSTOMER registration becomes authority only after fresh realm and CSRF probes. */
  reconcileRegisteredCustomer(): Observable<AccessState> {
    this.supersedeProbes(AccessContext.Customer);
    this.accepted.set(AccessState.Indeterminate);
    this.stateChanges.next(AccessState.Indeterminate);
    return this.rehydrate().pipe(map((state) => state.permits(AccessContext.Customer)
      ? this.selectContext(AccessContext.Customer) : state));
  }

  /** Distinguishes verified absence from an unavailable CUSTOMER authority probe. */
  inspectCustomerAccess(): Observable<ContextAuthorityInspection> {
    if (this.pendingRevocations.has(AccessContext.Customer)
      || !this.mutationFence.permitsAuthentication(AccessContext.Customer)) {
      return of(ContextAuthorityInspection.Unavailable);
    }
    if (this.state().permits(AccessContext.Customer)) {
      this.selectContext(AccessContext.Customer);
      return of(ContextAuthorityInspection.Accepted);
    }
    if (this.flight) {
      return this.flight.pipe(
        map(() => this.customerInspection()),
        defaultIfEmpty(ContextAuthorityInspection.Unavailable),
      );
    }
    this.supersedeProbes(AccessContext.Customer);
    const generation = this.generation;
    const revision = this.revision(AccessContext.Customer);
    const fenceGeneration = this.mutationFence.snapshot(AccessContext.Customer);
    return this.probe(AccessContext.Customer).pipe(map((result) => {
      if (generation !== this.generation || revision !== this.revision(AccessContext.Customer)
        || !this.mutationFence.permitsAuthentication(AccessContext.Customer)
        || !this.mutationFence.accepts(AccessContext.Customer, fenceGeneration)) {
        return ContextAuthorityInspection.Unavailable;
      }
      if (result.outcome === ProbeOutcome.Authenticated) {
        this.apply(AccessContext.Customer, result);
        this.customerProbe = result;
        this.publish();
        this.selectContext(AccessContext.Customer);
        return ContextAuthorityInspection.Accepted;
      }
      if (result.outcome === ProbeOutcome.Anonymous) {
        this.apply(AccessContext.Customer, result);
        this.customerProbe = result;
        this.publish();
        return ContextAuthorityInspection.Absent;
      }
      return ContextAuthorityInspection.Unavailable;
    }), defaultIfEmpty(ContextAuthorityInspection.Unavailable));
  }

  private customerInspection(): ContextAuthorityInspection {
    if (this.state().permits(AccessContext.Customer)) {
      this.selectContext(AccessContext.Customer);
      return ContextAuthorityInspection.Accepted;
    }
    return this.customerProbe.outcome === ProbeOutcome.Anonymous
      ? ContextAuthorityInspection.Absent
      : ContextAuthorityInspection.Unavailable;
  }

  /** Choosing between already accepted sessions is local; no challenge POST. */
  selectContext(context: AccessContext): AccessState {
    const next = this.state().select(context);
    if (next.activeContext === context) this.hint.write(context);
    this.accepted.set(next);
    this.stateChanges.next(next);
    return next;
  }

  /** Confirmed password recovery revokes exactly one realm on the server. */
  acceptRecovered(context: AccessContext): void {
    if (!context.isKnown) return;
    this.supersedeProbes(context);
    this.staging.clear(context);
    this.realmRevisions.set(context, this.revision(context) + 1);
    this.apply(context, SessionProbe.Anonymous);
    if (context === AccessContext.Customer) this.customerProbe = SessionProbe.Anonymous;
    else this.userProbe = SessionProbe.Anonymous;
    if (this.hint.read() === context) this.hint.write(AccessContext.Unknown);
    this.publish();
  }

  logout(context: AccessContext = this.state().activeContext): Observable<void> {
    if (!context.isKnown) return of(undefined);
    const existing = this.revocations.get(context);
    if (existing) return existing;
    const flight: Observable<void> = defer(() => {
      const current = this.revocations.get(context);
      if (current && current !== flight) return current;
      this.revocations.set(context, flight);
      this.pendingRevocations.add(context);
      this.mutationFence.beginRevocation(context);
      this.staging.clear(context);
      this.supersedeProbes(context);
      const revision = this.revision(context) + 1;
      this.realmRevisions.set(context, revision);
      const csrf = context === AccessContext.Customer ? this.customer.csrf() : this.user.csrf();
      // Pending revoke removes authority, but retains CSRF until the server confirms it.
      if (context === AccessContext.Customer) this.customerProbe = SessionProbe.Unknown;
      else this.userProbe = SessionProbe.Unknown;
      this.publish();
      return this.http.post(`${environment.apiBaseUrl}/${this.realmPath(context)}/auth/logout`, {},
        { withCredentials: true, headers: { [CSRF_HEADER]: csrf } }).pipe(
        catchError((error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status === 401) return of(null);
          throw error;
        }),
        tap(() => {
          if (revision !== this.revision(context)) return;
          this.realmRevisions.set(context, revision + 1);
          this.apply(context, SessionProbe.Anonymous);
          if (context === AccessContext.Customer) this.customerProbe = SessionProbe.Anonymous;
          else this.userProbe = SessionProbe.Anonymous;
          if (this.hint.read() === context) this.hint.write(AccessContext.Unknown);
          this.publish();
        }), map(() => undefined),
      );
    }).pipe(
      finalize(() => {
        if (this.revocations.get(context) === flight) {
          this.pendingRevocations.delete(context);
          this.mutationFence.endRevocation(context);
          this.revocations.delete(context);
        }
      }),
      // An old command replays its terminal result; retry requires a fresh logout command.
      share({ connector: () => new ReplaySubject<void>(1), resetOnError: false, resetOnComplete: false, resetOnRefCountZero: false }),
    );
    this.revocations.set(context, flight);
    return flight;
  }

  private revision(context: AccessContext): number { return this.realmRevisions.get(context) ?? 0; }

  private publish(): AccessState {
    const next = AccessState.resolve(this.customerProbe, this.userProbe, this.hint.read());
    this.accepted.set(next);
    this.stateChanges.next(next);
    return next;
  }

  private apply(context: AccessContext, probe: SessionProbe): void {
    if (probe.outcome === ProbeOutcome.Authenticated && probe.principal) {
      if (context === AccessContext.Customer) this.customer.commit(probe.principal as CustomerProfile, probe.csrf);
      else this.user.commit(probe.principal as UserSessionResult, probe.csrf);
    } else if (probe.outcome === ProbeOutcome.Anonymous) {
      if (context === AccessContext.Customer) this.customer.clear(); else this.user.clear();
    }
  }

  private realmPath(context: AccessContext): string { return context === AccessContext.Customer ? 'customer' : 'internal'; }

  private probe(context: AccessContext): Observable<SessionProbe> {
    const base = `${environment.apiBaseUrl}/${this.realmPath(context)}`;
    return this.http.get<unknown>(`${base}/me`, { withCredentials: true }).pipe(
      map((body) => this.principal(context, readApiBody<unknown>(body))),
      switchMap((principal) => principal === null ? of(SessionProbe.Unknown)
        : this.http.get(`${base}/auth/csrf`, { withCredentials: true, observe: 'response' }).pipe(map((response) => {
          const body = readApiBody<unknown>(response.body);
          if (!body || typeof body !== 'object' || Array.isArray(body)) return SessionProbe.Unknown;
          const csrf = response.headers.get(CSRF_HEADER)?.trim();
          return csrf ? SessionProbe.authenticated(principal, csrf) : SessionProbe.Unknown;
        }))),
      timeout(10_000),
      catchError((error: unknown) => of(error instanceof HttpErrorResponse && error.status === 401 ? SessionProbe.Anonymous
        : error instanceof HttpErrorResponse && error.status > 0 && error.status < 500 ? SessionProbe.Unknown
        : error instanceof HttpErrorResponse || (error instanceof Error && error.name === 'TimeoutError') ? SessionProbe.Unavailable : SessionProbe.Unknown)),
      takeUntil(this.cancelProbes),
    );
  }

  private probeWithStagedCsrf(context: AccessContext, csrf: string): Observable<SessionProbe> {
    const base = `${environment.apiBaseUrl}/${this.realmPath(context)}`;
    return this.http.get<unknown>(`${base}/me`, { withCredentials: true }).pipe(
      map((body) => this.principal(context, readApiBody<unknown>(body))),
      map((principal) => principal === null ? SessionProbe.Unknown : SessionProbe.authenticated(principal, csrf)),
      timeout(10_000),
      catchError((error: unknown) => of(error instanceof HttpErrorResponse && error.status === 401 ? SessionProbe.Anonymous
        : error instanceof HttpErrorResponse && error.status > 0 && error.status < 500 ? SessionProbe.Unknown
        : error instanceof HttpErrorResponse || (error instanceof Error && error.name === 'TimeoutError') ? SessionProbe.Unavailable : SessionProbe.Unknown)),
      takeUntil(this.cancelProbes),
    );
  }

  private principal(context: AccessContext, raw: unknown): CustomerProfile | UserSessionResult | null {
    if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
    const row = raw as Record<string, unknown>;
    if (context === AccessContext.Customer) {
      if (typeof row['email'] !== 'string' || !row['email'].trim() || typeof row['firstName'] !== 'string'
        || typeof row['lastName'] !== 'string' || (row['phone'] != null && typeof row['phone'] !== 'string')) return null;
      const id = this.subjectId(row['id']);
      return { ...(id ? { id } : {}), email: row['email'], firstName: row['firstName'], lastName: row['lastName'], phone: (row['phone'] as string | null | undefined) ?? '' };
    }
    const id = this.subjectId(row['id']);
    if (!id || !Array.isArray(row['roles'])) return null;
    const roles = row['roles'].map(UserRole.fromWire).filter((role) => role.isKnown);
    return UserRole.hasKnownRole(roles) ? { id, roles } : null;
  }

  private subjectId(raw: unknown): string | null {
    return typeof raw === 'string' && raw.trim() ? raw
      : typeof raw === 'number' && Number.isSafeInteger(raw) && raw > 0 ? String(raw) : null;
  }
}
