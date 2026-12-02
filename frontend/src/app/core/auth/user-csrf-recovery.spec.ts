import '@angular/compiler';
import { HttpBackend, HttpEvent, HttpHeaders, HttpRequest, HttpResponse } from '@angular/common/http';
import { Subject } from 'rxjs';
import { AccessMutationFence } from './access-mutation-fence';
import { UserCsrfRecovery } from './user-csrf-recovery';
import { UserSession } from './user-session';

describe('UserCsrfRecovery', () => {
  it('shares one probe and installs its token before both subscribers continue', () => {
    const responses = new Subject<HttpEvent<unknown>>();
    const requests: HttpRequest<unknown>[] = [];
    const backend = { handle: (request: HttpRequest<unknown>) => { requests.push(request); return responses; } } as HttpBackend;
    const session = { setCsrf: vi.fn() } as unknown as UserSession;
    const recovery = new UserCsrfRecovery(backend, new AccessMutationFence(), session);
    const received: string[] = [];
    recovery.recover().subscribe(() => received.push('A'));
    recovery.recover().subscribe(() => received.push('B'));
    expect(requests).toHaveLength(1);
    expect(requests[0].method).toBe('GET');
    responses.next(new HttpResponse({ status: 200, headers: new HttpHeaders({ 'X-CSRF-Token': 'fresh' }) }));
    responses.complete();
    expect(session.setCsrf).toHaveBeenCalledWith('fresh');
    expect(received).toEqual(['A', 'B']);
  });
});
