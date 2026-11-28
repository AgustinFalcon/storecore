import { LoyaltyAttemptJournal } from './loyalty-attempt.journal';
import { LoyaltyCommand, LoyaltyRecoveryState } from '../../domain/loyalty/customer-loyalty';
import { commandId } from '../../domain/loyalty/customer-loyalty.fixtures';
describe('CUSTOMER loyalty durable journal', () => {
  const epoch = '33333333-3333-4333-8333-333333333333';
  const command = () => LoyaltyCommand.quote(commandId, '42', { cartFingerprint: 'a'.repeat(64), expectedWalletRevision: '7', points: '100' });
  beforeEach(() => sessionStorage.clear());
  it('survives reload with exact command and stores no session material', () => {
    expect(new LoyaltyAttemptJournal().begin('9', epoch, command())).toBe(true);
    const recovered = new LoyaltyAttemptJournal().read('9', epoch);
    expect(recovered.command?.toJournal()).toEqual(command().toJournal());
    const persisted = sessionStorage.getItem('sc:customer-loyalty-attempt:v1')!;
    expect(persisted).not.toMatch(/csrf|cookie|provider|token/i);
    expect(new LoyaltyAttemptJournal().begin('9', epoch, command())).toBe(false);
  });
  it('clears another actor/generation without replay and rejects malformed future data', () => {
    const journal = new LoyaltyAttemptJournal();
    journal.begin('9', epoch, command());
    expect(journal.read('10', epoch).state).toBe(LoyaltyRecoveryState.Clear);
    journal.begin('9', epoch, command());
    expect(journal.read('9', commandId).state).toBe(LoyaltyRecoveryState.Clear);
    sessionStorage.setItem('sc:customer-loyalty-attempt:v1', '{"version":99}');
    expect(journal.read('9', epoch).state).toBe(LoyaltyRecoveryState.Corrupt);
    expect(journal.begin('9', epoch, command())).toBe(false);
  });
  it('fails closed when storage fails or the principal is not canonical', () => {
    expect(new LoyaltyAttemptJournal().begin('someone@example.test', epoch, command())).toBe(false);
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('quota'); });
    expect(new LoyaltyAttemptJournal().begin('9', epoch, command())).toBe(false);
    vi.restoreAllMocks();
  });
});
