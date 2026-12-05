import { HttpClient } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { errorMessages } from '../../core/api';
import { Auth } from '../../core/auth';
import { Messages } from '../../core/messages';
import { Errors } from '../../shared/ui';

interface RestoreResult {
  safety: string;
  relogin: boolean;
}

interface ClearResult {
  items: number;
  categories: number;
  requests: number;
  safety: string;
}

/** Sauvegarde / restauration de la base, export et import Excel, vidage du matériel. */
@Component({
  selector: 'app-data',
  imports: [RouterLink, Errors],
  template: `
    <nav class="crumbs"><a routerLink="/gestion">Gestion</a></nav>
    <div class="page-head">
      <div class="titles">
        <h1>Données</h1>
        <p class="subtitle">Sauvegarder ou restaurer toute la base, exporter ou réimporter la liste du matériel.</p>
      </div>
    </div>

    <app-errors [errors]="errors()" />

    <section class="panel">
      <h2>💾 Sauvegarde de la base</h2>
      <p class="small">Tout le site : matériel, catégories, demandes, comptes et réglages. Gardez le fichier en lieu sûr.</p>
      <div class="panel-actions">
        <a class="btn" href="/api/gestion/sauvegarde" download>⬇️ Télécharger une sauvegarde</a>
      </div>

      <h3 class="section-title">Restaurer une sauvegarde</h3>
      <p class="small">Remplace <strong>toutes</strong> les données actuelles par celles du fichier. La base actuelle est d'abord sauvegardée sur le serveur.</p>
      <label class="field">
        <span>Fichier de sauvegarde (.sqlite3.gz)</span>
        <input type="file" accept=".gz,.sqlite3" (change)="pickBackup($event)">
      </label>
      <div class="panel-actions">
        <button class="btn danger" type="button" (click)="restore()" [disabled]="!backupFile() || busy() !== null">
          {{ busy() === 'restore' ? 'Restauration…' : '♻️ Restaurer cette sauvegarde' }}
        </button>
      </div>
    </section>

    <section class="panel">
      <h2>📦 Liste du matériel (Excel)</h2>
      <p class="small">L'export suit le format de la nomenclature : il peut être modifié puis réimporté.</p>
      <div class="panel-actions">
        <a class="btn" href="/api/gestion/export" download>⬇️ Exporter en Excel</a>
        <a class="btn secondary" routerLink="/gestion/import">📥 Importer un fichier Excel</a>
      </div>

      <h3 class="section-title">Vider la liste du matériel</h3>
      <p class="small">Supprime tous les objets et toutes les catégories, ainsi que les demandes et les paniers qui s'y rapportent. Les comptes et les réglages sont conservés. Une sauvegarde est faite sur le serveur juste avant.</p>
      <div class="panel-actions">
        <button class="btn danger" type="button" (click)="clear()" [disabled]="busy() !== null">
          {{ busy() === 'clear' ? 'Suppression…' : '🗑️ Vider la liste du matériel' }}
        </button>
      </div>
    </section>
  `,
})
export class Data {
  private http = inject(HttpClient);
  private auth = inject(Auth);
  private router = inject(Router);
  private messages = inject(Messages);

  backupFile = signal<File | null>(null);
  errors = signal<string[]>([]);
  busy = signal<'restore' | 'clear' | null>(null);

  pickBackup(event: Event): void {
    this.backupFile.set((event.target as HTMLInputElement).files?.[0] ?? null);
  }

  restore(): void {
    const file = this.backupFile();
    if (!file) {
      return;
    }
    if (!confirm(`Restaurer « ${file.name} » ?\n\nToutes les données actuelles (matériel, demandes, comptes, réglages) seront remplacées par celles de la sauvegarde.`)) {
      return;
    }
    const data = new FormData();
    data.append('fichier', file);
    this.busy.set('restore');
    this.errors.set([]);
    this.http.post<RestoreResult>('/api/gestion/restauration', data).subscribe({
      next: (result) => {
        this.busy.set(null);
        this.messages.success(`Sauvegarde restaurée. L'ancienne base est conservée sur le serveur (${result.safety}).`);
        if (result.relogin) {
          // Le compte connecté n'existe pas dans la sauvegarde
          this.auth.me.set(null);
          this.router.navigateByUrl('/connexion');
        } else {
          this.auth.reload();
        }
      },
      error: (e) => {
        this.busy.set(null);
        this.errors.set(errorMessages(e));
      },
    });
  }

  clear(): void {
    if (!confirm('Vider toute la liste du matériel ?\n\nTous les objets, catégories, demandes et paniers seront supprimés.')) {
      return;
    }
    const typed = prompt('Pour confirmer, tapez VIDER :');
    if (typed?.trim().toUpperCase() !== 'VIDER') {
      this.messages.info('Rien n\'a été supprimé.');
      return;
    }
    this.busy.set('clear');
    this.errors.set([]);
    this.http.post<ClearResult>('/api/gestion/materiel/vider', {}).subscribe({
      next: (r) => {
        this.busy.set(null);
        this.messages.success(`Matériel vidé : ${r.items} objet(s), ${r.categories} catégorie(s) et ${r.requests} demande(s) supprimés.`);
        this.auth.reload();
      },
      error: (e) => {
        this.busy.set(null);
        this.errors.set(errorMessages(e));
      },
    });
  }
}
