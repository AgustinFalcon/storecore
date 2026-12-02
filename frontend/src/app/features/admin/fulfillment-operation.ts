import { Observable } from 'rxjs';
import { allowedRma, allowedShipment } from '../../domain/order/fulfillment-transition';
import { AdminOrder, RmaTransition, ShipmentTransition } from '../../domain/order/order.entity';
import { RmaStatus, ShipmentStatus } from '../../domain/order/commerce-states';
import { AdvanceFulfillmentUseCase } from '../../domain/order/use-cases/advance-fulfillment.usecase';

/** Local presentation state. Wire order states are translated by mapAdminOrder. */
export class FulfillmentOperation {
  private constructor(readonly label: string, readonly maySend: boolean, readonly mayRead: boolean) {}

  static readonly Available = new FulfillmentOperation('Disponible', true, false);
  static readonly NoAction = new FulfillmentOperation('Sin acciones disponibles', false, false);
  static readonly Queued = new FulfillmentOperation('En cola', false, false);
  static readonly Sending = new FulfillmentOperation('Enviando', false, false);
  static readonly Reading = new FulfillmentOperation('Consultando el estado', false, false);
  static readonly ReadFailed = new FulfillmentOperation('No se pudo consultar el estado', false, true);
  static readonly NotApplied = new FulfillmentOperation('Sin aplicar; podés volver a intentar', true, false);
  static readonly Applied = new FulfillmentOperation('Cambio aplicado; estado actualizado', true, false);
  static readonly Unconfirmed = new FulfillmentOperation('Estado actualizado; revisá la orden', true, false);
}

/** Closed local state for USER-session renewal feedback. */
export class FulfillmentTransportState {
  private readonly nominal!: 'FulfillmentTransportState';
  private constructor(readonly label: string, readonly canResume: boolean) {}
  static readonly Ready = new FulfillmentTransportState('Sesión disponible', false);
  static readonly Renewing = new FulfillmentTransportState('Renovando la sesión…', false);
  static readonly Failed = new FulfillmentTransportState('No se pudo renovar la sesión. Reanudá la sesión para continuar.', true);
}

/** One operation per order, shared by shipment and RMA commands. */
export class FulfillmentOperationSlots {
  private readonly tokens = new Map<string, number>();
  acquire(orderId: string, token: number): boolean {
    if (this.tokens.has(orderId)) return false;
    this.tokens.set(orderId, token);
    return true;
  }
  owns(orderId: string, token: number): boolean { return this.tokens.get(orderId) === token; }
  release(orderId: string, token: number): void { if (this.owns(orderId, token)) this.tokens.delete(orderId); }
  clear(): void { this.tokens.clear(); }
}

/** A frozen business intent. It never contains a CSRF token. */
export class FulfillmentCommand {
  private constructor(
    readonly orderId: string,
    private readonly shipment: ShipmentTransition | null,
    private readonly returnStep: RmaTransition | null,
    private readonly tracking: string | null,
  ) {}
  static ship(orderId: string, status: ShipmentTransition, tracking: string | null): FulfillmentCommand {
    return new FulfillmentCommand(orderId, status, null, status.requiresTracking ? tracking : null);
  }
  static rma(orderId: string, status: RmaTransition): FulfillmentCommand {
    return new FulfillmentCommand(orderId, null, status, null);
  }
  allowed(order: AdminOrder): boolean {
    return this.shipment !== null ? allowedShipment(order) === this.shipment : this.returnStep !== null && allowedRma(order) === this.returnStep;
  }
  applied(order: AdminOrder): boolean {
    if (this.returnStep === RmaTransition.Received) return order.rmaStatus === RmaStatus.ReturnReceived;
    if (this.shipment === ShipmentTransition.Packed) return order.shipmentStatus === ShipmentStatus.Preparing;
    if (this.shipment === ShipmentTransition.Shipped) return order.shipmentStatus === ShipmentStatus.Shipped;
    if (this.shipment === ShipmentTransition.Delivered) return order.shipmentStatus === ShipmentStatus.Delivered;
    if (this.shipment === ShipmentTransition.ReadyForPickup) return order.shipmentStatus === ShipmentStatus.ReadyForPickup;
    if (this.shipment === ShipmentTransition.PickedUp) return order.shipmentStatus === ShipmentStatus.PickedUp;
    return false;
  }
  send(advance: AdvanceFulfillmentUseCase): Observable<AdminOrder> {
    if (this.shipment !== null) return advance.ship(this.orderId, this.shipment, this.tracking);
    if (this.returnStep !== null) return advance.rma(this.orderId, this.returnStep);
    throw new Error('Comando de fulfillment inválido.');
  }
}
