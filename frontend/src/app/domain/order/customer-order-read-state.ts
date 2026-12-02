import { AccessContext } from '../access/access-context';
import { AccessState, AccessStateKind } from '../access/session-probe';

/** The view never infers authority from a cleared order snapshot. */
export class CustomerOrderReadAuthority {
  private readonly nominal!: 'CustomerOrderReadAuthority';
  private constructor(readonly wire: string, readonly label: string, readonly canRead: boolean) {}

  static readonly Ready = new CustomerOrderReadAuthority('READY', '', true);
  static readonly SelectCustomer = new CustomerOrderReadAuthority('SELECT_CUSTOMER', 'Seleccioná Mi cuenta para ver tus pedidos.', false);
  static readonly SignIn = new CustomerOrderReadAuthority('SIGN_IN', 'Iniciá sesión para ver tus pedidos.', false);
  static readonly Unknown = new CustomerOrderReadAuthority('UNKNOWN', 'Acceso a pedidos sin confirmar.', false);
  private static readonly cases = [CustomerOrderReadAuthority.Ready, CustomerOrderReadAuthority.SelectCustomer,
    CustomerOrderReadAuthority.SignIn, CustomerOrderReadAuthority.Unknown];

  static fromWire(value: unknown): CustomerOrderReadAuthority {
    return CustomerOrderReadAuthority.cases.find((item) => item.wire === value) ?? CustomerOrderReadAuthority.Unknown;
  }

  static resolve(access: AccessState, actor: string | null, permitsAuthentication: boolean): CustomerOrderReadAuthority {
    if (!permitsAuthentication) return CustomerOrderReadAuthority.Unknown;
    if (access.activeContext === AccessContext.Customer && access.permits(AccessContext.Customer) && actor) {
      return CustomerOrderReadAuthority.Ready;
    }
    if (access.kind === AccessStateKind.Anonymous) return CustomerOrderReadAuthority.SignIn;
    if (access.activeContext === AccessContext.User && access.permits(AccessContext.Customer)) {
      return CustomerOrderReadAuthority.SelectCustomer;
    }
    return CustomerOrderReadAuthority.Unknown;
  }
}

export class CustomerOrderReadPhase {
  private readonly nominal!: 'CustomerOrderReadPhase';
  private constructor(readonly wire: string, readonly label: string, readonly hasResponse: boolean) {}

  static readonly Idle = new CustomerOrderReadPhase('IDLE', 'La información todavía no se consultó.', false);
  static readonly Loading = new CustomerOrderReadPhase('LOADING', 'Consultando información…', false);
  static readonly Loaded = new CustomerOrderReadPhase('LOADED', '', true);
  static readonly Failed = new CustomerOrderReadPhase('FAILED', 'No se pudo consultar la información.', false);
  static readonly Unknown = new CustomerOrderReadPhase('UNKNOWN', 'Estado de consulta no disponible.', false);
  private static readonly cases = [CustomerOrderReadPhase.Idle, CustomerOrderReadPhase.Loading,
    CustomerOrderReadPhase.Loaded, CustomerOrderReadPhase.Failed, CustomerOrderReadPhase.Unknown];

  static fromWire(value: unknown): CustomerOrderReadPhase {
    return CustomerOrderReadPhase.cases.find((item) => item.wire === value) ?? CustomerOrderReadPhase.Unknown;
  }
}
