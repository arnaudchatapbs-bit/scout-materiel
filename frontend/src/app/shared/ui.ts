import { Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Auth } from '../core/auth';
import { LINE_STATUS, PeriodPipe, PluralPipe, REQUEST_STATUS, documentIcon, documentUrl } from '../core/format';
import { CategoryRef, Item, LineStatus, RequestStatus } from '../core/models';

/**
 * Briques communes aux pages invité et admin. Une ligne d'objet a toujours la même forme
 * (nom, référence, localisation, badges) ; seuls les boutons à droite changent (projetés).
 */

/**
 * Bandeau de la demande en préparation (matériel, fiche) : sans demande, on invite à la créer
 * depuis le panier ; avec, on rappelle que les disponibilités sont celles de ses dates.
 */
@Component({
  selector: 'app-draft-banner',
  imports: [RouterLink, PeriodPipe],
  template: `
    @if (auth.draft(); as d) {
      <p class="alert info">
        Demande « {{ d.name }} » {{ d.startDate | period: d.endDate }} : disponibilités pour ces dates.
        <a routerLink="/panier">Voir le panier</a>
      </p>
    } @else {
      <p class="alert info">
        Pour réserver du matériel, créez d'abord votre demande (nom et dates).
        <a routerLink="/panier">Créer ma demande</a>
      </p>
    }
  `,
})
export class DraftBanner {
  protected auth = inject(Auth);
}

/** Badges de disponibilité d'un objet. */
@Component({
  selector: 'app-availability',
  imports: [PluralPipe],
  template: `
    @let it = item();
    @if (!it.active) {
      <span class="badge badge-muted">Inactif</span>
    }
    @if (!it.reservable) {
      <span class="badge badge-muted">Consommable</span>
    } @else if (admin() && it.available === 0) {
      <span class="badge badge-danger">Tout réservé</span>
    } @else if (admin() && it.reserved) {
      <span class="badge badge-warn">{{ it.reserved | plural: 'réservé' }} / {{ it.quantity }}</span>
    } @else {
      <span class="badge badge-ok">{{ it.available | plural: 'disponible' }}</span>
    }
    @if (admin() && it.pending) {
      <span class="badge badge-info">+{{ it.pending }} en attente</span>
    }
  `,
  host: { style: 'display: contents' },
})
export class Availability {
  item = input.required<Item>();
  admin = input(false);
}

/** Ligne d'objet : lien vers la fiche + badges + actions projetées (« + », quantité, « ✎ »…). */
@Component({
  selector: 'app-item-row',
  imports: [RouterLink, Availability],
  template: `
    @let it = item();
    <li class="row" [class.inactive]="!it.active" [id]="'objet-' + it.id">
      <a class="row-main" [routerLink]="link()">
        <span class="row-title">{{ it.name }}@if (it.comment) { <span class="muted">· {{ it.comment }}</span> }</span>
        <span class="row-meta">
          @if (it.reference) { <span class="ref">{{ it.reference }}</span> }
          @if (it.location) { <span>📍 {{ it.location }}</span> }
          @if (showPath()) { <span>{{ it.categoryPath }}</span> }
        </span>
      </a>
      <span class="row-status">
        <app-availability [item]="it" [admin]="admin()" />
        @if (it.inCart && showInCart()) { <span class="in-cart">🛒 {{ it.inCart }} au panier</span> }
      </span>
      @if (it.document) {
        <a class="round ghost" [href]="docUrl()" target="_blank" rel="noopener"
           [attr.aria-label]="'Voir le document de ' + it.name" [title]="it.document.name">{{ docIcon() }}</a>
      }
      <ng-content />
    </li>
  `,
  host: { style: 'display: contents' },
})
export class ItemRow {
  item = input.required<Item>();
  admin = input(false);
  showPath = input(false);
  showInCart = input(true);
  /** Lien de la ligne (fiche publique par défaut, formulaire en gestion). */
  href = input<string | null>(null);
  link = computed(() => this.href() ?? `/materiel/${this.item().id}`);
  docUrl = computed(() => documentUrl(this.item().id));
  docIcon = computed(() => documentIcon(this.item().document?.type));
}

@Component({
  selector: 'app-line-status',
  template: `<span class="badge" [class]="info().badge">{{ info().label }}</span>`,
  host: { style: 'display: contents' },
})
export class LineStatusBadge {
  status = input.required<LineStatus>();
  info = computed(() => LINE_STATUS[this.status()]);
}

@Component({
  selector: 'app-request-status',
  template: `<span class="badge" [class]="info().badge">{{ info().label }}</span>`,
  host: { style: 'display: contents' },
})
export class RequestStatusBadge {
  status = input.required<RequestStatus>();
  info = computed(() => REQUEST_STATUS[this.status()]);
}

/** Fil d'Ariane de l'inventaire (Matériel › Famille › …). */
@Component({
  selector: 'app-breadcrumb',
  imports: [RouterLink],
  template: `
    <nav class="crumbs" aria-label="Fil d'Ariane">
      <a [routerLink]="root()">{{ rootLabel() }}</a>
      @for (crumb of crumbs(); track crumb.id; let last = $last) {
        <span class="sep">›</span>
        @if (last && !linkLast()) {
          <span>{{ crumb.name }}</span>
        } @else {
          <a [routerLink]="root()" [queryParams]="{ cat: crumb.id }">{{ crumb.name }}</a>
        }
      }
    </nav>
  `,
})
export class Breadcrumb {
  crumbs = input<CategoryRef[]>([]);
  linkLast = input(false);
  root = input('/materiel');
  rootLabel = input('Matériel');
}

/** Liste d'erreurs renvoyées par l'API (au-dessus d'un formulaire). */
@Component({
  selector: 'app-errors',
  template: `
    @if (errors().length === 1) {
      <div class="alert error" role="alert">{{ errors()[0] }}</div>
    } @else if (errors().length) {
      <div class="alert error" role="alert"><ul>@for (e of errors(); track e) { <li>{{ e }}</li> }</ul></div>
    }
  `,
})
export class Errors {
  errors = input<string[]>([]);
}
