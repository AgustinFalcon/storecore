import { CustomerOrder } from '../../domain/order/order.entity';

/** Public copy is distinct from the technical ID used for scoped routing. */
export class CustomerOrderIdentity {
  private constructor() {}
  static listLabel(order: CustomerOrder): string {
    return order.orderNumber ? `Pedido ${order.orderNumber}` : 'Ver detalle del pedido';
  }
  static detailTitle(order: CustomerOrder | null): string {
    return order?.orderNumber ? `Pedido ${order.orderNumber}` : 'Detalle del pedido';
  }
}
