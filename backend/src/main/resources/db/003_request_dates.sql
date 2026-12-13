-- Demandes datées : nom et période (dates en texte AAAA-MM-JJ, incluses).
-- Les demandes antérieures restent sans dates : elles ne bloquent plus la disponibilité.

ALTER TABLE requests ADD COLUMN name TEXT NOT NULL DEFAULT '';
ALTER TABLE requests ADD COLUMN start_date TEXT;
ALTER TABLE requests ADD COLUMN end_date TEXT;
CREATE INDEX requests_period ON requests(start_date, end_date);

-- Demande en préparation : le panier d'un utilisateur appartient à cette demande (nom + dates)
CREATE TABLE cart_drafts (
    user_id INTEGER PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    start_date TEXT NOT NULL,
    end_date TEXT NOT NULL
);
