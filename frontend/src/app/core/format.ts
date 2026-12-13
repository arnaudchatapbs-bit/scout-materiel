import { Pipe, PipeTransform } from '@angular/core';
import { LineStatus, RequestStatus } from './models';

/** « 3 disponibles », « 1 disponible » ; chaque mot s'accorde : « 2 objets actifs ». */
export function plural(n: number, word: string): string {
  return `${n} ${n > 1 ? word.replace(/(\S)(?=\s|$)/g, '$1s') : word}`;
}

@Pipe({ name: 'plural' })
export class PluralPipe implements PipeTransform {
  transform(n: number | null | undefined, word: string): string {
    return plural(n ?? 0, word);
  }
}

/** Date ISO → « 28/10/2026 » ou « 28/10/2026 à 14:05 ». */
@Pipe({ name: 'frDate' })
export class FrDatePipe implements PipeTransform {
  transform(iso: string | null | undefined, withTime = false): string {
    if (!iso) {
      return '';
    }
    const date = new Date(iso);
    const day = date.toLocaleDateString('fr-FR');
    return withTime ? `${day} à ${date.toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' })}` : day;
  }
}

/** « du 12/07/2026 au 20/07/2026 », « le 12/07/2026 » ; vide sans dates. */
export function periodLabel(start?: string | null, end?: string | null): string {
  if (!start || !end) {
    return '';
  }
  const fr = (d: string) => d.split('-').reverse().join('/');
  return start === end ? `le ${fr(start)}` : `du ${fr(start)} au ${fr(end)}`;
}

@Pipe({ name: 'period' })
export class PeriodPipe implements PipeTransform {
  transform(start?: string | null, end?: string | null): string {
    return periodLabel(start, end);
  }
}

/** Adresse du document (photo ou PDF) d'un objet. */
export function documentUrl(itemId: number): string {
  return `/api/materiel/${itemId}/document`;
}

/** 📷 pour une photo, 📄 pour un PDF. */
export function documentIcon(type: string | undefined): string {
  return type?.startsWith('image/') ? '📷' : '📄';
}

export const LINE_STATUS: Record<LineStatus, { label: string; badge: string }> = {
  en_attente: { label: 'En attente', badge: 'badge-info' },
  reservee: { label: 'Réservé', badge: 'badge-ok' },
  refusee: { label: 'Refusé', badge: 'badge-danger' },
  annulee: { label: 'Annulé', badge: 'badge-muted' },
  rendue: { label: 'Rendu', badge: 'badge-muted' },
};

export const REQUEST_STATUS: Record<RequestStatus, { label: string; badge: string }> = {
  en_attente: { label: 'En attente', badge: 'badge-info' },
  a_valider: { label: 'À valider', badge: 'badge-warn' },
  reservee: { label: 'Réservée', badge: 'badge-ok' },
  terminee: { label: 'Terminée', badge: 'badge-muted' },
  annulee: { label: 'Annulée', badge: 'badge-muted' },
};
