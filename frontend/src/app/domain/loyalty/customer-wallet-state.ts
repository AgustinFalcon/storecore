import { LoyaltyWallet } from './customer-loyalty';
import { AccessContext } from '../access/access-context';
import { AccessState, AccessStateKind } from '../access/session-probe';

/** The view never infers authority from a cleared wallet snapshot. */
export class CustomerWalletAuthority {
  private readonly nominal!: 'CustomerWalletAuthority';
  private constructor(readonly wire: string, readonly label: string, readonly canRead: boolean) {}

  static readonly Ready = new CustomerWalletAuthority('READY', '', true);
  static readonly SelectCustomer = new CustomerWalletAuthority('SELECT_CUSTOMER', 'Seleccioná Mi cuenta para ver tus puntos.', false);
  static readonly SignIn = new CustomerWalletAuthority('SIGN_IN', 'Iniciá sesión para ver tus puntos.', false);
  static readonly Unknown = new CustomerWalletAuthority('UNKNOWN', 'Acceso a puntos sin confirmar.', false);
  private static readonly cases = [CustomerWalletAuthority.Ready, CustomerWalletAuthority.SelectCustomer,
    CustomerWalletAuthority.SignIn, CustomerWalletAuthority.Unknown];

  static fromWire(value: unknown): CustomerWalletAuthority {
    return CustomerWalletAuthority.cases.find((item) => item.wire === value) ?? CustomerWalletAuthority.Unknown;
  }

  get offersSignIn(): boolean { return this === CustomerWalletAuthority.SignIn; }

  static resolve(access: AccessState, actor: string | null, permitsAuthentication: boolean): CustomerWalletAuthority {
    if (!permitsAuthentication) return CustomerWalletAuthority.Unknown;
    if (access.activeContext === AccessContext.Customer && access.permits(AccessContext.Customer) && actor) {
      return CustomerWalletAuthority.Ready;
    }
    if (!actor && access.activeContext === AccessContext.Customer && access.permits(AccessContext.Customer)) return CustomerWalletAuthority.SignIn;
    if (access.kind === AccessStateKind.Anonymous) return CustomerWalletAuthority.SignIn;
    if (access.activeContext === AccessContext.User && access.permits(AccessContext.Customer)) {
      return CustomerWalletAuthority.SelectCustomer;
    }
    return CustomerWalletAuthority.Unknown;
  }
}

export class CustomerWalletPhase {
  private constructor(readonly wire: string, readonly label: string, readonly showsBalance = false, readonly loading = false) {}
  static readonly Idle = new CustomerWalletPhase('IDLE', 'Actualizá para consultar tus puntos.');
  static readonly Loading = new CustomerWalletPhase('LOADING', 'Consultando tus puntos…', false, true);
  static readonly Ready = new CustomerWalletPhase('READY', 'Saldo actualizado.', true);
  static readonly Empty = new CustomerWalletPhase('EMPTY', 'Todavía no tenés puntos disponibles ni retenidos.', true);
  static readonly Denied = new CustomerWalletPhase('DENIED', 'No tenés acceso a este saldo. Iniciá sesión nuevamente.');
  static readonly Unavailable = new CustomerWalletPhase('UNAVAILABLE', 'No pudimos consultar tus puntos. Podés volver a actualizar.');
  static readonly Unknown = new CustomerWalletPhase('UNKNOWN', 'La información de puntos no está disponible.');
  private static readonly cases = [this.Idle, this.Loading, this.Ready, this.Empty, this.Denied, this.Unavailable, this.Unknown];
  static fromWire(raw: unknown): CustomerWalletPhase { return this.cases.find(value => value.wire === raw) ?? this.Unknown; }
  get offersSignIn(): boolean { return this === CustomerWalletPhase.Denied; }
  static forBalance(wallet: LoyaltyWallet): CustomerWalletPhase {
    return wallet.availablePoints === '0' && wallet.heldPoints === '0' ? this.Empty : this.Ready;
  }
}
export class InvalidLoyaltyWalletError extends Error {}
