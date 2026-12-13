import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Api, errorMessages } from '../../core/api';
import { Auth } from '../../core/auth';
import { PeriodPipe } from '../../core/format';
import { Messages } from '../../core/messages';
import { CartChange, CartView, Draft, Item } from '../../core/models';
import { Errors, ItemRow } from '../../shared/ui';

/** Date du jour au format AAAA-MM-JJ (heure locale). */
function today(): string {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

/**
 * Panier : il appartient à une demande (nom + dates) qu'il faut créer d'abord. À l'envoi,
 * les articles sont réservés tout de suite pour ces dates.
 */
@Component({
  selector: 'app-cart',
  imports: [FormsModule, RouterLink, ItemRow, Errors, PeriodPipe],
  template: `
    <div class="page-head">
      <div class="titles">
        <h1>Panier</h1>
        <p class="subtitle">
          @if (cart()?.draft) {
            Choisissez le matériel puis envoyez la demande : les articles vous seront réservés pour ces dates.
          } @else {
            Créez votre demande : son nom et ses dates. Le matériel affiché sera celui disponible à ces dates.
          }
        </p>
      </div>
    </div>
    <app-errors [errors]="errors()" />

    @if (cart(); as c) {
      @if (!c.draft || editing()) {
        <form class="panel" (ngSubmit)="saveDraft()">
          <h2>{{ c.draft ? 'Modifier la demande' : 'Nouvelle demande' }}</h2>
          <label class="field">
            <span>Nom de la demande</span>
            <input type="text" name="name" [(ngModel)]="form.name" maxlength="100" required
                   placeholder="Camp d'été louveteaux">
          </label>
          <div class="grid-2">
            <label class="field">
              <span>Date de début</span>
              <input type="date" name="startDate" [(ngModel)]="form.startDate" [min]="minDate" required>
            </label>
            <label class="field">
              <span>Date de fin</span>
              <input type="date" name="endDate" [(ngModel)]="form.endDate" [min]="form.startDate || minDate" required>
            </label>
          </div>
          <div class="panel-actions">
            <button class="btn" type="submit" [disabled]="busy()">{{ c.draft ? 'Enregistrer' : 'Créer la demande' }}</button>
            @if (c.draft) {
              <button class="btn ghost" type="button" (click)="editing.set(false)">Annuler</button>
            }
          </div>
        </form>
      } @else {
        <ul class="list">
          <li class="row">
            <span class="row-main">
              <span class="row-title">{{ c.draft.name }}</span>
              <span class="row-meta">📅 {{ c.draft.startDate | period: c.draft.endDate }}</span>
            </span>
            <span class="row-actions">
              <button class="round ghost" type="button" (click)="edit()" aria-label="Modifier la demande" title="Modifier">✎</button>
              <button class="round ghost" type="button" (click)="abandon()" aria-label="Abandonner la demande" title="Abandonner">×</button>
            </span>
          </li>
        </ul>

        @if (c.items.length) {
          <h2 class="section-title">Articles</h2>
          <ul class="list">
            @for (item of c.items; track item.id) {
              <app-item-row [item]="item" [showInCart]="false" [showPath]="true">
                <span class="row-actions">
                  @if (item.available > 1) {
                    <input type="number" class="qty" min="1" [max]="item.available" inputmode="numeric"
                           [ngModel]="item.inCart" (change)="update(item, $any($event.target).value)"
                           [attr.aria-label]="'Quantité de ' + item.name">
                  } @else {
                    <span class="muted" style="padding: 0 8px">× 1</span>
                  }
                  <button class="round ghost" type="button" (click)="update(item, 0)" [attr.aria-label]="'Retirer ' + item.name" title="Retirer">×</button>
                </span>
              </app-item-row>
            }
          </ul>
          <label class="field" style="margin-top: 16px">
            <span>Informations complémentaires</span>
            <textarea name="message" [(ngModel)]="message" maxlength="2000"
                      placeholder="Heure de retrait, besoin particulier… (facultatif)"></textarea>
            <span class="help">Envoyé à l'administrateur avec votre demande.</span>
          </label>
          <div class="panel-actions">
            <button class="btn block" type="button" (click)="submit()" [disabled]="busy()">
              {{ busy() ? 'Envoi…' : 'Envoyer et réserver' }}
            </button>
            <a routerLink="/materiel" class="btn ghost block">Continuer à choisir</a>
          </div>
        } @else {
          <div class="panel empty">
            <p>Aucun article pour l'instant.</p>
            <a routerLink="/materiel" class="btn">Choisir le matériel</a>
          </div>
        }
      }
    } @else {
      <p class="loading">Chargement…</p>
    }
  `,
})
export class Cart implements OnInit {
  private api = inject(Api);
  private auth = inject(Auth);
  private router = inject(Router);
  private messages = inject(Messages);

  cart = signal<CartView | null>(null);
  errors = signal<string[]>([]);
  busy = signal(false);
  editing = signal(false);
  form: Draft = { name: '', startDate: '', endDate: '' };
  /** Informations complémentaires pour l'admin, envoyées avec la demande. */
  message = '';
  readonly minDate = today();

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.api.get<CartView>('/panier').subscribe((cart) => {
      this.cart.set(cart);
      this.auth.setDraft(cart.draft);
      this.auth.setCartCount(cart.items.length);
      if (cart.removed) {
        this.messages.warning("Des articles qui ne sont plus disponibles à ces dates ont été retirés ou réduits dans votre panier.");
      }
    });
  }

  edit(): void {
    const draft = this.cart()?.draft;
    if (draft) {
      this.form = { ...draft };
    }
    this.errors.set([]);
    this.editing.set(true);
  }

  saveDraft(): void {
    this.busy.set(true);
    this.errors.set([]);
    const created = !this.cart()?.draft;
    this.api.put<Draft>('/panier/demande', this.form).subscribe({
      next: () => {
        this.busy.set(false);
        this.editing.set(false);
        if (created) {
          this.messages.success('Demande créée : choisissez maintenant le matériel.');
          this.auth.reload();
          this.router.navigateByUrl('/materiel');
        } else {
          this.messages.success('Demande modifiée.');
          this.load();
        }
      },
      error: (e) => {
        this.busy.set(false);
        this.errors.set(errorMessages(e));
      },
    });
  }

  abandon(): void {
    if (!confirm('Abandonner cette demande ? Le panier sera vidé.')) {
      return;
    }
    this.api.delete('/panier/demande').subscribe({
      next: () => {
        this.form = { name: '', startDate: '', endDate: '' };
        this.messages.success('Demande abandonnée.');
        this.load();
      },
      error: (e) => this.messages.errors(errorMessages(e)),
    });
  }

  update(item: Item, value: number | string): void {
    const quantity = Number(value) || 0;
    this.api.put<CartChange>(`/panier/${item.id}`, { quantity }).subscribe({
      next: (change) => {
        if (change.message) {
          this.messages.warning(change.message);
        }
        this.load();
      },
      error: (e) => this.messages.errors(errorMessages(e)),
    });
  }

  submit(): void {
    this.busy.set(true);
    this.errors.set([]);
    this.api.post<{ id: number; mailOk: boolean }>('/panier/envoyer', { message: this.message }).subscribe({
      next: (result) => {
        this.auth.setDraft(null);
        this.messages.success("Votre demande est envoyée : les articles vous sont réservés pour ces dates, en attendant la validation de l'administrateur.");
        if (!result.mailOk) {
          this.messages.warning("La demande est bien enregistrée, mais l'e-mail de notification n'a pas pu partir.");
        }
        this.router.navigate(['/demandes', result.id]);
      },
      error: (e) => {
        this.busy.set(false);
        this.errors.set(errorMessages(e));
      },
    });
  }
}
