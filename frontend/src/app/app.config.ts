import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core';
import {
  NavigationError, provideRouter, withComponentInputBinding, withInMemoryScrolling, withNavigationErrorHandler,
} from '@angular/router';
import { csrfInterceptor } from './core/api';
import { routes } from './app.routes';

/**
 * Après un déploiement, un onglet resté ouvert sur l'ancienne version demande des fichiers de page
 * qui n'existent plus sur le serveur : le clic ne faisait rien. On recharge alors la page visée
 * (une fois par minute au plus, pour ne pas boucler si le serveur est vraiment injoignable).
 */
function reloadOnMissingChunk(event: NavigationError): void {
  const message = String((event.error as Error)?.message ?? event.error);
  const missingChunk = /dynamically imported module|Importing a module script failed|ChunkLoadError|MIME type/i.test(message);
  const last = JSON.parse(sessionStorage.getItem('rechargement') ?? '{}') as { url?: string; at?: number };
  if (!missingChunk || (last.url === event.url && Date.now() - (last.at ?? 0) < 60_000)) {
    return;
  }
  sessionStorage.setItem('rechargement', JSON.stringify({ url: event.url, at: Date.now() }));
  location.assign(event.url);
}

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideHttpClient(withInterceptors([csrfInterceptor])),
    provideRouter(routes, withComponentInputBinding(), withInMemoryScrolling({ scrollPositionRestoration: 'enabled' }),
      withNavigationErrorHandler(reloadOnMissingChunk)),
  ],
};
