-- Informations complémentaires écrites par l'invité à l'envoi de sa demande (ajoutées au mail de l'admin).
ALTER TABLE requests ADD COLUMN message TEXT NOT NULL DEFAULT '';
