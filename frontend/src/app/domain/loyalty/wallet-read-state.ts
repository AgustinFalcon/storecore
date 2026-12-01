import { LoyaltyWallet } from './customer-loyalty';

export class WalletReadState {
  private constructor(readonly wire: string, readonly label: string) {}
  static readonly Unknown = new WalletReadState('UNKNOWN', 'Saldo no disponible para este contexto.');
  static readonly Loading = new WalletReadState('LOADING', 'Consultando tu saldo de puntos…');
  static readonly Ready = new WalletReadState('READY', 'Saldo consultado. Actualizalo si reservaste o liberaste puntos.');
  static readonly Unavailable = new WalletReadState('UNAVAILABLE', 'No pudimos consultar tu saldo. Podés volver a intentarlo.');
  static fromWire(raw: unknown): WalletReadState {
    return [this.Loading, this.Ready, this.Unavailable].find(state => state.wire === raw) ?? this.Unknown;
  }
  get canRefresh(): boolean { return this === WalletReadState.Ready || this === WalletReadState.Unavailable; }
}
export interface WalletReadSnapshot { readonly state: WalletReadState; readonly wallet: LoyaltyWallet | null; }
export const emptyWalletSnapshot = (): WalletReadSnapshot => ({state: WalletReadState.Unknown, wallet: null});
