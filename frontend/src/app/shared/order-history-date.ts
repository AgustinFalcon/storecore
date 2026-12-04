import { Pipe, PipeTransform } from '@angular/core';

const historicalDate = new Intl.DateTimeFormat('es-AR', {
  timeZone: 'America/Argentina/Buenos_Aires', dateStyle: 'medium', timeStyle: 'short', hourCycle: 'h23',
});

/** Presents already translated order instants without relying on the device zone. */
export function formatOrderHistoryDate(value: string | null): string {
  const instant = value === null ? NaN : Date.parse(value);
  return Number.isFinite(instant) ? historicalDate.format(instant) : 'Fecha no disponible';
}

@Pipe({ name: 'orderHistoryDate' })
export class OrderHistoryDatePipe implements PipeTransform {
  transform(value: string | null): string {
    return formatOrderHistoryDate(value);
  }
}
