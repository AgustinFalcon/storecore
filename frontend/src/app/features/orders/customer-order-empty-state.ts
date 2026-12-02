import { OrderQuery } from '../../domain/order/order-projection';
import { OrderStatus, PaymentStatus, ShipmentStatus } from '../../domain/order/commerce-states';

/** A closed presentation result; no wire value is shown as buyer copy. */
export class CustomerOrderEmptyState {
  private readonly nominal!: 'CustomerOrderEmptyState';
  private constructor(readonly visible: boolean, readonly label: string) {}

  static readonly Hidden = new CustomerOrderEmptyState(false, '');
  static readonly NoOrders = new CustomerOrderEmptyState(true, 'Todavía no tenés pedidos.');
  static readonly NoMatches = new CustomerOrderEmptyState(true, 'No encontramos pedidos con esos filtros.');
  static readonly EmptyPage = new CustomerOrderEmptyState(true, 'No hay pedidos en esta página. Volvé a la anterior.');
  static readonly Unknown = new CustomerOrderEmptyState(true, 'No podemos confirmar esta lista.');

  static fromQuery(query: OrderQuery, total: number, loading: boolean, error: string, itemCount: number): CustomerOrderEmptyState {
    if (loading || error || itemCount > 0) return this.Hidden;
    if (!Number.isSafeInteger(query.page) || query.page < 0 || !Number.isSafeInteger(query.size) || query.size < 1 ||
        !Number.isSafeInteger(total) || total < 0 || !Number.isSafeInteger(itemCount) || itemCount < 0 ||
        !Number.isSafeInteger(query.page * query.size) || query.page * query.size < total ||
        (query.orderStatus != null && !(query.orderStatus instanceof OrderStatus)) || query.orderStatus === OrderStatus.Unknown ||
        (query.paymentStatus != null && !(query.paymentStatus instanceof PaymentStatus)) || query.paymentStatus === PaymentStatus.Unknown ||
        (query.shipmentStatus != null && !(query.shipmentStatus instanceof ShipmentStatus)) || query.shipmentStatus === ShipmentStatus.Unknown) return this.Unknown;
    if (query.page > 0) return this.EmptyPage;
    if (query.orderStatus || query.paymentStatus || query.shipmentStatus) return this.NoMatches;
    return this.NoOrders;
  }
}
