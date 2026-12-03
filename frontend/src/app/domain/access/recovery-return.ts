import { RecoveryRealm } from './recovery';
import { ReturnDestination } from './return-destination';

/** Recovery never grants access; this step only carries an already validated local reference back to login. */
export class ReturnFromRecoveryStep {
  execute(destination: ReturnDestination, realm: RecoveryRealm, validatedResume: string | null): Readonly<{ returnTo: string; resume?: string }> {
    const query = { returnTo: destination.wire };
    return realm === RecoveryRealm.Customer && (destination === ReturnDestination.Home || destination === ReturnDestination.Catalog) && validatedResume
      ? { ...query, resume: validatedResume }
      : query;
  }
}
